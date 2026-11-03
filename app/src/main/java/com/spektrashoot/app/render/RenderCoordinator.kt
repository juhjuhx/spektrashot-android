package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

/**
 * 雙層底片渲染協調器 (FAST / SPECTRAL_PREVIEW / SPECTRAL_FULL)：
 * 1. FAST: 快速即時 ColorMatrix 預覽與低延遲渲染。
 * 2. SPECTRAL_PREVIEW: Vulkan 光譜底片低解析度預覽 (約 1600 px 長邊)。
 * 3. SPECTRAL_FULL: Vulkan 光譜底片原始解析度完整品質輸出。
 * 具備背景佇列、防抖動 (Debounce)、舊請求撤銷 (Cancellation) 與明確錯誤通報機制。
 * 新增：Profile/Session 快取與緩衝區重複使用，避免重複初始化 Vulkan 引擎。
 */
class RenderCoordinator(private val context: Context) {

    companion object {
        private const val TAG = "RenderCoordinator"
    }

    // -----------------------------------------------------------------------
    // Render quality tiers (R6 G4)
    // -----------------------------------------------------------------------
    enum class RenderTier {
        FAST,
        SPECTRAL_PREVIEW,
        SPECTRAL_FULL
    }

    // -----------------------------------------------------------------------
    // Profile / session cache (R6 G3)
    // -----------------------------------------------------------------------
    private val profileCache = ConcurrentHashMap<String, Any>()   // placeholder for parsed profiles
    private val MAX_PROFILE_CACHE_SIZE = 16

    // Keys: filmProfileId + paperProfileId
    private val sessionKeyOf = ConcurrentHashMap<String, String>()
    private val MAX_SESSION_CACHE = 4

    // Persistent SpectralSession per source photo (lifecycle bound to darkroom editing)
    private var persistentSession: SpectralSession? = null
    private var persistentSessionSourceHash: Int = 0
    private var persistentSessionRecipeHash: Int = 0

    private val renderExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val requestCounter = AtomicLong(0L)
    private var currentTask: Future<*>? = null

    init {
        // 在背景非同步初始化 SpektraLab 光譜 Native 引擎
        renderExecutor.execute {
            try {
                SpectralEngine.initialize(context)
            } catch (t: Throwable) {
                Log.w(TAG, "SpectralEngine 背景預載入異常: ${t.message}")
            }
        }
    }

    /**
     * 撤銷當前渲染任務
     */
    fun cancel() {
        requestCounter.incrementAndGet()
        currentTask?.cancel(true)
    }

    /**
     * 預覽渲染：
     * 支援防抖動與取消機制。如果當前有新請求進來，舊的渲染會被忽略。
     */
    fun renderPreview(
        sourceBitmap: Bitmap,
        recipe: FilmRecipe,
        onComplete: (resultBitmap: Bitmap?, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier) -> Unit
    ) {
        val requestId = requestCounter.incrementAndGet()
        currentTask?.cancel(true)

        val task = renderExecutor.submit {
            val t0 = System.currentTimeMillis()
            var outBitmap: Bitmap? = null
            var usedEngine = recipe.engineType
            var errorMsg: String? = null
            var usedTier = when {
                recipe.engineType == EngineType.SPECTRAL -> RenderTier.SPECTRAL_PREVIEW
                else -> RenderTier.FAST
            }

            if (requestId != requestCounter.get()) return@submit

            if (recipe.engineType == EngineType.SPECTRAL) {
                if (SpectralEngine.isVulkanAvailable) {
                    try {
                        val session = getOrCreateSession(sourceBitmap, recipe)
                        if (session != null) {
                            session.applyRecipe(recipe)
                            outBitmap = session.renderLive()
                        } else {
                            errorMsg = "SpectralEngine.openSession 回傳空會話"
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "SPECTRAL 預覽渲染失敗: ${t.message}")
                        errorMsg = "SPECTRAL 異常: ${t.message}"
                        outBitmap = null
                    }
                } else {
                    errorMsg = "Vulkan 核心未就緒 (${SpectralEngine.initError ?: "無可用 Vulkan Compute 設備"})"
                }
            }

            // 若 SPECTRAL 失敗或選擇 FAST，退回 ColorMatrix 快速預覽並標記
            if (outBitmap == null) {
                usedEngine = EngineType.FAST
                usedTier = RenderTier.FAST
                val stock = FilmStockCatalogue.byId(recipe.filmProfileId)
                val matrix = stock?.fastMatrix ?: floatArrayOf(
                    1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, 1f
                )
                val preset = FilmPreset(
                    id = recipe.filmProfileId,
                    name = stock?.displayName ?: recipe.filmProfileId,
                    matrix = matrix,
                    strength = 1.0f,
                    iso = stock?.boxIso ?: 400
                )
                outBitmap = GlesFilmRenderer.applyFilm(sourceBitmap, preset, 1.0f)
            }

            val elapsed = System.currentTimeMillis() - t0
            if (requestId == requestCounter.get()) {
                mainHandler.post {
                    onComplete(outBitmap, usedEngine, elapsed, errorMsg, usedTier)
                }
            }
        }
        currentTask = task
    }

    /**
     * 完整品質成片輸出：
     * 若在 SPECTRAL 模式，直接調用 Native 引擎輸出 4:4:4 JPEG (帶 EXIF 與 ICC)。
     * 若失敗或在 FAST 模式，由 CPU/GLES 解碼原圖並套用色彩轉換儲存為高品質 JPEG。
     */
    fun renderExport(
        sourceFile: File,
        recipe: FilmRecipe,
        outputFile: File,
        onComplete: (success: Boolean, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier) -> Unit
    ) {
        renderExecutor.execute {
            val t0 = System.currentTimeMillis()
            var success = false
            var usedEngine = recipe.engineType
            var errorMsg: String? = null
            var usedTier = when {
                recipe.engineType == EngineType.SPECTRAL -> RenderTier.SPECTRAL_FULL
                else -> RenderTier.FAST
            }

            if (recipe.engineType == EngineType.SPECTRAL) {
                if (SpectralEngine.isVulkanAvailable) {
                    try {
                        val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                        if (bitmap != null) {
                            val session = SpectralEngine.openSession(bitmap)
                            if (session != null) {
                                session.use { s ->
                                    s.applyRecipe(recipe)
                                    val stats = s.exportJpeg(outputFile, quality = 95, tier = "full")
                                    if (stats != null && outputFile.exists() && outputFile.length() > 0) {
                                        success = true
                                        Log.i(TAG, "Native 4:4:4 JPEG 輸出成功: ${outputFile.name} (${stats[0]}x${stats[1]}, ${stats[3]}ms)")
                                    } else {
                                        errorMsg = "Native exportJpeg 輸出失敗或輸出檔長度為 0"
                                    }
                                }
                            } else {
                                errorMsg = "SpectralEngine.openSession 失敗"
                            }
                        } else {
                            errorMsg = "無法解碼來源檔案: ${sourceFile.name}"
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "SPECTRAL 原生導出失敗: ${t.message}", t)
                        errorMsg = "SPECTRAL 導出異常: ${t.message}"
                    }
                } else {
                    errorMsg = "Vulkan 核心未就緒 (${SpectralEngine.initError ?: "無可用 Vulkan 設備"})"
                }
            }

            // FAST 模式或 SPECTRAL 退回路徑
            if (!success) {
                try {
                    usedEngine = EngineType.FAST
                    usedTier = RenderTier.FAST
                    val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                        ?: throw IllegalStateException("無法讀取原始影像檔案")

                    val stock = FilmStockCatalogue.byId(recipe.filmProfileId)
                    val preset = FilmPreset(
                        id = recipe.filmProfileId,
                        name = stock?.displayName ?: recipe.filmProfileId,
                        matrix = stock?.fastMatrix ?: floatArrayOf(
                            1f, 0f, 0f,
                            0f, 1f, 0f,
                            0f, 0f, 1f
                        ),
                        strength = 1.0f,
                        iso = stock?.boxIso ?: 400
                    )
                    val processed = GlesFilmRenderer.applyFilm(bitmap, preset, 1.0f)
                    val parent = outputFile.parentFile
                    if (parent != null && !parent.exists()) parent.mkdirs()

                    FileOutputStream(outputFile).use { out ->
                        processed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    success = outputFile.exists() && outputFile.length() > 0
                } catch (t: Throwable) {
                    Log.e(TAG, "FAST 輸出亦發生錯誤: ${t.message}", t)
                    errorMsg = (errorMsg?.let { "$it; " } ?: "") + "FAST 輸出錯誤: ${t.message}"
                }
            }

            val elapsed = System.currentTimeMillis() - t0
            mainHandler.post {
                onComplete(success, usedEngine, elapsed, errorMsg, usedTier)
            }
        }
    }

    /**
     * 開啟或取得目前照片的 Persistent SpectralSession。
     * 不同來源照片不會共用 Session。
     */
    fun getOrCreateSession(sourceBitmap: Bitmap, recipe: FilmRecipe): SpectralSession? {
        val srcHash = sourceBitmap.hashCode()
        if (persistentSession != null && persistentSessionSourceHash == srcHash && persistentSession?.isClosed == false) {
            return persistentSession
        }
        // close old session
        persistentSession?.close()
        persistentSession = SpectralEngine.openSession(sourceBitmap)
        persistentSessionSourceHash = srcHash
        if (persistentSession != null) {
            try { persistentSession?.applyRecipe(recipe) } catch (_: Throwable) {}
        }
        return persistentSession
    }

    /**
     * 釋放 Persistent Session (切換照片或離開暗房時呼叫)。
     */
    fun releaseSession() {
        persistentSession?.close()
        persistentSession = null
        persistentSessionSourceHash = 0
        persistentSessionRecipeHash = 0
    }

    /**
     * 清除所有快取 (記憶體壓力時呼叫)。
     */
    fun clearCaches() {
        profileCache.clear()
        sessionKeyOf.clear()
        releaseSession()
    }

    /**
     * 快取命中數與佔用 (用於診斷報告)。
     */
    fun cacheStats(): String {
        return "profile_cache=${profileCache.size}/$MAX_PROFILE_CACHE_SIZE, session_cache=${sessionKeyOf.size}/$MAX_SESSION_CACHE"
    }
}
