package com.spektrashoot.app.camera

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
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
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            logState(CameraState.CAMERA_PERMISSION_REQUESTED, message = "需要相機權限")
            return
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

    private fun bindPreviewAndCapture(lifecycleOwner: LifecycleOwner) {
        val provider = cameraProvider ?: return
        try {
            provider.unbindAll()

            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(currentLensFacing)
                .build()

            preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setFlashMode(currentFlashMode)
                .build()

            camera = provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                imageCapture
            )

            logState(CameraState.SESSION_CONFIGURED, message = "預覽與捕獲會話已綁定")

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
        }
    }

    fun switchCamera(lifecycleOwner: LifecycleOwner) {
        currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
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
