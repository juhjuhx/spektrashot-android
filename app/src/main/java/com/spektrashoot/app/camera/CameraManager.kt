package com.spektrashoot.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Rational
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.spektrashoot.app.diagnostics.OperationEventCode
import com.spektrashoot.app.diagnostics.OperationEventName
import com.spektrashoot.app.diagnostics.OperationEventOutcome
import com.spektrashoot.app.diagnostics.OperationEventTrace
import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.model.CaptureAspectRatio
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.CancellationException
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

enum class CameraFocusResult(val label: String) {
    RUNNING("對焦中"),
    SUCCESS("對焦成功"),
    FAILURE("對焦未鎖定"),
    CANCELLED("對焦已取消"),
    UNSUPPORTED("此鏡頭不支援 AF")
}

class CameraManager(private val context: Context) {

    companion object {
        private const val TAG = "SpektraCameraManager"
        private const val SHUTTER_DEBOUNCE_MS = 600L
    }

    val previewView: PreviewView by lazy {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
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

    /**
     * M4：最近一次 RAW 能力探測的診斷字串（供 UI / 裝置報告顯示 DEVICE_PENDING）。
     * UNPROBED / RAW_OK(...) / RAW_SENSOR_NOT_DECLARED / PROBE_ERROR: ...
     */
    @Volatile
    var rawCapabilityDiagnostic: String = "UNPROBED"
        private set

    private var rawProbedFacing: Int? = null

    private var lastLifecycleOwner: LifecycleOwner? = null

    @Volatile
    var captureAspectRatio: CaptureAspectRatio = CaptureAspectRatio.FOUR_THREE
        private set

    /** Updates the live CameraX viewport so preview and saved capture share one crop. */
    fun setCaptureAspectRatio(id: String) {
        val selected = CaptureAspectRatio.fromId(id)
        if (selected == captureAspectRatio) return
        captureAspectRatio = selected
        val owner = lastLifecycleOwner
        if (owner != null && cameraProvider != null) {
            bindPreviewAndCapture(owner)
        } else {
            logState(currentState, message = "待套用拍攝畫幅：${selected.id}")
        }
    }

    /**
     * 掃描所有鏡頭能力。必須在背景執行緒呼叫（同步阻塞讀 characteristics）。
     * 由 startCamera 在首次取得權限後排進 executor。
     */
    private fun scanCapabilities() {
        val result = CameraCapabilityScanner.scan(context)
        catalog = result
        OperationEventTrace.record(
            context,
            OperationEventName.CAMERA_DISCOVERY,
            if (result.isEmpty()) OperationEventOutcome.FAILED else OperationEventOutcome.SUCCEEDED,
            if (result.isEmpty()) OperationEventCode.NO_CAMERA else OperationEventCode.NONE
        )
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

    /** M4：該鏡頭在 UI 上可出示的品質模式（無 RAW 能力就不會出現 RAW）。 */
    fun availableQualityModes(): List<QualityMode> = qualityPolicy.availableModes(activeLens)

    /** M4：循環切換品質模式，回傳切換後的模式。真實呼叫 applyQualityMode → 重新 bind。 */
    fun cycleQualityMode(): QualityMode {
        val modes = availableQualityModes()
        val idx = modes.indexOf(qualityMode).coerceAtLeast(0)
        val next = modes[(idx + 1) % modes.size]
        applyQualityMode(next)
        return next
    }

    /**
     * M4：探測指定朝向鏡頭的 RAW_SENSOR 能力。純讀 CameraCharacteristics、
     * 不開相機，必須在背景執行緒呼叫。以 rawProbedFacing 避免重複探測。
     */
    private fun probeRawCapabilities() {
        val facing = currentLensFacing
        if (rawProbedFacing == facing) return
        val caps = RawCaptureCapabilities.probe(context, facing)
        rawProbedFacing = facing
        rawCapabilityDiagnostic = caps.diagnostic
        mainHandler.post {
            logState(
                currentState,
                message = "RAW 能力：${caps.diagnostic}" +
                    if (!caps.supportsRawSensor) "（RAW 模式將誠實退回 JPEG / DEVICE_PENDING）" else ""
            )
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
    @Volatile private var focusAttempts = 0
    @Volatile private var focusSuccesses = 0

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
        // M4：同時探測 RAW 能力（純讀 characteristics，不開相機，不干擾預覽）。
        executor.execute { probeRawCapabilities() }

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
        OperationEventTrace.record(context, OperationEventName.CAMERA_BIND, OperationEventOutcome.STARTED)
        try {
            provider.unbindAll()

            val (cameraSelector, lens) = buildCameraSelector()

            val previewUseCase = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            preview = previewUseCase

            val decision = qualityPolicy.decide(lens, qualityMode)
            qualityDecision = decision

            val captureUseCase = ImageCapture.Builder()
                .setCaptureMode(decision.captureMode)
                .setFlashMode(currentFlashMode)
                .build()
            imageCapture = captureUseCase

            val isPortrait = when (context.resources.configuration.orientation) {
                Configuration.ORIENTATION_PORTRAIT -> true
                Configuration.ORIENTATION_LANDSCAPE -> false
                else -> previewView.height >= previewView.width
            }
            val viewPortWidth = if (isPortrait) captureAspectRatio.height else captureAspectRatio.width
            val viewPortHeight = if (isPortrait) captureAspectRatio.width else captureAspectRatio.height
            val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
            val viewPort = ViewPort.Builder(
                Rational(viewPortWidth, viewPortHeight),
                rotation
            )
                .setScaleType(ViewPort.FILL_CENTER)
                .build()
            val useCaseGroup = UseCaseGroup.Builder()
                .addUseCase(previewUseCase)
                .addUseCase(captureUseCase)
                .setViewPort(viewPort)
                .build()

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                useCaseGroup
            )

            activeLens = lens
            OperationEventTrace.record(context, OperationEventName.CAMERA_BIND, OperationEventOutcome.SUCCEEDED)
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
                    "格式=${decision.outputFormatLabel} 畫幅=${captureAspectRatio.id}）"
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
            OperationEventTrace.record(context, OperationEventName.CAMERA_BIND, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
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
        // 不同朝向的 RAW 能力不同，重新探測一次。
        executor.execute { probeRawCapabilities() }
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
     * 查詢 CameraX RAW+JPEG 輸出能力。
     *
     * R9-20: CameraX >= 1.5.0 已把 [ImageCapture.getImageCaptureCapabilities] /
     * [ImageCapture.OUTPUT_FORMAT_RAW_JPEG] 轉為穩定公開 API，因此改用直接呼叫，
     * 移除 R8 時代的反射探測（反射在 CameraPipe 堆疊下容易靜默失效）。
     * 回傳值是能力字串，不是布林：UNSUPPORTED 與 NOT_BOUND / QUERY_FAILED
     * 必須區分，避免把「沒查到」說成「硬體不支援」。
     */
    fun getRawJpegCapabilityStatus(): String {
        val info = camera?.cameraInfo ?: return "CAMERA_INFO_NOT_BOUND"
        return try {
            val caps = ImageCapture.getImageCaptureCapabilities(info)
            val formats: Set<Int> = caps.supportedOutputFormats
            when {
                formats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG) -> "SUPPORTED"
                formats.contains(ImageCapture.OUTPUT_FORMAT_RAW) -> "RAW_ONLY_SUPPORTED"
                else -> "UNSUPPORTED_ON_CURRENT_PIPELINE"
            }
        } catch (e: Throwable) {
            "QUERY_FAILED: ${e.javaClass.simpleName}"
        }
    }

    fun isFocusMeteringSupported(): Boolean? {
        val cam = camera ?: return null
        return try {
            val point = previewView.meteringPointFactory.createPoint(
                previewView.width.coerceAtLeast(1) / 2f,
                previewView.height.coerceAtLeast(1) / 2f
            )
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build()
            cam.cameraInfo.isFocusMeteringSupported(action)
        } catch (e: Exception) {
            Log.w(TAG, "查詢 AF 能力失敗: ${e.message}")
            null
        }
    }

    fun focusSuccessSummary(): String = "$focusSuccesses/$focusAttempts"

    fun focusAndMeter(
        normX: Float,
        normY: Float,
        lock: Boolean = false,
        onResult: (CameraFocusResult) -> Unit = {}
    ): Boolean {
        OperationEventTrace.record(context, OperationEventName.FOCUS_REQUESTED, OperationEventOutcome.STARTED)
        val cam = camera ?: run {
            OperationEventTrace.record(context, OperationEventName.FOCUS_FAILURE, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
            onResult(CameraFocusResult.CANCELLED)
            return false
        }
        return try {
            val width = previewView.width.coerceAtLeast(1)
            val height = previewView.height.coerceAtLeast(1)
            val point = previewView.meteringPointFactory.createPoint(normX * width, normY * height)
            val builder = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            )
            if (lock) {
                builder.disableAutoCancel()
            } else {
                // 先解除前一個鎖定，避免點按重新對焦仍沿用永久鎖。
                cam.cameraControl.cancelFocusAndMetering()
                builder.setAutoCancelDuration(3, TimeUnit.SECONDS)
            }
            val afAction = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF
            ).build()
            if (!cam.cameraInfo.isFocusMeteringSupported(afAction)) {
                OperationEventTrace.record(context, OperationEventName.FOCUS_FAILURE, OperationEventOutcome.FAILED, OperationEventCode.UNSUPPORTED)
                onResult(CameraFocusResult.UNSUPPORTED)
                return false
            }
            val action = builder.build()

            focusAttempts += 1
            onResult(CameraFocusResult.RUNNING)
            val future = cam.cameraControl.startFocusAndMetering(action)
            future.addListener({
                val result = try {
                    if (future.get().isFocusSuccessful) {
                        focusSuccesses += 1
                        CameraFocusResult.SUCCESS
                    } else {
                        CameraFocusResult.FAILURE
                    }
                } catch (_: CancellationException) {
                    CameraFocusResult.CANCELLED
                } catch (e: Exception) {
                    Log.w(TAG, "讀取 AF 結果失敗: ${e.message}")
                    CameraFocusResult.FAILURE
                }
                when (result) {
                    CameraFocusResult.SUCCESS -> OperationEventTrace.record(context, OperationEventName.FOCUS_SUCCESS, OperationEventOutcome.SUCCEEDED)
                    CameraFocusResult.CANCELLED -> OperationEventTrace.record(context, OperationEventName.FOCUS_CANCELLED, OperationEventOutcome.CANCELLED)
                    else -> OperationEventTrace.record(context, OperationEventName.FOCUS_FAILURE, OperationEventOutcome.FAILED)
                }
                Log.i(TAG, "Touch focus: ${result.name}, success rate=${focusSuccessSummary()}")
                onResult(result)
            }, ContextCompat.getMainExecutor(context))
            true
        } catch (e: Exception) {
            OperationEventTrace.record(context, OperationEventName.FOCUS_FAILURE, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
            Log.w(TAG, "對焦失敗: ${e.message}")
            onResult(CameraFocusResult.FAILURE)
            false
        }
    }

    fun getZoomState(): androidx.camera.core.ZoomState? =
        camera?.cameraInfo?.zoomState?.value

    fun setZoomRatio(requestedRatio: Float): Float? {
        OperationEventTrace.record(context, OperationEventName.ZOOM_REQUESTED, OperationEventOutcome.STARTED)
        val cam = camera ?: run {
            OperationEventTrace.record(context, OperationEventName.ZOOM_FAILED, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
            return null
        }
        val state = cam.cameraInfo.zoomState.value ?: run {
            OperationEventTrace.record(context, OperationEventName.ZOOM_FAILED, OperationEventOutcome.FAILED, OperationEventCode.UNSUPPORTED)
            return null
        }
        if (!requestedRatio.isFinite()) return state.zoomRatio
        val applied = requestedRatio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        return try {
            val future = cam.cameraControl.setZoomRatio(applied)
            future.addListener({
                try {
                    future.get()
                    OperationEventTrace.record(context, OperationEventName.ZOOM_APPLIED, OperationEventOutcome.SUCCEEDED)
                    val actual = cam.cameraInfo.zoomState.value?.zoomRatio ?: applied
                    logState(
                        CameraState.SESSION_CONFIGURED,
                        cameraId = activeLens?.cameraId,
                        message = "Zoom 已套用 ${"%.2f".format(java.util.Locale.US, actual)}×"
                    )
                } catch (e: Exception) {
                    OperationEventTrace.record(context, OperationEventName.ZOOM_FAILED, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
                    logState(
                        CameraState.ERROR,
                        cameraId = activeLens?.cameraId,
                        errorCode = "ZOOM_APPLY_FAILED",
                        message = "變焦設定失敗: ${e.message}"
                    )
                }
            }, ContextCompat.getMainExecutor(context))
            applied
        } catch (e: Exception) {
            OperationEventTrace.record(context, OperationEventName.ZOOM_FAILED, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
            Log.w(TAG, "設定 Zoom 失敗: ${e.message}")
            null
        }
    }

    fun getExposureCompensationRange(): android.util.Range<Int>? =
        camera?.cameraInfo?.exposureState?.exposureCompensationRange

    fun getExposureCompensationIndex(): Int? =
        camera?.cameraInfo?.exposureState?.exposureCompensationIndex

    fun getExposureCompensationStepEv(): Float? =
        camera?.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat()
            ?.takeIf { it.isFinite() && it > 0f }

    fun setExposureCompensation(index: Int) {
        OperationEventTrace.record(context, OperationEventName.EXPOSURE_REQUESTED, OperationEventOutcome.STARTED)
        val cam = camera ?: run {
            OperationEventTrace.record(context, OperationEventName.EXPOSURE_FAILED, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
            return
        }
        val range = cam.cameraInfo.exposureState.exposureCompensationRange
        val requested = index.coerceIn(range.lower, range.upper)
        try {
            val future = cam.cameraControl.setExposureCompensationIndex(requested)
            future.addListener({
                try {
                    val applied = future.get()
                    OperationEventTrace.record(context, OperationEventName.EXPOSURE_APPLIED, OperationEventOutcome.SUCCEEDED)
                    val step = getExposureCompensationStepEv() ?: 0f
                    logState(
                        CameraState.SESSION_CONFIGURED,
                        cameraId = activeLens?.cameraId,
                        message = "曝光補償已套用 ${applied * step} EV"
                    )
                } catch (e: Exception) {
                    OperationEventTrace.record(context, OperationEventName.EXPOSURE_FAILED, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
                    logState(
                        CameraState.ERROR,
                        cameraId = activeLens?.cameraId,
                        errorCode = "EXPOSURE_APPLY_FAILED",
                        message = "曝光補償設定失敗: ${e.message}"
                    )
                }
            }, ContextCompat.getMainExecutor(context))
        } catch (e: Exception) {
            OperationEventTrace.record(context, OperationEventName.EXPOSURE_FAILED, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
            Log.w(TAG, "設定曝光補償失敗: ${e.message}")
        }
    }

    private fun persistentCaptureDir(): File {
        val roots = listOfNotNull(
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
            context.filesDir
        ).distinctBy { it.absolutePath }
        for (root in roots) {
            val dir = CaptureAssetPolicy.persistentDir(root)
            if ((dir.isDirectory || dir.mkdirs()) && dir.canWrite()) return dir
        }
        throw IOException("持久化原圖目錄不可寫入")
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
        OperationEventTrace.record(context, OperationEventName.SHUTTER_PRESSED)
        OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.STARTED)

        val capture = imageCapture
        if (capture == null) {
            OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
            val msg = "相機尚未就緒"
            logState(CameraState.ERROR, errorCode = "CAPTURE_NOT_READY", message = msg)
            onError(msg)
            return
        }

        logState(CameraState.CAPTURE_STARTED, message = "快門觸發")

        // M4-C：品質決策要求真 DNG 時，絕不呼叫 CameraX takePicture（那只會
        // 產 JPEG）。改走 Camera2 + DngCreator 的 RAW_SENSOR 路徑。
        if (qualityDecision?.requiresDngPath == true) {
            captureRawDng(onSuccess, onError)
            return
        }

        val targetDir = try {
            persistentCaptureDir()
        } catch (e: IOException) {
            OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.STORAGE_UNAVAILABLE)
            OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_FAILED, OperationEventOutcome.FAILED, OperationEventCode.STORAGE_UNAVAILABLE)
            val msg = "無法建立原圖持久化位置，快門已取消；請檢查裝置儲存空間。"
            logState(CameraState.ERROR, errorCode = "ORIGINAL_STORAGE_UNAVAILABLE", message = msg)
            onError(msg)
            return
        }
        val outputFile = File(
            targetDir,
            "spektra_raw_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}.jpg"
        )
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

        capture.takePicture(
            outputOptions,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    mainHandler.post {
                        if (!outputFile.isFile || outputFile.length() <= 0L) {
                            OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.EMPTY_ASSET)
                            OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_FAILED, OperationEventOutcome.FAILED, OperationEventCode.EMPTY_ASSET)
                            val msg = "相機回報完成，但原圖檔案為空；請重拍。"
                            logState(CameraState.ERROR, errorCode = "CAPTURE_EMPTY_FILE", message = msg)
                            outputFile.delete()
                            onError(msg)
                            return@post
                        }
                        OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.SUCCEEDED)
                        OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_PERSISTED, OperationEventOutcome.SUCCEEDED)
                        logState(
                            CameraState.CAPTURE_SUCCEEDED,
                            message = "原圖已寫入持久化位置: ${outputFile.name} (${outputFile.length()} bytes)"
                        )
                        onSuccess(outputFile)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainHandler.post {
                        OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
                        OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_FAILED, OperationEventOutcome.FAILED, OperationEventCode.PERSIST_FAILED)
                        val errMsg = "快門拍攝失敗: ${exception.message}"
                        outputFile.delete()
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

    /**
     * M4-C：真正的 RAW_SENSOR → DNG 擷取路徑。
     *
     * 只有當 [CaptureQualityDecision.requiresDngPath] 為 true（使用者選了 RAW
     * 且目前鏡頭宣告 RAW 能力）時才會被 [takePhoto] 呼叫。
     *
     * 誠實不變式（R8.4）：
     *  - 能力閘門：再次讀 CameraCharacteristics，無 RAW_SENSOR 就直接失敗並
     *    標 DEVICE_PENDING，絕不把 JPEG 改副檔名冒充 DNG。
     *  - CameraX 與 Camera2 不能同時佔用同一顆相機 → 先在主執行緒 unbindAll，
     *    等完成後才在背景開 DngCaptureSession。
     *  - DNG 直接寫入 persistentDir（getExternalFilesDir(PICTURES)），不進 cacheDir，
     *    避免系統清 cache 後整卷消失（M4-A 的 P0 資料遺失）。
     *  - 無論成功失敗，一律在主執行緒重新 bindPreviewAndCapture 還原預覽，
     *    滿足「不因 RAW 造成預覽黑畫面」的硬性要求。
     *  - RawInputModule.probe 在此作為診斷（標記 pipeline stage），不是硬閘門：
     *    DngCaptureSession 已驗證 image.format == RAW_SENSOR 才寫檔；
     *    解析器的裝置端邊界不應讓快門失效。真正的「消費端邊界」在
     *    BatchDevelopmentCoordinator（避免把 DNG 當線性 RAW 送進 SpektraLab）。
     */
    fun captureRawDng(onSuccess: (File) -> Unit, onError: (String) -> Unit) {
        val owner = lastLifecycleOwner
        val facing = currentLensFacing
        val preferredId = activeLens?.cameraId

        executor.execute {
            // ── 1. 能力閘門（權威，純讀 characteristics）──
            val caps = RawCaptureCapabilities.probe(context, facing)
            if (!caps.supportsRawSensor) {
                OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.UNSUPPORTED)
                val msg = "RAW_SENSOR_UNSUPPORTED: ${caps.diagnostic} / DEVICE_PENDING"
                Log.w(TAG, msg)
                mainHandler.post {
                    logState(CameraState.ERROR, errorCode = "RAW_CAPABILITY_UNSUPPORTED", message = msg)
                    onError(msg)
                }
                return@execute
            }

            // ── 2. 主執行緒 unbind CameraX，並等待完成（避免與 Camera2 搶相機）──
            val unbindLatch = java.util.concurrent.CountDownLatch(1)
            mainHandler.post {
                try {
                    cameraProvider?.unbindAll()
                } catch (e: Exception) {
                    Log.w(TAG, "RAW: unbindAll failed: ${e.message}")
                } finally {
                    unbindLatch.countDown()
                }
            }
            if (!unbindLatch.await(3, TimeUnit.SECONDS)) {
                OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.CAMERA_UNAVAILABLE)
                Log.w(TAG, "RAW: unbindAll timed out; aborting to avoid camera conflict")
                mainHandler.post {
                    if (owner != null) bindPreviewAndCapture(owner)
                    onError("RAW_UNBIND_TIMEOUT / DEVICE_PENDING")
                }
                return@execute
            }

            // ── 3. DNG 直接落在持久化目錄（不是 cacheDir）──
            val outDir = try {
                persistentCaptureDir()
            } catch (e: IOException) {
                OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.STORAGE_UNAVAILABLE)
                OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_FAILED, OperationEventOutcome.FAILED, OperationEventCode.STORAGE_UNAVAILABLE)
                mainHandler.post {
                    if (owner != null) bindPreviewAndCapture(owner)
                    onError("無法建立 RAW 原圖持久化位置；請檢查裝置儲存空間。")
                }
                return@execute
            }
            val outFile = File(
                outDir,
                "frame_${System.currentTimeMillis()}_${java.util.UUID.randomUUID()}_orig.dng"
            )

            // ── 4. 背景執行真正的 Camera2 + DngCreator 擷取（阻塞，最長 15s）──
            val outcome = try {
                DngCaptureSession(context).capture(outFile, facing, preferredId)
            } catch (e: Throwable) {
                DngCaptureOutcome.Failure("RAW_CAPTURE_EXCEPTION: ${e.message}")
            }

            // ── 5. 誠實驗證 + pipeline stage 診斷 ──
            var deliverFile: File? = null
            var errorMessage: String? = null
            when (outcome) {
                is DngCaptureOutcome.Success -> {
                    val probe = RawInputModule.probe(outcome.file)
                    val stage = RawInputModule.describePipelineStage(probe)
                    if (probe is RawInputModule.ProbeResult.ValidDng) {
                        Log.i(
                            TAG,
                            "RAW DNG 通過邊界檢查: ${outcome.width}x${outcome.height} " +
                                "bitDepth=${probe.bitDepth} stage=$stage bytes=${outcome.bytes}"
                        )
                    } else {
                        // DngCaptureSession 已保證 RAW_SENSOR 來源；此處僅記錄差異，
                        // 不因解析器對 DNG IFD 的裝置端差異而讓快門失效。
                        Log.w(TAG, "RAW DNG 邊界檢查未達 ValidDng: $probe / stage=$stage（仍交付 RAW_SENSOR 產物）")
                    }
                    deliverFile = outcome.file
                }
                is DngCaptureOutcome.Failure -> {
                    errorMessage = "RAW_CAPTURE_FAILED: ${outcome.reason} / DEVICE_PENDING"
                    outFile.delete()
                }
            }

            // ── 6. 一律還原預覽，然後回報結果（callback 在主執行緒）──
            mainHandler.post {
                if (owner != null) {
                    try {
                        bindPreviewAndCapture(owner)
                    } catch (e: Exception) {
                        Log.w(TAG, "RAW: preview rebind failed: ${e.message}")
                    }
                }
                if (deliverFile != null) {
                    OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.SUCCEEDED)
                    OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_PERSISTED, OperationEventOutcome.SUCCEEDED)
                    logState(
                        CameraState.CAPTURE_SUCCEEDED,
                        cameraId = preferredId,
                        message = "RAW_SENSOR → DNG 成功: ${deliverFile.name} (${deliverFile.length()} bytes, " +
                            "線性 RAW ISP 為 DEVICE_PENDING)"
                    )
                    onSuccess(deliverFile)
                } else {
                    OperationEventTrace.record(context, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.FAILED, OperationEventCode.UNKNOWN)
                    OperationEventTrace.record(context, OperationEventName.ORIGINAL_ASSET_FAILED, OperationEventOutcome.FAILED, OperationEventCode.PERSIST_FAILED)
                    logState(CameraState.ERROR, errorCode = "RAW_CAPTURE_FAILED", message = errorMessage)
                    onError(errorMessage ?: "RAW_CAPTURE_FAILED / DEVICE_PENDING")
                }
            }
        }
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
