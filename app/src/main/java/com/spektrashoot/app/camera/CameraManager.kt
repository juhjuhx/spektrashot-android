package com.spektrashoot.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class CameraState {
    INITIALIZING,
    CAMERA_PERMISSION_REQUESTED,
    CAMERA_OPENED,
    SESSION_CONFIGURED,
    PREVIEW_STREAMING,
    FRAME_RECEIVED,
    CAPTURE_STARTED,
    CAPTURE_SUCCEEDED,
    RENDER_SUCCEEDED,
    SAVE_SUCCEEDED,
    ERROR
}

data class CameraStateRecord(
    val state: CameraState,
    val timestampMs: Long = System.currentTimeMillis(),
    val cameraId: String? = null,
    val surfaceSize: String? = null,
    val errorCode: String? = null,
    val message: String? = null
)

class CameraManager(private val context: Context) {

    companion object {
        private const val TAG = "SpektraCameraManager"
        private const val SHUTTER_DEBOUNCE_MS = 600L
    }

    val previewView: PreviewView by lazy {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    // ------------------------------------------------------------------
    // R8 多鏡頭引擎
    // ------------------------------------------------------------------

    /** 掃描產出的鏡頭目錄；null = 尚未掃描（權限尚未授予或掃描失敗）。 */
    var catalog: CameraCatalog? = null
        private set

    /** 目前綁定的鏡頭（來自查目錄或退階結果）。 */
    var activeLens: LensDescriptor? = null
        private set

    /** 使用者要求的品質模式。 */
    var qualityMode: QualityMode = QualityMode.AUTO

    private val selectionPolicyFor: (CameraCatalog) -> CameraSelectionPolicy =
        { CameraSelectionPolicy(it) }
    private val qualityPolicy = CaptureQualityPolicy()

    /** 目前品質決策（供 UI 顯示降級原因）。 */
    var qualityDecision: CaptureQualityDecision? = null
        private set

    private var lastLifecycleOwner: LifecycleOwner? = null

    /**
     * 掃描所有鏡頭能力。必須在背景執行緒呼叫（同步阻塞讀 characteristics）。
     * 由 startCamera 在首次取得權限後排進 executor。
     */
    private fun scanCapabilities() {
        val result = CameraCapabilityScanner.scan(context)
        catalog = result
        mainHandler.post {
            if (!result.isEmpty()) {
                logState(
                    currentState,
                    message = "鏡頭目錄就緒：${result.lenses.size} 顆" +
                        "（後置可綁 ${result.backLensOptions.size}）"
                )
            } else {
                logState(currentState, message = "鏡頭掃描無結果：${result.diagnostic}")
            }
        }
    }

    /**
     * 依 Camera ID 選擇鏡頭並重新綁定。
     *
     * 選擇由 [CameraSelectionPolicy] 決定（含退階）；綁定失敗時退回
     * 純 lensFacing selector 並記錄 fellBack，不讓預覽黑畫面。
     */
    fun selectLens(cameraId: String?) {
        val catalog = catalog ?: run {
            logState(currentState, message = "鏡頭目錄尚未就緒，選擇忽略")
            return
        }
        val result = selectionPolicyFor(catalog).select(cameraId)
        if (result == null) {
            logState(CameraState.ERROR, errorCode = "LENS_UNAVAILABLE", message = "無可綁定鏡頭")
            return
        }
        pendingLensSelection = result
        if (result.fellBack) {
            logState(currentState, message = "鏡頭退階：${result.reason}")
        }
        val owner = lastLifecycleOwner
        if (owner != null) {
            bindPreviewAndCapture(owner)
        }
    }

    /** 套用品質模式並重新綁定（captureMode 需在 build 時指定）。 */
    fun applyQualityMode(mode: QualityMode) {
        qualityMode = mode
        val owner = lastLifecycleOwner
        if (owner != null) {
            bindPreviewAndCapture(owner)
        }
    }

    private var pendingLensSelection: CameraSelectionPolicy.SelectionResult? = null

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var imageCapture: ImageCapture? = null

    var currentLensFacing: Int = CameraSelector.LENS_FACING_BACK
        private set

    var currentFlashMode: Int = ImageCapture.FLASH_MODE_AUTO
        private set

    var currentState: CameraState = CameraState.INITIALIZING
        private set

    val stateHistory = mutableListOf<CameraStateRecord>()
    var onStateChanged: ((CameraState) -> Unit)? = null

    private var lastShutterMs: Long = 0L
    private var frameReceivedEmitted = false

    init {
        logState(CameraState.INITIALIZING, message = "CameraManager 初始化")
    }

    fun logState(
        state: CameraState,
        cameraId: String? = if (currentLensFacing == CameraSelector.LENS_FACING_BACK) "BACK_0" else "FRONT_1",
        surfaceSize: String? = "${previewView.width}x${previewView.height}",
        errorCode: String? = null,
        message: String? = null
    ) {
        currentState = state
        val rec = CameraStateRecord(
            state = state,
            timestampMs = System.currentTimeMillis(),
            cameraId = cameraId,
            surfaceSize = surfaceSize,
            errorCode = errorCode,
            message = message
        )
        synchronized(stateHistory) {
            stateHistory.add(rec)
            if (stateHistory.size > 100) stateHistory.removeAt(0)
        }
        mainHandler.post {
            onStateChanged?.invoke(state)
        }
        Log.i(TAG, "State -> $state | id=$cameraId | size=$surfaceSize | err=$errorCode | msg=$message")
    }

    fun startCamera(lifecycleOwner: LifecycleOwner, onReady: (() -> Unit)? = null) {
        lastLifecycleOwner = lifecycleOwner
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            logState(CameraState.CAMERA_PERMISSION_REQUESTED, message = "需要相機權限")
            return
        }

        // 權限到手後掃描一次鏡頭目錄（背景執行緒；重入安全）。
        if (catalog == null) {
            executor.execute { scanCapabilities() }
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            try {
                cameraProvider = cameraProviderFuture.get()
                logState(CameraState.CAMERA_OPENED, message = "CameraProvider 就緒")
                bindPreviewAndCapture(lifecycleOwner)
                onReady?.invoke()
            } catch (e: Exception) {
                logState(CameraState.ERROR, errorCode = "PROVIDER_INIT_FAIL", message = e.message)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    // Camera2 interop (Camera2CameraInfo.from) is intentionally used for multi-lens selection.
    // androidx lint's UnsafeOptInUsageError does not honor Kotlin @OptIn inside the SAM lambda,
    // so a targeted suppression is required; the call is wrapped in try/catch with a facing
    // fallback, never leaving an empty camera list (black preview).
    @SuppressLint("UnsafeOptInUsageError")
    private fun buildCameraSelector(): Pair<CameraSelector, LensDescriptor?> {
        val catalog = catalog
        val pending = pendingLensSelection
        // 有掃描目錄時，用策略選出的鏡頭；綁不上（例如該 CameraX 版本
        // 不支援此 id）時 capture() 的 catch 會清掉 pending 並退 facing。
        if (catalog != null && pending != null) {
            val lens = pending.boundLens
            val selector = try {
                CameraSelector.Builder()
                    .requireLensFacing(lens.lensFacing)
                    .addCameraFilter { cameras ->
                        // 優先保留 cameraId 相符的那顆；找不到就交回全集
                        // （由後續 facing selector 決定），避免空清單造成黑畫面。
                        val match = cameras.filter { info ->
                            try {
                                Camera2CameraInfo.from(info).cameraId == lens.cameraId
                            } catch (_: Throwable) {
                                false
                            }
                        }
                        if (match.isNotEmpty()) match else cameras
                    }
                    .build()
            } catch (_: Throwable) {
                CameraSelector.Builder().requireLensFacing(lens.lensFacing).build()
            }
            return Pair(selector, lens)
        }
        return Pair(
            CameraSelector.Builder().requireLensFacing(currentLensFacing).build(),
            catalog?.let { c ->
                if (currentLensFacing == CameraSelector.LENS_FACING_BACK) c.mainBackLens
                else c.frontLensOptions.firstOrNull()
            }
        )
    }

    private fun bindPreviewAndCapture(lifecycleOwner: LifecycleOwner, retryAfterFallback: Boolean = true) {
        val provider = cameraProvider ?: return
        try {
            provider.unbindAll()

            val (cameraSelector, lens) = buildCameraSelector()

            preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val decision = qualityPolicy.decide(lens, qualityMode)
            qualityDecision = decision

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(decision.captureMode)
                .setFlashMode(currentFlashMode)
                .build()

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageCapture
            )

            activeLens = lens
            if (decision.downgradeReason != null) {
                logState(
                    CameraState.SESSION_CONFIGURED,
                    message = "品質降級：${decision.downgradeReason}"
                )
            }
            logState(
                CameraState.SESSION_CONFIGURED,
                cameraId = lens?.cameraId,
                message = "預覽與捕獲會話已綁定（鏡頭=${lens?.displayName ?: lens?.cameraId ?: "default"} " +
                    "格式=${decision.outputFormatLabel}）"
            )

            // 監聽預覽畫面實時狀態
            previewView.previewStreamState.observe(lifecycleOwner) { streamState ->
                if (streamState == PreviewView.StreamState.STREAMING) {
                    logState(CameraState.PREVIEW_STREAMING, message = "即時預覽影格流暢傳輸中")
                    if (!frameReceivedEmitted) {
                        frameReceivedEmitted = true
                        logState(CameraState.FRAME_RECEIVED, message = "首幀影格已接收並顯示")
                    }
                }
            }
        } catch (e: Exception) {
            logState(CameraState.ERROR, errorCode = "BIND_FAIL", message = e.message)
            // 綁定失敗 → 清掉鏡頭選擇，退回纯 facing selector。
            // 絕不讓預覽停在黑畫面（任務規格硬性要求）。
            if (retryAfterFallback && pendingLensSelection != null) {
                pendingLensSelection = null
                logState(currentState, message = "鏡頭綁定失敗，退回邏輯相機")
                bindPreviewAndCapture(lifecycleOwner, retryAfterFallback = false)
            }
        }
    }

    fun switchCamera(lifecycleOwner: LifecycleOwner) {
        currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        // 前後切換重置鏡頭選擇（選擇是針對同向鏡頭的）
        pendingLensSelection = null
        frameReceivedEmitted = false
        bindPreviewAndCapture(lifecycleOwner)
    }

    fun cycleFlashMode(): Int {
        currentFlashMode = when (currentFlashMode) {
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        imageCapture?.flashMode = currentFlashMode
        return currentFlashMode
    }

    /**
     * 查詢 CameraX RAW+JPEG 輸出能力 (G5 探索)
     */
    fun getRawJpegCapabilityStatus(): String {
        val info = camera?.cameraInfo ?: return "CAMERA_INFO_NOT_BOUND"
        return try {
            val method = ImageCapture::class.java.getMethod("getImageCaptureCapabilities", CameraInfo::class.java)
            val caps = method.invoke(null, info)
            val supportedFormatsMethod = caps.javaClass.getMethod("getSupportedOutputFormats")
            val formats = supportedFormatsMethod.invoke(caps) as? Collection<*>
            val field = try { ImageCapture::class.java.getField("OUTPUT_FORMAT_RAW_JPEG").get(null) } catch (_: Throwable) { null }
            if (field != null && formats != null && formats.contains(field)) {
                "SUPPORTED"
            } else {
                "UNSUPPORTED_ON_CURRENT_PIPELINE"
            }
        } catch (_: Throwable) {
            "UNSUPPORTED_ON_CURRENT_PIPELINE"
        }
    }

    fun focusAndMeter(normX: Float, normY: Float) {
        val cam = camera ?: return
        try {
            val width = previewView.width.coerceAtLeast(1)
            val height = previewView.height.coerceAtLeast(1)
            val factory = previewView.meteringPointFactory
            val point = factory.createPoint(normX * width, normY * height)
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        } catch (e: Exception) {
            Log.w(TAG, "對焦失敗: ${e.message}")
        }
    }

    fun setExposureCompensation(index: Int) {
        try {
            camera?.cameraControl?.setExposureCompensationIndex(index)
        } catch (e: Exception) {
            Log.w(TAG, "設定曝光補償失敗: ${e.message}")
        }
    }

    fun getExposureCompensationRange(): android.util.Range<Int>? {
        return try {
            camera?.cameraInfo?.exposureState?.exposureCompensationRange
        } catch (_: Exception) { null }
    }

    fun takePhoto(
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        val now = System.currentTimeMillis()
        if (now - lastShutterMs < SHUTTER_DEBOUNCE_MS) {
            return
        }
        lastShutterMs = now

        val capture = imageCapture
        if (capture == null) {
            val msg = "相機尚未就緒"
            logState(CameraState.ERROR, errorCode = "CAPTURE_NOT_READY", message = msg)
            onError(msg)
            return
        }

        logState(CameraState.CAPTURE_STARTED, message = "快門觸發")

        val targetDir = File(context.cacheDir, "camera_captures")
        targetDir.mkdirs()
        val outputFile = File(targetDir, "spektra_raw_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

        capture.takePicture(
            outputOptions,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    mainHandler.post {
                        logState(
                            CameraState.CAPTURE_SUCCEEDED,
                            message = "拍照成功: ${outputFile.name} (${outputFile.length()} bytes)"
                        )
                        onSuccess(outputFile)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainHandler.post {
                        val errMsg = "快門拍攝失敗: ${exception.message}"
                        logState(
                            CameraState.ERROR,
                            errorCode = "CAPTURE_ERR_${exception.imageCaptureError}",
                            message = errMsg
                        )
                        onError(errMsg)
                    }
                }
            }
        )
    }

    fun release() {
        try {
            cameraProvider?.unbindAll()
            camera = null
            preview = null
            imageCapture = null
            executor.shutdown()
        } catch (_: Exception) {}
    }
}
