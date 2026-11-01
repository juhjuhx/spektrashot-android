package com.spektrashoot.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.TextureView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import com.spektrashoot.app.camera.CameraManager as SpektraCameraManager
import com.spektrashoot.app.diagnostics.DeviceDiagnostics
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.render.GlesFilmRenderer
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val viewModel: SpektraShotViewModel by lazy { ViewModelProvider(this).get(SpektraShotViewModel::class.java) }
    private val cameraManager by lazy { SpektraCameraManager(this, viewModel) }

    private val textureView by lazy { TextureView(this) }
    private var imageReader: ImageReader? = null
    private var captureSession: CameraCaptureSession? = null
    private var cameraDevice: CameraDevice? = null

    private val backgroundThread = HandlerThread("CameraBackground")
    private val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(android.os.Looper.getMainLooper())

    private val requestCameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) cameraManager.start() else viewModel.errorMessage = "相機權限未授權"
    }

    private val requestStoragePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) Toast.makeText(this, "儲存權限已授權", Toast.LENGTH_SHORT).show()
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { viewModel.importPhotoFromGallery(it, this) }
    }

    private var oemOutputUri: Uri? = null
    private val takePictureOem = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            oemOutputUri?.let { viewModel.importPhotoFromGallery(it, this) }
        } else {
            viewModel.errorMessage = "OEM 相機取消"
        }
    }

    private fun launchOemCamera() {
        try {
            val (file, uri, intent) = com.spektrashoot.app.camera.OemCamera.createCaptureIntent(this)
            oemOutputUri = uri
            takePictureOem.launch(uri)
        } catch (e: Exception) {
            viewModel.errorMessage = "無法啟動 OEM 相機：${e.message}"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            SpektraShotTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF181818)) {
                    if (viewModel.resultPhoto != null) {
                        ResultScreen(viewModel = viewModel, onRetake = { viewModel.resultPhoto = null }, onSave = { saveCurrentPhoto() })
                    } else {
                        CameraScreen(
                            textureView = textureView,
                            viewModel = viewModel,
                            onCapture = { takePhoto() },
                            onSwitchCamera = { cameraManager.switchCamera() },
                            onPickImage = { pickImage.launch("image/*") },
                            onSelectPreset = { viewModel.selectPreset(it) },
                            onToggleFilmMenu = { viewModel.toggleFilmMenu() },
                            onDiagnostics = { openDiagnostics() },
                            onPerfLog = { openPerfLog() },
                            onOemCamera = { launchOemCamera() }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        } else {
            cameraManager.start()
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
            requestStoragePermission.launch(Manifest.permission.READ_MEDIA_IMAGES)
        }
    }

    override fun onStop() {
        cameraManager.close()
        super.onStop()
    }

    override fun onDestroy() {
        cameraManager.release()
        backgroundThread.quitSafely()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun openDiagnostics() {
        try {
            val file = DeviceDiagnostics.exportToJsonFile(this)
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 裝置診斷報告")
                putExtra(Intent.EXTRA_TEXT, "SpektraShot 裝置診斷（本機產生，未自動上傳）")
            }
            startActivity(Intent.createChooser(share, "分享診斷報告"))
        } catch (e: Exception) {
            viewModel.errorMessage = "診斷匯出失敗：${e.message}"
        }
    }

    private fun openPerfLog() {
        try {
            val file = com.spektrashoot.app.perf.PerfLog.exportToFile(File(cacheDir, "perf"))
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 效能紀錄")
                putExtra(Intent.EXTRA_TEXT, "SpektraShot 效能紀錄（本機產生，未自動上傳）")
            }
            startActivity(Intent.createChooser(share, "分享效能紀錄"))
        } catch (e: Exception) {
            viewModel.errorMessage = "效能紀錄匯出失敗：${e.message}"
        }
    }

    private var lastShutterTapMs = 0L
    private val SHUTTER_DEBOUNCE_MS = 800L

    private fun takePhoto() {
        val now = System.currentTimeMillis()
        if (now - lastShutterTapMs < SHUTTER_DEBOUNCE_MS) {
            com.spektrashoot.app.perf.PerfLog.mark("shutter_debounced", "deltaMs=${now - lastShutterTapMs}")
            return
        }
        lastShutterTapMs = now
        val t0 = now
        com.spektrashoot.app.perf.PerfLog.mark("shutter_tap")
        val reader = ImageReader.newInstance(1280, 720, ImageFormat.JPEG, 2)
        imageReader = reader
        val builder = cameraDevice?.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        builder?.addTarget(reader.surface)
        builder?.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        captureSession?.capture(builder?.build() ?: return, object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                val image = reader.acquireNextImage() ?: return
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)
                image.close()
                com.spektrashoot.app.perf.PerfLog.mark("capture_to_bytes", "ms=${System.currentTimeMillis() - t0}")
                mainHandler.post { processCapturedBytes(bytes, t0) }
            }
        }, Handler(backgroundThread.looper))
    }

    private fun processCapturedBytes(bytes: ByteArray, shutterT0: Long = 0L) {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: run {
            viewModel.errorMessage = "無法解碼照片"
            return
        }
        ioExecutor.execute {
            val renderT0 = System.currentTimeMillis()
            val processed = GlesFilmRenderer.applyFilm(bitmap, viewModel.currentPreset)
            val renderMs = System.currentTimeMillis() - renderT0
            com.spektrashoot.app.perf.PerfLog.recordImage(
                width = bitmap.width, height = bitmap.height, format = "JPEG_capture",
                preset = viewModel.currentPreset.id, renderMs = renderMs,
                peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                gpuError = null, integrityOk = processed.width == bitmap.width && processed.height == bitmap.height,
                note = "shutterToBytesMs=${if (shutterT0 > 0) System.currentTimeMillis() - shutterT0 else -1}"
            )
            val tempFile = File(cacheDir, "capture_${System.currentTimeMillis()}.jpg")
            processed.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, FileOutputStream(tempFile))
            val originalFile = File(cacheDir, "original_${System.currentTimeMillis()}.jpg")
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, FileOutputStream(originalFile))
            mainHandler.post {
                val photo = PhotoResult(
                    id = "capture_${System.currentTimeMillis()}",
                    originalUri = null,
                    originalFile = originalFile,
                    processedUri = null,
                    processedFile = tempFile,
                    filmPresetId = viewModel.currentPreset.id,
                    timestampMs = System.currentTimeMillis()
                )
                bitmap.recycle()
                processed.recycle()
                viewModel.resultPhoto = photo
                viewModel.showOriginal = false
            }
        }
    }

    private fun saveCurrentPhoto() {
        val photo = viewModel.resultPhoto ?: return
        val success = viewModel.savePhotoToGallery(null, photo.processedFile, this)
        if (success) {
            viewModel.errorMessage = "已儲存至相簿"
            Toast.makeText(this, "已儲存至相簿", Toast.LENGTH_SHORT).show()
        } else {
            viewModel.errorMessage = "儲存失敗"
        }
    }

    @Composable
    fun CameraScreen(
        textureView: TextureView,
        viewModel: SpektraShotViewModel,
        onCapture: () -> Unit,
        onSwitchCamera: () -> Unit,
        onPickImage: () -> Unit,
        onSelectPreset: (FilmPreset) -> Unit,
        onToggleFilmMenu: () -> Unit,
        onDiagnostics: () -> Unit,
        onPerfLog: () -> Unit,
        onOemCamera: () -> Unit
    ) {
        androidx.compose.ui.viewinterop.AndroidView(factory = { textureView }, modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).align(Alignment.TopStart)) {
                Text(text = "SpektraShot", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                Text(text = "底片模擬相機", style = MaterialTheme.typography.bodyLarge, color = Color(0xFF888888))
            }
            Box(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(32.dp)) {
                Box(modifier = Modifier.size(72.dp).clickable { onCapture() }.background(shape = CircleShape, color = if (viewModel.isProcessing) Color(0xFF666666) else Color.White))
                if (viewModel.isProcessing) CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color(0xFF00FF88))
            }
            Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 16.dp).align(Alignment.BottomCenter), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onSwitchCamera) { Text(text = "切", color = Color.White) }
                Spacer(modifier = Modifier.width(16.dp))
                IconButton(onClick = onPickImage) { Text(text = "相", color = Color.White) }
                Spacer(modifier = Modifier.width(16.dp))
                TextButton(onClick = onToggleFilmMenu) { Text(text = viewModel.currentPreset.name, color = Color(0xFF00FF88), style = MaterialTheme.typography.labelLarge) }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onDiagnostics) { Text(text = "診斷", color = Color(0xFF888888), style = MaterialTheme.typography.bodyMedium) }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onPerfLog) { Text(text = "效能", color = Color(0xFF888888), style = MaterialTheme.typography.bodyMedium) }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(onClick = onOemCamera) { Text(text = "原廠", color = Color(0xFF88CCFF), style = MaterialTheme.typography.bodyMedium) }
            }
            if (viewModel.filmMenuOpen) {
                Box(modifier = Modifier.fillMaxSize().background(Color(0x88000000)).clickable { onToggleFilmMenu() }) {
                    Column(modifier = Modifier.padding(16.dp).background(Color(0xFF232323)).align(Alignment.BottomCenter).width(300.dp)) {
                        Text(text = "底片風格", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.padding(bottom = 12.dp))
                        FilmPresets.all.forEach { preset ->
                            val isSelected = viewModel.currentPreset.id == preset.id
                            Row(modifier = Modifier.fillMaxWidth().clickable { onSelectPreset(preset); onToggleFilmMenu() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(32.dp).background(shape = CircleShape, color = if (isSelected) Color(0xFF00FF88) else Color(0xFF333333)))
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(text = preset.name, color = Color.White, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            viewModel.errorMessage?.let { msg ->
                Box(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 100.dp)) {
                    Text(text = msg, color = Color.Red, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).background(Color(0xFF440000)))
                }
            }
        }
    }

    @Composable
    fun ResultScreen(viewModel: SpektraShotViewModel, onRetake: () -> Unit, onSave: () -> Unit) {
        val photo = viewModel.resultPhoto
        Box(modifier = Modifier.fillMaxSize()) {
            photo?.processedFile?.let { file ->
                BitmapFactory.decodeFile(file.absolutePath)?.let { bmp ->
                    androidx.compose.foundation.Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(16.dp).align(Alignment.TopCenter), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onRetake) { Text(text = "重拍", color = Color.White) }
                TextButton(onClick = onSave) { Text(text = "儲存", color = Color(0xFF00FF88)) }
            }
            viewModel.errorMessage?.let { msg ->
                Box(modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 100.dp)) {
                    Text(text = msg, color = Color.Red, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).background(Color(0xFF440000)))
                }
            }
        }
    }
}
