package com.spektrashoot.app.ui

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.GlesFilmRenderer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SpektraShotViewModel(application: Application) : AndroidViewModel(application) {

    private val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    var currentPreset: FilmPreset by mutableStateOf(loadLastPreset())
    var customStrength: Float by mutableFloatStateOf(currentPreset.strength)
    var resultPhoto: PhotoResult? by mutableStateOf(null)
    var isProcessing: Boolean by mutableStateOf(false)
    var errorMessage: String? by mutableStateOf(null)
    var showOriginal: Boolean by mutableStateOf(false)
    var recentPhotoFile: File? by mutableStateOf(loadLastCapturedPhoto())
    var showSettingsDialog: Boolean by mutableStateOf(false)
    var evIndex: Int by mutableIntStateOf(0)

    private fun prefs() = getApplication<Application>().getSharedPreferences("spektrashoot", Context.MODE_PRIVATE)

    private fun loadLastPreset(): FilmPreset {
        val id = prefs().getString("last_preset_id", "kodak_portra_400")
        return FilmPresets.byId(id ?: "kodak_portra_400") ?: FilmPresets.all.first()
    }

    private fun saveLastPreset(id: String) {
        prefs().edit().putString("last_preset_id", id).apply()
    }

    private fun loadLastCapturedPhoto(): File? {
        val path = prefs().getString("last_photo_path", null) ?: return null
        val f = File(path)
        return if (f.exists()) f else null
    }

    private fun saveLastCapturedPhoto(path: String) {
        prefs().edit().putString("last_photo_path", path).apply()
    }

    fun selectPreset(preset: FilmPreset) {
        currentPreset = preset
        customStrength = preset.strength
        saveLastPreset(preset.id)
        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    fun updateStrength(strength: Float) {
        customStrength = strength.coerceIn(0f, 1f)
        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    fun processCapturedFile(rawFile: File, context: Context, cameraManager: CameraManager) {
        isProcessing = true
        val t0 = System.currentTimeMillis()
        PerfLog.mark("process_capture_start", rawFile.name)

        ioExecutor.execute {
            try {
                val bitmap = BitmapFactory.decodeFile(rawFile.absolutePath) ?: throw IllegalStateException("無法解碼拍攝照片")
                val renderT0 = System.currentTimeMillis()
                val processed = GlesFilmRenderer.applyFilm(bitmap, currentPreset, customStrength)
                val renderMs = System.currentTimeMillis() - renderT0

                PerfLog.recordImage(
                    width = bitmap.width,
                    height = bitmap.height,
                    format = "JPEG_capture",
                    preset = currentPreset.id,
                    renderMs = renderMs,
                    peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                    gpuError = null,
                    integrityOk = processed.width == bitmap.width && processed.height == bitmap.height
                )

                val dir = File(context.cacheDir, "rendered_photos")
                dir.mkdirs()
                val processedFile = File(dir, "spektra_${currentPreset.id}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(processedFile).use { out ->
                    processed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }

                mainHandler.post {
                    isProcessing = false
                    cameraManager.logState(
                        CameraState.RENDER_SUCCEEDED,
                        message = "底片模擬渲染成功: ${processedFile.name}"
                    )
                    val photo = PhotoResult(
                        id = "capture_${System.currentTimeMillis()}",
                        originalUri = null,
                        originalFile = rawFile,
                        processedUri = null,
                        processedFile = processedFile,
                        filmPresetId = currentPreset.id,
                        timestampMs = System.currentTimeMillis()
                    )
                    resultPhoto = photo
                    showOriginal = false
                    recentPhotoFile = processedFile
                    saveLastCapturedPhoto(processedFile.absolutePath)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessing = false
                    errorMessage = "底片處理異常，保留原圖：${e.message}"
                    // 退回原圖
                    val photo = PhotoResult(
                        id = "capture_${System.currentTimeMillis()}",
                        originalUri = null,
                        originalFile = rawFile,
                        processedUri = null,
                        processedFile = rawFile,
                        filmPresetId = currentPreset.id,
                        timestampMs = System.currentTimeMillis()
                    )
                    resultPhoto = photo
                    recentPhotoFile = rawFile
                }
            }
        }
    }

    fun reprocessCurrentPhoto() {
        val photo = resultPhoto ?: return
        val originalFile = photo.originalFile ?: return
        isProcessing = true

        ioExecutor.execute {
            try {
                val bitmap = BitmapFactory.decodeFile(originalFile.absolutePath) ?: return@execute
                val processed = GlesFilmRenderer.applyFilm(bitmap, currentPreset, customStrength)
                val context = getApplication<Application>()
                val dir = File(context.cacheDir, "rendered_photos")
                dir.mkdirs()
                val newProcessed = File(dir, "spektra_${currentPreset.id}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(newProcessed).use { out ->
                    processed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                mainHandler.post {
                    isProcessing = false
                    resultPhoto = photo.copy(
                        processedFile = newProcessed,
                        filmPresetId = currentPreset.id
                    )
                    recentPhotoFile = newProcessed
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessing = false
                    errorMessage = "重新渲染失敗: ${e.message}"
                }
            }
        }
    }

    fun importPhotoFromGallery(uri: Uri, context: Context, cameraManager: CameraManager) {
        isProcessing = true
        ioExecutor.execute {
            try {
                val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri))
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                }
                val dir = File(context.cacheDir, "imported")
                dir.mkdirs()
                val origFile = File(dir, "import_orig_${System.currentTimeMillis()}.jpg")
                FileOutputStream(origFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                val processed = GlesFilmRenderer.applyFilm(bitmap, currentPreset, customStrength)
                val procFile = File(dir, "import_proc_${System.currentTimeMillis()}.jpg")
                FileOutputStream(procFile).use { out ->
                    processed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                mainHandler.post {
                    isProcessing = false
                    val photo = PhotoResult(
                        id = "import_${System.currentTimeMillis()}",
                        originalUri = uri,
                        originalFile = origFile,
                        processedUri = null,
                        processedFile = procFile,
                        filmPresetId = currentPreset.id,
                        timestampMs = System.currentTimeMillis()
                    )
                    resultPhoto = photo
                    recentPhotoFile = procFile
                    cameraManager.logState(CameraState.RENDER_SUCCEEDED, message = "外部照片匯入並套用濾鏡成功")
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessing = false
                    errorMessage = "匯入失敗: ${e.message}"
                }
            }
        }
    }

    fun savePhotoToGallery(context: Context, cameraManager: CameraManager, onDone: (Boolean) -> Unit) {
        val photo = resultPhoto ?: run {
            onDone(false)
            return
        }
        val fileToSave = if (showOriginal) photo.originalFile else photo.processedFile
        val source = fileToSave ?: run {
            onDone(false)
            return
        }

        ioExecutor.execute {
            val t0 = System.currentTimeMillis()
            PerfLog.mark("save_start", source.name)
            val success = try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "SpektraShot_${currentPreset.id}_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SpektraShot")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        FileInputStream(source).use { inp ->
                            inp.copyTo(out)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    }
                    PerfLog.mark("save_done", "ms=${System.currentTimeMillis() - t0}")
                    true
                } else false
            } catch (e: Exception) {
                PerfLog.mark("save_failed", e.message ?: "error")
                false
            }

            mainHandler.post {
                if (success) {
                    cameraManager.logState(CameraState.SAVE_SUCCEEDED, message = "照片已成功儲存至相簿 Pictures/SpektraShot")
                } else {
                    cameraManager.logState(CameraState.ERROR, errorCode = "SAVE_FAIL", message = "寫入相簿失敗")
                }
                onDone(success)
            }
        }
    }
}
