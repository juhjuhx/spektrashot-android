package com.spektrashoot.app.camera

import android.content.Context
import android.hardware.camera2.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.lifecycle.MutableLiveData
import com.spektrashoot.app.ui.SpektraShotViewModel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class CameraManager(
    private val context: Context,
    private val viewModel: SpektraShotViewModel
) {

    private val cameraManager: android.hardware.camera2.CameraManager =
        context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
    private val backgroundThread = HandlerThread("CameraBackground")
    private val executor: ExecutorService = Executors.newFixedThreadPool(2)

    var cameraDevice: android.hardware.camera2.CameraDevice? = null
    var captureSession: android.hardware.camera2.CameraCaptureSession? = null
    var imageReader: android.media.ImageReader? = null

    var currentCameraId: String? = null
        private set

    private val backgroundHandler: Handler by lazy {
        backgroundThread.start()
        Handler(backgroundThread.looper)
    }

    fun start() {
        backgroundThread.start()
        listCameras()
        val id = currentCameraId ?: cameraManager.cameraIdList.firstOrNull()
        if (id != null) openCamera(id)
    }

    fun listCameras() {
        val ids = cameraManager.cameraIdList.toList()
        viewModel.availableCameras = (ids)
        if (ids.isNotEmpty() && currentCameraId == null) {
            currentCameraId = ids.first()
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun openCamera(cameraId: String) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            viewModel.errorMessage = "相機權限未授權"
            return
        }
        currentCameraId = cameraId
        viewModel.currentCameraId = (cameraId)
        try {
            cameraManager.openCamera(cameraId, stateCallback, backgroundHandler)
        } catch (e: Exception) {
            viewModel.errorMessage = ("開啟相機失敗：${e.message}")
        }
    }

    private val stateCallback = object : android.hardware.camera2.CameraDevice.StateCallback() {
        override fun onOpened(device: android.hardware.camera2.CameraDevice) {
            cameraDevice = device
            createCaptureSession()
        }

        override fun onDisconnected(device: android.hardware.camera2.CameraDevice) {
            device.close()
            cameraDevice = null
        }

        override fun onError(device: android.hardware.camera2.CameraDevice, error: Int) {
            device.close()
            cameraDevice = null
            viewModel.errorMessage = ("相機錯誤：$error")
        }
    }

    private fun createCaptureSession() {
        val texture = android.graphics.SurfaceTexture(0)
        val previewSurface = Surface(texture)
        imageReader = android.media.ImageReader.newInstance(1280, 720, android.graphics.ImageFormat.JPEG, 2)

        val surfaces = listOf(previewSurface, imageReader!!.surface)

        cameraDevice!!.createCaptureSession(surfaces, object : android.hardware.camera2.CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: android.hardware.camera2.CameraCaptureSession) {
                captureSession = session
                updatePreview()
            }

            override fun onConfigureFailed(session: android.hardware.camera2.CameraCaptureSession) {
                viewModel.errorMessage = ("相機會話設定失敗")
            }
        }, backgroundHandler)
    }

    private fun updatePreview() {
        val builder = cameraDevice!!.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_PREVIEW)
        builder.addTarget(imageReader!!.surface)
        builder.set(android.hardware.camera2.CaptureRequest.CONTROL_MODE, android.hardware.camera2.CameraMetadata.CONTROL_MODE_AUTO)

        captureSession!!.setRepeatingRequest(builder.build(), null, backgroundHandler)
    }

    fun takePhoto(callback: (ByteArray) -> Unit) {
        if (cameraDevice == null || captureSession == null) return
        try {
            val builder = cameraDevice!!.createCaptureRequest(android.hardware.camera2.CameraDevice.TEMPLATE_STILL_CAPTURE)
            builder.addTarget(imageReader!!.surface)
            builder.set(android.hardware.camera2.CaptureRequest.CONTROL_MODE, android.hardware.camera2.CameraMetadata.CONTROL_MODE_AUTO)

            val reader = this.imageReader
            captureSession!!.capture(builder.build(), object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: android.hardware.camera2.CameraCaptureSession,
                    request: android.hardware.camera2.CaptureRequest,
                    result: android.hardware.camera2.TotalCaptureResult
                ) {
                    val image = reader?.acquireNextImage() ?: return
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    image.close()
                    callback(bytes)
                }
            }, backgroundHandler)
        } catch (e: Exception) {
            viewModel.errorMessage = ("拍照失敗：${e.message}")
        }
    }

    fun switchCamera() {
        val ids = cameraManager.cameraIdList.toList()
        val current = currentCameraId ?: ids.firstOrNull() ?: return
        val currentIndex = ids.indexOf(current)
        val nextIndex = (currentIndex + 1) % ids.size
        close()
        openCamera(ids[nextIndex])
    }

    fun close() {
        try {
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            imageReader?.close()
            imageReader = null
        } catch (e: Exception) { /* ignore */ }
    }

    fun release() {
        close()
        backgroundThread.quitSafely()
        executor.shutdown()
    }
}

