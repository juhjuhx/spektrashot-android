package com.spektrashoot.app.ui

import android.app.Application
import android.content.ContentResolver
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
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.CaptureAspectRatio
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.PostPrintTone
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.model.RecipeRepository
import com.spektrashoot.app.library.BatchDevelopmentCoordinator
import com.spektrashoot.app.library.BatchProgressState
import com.spektrashoot.app.library.ContactSheetConfig
import com.spektrashoot.app.library.ContactSheetRepository
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.CaptureWithoutDevelopmentResult
import com.spektrashoot.app.library.DevelopedFrameSaveResult
import com.spektrashoot.app.library.FilmRollPresetCatalogue
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.library.RollOriginalExportPolicy
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.GlesFilmRenderer
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * R8 拍攝模式：
 *   SingleShot — 原 R7 行為：拍完立即 SPECTRAL 顯影，進入暗房。
 *   FilmRoll   — R8 新行為：只寫原始檔 + Frame 中繼資料，不顯影，快速回到相機。
 */
enum class CaptureMode { SingleShot, FilmRoll }

class SpektraShotViewModel(application: Application) : AndroidViewModel(application) {

    private val ioExecutor: ExecutorService = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())
    val renderCoordinator = RenderCoordinator(application)
    val recipeRepository = RecipeRepository(application)

    // R8.1 / R8.2 — 底片卷與接觸印相
    //
    // 這裡刻意不用 androidx.lifecycle.viewModelScope：
    // 本專案的 lifecycle 依賴版本未帶 viewmodel-ktx 的 extension，
    // 且自持一個 scope 讓 onCleared() 能明確取消，生命週期更直觀。
    private val rollScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val filmRollDatabase = FilmRollDatabase.getInstance(application)
    val filmRollRepository = FilmRollRepository(filmRollDatabase)
    val filmRollUseCase = FilmRollUseCase(application, filmRollRepository)
    val contactSheetRepository = ContactSheetRepository(application, filmRollDatabase)

    // R8.2 — 批次光譜顯影（WorkManager）
    val batchDevCoordinator = BatchDevelopmentCoordinator(application)
    val batchProgress = mutableStateOf<BatchProgressState?>(null)

    init {
        refreshRolls()
    }

    // 底片風格與配方狀態
    var currentStock: FilmStock by mutableStateOf(loadLastStock())
    var currentRecipe: FilmRecipe by mutableStateOf(
        FilmRecipe.defaultFor(currentStock).copy(
            captureAspectRatioId = loadLastCaptureAspectRatioId()
        )
    )

    private fun loadLastCaptureAspectRatioId(): String {
        val prefs = getApplication<Application>()
            .getSharedPreferences("spektrashot_capture", Context.MODE_PRIVATE)
        return CaptureAspectRatio.fromId(prefs.getString("capture_aspect_ratio", "4:3")).id
    }

    private fun saveLastCaptureAspectRatioId(id: String) {
        getApplication<Application>()
            .getSharedPreferences("spektrashot_capture", Context.MODE_PRIVATE)
            .edit()
            .putString("capture_aspect_ratio", CaptureAspectRatio.fromId(id).id)
            .apply()
    }
    var activeEngine: EngineType by mutableStateOf(
        if (SpectralEngine.isVulkanAvailable) EngineType.SPECTRAL else EngineType.FAST
    )

    // 相容性維持 (供舊介面與本機測試使用)
    var currentPreset: FilmPreset by mutableStateOf(loadLastPreset())
    var customStrength: Float by mutableFloatStateOf(currentPreset.strength)

    // 成片與暗房 UI 狀態
    var resultPhoto: PhotoResult? by mutableStateOf(null)
    /**
     * 目前暗房預覽 Bitmap。slider 變動時只更新這張圖，
     * 不寫出新的 JPEG 暫存檔。
     */
    var previewBitmap: Bitmap? by mutableStateOf(null)
    var untonedPreviewBitmap: Bitmap? by mutableStateOf(null)
        private set
    var showPostPrintBefore: Boolean by mutableStateOf(false)
    var postPrintPreviewElapsedMs: Long by mutableStateOf(0L)
    var isProcessing: Boolean by mutableStateOf(false)
    var errorMessage: String? by mutableStateOf(null)
    var vulkanWarningDialog: String? by mutableStateOf(null)
    var showOriginal: Boolean by mutableStateOf(false)
    var recentPhotoFile: File? by mutableStateOf(loadLastCapturedPhoto())
    var showSettingsDialog: Boolean by mutableStateOf(false)
    var evIndex: Int by mutableIntStateOf(0)
    var currentDarkroomTab: Int by mutableIntStateOf(0) // 0: Film, 1: Print, 2: Detail, 3: Post-Print

    // R8 Film Roll Capture Mode
    private var validateRestoredCaptureMode = true
    var captureMode: CaptureMode by mutableStateOf(loadLastCaptureMode())
    var rollExposedFrames: Int by mutableIntStateOf(0)
    var rollRemainingFrames: Int by mutableIntStateOf(0)

    // R6/R7: 最後一次渲染追蹤
    var lastRenderTier: RenderCoordinator.RenderTier by mutableStateOf(RenderCoordinator.RenderTier.FAST)
    var lastRenderEngine: EngineType by mutableStateOf(activeEngine)
    var lastRenderElapsedMs: Long by mutableStateOf(0L)
    var lastRenderErrorMsg: String? by mutableStateOf(null)
    var lastRenderRoute: RenderCoordinator.RenderRoute by mutableStateOf(RenderCoordinator.RenderRoute.FAST)

    // Recipe persistence
    var savedRecipes: List<RecipeRepository.SavedRecipe> by mutableStateOf(emptyList())
        private set
    var recipeDialogOpen: Boolean by mutableStateOf(false)
    var recipeToast: String? by mutableStateOf(null)

    init {
        refreshRecipes()
    }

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

    private fun loadLastRollId(): String? = prefs().getString("last_active_roll_id", null)

    private fun loadLastCaptureMode(): CaptureMode =
        if (prefs().getString("capture_mode", "SingleShot") == "FilmRoll") {
            CaptureMode.FilmRoll
        } else {
            CaptureMode.SingleShot
        }

    private fun saveLastCaptureMode(mode: CaptureMode) {
        prefs().edit().putString("capture_mode", mode.name).apply()
    }

    private fun saveLastRollId(rollId: String?) {
        prefs().edit().apply {
            if (rollId.isNullOrBlank()) remove("last_active_roll_id")
            else putString("last_active_roll_id", rollId)
        }.apply()
    }

    // -----------------------------------------------------------------------
    // Recipe persistence
    // -----------------------------------------------------------------------

    fun refreshRecipes() {
        savedRecipes = runCatching { recipeRepository.list() }.getOrDefault(emptyList())
    }

    fun saveCurrentRecipe(name: String? = null) {
        val finalName = (name ?: currentRecipe.recipeName).ifBlank { currentStock.displayName }
        val saved = recipeRepository.save(currentRecipe.copy(recipeName = finalName), finalName)
        currentRecipe = currentRecipe.copy(recipeId = saved.id, recipeName = saved.name)
        refreshRecipes()
        recipeToast = "已儲存配方：${saved.name}"
    }

    fun loadRecipe(recipe: FilmRecipe) {
        currentRecipe = recipe
        saveLastCaptureAspectRatioId(recipe.captureAspectRatioId)
        FilmStockCatalogue.byId(recipe.filmProfileId)?.let { stock ->
            currentStock = stock
            saveLastStock(stock.id)
        }
        activeEngine = recipe.engineType
        previewBitmap = null
                    untonedPreviewBitmap = null
        if (resultPhoto != null) {
            // 新配方可能換底片/相紙，Native 負片失效 → 由 coordinator 重新渲染
            reprocessCurrentPhoto()
        }
        recipeToast = "已套用配方：${recipe.recipeName}"
    }

    fun renameRecipe(id: String, newName: String) {
        recipeRepository.rename(id, newName)
        if (currentRecipe.recipeId == id) {
            currentRecipe = currentRecipe.copy(recipeName = newName)
        }
        refreshRecipes()
    }

    fun duplicateRecipe(id: String) {
        recipeRepository.duplicate(id)
        refreshRecipes()
        recipeToast = "已複製配方"
    }

    fun deleteRecipe(id: String) {
        recipeRepository.delete(id)
        refreshRecipes()
        recipeToast = "已刪除配方"
    }

    fun resetRecipeToFilmDefaults() {
        val stock = currentStock
        currentRecipe = FilmRecipe.defaultFor(stock).copy(
            engineType = activeEngine,
            recipeId = currentRecipe.recipeId,
            recipeName = currentRecipe.recipeName
        )
        if (resultPhoto != null) reprocessCurrentPhoto()
        recipeToast = "已回復底片預設"
    }

    // -----------------------------------------------------------------------
    // Camera / film stock
    // -----------------------------------------------------------------------

    fun selectFilmStock(stock: FilmStock) {
        currentStock = stock
        saveLastStock(stock.id)

        currentRecipe = currentRecipe.copy(
            filmProfileId = stock.id,
            filmFormat = stock.defaultFilmFormat,
            filmFormatMm = FilmRecipe.filmFormats.firstOrNull { it.first == stock.defaultFilmFormat }?.second ?: 35.0f,
            paperProfileId = stock.defaultPrintMedium,
            engineType = activeEngine
        )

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

    fun selectPreset(preset: FilmPreset) {
        val stock = FilmStockCatalogue.byId(preset.id)
        if (stock != null) {
            selectFilmStock(stock)
        } else {
            currentPreset = preset
            customStrength = preset.strength
            saveLastPreset(preset.id)
            if (resultPhoto != null) reprocessCurrentPhoto()
        }
    }

    fun updateStrength(strength: Float) {
        customStrength = strength.coerceIn(0f, 1f)
        if (resultPhoto != null) reprocessCurrentPhoto()
    }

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
        if (resultPhoto != null) reprocessCurrentPhoto()
    }

    fun cancelCurrentRender() {
        renderCoordinator.cancel()
        isProcessing = false
        errorMessage = "渲染已取消"
    }

    private fun setBasePreviewBitmap(bitmap: Bitmap, recipe: FilmRecipe) {
        untonedPreviewBitmap = bitmap
        previewBitmap = bitmap
        renderPostPrintPreview(recipe)
    }

    private fun renderPostPrintPreview(recipe: FilmRecipe) {
        val base = untonedPreviewBitmap ?: return
        renderCoordinator.renderPostPrintPreview(base, recipe) { toned, elapsedMs, renderError ->
            if (untonedPreviewBitmap !== base || currentRecipe.postPrintTone != recipe.postPrintTone) {
                if (toned != null && toned !== base && !toned.isRecycled) toned.recycle()
                return@renderPostPrintPreview
            }
            postPrintPreviewElapsedMs = elapsedMs
            if (toned != null) {
                previewBitmap = toned
            } else if (renderError != null) {
                errorMessage = renderError
            }
        }
    }

    /** 更新配方並觸發重新渲染（80ms debounce，拖動 slider 時只渲染最後值）。 */
    fun updateRecipe(recipe: FilmRecipe) {
        val previous = currentRecipe
        currentRecipe = recipe
        if (previous.captureAspectRatioId != recipe.captureAspectRatioId) {
            saveLastCaptureAspectRatioId(recipe.captureAspectRatioId)
        }
        val photo = resultPhoto ?: return
        if (previous.imagingFingerprint() != recipe.imagingFingerprint()) {
            scheduleReprocess()
        } else {
            // Paper geometry and Post-Print tone are downstream of Native film/print.
            resultPhoto = photo.copy(recipe = recipe)
            if (previous.postPrintTone != recipe.postPrintTone) {
                renderPostPrintPreview(recipe)
            }
        }
    }

    private var pendingReprocess: Runnable? = null

    private fun scheduleReprocess() {
        pendingReprocess?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            pendingReprocess = null
            reprocessCurrentPhoto()
        }
        pendingReprocess = runnable
        mainHandler.postDelayed(runnable, 80L)
    }

    // -----------------------------------------------------------------------
    // Capture / import
    // -----------------------------------------------------------------------

    fun processCapturedFile(rawFile: File, context: Context, cameraManager: CameraManager) {
        // R8 Film Roll 模式：不執行 SPECTRAL 顯影，只寫原始檔 + Frame 中繼資料，
        // 然後快速回到相機，讓使用者可連續完成一卷拍攝。
        if (captureMode == CaptureMode.FilmRoll) {
            captureWithFilmRollMode(rawFile, context, cameraManager)
            return
        }

        isProcessing = true
        PerfLog.mark("process_capture_start", rawFile.name)
        val photoId = "capture_${System.currentTimeMillis()}"
        val sourceKey = PhotoResult.sourceKeyFor(photoId, rawFile)

        val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
        val recipe = currentRecipe.copy(engineType = targetEngine)
        currentRecipe = recipe

        renderCoordinator.renderPreviewFromFile(rawFile, sourceKey, recipe) { previewBmp, usedEngine, elapsedMs, errorMsg, tier, route ->
            isProcessing = false
            if (previewBmp != null) setBasePreviewBitmap(previewBmp, recipe)
            if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) errorMessage = errorMsg

            lastRenderTier = tier
            lastRenderEngine = usedEngine
            lastRenderElapsedMs = elapsedMs
            lastRenderErrorMsg = errorMsg
            lastRenderRoute = route

            PerfLog.recordImage(
                width = previewBmp?.width ?: 0,
                height = previewBmp?.height ?: 0,
                format = "JPEG_capture",
                preset = recipe.filmProfileId,
                renderMs = elapsedMs,
                peakMemBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(),
                gpuError = null,
                integrityOk = previewBmp != null
            )

            cameraManager.logState(
                CameraState.RENDER_SUCCEEDED,
                message = "底片模擬渲染成功 ($usedEngine, ${elapsedMs}ms)"
            )

            // 首次進入暗房寫一張代表圖（僅一次，不是每個 slider 都寫）
            val processedFile = previewBmp?.let { bmp ->
                try {
                    val dir = File(context.cacheDir, "rendered_photos").apply { mkdirs() }
                    val f = File(dir, "spektra_${recipe.filmProfileId}_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 95, out) }
                    f
                } catch (_: Throwable) {
                    rawFile
                }
            } ?: rawFile

            resultPhoto = PhotoResult(
                id = photoId,
                sourceKey = sourceKey,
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
            showOriginal = false
            recentPhotoFile = processedFile
            saveLastCapturedPhoto(processedFile.absolutePath)
            // Single Shot 只進入當次暗房，不應自動寫入目前選取的底片卷。
        }
    }

    /**
     * R8 Film Roll Capture Mode：不執行 SPECTRAL 顯影。
     *
     * 流程：
     *   1. 確認卷容量（剩餘格數 > 0）
     *   2. 寫入原始 JPEG/DNG 到底片卷（原始檔永久化）
     *   3. 寫入 Frame 中繼資料（配方快照、曝光參數、相機/鏡頭 ID）
     *   4. 更新卷的 exposedCount / remainingCount / status
     *   5. 回到相機，顯示快門回饋與剩餘格數
     *
     * 不等待 GPU 顯影，不進入 Darkroom，不強迫用戶逐張沖印。
     */
    private fun captureWithFilmRollMode(
        rawFile: File,
        context: Context,
        cameraManager: CameraManager
    ) {
        val recipe = currentRecipe
        val captureTimestampMs = System.currentTimeMillis()

        rollScope.launch {
            val result = try {
                filmRollUseCase.captureWithoutDevelopment(
                    originalFile = rawFile,
                    recipe = recipe,
                    cameraId = cameraManager.activeLens?.cameraId,
                    lensId = cameraManager.activeLens?.cameraId,
                    captureTimestampMs = captureTimestampMs,
                    rollId = activeRollId
                )
            } catch (e: Throwable) {
                Log.e("SpektraShotViewModel", "Film Roll Capture 失敗: ${e.message}", e)
                CaptureWithoutDevelopmentResult.Failed(
                    "底片卷寫入失敗；拍攝原圖仍保留，請重試。",
                    rawFile
                )
            }

            withContext(Dispatchers.Main) {
                isProcessing = false
                when (result) {
                    is CaptureWithoutDevelopmentResult.Committed -> {
                        cameraManager.logState(
                            com.spektrashoot.app.camera.CameraState.CAPTURE_SUCCEEDED,
                            message = "Film Roll 第 ${result.frameNumber} 格已寫入（未顯影）"
                        )
                    }
                    is CaptureWithoutDevelopmentResult.Failed -> {
                        errorMessage = result.reason
                    }
                }
                refreshRolls()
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
                val dir = File(context.cacheDir, "imported").apply { mkdirs() }
                val photoId = "import_${System.currentTimeMillis()}"
                val origFile = File(dir, "import_orig_$photoId.jpg")
                FileOutputStream(origFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                val sourceKey = PhotoResult.sourceKeyFor(photoId, origFile)
                renderCoordinator.putCachedSource(sourceKey, bitmap)

                val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
                val recipe = currentRecipe.copy(engineType = targetEngine)
                currentRecipe = recipe

                renderCoordinator.renderPreviewFromFile(origFile, sourceKey, recipe) { previewBmp, usedEngine, elapsedMs, errorMsg, tier, route ->
                    isProcessing = false
                    if (previewBmp != null) setBasePreviewBitmap(previewBmp, recipe)
                    if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) errorMessage = errorMsg

                    lastRenderTier = tier
                    lastRenderEngine = usedEngine
                    lastRenderElapsedMs = elapsedMs
                    lastRenderErrorMsg = errorMsg
                    lastRenderRoute = route

                    var procFile: File = origFile
                    if (previewBmp != null) {
                        try {
                            val f = File(dir, "import_proc_$photoId.jpg")
                            FileOutputStream(f).use { out -> previewBmp.compress(Bitmap.CompressFormat.JPEG, 95, out) }
                            procFile = f
                        } catch (_: Throwable) {
                        }
                    }

                    resultPhoto = PhotoResult(
                        id = photoId,
                        sourceKey = sourceKey,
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
                    showOriginal = false
                    recentPhotoFile = procFile
                    saveLastCapturedPhoto(procFile.absolutePath)
                    resultPhoto?.let { recordPhotoToRoll(it) }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessing = false
                    errorMessage = "相簿匯入失敗：${e.message}"
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Reprocess (darkroom parameter changes)
    // -----------------------------------------------------------------------

    /**
     * 依目前配方重新渲染預覽。
     *
     * 只更新 [previewBitmap]，不寫出新的 JPEG。若底片側參數沒變，
     * RenderCoordinator 會走 Native reprint，重用已快取的負片。
     */
    fun reprocessCurrentPhoto() {
        val photo = resultPhoto ?: return
        val originalFile = photo.originalFile ?: return
        isProcessing = true

        val targetEngine = if (SpectralEngine.isVulkanAvailable) activeEngine else EngineType.FAST
        val recipe = currentRecipe.copy(engineType = targetEngine)
        currentRecipe = recipe

        renderCoordinator.renderPreviewFromFile(originalFile, photo.sourceKey, recipe) { bmp, usedEngine, elapsedMs, errorMsg, tier, route ->
            isProcessing = false
            if (bmp != null) setBasePreviewBitmap(bmp, recipe)
            lastRenderTier = tier
            lastRenderEngine = usedEngine
            lastRenderElapsedMs = elapsedMs
            lastRenderErrorMsg = errorMsg
            lastRenderRoute = route

            if (errorMsg != null && recipe.engineType == EngineType.SPECTRAL) {
                errorMessage = errorMsg
            }

            resultPhoto = photo.copy(
                filmPresetId = recipe.filmProfileId,
                recipe = recipe,
                engineUsed = usedEngine,
                renderMs = elapsedMs
            )
        }
    }

    // -----------------------------------------------------------------------
    // Save to gallery
    // -----------------------------------------------------------------------

    /**
     * R8.3：把 OutputComposition 就地套用到已匯出的成片檔。
     *
     * 為什麼在檔案層做而不是在 Bitmap 管線中：
     *  - Native exportJpeg 已在 render worker 上產出檔案；
     *  - 合成只需要一次解碼→Canvas→重新編碼，不該占用 render worker 的
     *    序列化時程（它保護的是 Native result slot，見 ADR-004）；
     *  - 失敗時保留未合成的成片並記錄原因，不讓存檔整體失敗——
     *    使用者寧可拿到沒有邊框的照片，也不要「存檔失敗」。
     *
     * 必須在背景執行緒呼叫（由 saveFileToMediaStore 的 transform 掛點保證）。
     */
    private fun composeFileInPlace(
        file: File,
        recipe: FilmRecipe,
        frameNumber: Int
    ) {
        // 完全沒有合成需求時不碰檔案（零成本路徑）。
        if (!recipe.filmEdge && !recipe.dateImprint &&
            recipe.borderStyle == "none" && !recipe.frameNumberOverlay
        ) {
            return
        }
        try {
            val src = BitmapFactory.decodeFile(file.absolutePath) ?: return
            val composed = com.spektrashoot.app.finish.OutputComposition.compose(
                source = src,
                recipe = recipe,
                captureTimeMs = System.currentTimeMillis(),
                frameNumber = frameNumber
            )
            if (composed !== src) {
                FileOutputStream(file).use { out ->
                    composed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                composed.recycle()
            }
            src.recycle()
        } catch (e: Throwable) {
            Log.e("SpektraShotVM", "輸出編排失敗（保留未合成成片）: ${e.message}", e)
            mainHandler.post {
                errorMessage = "邊框／日期合成失敗，已儲存未合成成片"
            }
        }
    }

    fun savePhotoToGallery(context: Context, cameraManager: CameraManager, onDone: (Boolean) -> Unit) {
        val photo = resultPhoto ?: run { onDone(false); return }
        val original = photo.originalFile ?: run { onDone(false); return }
        val recipeForExport = currentRecipe
        isProcessing = true

        if (showOriginal) {
            val isDng = original.extension.equals("dng", ignoreCase = true)
            val displayName = "SpektraShot_orig_${System.currentTimeMillis()}.${if (isDng) "dng" else "jpg"}"
            saveFileToMediaStore(
                context = context,
                sourceFile = original,
                displayName = displayName,
                mimeType = if (isDng) "image/x-adobe-dng" else "image/jpeg"
            ) { success ->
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
            recipe = recipeForExport,
            outputFile = exportFile
        ) { success, usedEngine, elapsedMs, err, tier ->
            if (success && exportFile.exists() && exportFile.length() > 0) {
                val displayName = "SpektraShot_${recipeForExport.filmProfileId}_${System.currentTimeMillis()}.jpg"
                rollScope.launch {
                    val frame = runCatching { filmRollRepository.getPhotoById(photo.id) }.getOrNull()
                    val frameNo = frame?.frameNumber
                        ?: currentRollPhotos.firstOrNull { it.photoId == photo.id }?.frameNumber
                        ?: 0
                    // 同一份已完成邊框／日期合成的 JPEG 同時寫入 Roll 與 MediaStore。
                    composeFileInPlace(exportFile, recipeForExport, frameNo)
                    val frameSave = runCatching {
                        filmRollUseCase.persistDevelopedFrame(photo.id, exportFile, recipeForExport)
                    }.getOrElse { e ->
                        DevelopedFrameSaveResult.Failed(
                            "暗房成片保存失敗：${e.message ?: "資料庫錯誤"}",
                            exportFile
                        )
                    }

                    withContext(Dispatchers.Main) {
                        when (frameSave) {
                            is DevelopedFrameSaveResult.Failed -> errorMessage = frameSave.reason
                            is DevelopedFrameSaveResult.Saved -> frame?.rollId?.let(::openRoll)
                            DevelopedFrameSaveResult.NotInRoll -> Unit
                        }
                        saveFileToMediaStore(
                            context = context,
                            sourceFile = exportFile,
                            displayName = displayName
                        ) { saved ->
                            isProcessing = false
                            lastRenderTier = tier
                            lastRenderEngine = usedEngine
                            lastRenderElapsedMs = elapsedMs
                            lastRenderErrorMsg = err
                            cameraManager.logState(
                                if (saved) CameraState.SAVE_SUCCEEDED else CameraState.ERROR,
                                message = if (saved) "成片已儲存至相簿 ($usedEngine, ${elapsedMs}ms): $displayName" else "相簿寫入失敗"
                            )
                            onDone(saved)
                        }
                    }
                }
            } else {
                isProcessing = false
                errorMessage = "成片導出失敗: ${err ?: "未知原因"}"
                onDone(false)
            }
        }
    }

    /**
     * 儲存照片至 MediaStore (相簿)。
     *
     * P0-A (R7-F01) 修正：
     * 1. openOutputStream() 必須非 null，否則直接判定失敗（不再偽成功）。
     * 2. 寫入完成後 flush，確保資料真正落盤。
     * 3. 僅在寫入成功後將 IS_PENDING 設為 0，發布 MediaStore 項目。
     * 4. 失敗時清理未完成的 MediaStore Entry，避免相簿殘留無效項目。
     * 5. 回傳真實的儲存結果，讓 UI 向使用者正確反饋。
     */
    private fun saveFileToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String = "image/jpeg",
        transform: (() -> Unit)? = null,
        onDone: (Boolean) -> Unit
    ) {
        ioExecutor.execute {
            // R8.3：必要的最後加工（OutputComposition）在同一條背景任務、
            // 複製進 MediaStore 之前完成。放這裡而不是呼叫端，是為了
            // 保證「合成完成」與「讀檔複製」絕不會並行碰同一個檔案。
            transform?.invoke()
            var savedUri: Uri? = null
            val success = try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SpektraShot")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                savedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                // P0-A: insert() 或 openOutputStream() 任一步失敗都必須是「失敗」。
                // 舊碼把 `?: run { ...; false }` 塞進 OutputStream 的位置，
                // 那是一個 Boolean 偽裝成 stream —— 編譯器需要 Any 才過得去，
                // 執行時則會把 false 當串流用。這裡改成提早 return，
                // 讓「拿不到 stream」不可能走到寫入與發布。
                val target = savedUri
                if (target == null) {
                    false
                } else {
                    val out = resolver.openOutputStream(target)
                    if (out == null) {
                        cleanupMediaStoreEntry(resolver, target)
                        false
                    } else {
                        out.use {
                            FileInputStream(sourceFile).use { inp ->
                                inp.copyTo(out)
                            }
                            out.flush()
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val publish = ContentValues()
                            publish.put(MediaStore.Images.Media.IS_PENDING, 0)
                            if (resolver.update(target, publish, null, null) <= 0) {
                                cleanupMediaStoreEntry(resolver, target)
                                false
                            } else {
                                true
                            }
                        } else {
                            true
                        }
                    }
                }
            } catch (e: Exception) {
                savedUri?.let { cleanupMediaStoreEntry(context.contentResolver, it) }
                false
            }
            mainHandler.post { onDone(success) }
        }
    }

    /** 刪除尚未完成的 MediaStore 項目，避免相簿中留下損壞/空白項目。 */
    private fun cleanupMediaStoreEntry(resolver: ContentResolver, uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // 忽略清理失敗，項目已無法復原
        }
    }

    // -----------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------

    override fun onCleared() {
        super.onCleared()
        rollScope.cancel()
        renderCoordinator.clearCaches()
        ioExecutor.shutdownNow()
        try {
            filmRollUseCase.close()
        } catch (_: Throwable) {
        }
        try {
            batchDevCoordinator.close()
        } catch (_: Throwable) {
        }
    }

    fun renderStatsText(): String = renderCoordinator.cacheStats()

    // -----------------------------------------------------------------------
    // R8.1 — Film Roll
    // -----------------------------------------------------------------------

    /**
     * 目前選取的底片卷（UI 導覽用）。null 表示還沒進入任何卷。
     */
    var activeRollId: String? by mutableStateOf(loadLastRollId())

    /** Film Roll 列表快取，供 Roll List 畫面直接讀取。 */
    var rollList: List<FilmRollEntity> by mutableStateOf(emptyList())

    /** 目前卷的照片，供 Roll Detail / Frame Gallery 顯示。 */
    var currentRollPhotos: List<PhotoEntity> by mutableStateOf(emptyList())

    /** 目前卷的中繼資料。 */
    var currentRoll: FilmRollEntity? by mutableStateOf(null)

    /** Contact Sheet 匯出狀態訊息。 */
    var contactSheetMessage: String? by mutableStateOf(null)

    /** 底片卷原圖 MediaStore 備份狀態。 */
    var isExportingRollOriginals: Boolean by mutableStateOf(false)
    var rollOriginalExportMessage: String? by mutableStateOf(null)

    fun refreshRolls() {
        filmRollUseCase.loadRolls { rolls ->
            rollList = rolls
            val selected = rolls.firstOrNull { it.rollId == activeRollId }
                ?: rolls.firstOrNull { FilmRollStatus.isActive(it.status) }
            if (selected?.rollId != activeRollId) {
                activeRollId = selected?.rollId
                saveLastRollId(activeRollId)
            }
            selected?.let { openRoll(it.rollId) }

            if (validateRestoredCaptureMode) {
                validateRestoredCaptureMode = false
                if (captureMode == CaptureMode.FilmRoll) {
                    val resumable = rolls.firstOrNull {
                        it.rollId == activeRollId && FilmRollStatus.canExpose(it.status)
                    } ?: rolls.firstOrNull { FilmRollStatus.canExpose(it.status) }
                    if (resumable != null) {
                        activeRollId = resumable.rollId
                        saveLastRollId(resumable.rollId)
                        openRoll(resumable.rollId)
                    } else {
                        captureMode = CaptureMode.SingleShot
                        saveLastCaptureMode(captureMode)
                    }
                }
            }
        }
    }

    fun createRoll(
        name: String,
        filmStockId: String,
        presetId: String? = null,
        onDone: (String?) -> Unit
    ) {
        val stock = FilmStockCatalogue.byId(filmStockId)
        val preset = presetId?.let { FilmRollPresetCatalogue.byId(it) }
        val fallbackFormat = filmRollUseCase.formatLabelFor(currentRecipe.filmFormatMm)
        val selectedFormat = preset?.filmFormat ?: fallbackFormat
        val selectedRecipe = if (preset != null) {
            currentRecipe.copy(filmFormat = preset.filmFormat, filmFormatMm = preset.filmFormatMm)
                .also { currentRecipe = it }
        } else {
            currentRecipe
        }
        val capacity = preset?.defaultCapacity ?: FilmRollPresetCatalogue.defaultFor(selectedFormat).defaultCapacity
        filmRollUseCase.createRoll(
            name = name.ifBlank { "新底片卷" },
            filmStock = filmStockId,
            iso = stock?.boxIso ?: 400,
            filmFormat = selectedFormat,
            recipeId = selectedRecipe.recipeId,
            capacity = capacity,
            presetId = preset?.id
        ) { rollId ->
            if (rollId != null) {
                refreshRolls()
                openRoll(rollId)
            }
            onDone(rollId)
        }
    }

    fun renameRoll(rollId: String, newName: String, onDone: (Boolean) -> Unit) {
        filmRollUseCase.renameRoll(rollId, newName) { ok ->
            if (ok) {
                refreshRolls()
                if (activeRollId == rollId) openRoll(rollId)
            }
            onDone(ok)
        }
    }

    /**
     * 把 [photo] 寫進目前的底片卷。
     *
     * 這個方法刻意是「最好的努力」：底片卷寫入失敗不應該讓使用者
     * 失去剛拍好的照片，所以失敗只記 log 與一個不阻斷的提示。
     */
    private fun recordPhotoToRoll(photo: PhotoResult) {
        rollScope.launch {
            val frame = filmRollUseCase.recordPhoto(photo)
            if (frame != null) {
                activeRollId = activeRollId ?: run {
                    // recordPhoto 內部可能自動建了卷，重新讀一次
                    val rolls = withContext(Dispatchers.IO) {
                        try { filmRollRepository.getAllRolls() } catch (_: Throwable) { emptyList() }
                    }
                    rolls.firstOrNull { FilmRollStatus.isActive(it.status) }?.rollId
                }
                if (activeRollId != null) openRoll(activeRollId!!)
            } else {
                errorMessage = "照片已拍攝，但加入底片卷失敗（照片仍可保存）"
            }
        }
    }

    /** 產生目前卷的 Contact Sheet。 */
    fun exportContactSheet(columns: Int = 4, rows: Int = 6, onDone: (File?) -> Unit) {
        val rollId = activeRollId
        val roll = currentRoll
        if (rollId == null || roll == null) {
            contactSheetMessage = "請先選擇一個底片卷"
            onDone(null)
            return
        }
        contactSheetMessage = "正在合成…"
        rollScope.launch {
            val config = ContactSheetConfig(
                rollId = rollId,
                sheetName = roll.rollName,
                columns = columns,
                rows = rows
            )
            val sheetId = try {
                contactSheetRepository.createSheet(config)
            } catch (e: Throwable) {
                contactSheetMessage = "建立接觸印相失敗：${e.message}"
                onDone(null)
                return@launch
            }
            val file = try {
                contactSheetRepository.exportContactSheet(
                    sheetId = sheetId,
                    rollId = rollId,
                    config = config,
                    sheetTitle = roll.rollName,
                    filmLabel = roll.filmStock
                ) { pct ->
                    mainHandler.post { contactSheetMessage = "正在合成… $pct%" }
                }
            } catch (e: Throwable) {
                contactSheetMessage = "合成失敗：${e.message}"
                onDone(null)
                return@launch
            }
            contactSheetMessage = if (file != null) {
                "接觸印相已存到 ${file.absolutePath}"
            } else {
                "合成結束但沒有產出檔案（這一卷可能還沒有照片）"
            }
            onDone(file)
        }
    }

    // -----------------------------------------------------------------------
    // R8 Film Roll Lifecycle (Single Shot / Film Roll Mode)
    // -----------------------------------------------------------------------

    /**
     * 切換拍攝模式。切換時重新整理卷列表與幀資訊。
     *
     * 命名說明：`captureMode` 委託給 `mutableStateOf`，Kotlin 會自動產生
     * JVM setter `setCaptureMode(CaptureMode)`；若此函式也叫 setCaptureMode 會造成
     * platform declaration clash，故改名為 switchCaptureMode 並保留額外刷新邏輯。
     * UI 切換模式請呼叫本函式（不要直接指派 captureMode）。
     */
    fun switchCaptureMode(mode: CaptureMode) {
        validateRestoredCaptureMode = false
        captureMode = mode
        saveLastCaptureMode(mode)
        refreshRolls()
        if (mode == CaptureMode.SingleShot) {
            rollExposedFrames = 0
            rollRemainingFrames = 0
        }
    }

    /** 載入卷（NEW → LOADED），並更新 UI 幀資訊。 */
    fun loadRoll(rollId: String, cameraId: String? = null, lensId: String? = null) {
        filmRollUseCase.loadRoll(rollId, cameraId, lensId) { ok ->
            if (ok) {
                activeRollId = rollId
                openRoll(rollId)
            }
        }
    }

    /** 將指定卷載入相機，從 Roll Detail 返回快門。 */
    fun continueShootingRoll(rollId: String, onReady: (Boolean) -> Unit = {}) {
        filmRollUseCase.loadRoll(rollId) { ok ->
            if (ok) {
                activeRollId = rollId
                saveLastRollId(rollId)
                captureMode = CaptureMode.FilmRoll
                validateRestoredCaptureMode = false
                saveLastCaptureMode(captureMode)
                openRoll(rollId)
            } else {
                errorMessage = "無法載入此底片卷，請返回卷列表後重試。"
            }
            onReady(ok)
        }
    }

    /** 開始曝光（LOADED → EXPOSING）。 */
    fun startExposing(rollId: String) {
        filmRollUseCase.startExposing(rollId) { ok ->
            if (ok) {
                refreshRolls()
                openRoll(rollId)
            }
        }
    }

    /** 收卷（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。
     * 收卷後 NOT 自動啟動批次顯影。使用者須在 Roll Detail 畫面手動點選 "Develop Roll"，
     * 並可於該處選擇 Development Recipe。預設不開啟 Auto Develop。
     */
    fun finishRoll(rollId: String, early: Boolean = false) {
        filmRollUseCase.finishRoll(rollId, early) { ok ->
            if (ok) {
                refreshRolls()
                openRoll(rollId)
                // 卷狀態已轉為 AWAITING_DEVELOPMENT；批次顯影由使用者手動觸發，
                // 不在此處自動啟動（R8.2 TASK 5）。
            }
        }
    }

    /** 手動為指定卷啟動批次顯影（收卷後可再選配方重跑）。 */
    fun startBatchDevelopment(rollId: String, recipe: FilmRecipe) {
        rollScope.launch {
            // enqueue() 內部對 ListenableFuture 呼叫 .get()（WorkManager API 無
            // 對應 suspend），rollScope 是 Dispatchers.Main.immediate → 必須搬到
            // IO，否則在某些裝置上會造成主執行緒短暫阻塞 / ANR。
            val started = withContext(Dispatchers.IO) {
                batchDevCoordinator.enqueue(rollId, recipe)
            }
            if (started) {
                batchProgress.value = null
                observeBatchProgress(rollId)
            }
        }
    }

    /** 訂閱批次顯影進度（在 MainScope 自動收集）。 */
    private fun observeBatchProgress(rollId: String) {
        rollScope.launch {
            batchDevCoordinator.observeProgress(rollId).collect { state ->
                batchProgress.value = state
                if (state.isTerminal) {
                    refreshRolls()
                    openRoll(rollId)
                }
            }
        }
    }

    /**
     * M2：進入 Roll Detail 時，若該卷已有進行中的顯影 work（例如 App 被系統
     * 回收後重建 ViewModel），重新掛上進度觀察。冪等：僅在 work 尚未結束時啟動。
     */
    fun observeBatchProgressIfRunning(rollId: String) {
        rollScope.launch {
            val active = withContext(Dispatchers.IO) {
                batchDevCoordinator.hasActiveWork(rollId)
            }
            if (active) observeBatchProgress(rollId)
        }
    }

    /** 取消正在執行的批次顯影。 */
    fun cancelBatchDevelopment(rollId: String) {
        batchDevCoordinator.cancel(rollId)
        batchProgress.value = null
    }

    /** 封存卷（DEVELOPED → ARCHIVED）。 */
    fun archiveRoll(rollId: String) {
        filmRollUseCase.archiveRoll(rollId) { ok ->
            if (ok) refreshRolls()
        }
    }

    /** 讀取指定卷的詳細資料（照片列表、幀計數等）。 */
    /** 依 Photo ID 從 Room 讀回原圖與 Recipe Snapshot，開啟既有暗房。 */
    fun openRollFrameInDarkroom(photoId: String) {
        isProcessing = true
        errorMessage = null
        resultPhoto = null
        previewBitmap = null
                    untonedPreviewBitmap = null

        rollScope.launch {
            val photo = try {
                filmRollRepository.getPhotoById(photoId)
            } catch (e: Throwable) {
                Log.e("SpektraShotViewModel", "讀取底片格失敗: ${e.message}", e)
                null
            }
            val original = photo?.let { fileForStoredAsset(it.originalAssetUri) }
            if (photo == null || original == null) {
                withContext(Dispatchers.Main) {
                    isProcessing = false
                    errorMessage = "找不到這格的原始照片；原始檔可能已移除或無法讀取。"
                }
                return@launch
            }
            if (original.extension.equals("dng", ignoreCase = true)) {
                withContext(Dispatchers.Main) {
                    isProcessing = false
                    errorMessage = "此 DNG 原圖已保留；RAW 暗房解碼尚未支援。"
                }
                return@launch
            }

            val snapshot = photo.recipeSnapshotJson?.let { json ->
                runCatching { FilmRecipe.fromJsonString(json) }.getOrNull()
            }
            val recipe = snapshot ?: currentRecipe.copy(
                recipeName = "底片格 ${photo.frameNumber} · ${currentRecipe.recipeName}"
            )
            val processed = fileForStoredAsset(photo.processedAssetUri)
            val sourceKey = PhotoResult.sourceKeyFor(photo.photoId, original)
            val photoResult = PhotoResult(
                id = photo.photoId,
                sourceKey = sourceKey,
                originalUri = null,
                originalFile = original,
                processedUri = null,
                processedFile = processed,
                filmPresetId = recipe.filmProfileId,
                timestampMs = photo.captureTimestamp,
                recipe = recipe,
                engineUsed = recipe.engineType
            )

            withContext(Dispatchers.Main) {
                activeRollId = photo.rollId ?: activeRollId
                photo.rollId?.let(::saveLastRollId)
                currentRecipe = recipe
                resultPhoto = photoResult
                recentPhotoFile = original
                showOriginal = false
            }
            renderCoordinator.renderPreviewFromFile(original, sourceKey, recipe) {
                    bitmap, usedEngine, elapsedMs, renderError, tier, route ->
                isProcessing = false
                if (bitmap != null) {
                    setBasePreviewBitmap(bitmap, recipe)
                    showOriginal = false
                } else {
                    previewBitmap = null
                    untonedPreviewBitmap = null
                    showOriginal = true
                    errorMessage = renderError ?: "無法建立底片格預覽；原始照片仍可匯出。"
                }
                lastRenderTier = tier
                lastRenderEngine = usedEngine
                lastRenderElapsedMs = elapsedMs
                lastRenderErrorMsg = renderError
                lastRenderRoute = route
                resultPhoto = photoResult.copy(engineUsed = usedEngine, renderMs = elapsedMs)
            }
        }
    }

    private fun materializeStoredAssetForExport(assetUri: String, context: Context): Pair<File, Boolean>? {
        fileForStoredAsset(assetUri)?.let { return it to false }
        val uri = Uri.parse(assetUri)
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null

        val extension = RollOriginalExportPolicy.extension(assetUri, null)
        val tempDir = File(context.cacheDir, "roll_original_export").apply {
            if (!exists()) mkdirs()
        }
        if (!tempDir.isDirectory || !tempDir.canWrite()) return null
        val temp = runCatching { File.createTempFile("roll-original-", ".$extension", tempDir) }
            .getOrNull() ?: return null
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: run {
                temp.delete()
                return null
            }
            input.use { source ->
                FileOutputStream(temp).use { target ->
                    source.copyTo(target)
                    target.flush()
                    target.fd.sync()
                }
            }
            if (temp.isFile && temp.length() > 0L) temp to true else {
                temp.delete()
                null
            }
        } catch (e: Exception) {
            temp.delete()
            null
        }
    }

    private suspend fun saveFileToMediaStoreAwait(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): Boolean = suspendCancellableCoroutine { continuation ->
        saveFileToMediaStore(
            context = context,
            sourceFile = sourceFile,
            displayName = displayName,
            mimeType = mimeType
        ) { success ->
            if (continuation.isActive) continuation.resume(success)
        }
    }

    private fun fileForStoredAsset(assetUri: String?): File? {
        val value = assetUri?.takeIf { it.isNotBlank() } ?: return null
        val parsed = Uri.parse(value)
        val path = when (parsed.scheme) {
            null -> value
            "file" -> parsed.path ?: return null
            else -> return null
        }
        return File(path).takeIf { it.isFile && it.canRead() }
    }

    fun exportRollOriginalsToMediaStore(rollId: String) {
        if (isExportingRollOriginals) return
        isExportingRollOriginals = true
        rollOriginalExportMessage = null

        rollScope.launch {
            var exported = 0
            var unavailable = 0
            var failed = 0
            try {
                val photos = withContext(Dispatchers.IO) {
                    filmRollRepository.getPhotosByRoll(rollId).sortedBy { it.frameNumber }
                }
                if (photos.isEmpty()) {
                    rollOriginalExportMessage = "這一卷目前沒有可備份的原圖。"
                    return@launch
                }

                val context = getApplication<Application>()
                val safeRollId = rollId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
                for (photo in photos) {
                    val assetUri = photo.originalAssetUri
                    if (assetUri.isNullOrBlank()) {
                        unavailable += 1
                        continue
                    }
                    val materialized = withContext(Dispatchers.IO) {
                        materializeStoredAssetForExport(assetUri, context)
                    }
                    if (materialized == null) {
                        unavailable += 1
                        continue
                    }
                    val (sourceFile, isTemporary) = materialized
                    val extension = RollOriginalExportPolicy.extension(assetUri, photo.mimeType)
                    val displayName = RollOriginalExportPolicy.displayName(
                        rollId = safeRollId,
                        frameNumber = photo.frameNumber,
                        extension = extension
                    )
                    val success = try {
                        saveFileToMediaStoreAwait(
                            context = context,
                            sourceFile = sourceFile,
                            displayName = displayName,
                            mimeType = RollOriginalExportPolicy.mimeType(extension)
                        )
                    } finally {
                        if (isTemporary) sourceFile.delete()
                    }
                    if (success) exported++ else failed++
                }
                rollOriginalExportMessage = "原圖備份完成：成功 $exported 格、無法讀取 $unavailable 格、寫入失敗 $failed 格。"
            } catch (e: Throwable) {
                Log.e("SpektraShotViewModel", "底片卷原圖備份失敗: ${e.message}", e)
                rollOriginalExportMessage = "原圖備份中斷：已成功 $exported 格；原卷原圖仍保留。"
            } finally {
                isExportingRollOriginals = false
            }
        }
    }

    fun openRoll(rollId: String) {
        activeRollId = rollId
        saveLastRollId(rollId)
        filmRollUseCase.loadRollDetail(rollId) { roll, photos ->
            currentRoll = roll
            currentRollPhotos = photos
            rollExposedFrames = roll?.exposedCount ?: 0
            rollRemainingFrames = roll?.remainingCount ?: 0
        }
    }
}
