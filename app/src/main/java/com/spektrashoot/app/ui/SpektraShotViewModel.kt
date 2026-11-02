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
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.GlesFilmRenderer
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SpektraShotViewModel(application: Application) : AndroidViewModel(application) {

    private val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())
    val renderCoordinator = RenderCoordinator(application)

    // 底片風格與配方狀態
    var currentStock: FilmStock by mutableStateOf(loadLastStock())
    var currentRecipe: FilmRecipe by mutableStateOf(FilmRecipe.defaultFor(currentStock))
    var activeEngine: EngineType by mutableStateOf(
        if (SpectralEngine.isVulkanAvailable) EngineType.SPECTRAL else EngineType.FAST
    )

    // 相容性維持 (供舊介面與本機測試使用)
    var currentPreset: FilmPreset by mutableStateOf(loadLastPreset())
    var customStrength: Float by mutableFloatStateOf(currentPreset.strength)

    // 成片與暗房 UI 狀態
    var resultPhoto: PhotoResult? by mutableStateOf(null)
    var isProcessing: Boolean by mutableStateOf(false)
    var errorMessage: String? by mutableStateOf(null)
    var vulkanWarningDialog: String? by mutableStateOf(null)
    var showOriginal: Boolean by mutableStateOf(false)
    var recentPhotoFile: File? by mutableStateOf(loadLastCapturedPhoto())
    var showSettingsDialog: Boolean by mutableStateOf(false)
    var evIndex: Int by mutableIntStateOf(0)
    var currentDarkroomTab: Int by mutableIntStateOf(0) // 0: Film, 1: Print, 2: Detail

    // R6: 最後一次渲染追蹤
    var lastRenderTier: RenderCoordinator.RenderTier by mutableStateOf(RenderCoordinator.RenderTier.FAST)
    var lastRenderEngine: EngineType by mutableStateOf(activeEngine)
    var lastRenderElapsedMs: Long by mutableStateOf(0L)
    var lastRenderErrorMsg: String? by mutableStateOf(null)

    private fun prefs() = getApplication<Application>().getSharedPreferences("spektrashoot", Context.MODE_PRIVATE)

    private fun loadLastStock(): FilmStock {
        val id = prefs().getString("last_stock_id", "kodak_portra_400")
        return FilmStockCatalogue.byId(id ?: "kodak_portra_400") ?: FilmStockCatalogue.all.first()
    }

    private fun saveLastStock(id: String) {
        prefs().edit().putString("last_stock_id", id).apply()
    }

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

    /**
     * 切換底片風格 (Film Stock)
     */
    fun selectFilmStock(stock: FilmStock) {
        currentStock = stock
        saveLastStock(stock.id)

        // 同步更新 Recipe
        currentRecipe = currentRecipe.copy(
            filmProfileId = stock.id,
            paperProfileId = stock.defaultPrintMedium,
            engineType = activeEngine
        )

        // 同步相容 FilmPreset
        val preset = FilmPresets.byId(stock.id) ?: FilmPreset(
            id = stock.id,
            name = stock.displayName,
            matrix = stock.fastMatrix,
            strength = 1.0f,
            iso = stock.boxIso
        )
        currentPreset = preset
        saveLastPreset(preset.id)

        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    /**
     * 相容舊版 selectPreset 介面
     */
    fun selectPreset(preset: FilmPreset) {
        val stock = FilmStockCatalogue.byId(preset.id)
        if (stock != null) {
            selectFilmStock(stock)
        } else {
            currentPreset = preset
            customStrength = preset.strength
            saveLastPreset(preset.id)
            if (resultPhoto != null) {
                reprocessCurrentPhoto()
            }
        }
    }

    fun updateStrength(strength: Float) {
        customStrength = strength.coerceIn(0f, 1f)
        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    /**
     * 切換 FAST 與 SPECTRAL 模式
     */
    fun toggleEngineType() {
        if (activeEngine == EngineType.FAST) {
            if (SpectralEngine.isVulkanAvailable) {
                activeEngine = EngineType.SPECTRAL
            } else {
                val err = SpectralEngine.initError ?: "未找到支援的 Vulkan 物理設備或 Compute Queue"
                vulkanWarningDialog = "無法啟用 SPECTRAL 模式：\n$err\n\n系統已保持 FAST (ColorMatrix) 渲染，相機預覽與拍照功能完全正常。"
                return
            }
        } else {
            activeEngine = EngineType.FAST
        }
        currentRecipe = currentRecipe.copy(engineType = activeEngine)
        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    /**
     * 撤銷當前背景渲染任務
     */
    fun cancelCurrentRender() {
        renderCoordinator.cancel()
        isProcessing = false
        errorMessage = "渲染已取消"
    }

    /**
     * 更新配方並觸發重新渲染
     */
    fun updateRecipe(recipe: FilmRecipe) {
        currentRecipe = recipe
        if (resultPhoto != null) {
            reprocessCurrentPhoto()
        }
    }

    /**
     * 處理相機拍攝照片 (R4/R5 管道)
     */
    fun processCapturedFile(rawFile: File, context: Context, cameraManager: CameraManager) {
        isProcessing = true
        PerfLog.mark("process_capture_start", rawFile.name)

        ioExecutor.execute {
            try {
                val bitmap = BitmapFactory.decodeFile(rawFile.absolutePath)
                    ?: throw IllegalStateException("無法解碼拍攝照片")

                val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
                val recipe = currentRecipe.copy(engineType = targetEngine)

                renderCoordinator.renderPreview(bitmap, recipe) { previewBmp, usedEngine, elapsedMs, errorMsg, tier ->
                    val processedBmp = previewBmp ?: bitmap
                    val dir = File(context.cacheDir, "rendered_photos").apply { mkdirs() }
                    val processedFile = File(dir, "spektra_${recipe.filmProfileId}_${System.currentTimeMillis()}.jpg")

                    FileOutputStream(processedFile).use { out ->
                        processedBmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }

                    if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) {
                        errorMessage = errorMsg
                    }

                    PerfLog.recordImage(
                        width = bitmap.width,
                        height = bitmap.height,
                        format = "JPEG_capture",
                        preset = recipe.filmProfileId,
                        renderMs = elapsedMs,
                        peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                        gpuError = null,
                        integrityOk = processedFile.exists() && processedFile.length() > 0
                    )

                    isProcessing = false
                    cameraManager.logState(
                        CameraState.RENDER_SUCCEEDED,
                        message = "底片模擬渲染成功 ($usedEngine, ${elapsedMs}ms): ${processedFile.name}"
                    )
                    val photo = PhotoResult(
                        id = "capture_${System.currentTimeMillis()}",
                        originalUri = null,
                        originalFile = rawFile,
                        processedUri = null,
                        processedFile = processedFile,
                        filmPresetId = recipe.filmProfileId,
                        timestampMs = System.currentTimeMillis(),
                        recipe = recipe,
                        engineUsed = usedEngine,
                        renderMs = elapsedMs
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
                    val photo = PhotoResult(
                        id = "capture_${System.currentTimeMillis()}",
                        originalUri = null,
                        originalFile = rawFile,
                        processedUri = null,
                        processedFile = rawFile,
                        filmPresetId = currentStock.id,
                        timestampMs = System.currentTimeMillis(),
                        recipe = currentRecipe,
                        engineUsed = EngineType.FAST
                    )
                    resultPhoto = photo
                    recentPhotoFile = rawFile
                }
            }
        }
    }

    /**
     * 依據目前配方重新渲染成片預覽
     */
    fun reprocessCurrentPhoto() {
        val photo = resultPhoto ?: return
        val originalFile = photo.originalFile ?: return
        isProcessing = true

        ioExecutor.execute {
            try {
                val bitmap = BitmapFactory.decodeFile(originalFile.absolutePath) ?: return@execute
                val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
                val recipe = currentRecipe.copy(engineType = targetEngine)

                renderCoordinator.renderPreview(bitmap, recipe) { processedBmp, usedEngine, elapsedMs, errorMsg, tier ->
                    val bmp = processedBmp ?: bitmap
                    val context = getApplication<Application>()
                    val dir = File(context.cacheDir, "rendered_photos").apply { mkdirs() }
                    val newProcessed = File(dir, "spektra_${recipe.filmProfileId}_${System.currentTimeMillis()}.jpg")

                    FileOutputStream(newProcessed).use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }

                    if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) {
                        errorMessage = errorMsg
                    }

                    isProcessing = false
                    lastRenderTier = tier
                    lastRenderEngine = usedEngine
                    lastRenderElapsedMs = elapsedMs
                    lastRenderErrorMsg = errorMsg
                    resultPhoto = photo.copy(
                        processedFile = newProcessed,
                        filmPresetId = recipe.filmProfileId,
                        recipe = recipe,
                        engineUsed = usedEngine,
                        renderMs = elapsedMs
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

    /**
     * 從相簿匯入照片
     */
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
                val dir = File(context.cacheDir, "imported").apply { mkdirs() }
                val origFile = File(dir, "import_orig_${System.currentTimeMillis()}.jpg")
                FileOutputStream(origFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }

                val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
                val recipe = currentRecipe.copy(engineType = targetEngine)

                renderCoordinator.renderPreview(bitmap, recipe) { processedBmp, usedEngine, elapsedMs, errorMsg, tier ->
                    val bmp = processedBmp ?: bitmap
                    val procFile = File(dir, "import_proc_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(procFile).use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }

                    if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) {
                        errorMessage = errorMsg
                    }

                    isProcessing = false
                    val photo = PhotoResult(
                        id = "import_${System.currentTimeMillis()}",
                        originalUri = uri,
                        originalFile = origFile,
                        processedUri = null,
                        processedFile = procFile,
                        filmPresetId = recipe.filmProfileId,
                        timestampMs = System.currentTimeMillis(),
                        recipe = recipe,
                        engineUsed = usedEngine,
                        renderMs = elapsedMs
                    )
                    resultPhoto = photo
                    showOriginal = false
                    recentPhotoFile = procFile
                    saveLastCapturedPhoto(procFile.absolutePath)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessing = false
                    errorMessage = "相簿匯入失敗：${e.message}"
                }
            }
        }
    }

    /**
     * 儲存至相簿 (Pictures/SpektraShot)
     * 若為 SPECTRAL 模式，透過 Native 引擎執行 4:4:4 JPEG 輸出
     */
    fun savePhotoToGallery(context: Context, cameraManager: CameraManager, onDone: (Boolean) -> Unit) {
        val photo = resultPhoto ?: run { onDone(false); return }
        val original = photo.originalFile ?: run { onDone(false); return }

        isProcessing = true

        if (showOriginal) {
            // 使用者要求保存原圖
            saveFileToMediaStore(context, original, "SpektraShot_orig_${System.currentTimeMillis()}.jpg") { success ->
                isProcessing = false
                cameraManager.logState(
                    if (success) CameraState.SAVE_SUCCEEDED else CameraState.ERROR,
                    message = if (success) "原始照片已儲存至相簿" else "原始照片儲存失敗"
                )
                onDone(success)
            }
            return
        }

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val exportFile = File(exportDir, "export_${System.currentTimeMillis()}.jpg")

        renderCoordinator.renderExport(
            sourceFile = original,
            recipe = currentRecipe,
            outputFile = exportFile
        ) { success, usedEngine, elapsedMs, err, tier ->
            if (success && exportFile.exists() && exportFile.length() > 0) {
                val displayName = "SpektraShot_${currentRecipe.filmProfileId}_${System.currentTimeMillis()}.jpg"
                saveFileToMediaStore(context, exportFile, displayName) { saved ->
                    isProcessing = false
                    lastRenderTier = tier
                    lastRenderEngine = usedEngine
                    lastRenderElapsedMs = elapsedMs
                    lastRenderErrorMsg = err
                    cameraManager.logState(
                        if (saved) CameraState.SAVE_SUCCEEDED else CameraState.ERROR,
                        message = if (saved) "成片已儲存 ($usedEngine, ${elapsedMs}ms): $displayName" else "相簿寫入失敗"
                    )
                    onDone(saved)
                }
            } else {
                isProcessing = false
                errorMessage = "成片導出失敗: ${err ?: "未知原因"}"
                onDone(false)
            }
        }
    }

    private fun saveFileToMediaStore(context: Context, sourceFile: File, displayName: String, onDone: (Boolean) -> Unit) {
        ioExecutor.execute {
            val success = try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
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
                        FileInputStream(sourceFile).use { inp ->
                            inp.copyTo(out)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.Images.Media.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    }
                    true
                } else false
            } catch (e: Exception) {
                false
            }
            mainHandler.post { onDone(success) }
        }
    }
}
