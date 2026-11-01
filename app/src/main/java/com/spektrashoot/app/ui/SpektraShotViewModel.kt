package com.spektrashoot.app.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.render.GlesFilmRenderer
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SpektraShotViewModel(application: Application) : AndroidViewModel(application) {

    private val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    var currentPreset: FilmPreset by mutableStateOf(loadLastPreset())
    var previewUri: Uri? by mutableStateOf(null)
    var resultPhoto: PhotoResult? by mutableStateOf(null)
    var isProcessing: Boolean by mutableStateOf(false)
    var errorMessage: String? by mutableStateOf(null)
    var availableCameras: List<String> by mutableStateOf(emptyList())
    var currentCameraId: String? by mutableStateOf(null)
    var showOriginal: Boolean by mutableStateOf(false)
    var filmMenuOpen: Boolean by mutableStateOf(false)

    fun selectPreset(preset: FilmPreset) {
        currentPreset = preset
        saveLastPreset(preset.id)
        filmMenuOpen = false
        resultPhoto?.let { photo ->
            reprocessPhoto(photo)
        }
    }

    private fun prefs() = getApplication<Application>().getSharedPreferences("spektrashoot", Context.MODE_PRIVATE)
    private fun loadLastPreset(): FilmPreset {
        val id = prefs().getString("last_preset_id", "kodak_portra_400")
        return FilmPresets.byId(id ?: "kodak_portra_400") ?: FilmPresets.all.first()
    }
    private fun saveLastPreset(id: String) {
        prefs().edit().putString("last_preset_id", id).apply()
    }

    fun toggleFilmMenu() {
        filmMenuOpen = !filmMenuOpen
    }

    fun reprocessPhoto(photo: PhotoResult) {
        isProcessing = true
        try {
            ioExecutor.execute {
                val processed = GlesFilmRenderer.applyFilm(
                    android.graphics.BitmapFactory.decodeFile(photo.originalFile!!.absolutePath),
                    currentPreset
                )
                mainHandler.post {
                    isProcessing = false
                    val tempFile = File(getApplication<Application>().cacheDir, "reprocess_${System.currentTimeMillis()}.jpg")
                    processed.compress(Bitmap.CompressFormat.JPEG, 92, java.io.FileOutputStream(tempFile))
                    resultPhoto = photo.copy(
                        processedFile = tempFile,
                        filmPresetId = currentPreset.id
                    )
                }
            }
        } catch (e: Exception) {
            mainHandler.post {
                isProcessing = false
                errorMessage = "渲染失敗：${e.message}"
            }
        }
    }

    fun importPhotoFromGallery(uri: Uri, context: Context) {
        isProcessing = true
        val t0 = System.currentTimeMillis()
        com.spektrashoot.app.perf.PerfLog.mark("import_start", uri.toString())
        try {
            ioExecutor.execute {
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri))
                val renderT0 = System.currentTimeMillis()
                val processed = GlesFilmRenderer.applyFilm(bitmap, currentPreset)
                val renderMs = System.currentTimeMillis() - renderT0
                com.spektrashoot.app.perf.PerfLog.recordImage(
                    width = bitmap.width, height = bitmap.height, format = "import",
                    preset = currentPreset.id, renderMs = renderMs,
                    peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                    gpuError = null, integrityOk = true
                )
                mainHandler.post {
                    isProcessing = false
                    com.spektrashoot.app.perf.PerfLog.mark("import_done", "totalMs=${System.currentTimeMillis() - t0}")
                    val tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.jpg")
                    processed.compress(Bitmap.CompressFormat.JPEG, 92, java.io.FileOutputStream(tempFile))
                    val photo = PhotoResult(
                        id = "import_${System.currentTimeMillis()}",
                        originalUri = uri,
                        originalFile = null,
                        processedUri = null,
                        processedFile = tempFile,
                        filmPresetId = currentPreset.id,
                        timestampMs = System.currentTimeMillis()
                    )
                    resultPhoto = photo
                }
            }
        } catch (e: Exception) {
            mainHandler.post {
                isProcessing = false
                errorMessage = "匯入失敗：${e.message}"
            }
        }
    }

    fun savePhotoToGallery(uri: Uri?, file: File?, context: Context): Boolean {
        val t0 = System.currentTimeMillis()
        com.spektrashoot.app.perf.PerfLog.mark("save_start")
        return try {
            val source = if (file != null && file.exists()) file else uri?.let { u ->
                File(context.cacheDir, "temp_${System.currentTimeMillis()}.jpg").also { f ->
                    context.contentResolver.openInputStream(u)?.use { input ->
                        java.io.FileOutputStream(f).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            } ?: return false

            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "SpektraShot_${System.currentTimeMillis()}.jpg")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/SpektraShot")
            }

            val collection = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val insertedUri = context.contentResolver.insert(collection, values)
            if (insertedUri != null) {
                context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                    java.io.FileInputStream(source).use { input ->
                        input.copyTo(output)
                    }
                }
                com.spektrashoot.app.perf.PerfLog.mark("save_done", "ms=${System.currentTimeMillis() - t0}")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            errorMessage = "儲存失敗：${e.message}"
            com.spektrashoot.app.perf.PerfLog.mark("save_failed", "ms=${System.currentTimeMillis() - t0}, err=${e.message}")
            false
        }
    }
}
