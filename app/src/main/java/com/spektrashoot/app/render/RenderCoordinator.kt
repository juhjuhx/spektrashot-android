package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.spektrashoot.app.diagnostics.DeviceCapabilityProfile
import com.spektrashoot.app.diagnostics.RenderBackendPolicy
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong

/**
 * 雙層底片渲染協調器 (FAST / SPECTRAL_PREVIEW / SPECTRAL_FULL)：
 *
 * 1. FAST: 快速 ColorMatrix 預覽與低延遲渲染。
 * 2. SPECTRAL_PREVIEW: Vulkan 光譜底片低解析度預覽 (live tier)。
 * 3. SPECTRAL_FULL: Vulkan 光譜底片原始解析度完整品質輸出。
 *
 * Session 生命週期以「正在暗房編輯的照片」為單位：
 * - 進入暗房開啟 Session、載入來源、建立首次 SPECTRAL Preview。
 * - 底片側參數改變 → 重跑 Film Development (renderLive)。
 * - 印相側參數只改變 → 重用 Native 負片，走 `spk_reprint()`。
 * - 換照片 / 離開暗房 → 關閉 Session。
 *
 * 所有 Session 操作都在單一 renderExecutor 上序列化，UI thread 不會關閉
 * 正在渲染的 Session。Native result 是全域槽，Render→Copy→End 必須是
 * 完整交易，因此整個交易都在這個 worker 上執行。
 */
class RenderCoordinator(private val context: Context) {

    companion object {
        private const val TAG = "RenderCoordinator"
        private const val MAX_SOURCE_CACHE = 2
    }

    enum class RenderTier {
        FAST,
        SPECTRAL_PREVIEW,
        SPECTRAL_FULL
    }

    /** 本次 Preview 實際執行的渲染路徑。 */
    enum class RenderRoute {
        FULL_FILM_RENDER,
        PRINT_REPRINT,
        FAST
    }

    /**
     * 渲染統計：用於暗房診斷與效能觀察。
     * 沒有實機量測時不宣稱加速倍數。
     */
    data class RenderStats(
        var sessionOpenCount: Int = 0,
        var sessionReuseCount: Int = 0,
        var fullRenderCount: Int = 0,
        var reprintCount: Int = 0,
        var lastRenderMs: Long = 0,
        var lastRoute: RenderRoute = RenderRoute.FAST
    )

    val stats = RenderStats()

    // -----------------------------------------------------------------------
    // Persistent SpectralSession (per source photo)
    // -----------------------------------------------------------------------
    private var persistentSession: SpectralSession? = null
    private var persistentSourceKey: String? = null
    /** 上一次成功 renderLive 時的底片側 fingerprint。 */
    private var lastFilmFingerprint: Int = 0
    private var hasRenderedOnce: Boolean = false

    // 目前照片的原圖 bitmap 快取（避免每次 slider 變動重新解碼）
    private val sourceCache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > MAX_SOURCE_CACHE
        }
    }

    private val renderExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val requestCounter = AtomicLong(0L)
    private var currentTask: Future<*>? = null

    @Volatile
    private var cachedPolicy: RenderBackendPolicy? = null

    /**
     * 裝置後端策略。第一次使用時探測（在 renderExecutor 上呼叫，
     * 此時 SpectralEngine.initialize 已完成 probe）。
     */
    fun policy(): RenderBackendPolicy {
        cachedPolicy?.let { return it }
        val p = RenderBackendPolicy(DeviceCapabilityProfile.collect(context))
        cachedPolicy = p
        Log.i(TAG, "RenderBackendPolicy: ${p.describe()}")
        return p
    }

    /** 依裝置記憶體能力解碼預覽尺寸，避免整張 50MP 上傳 GPU。 */
    private fun decodePreview(file: File, maxLongEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        var longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / 2 >= maxLongEdge) {
            sample *= 2
            longEdge /= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    init {
        renderExecutor.execute {
            try {
                SpectralEngine.initialize(context)
            } catch (t: Throwable) {
                Log.w(TAG, "SpectralEngine 背景預載入異常: ${t.message}")
            }
        }
    }

    fun cancel() {
        requestCounter.incrementAndGet()
        currentTask?.cancel(true)
    }

    // -----------------------------------------------------------------------
    // Source cache
    // -----------------------------------------------------------------------

    /** 取出已解碼的來源 bitmap（同一張照片不重複解碼）。 */
    @Synchronized
    fun cachedSource(sourceKey: String): Bitmap? = sourceCache[sourceKey]

    /** 放入來源 bitmap 快取。 */
    @Synchronized
    fun putCachedSource(sourceKey: String, bitmap: Bitmap) {
        sourceCache[sourceKey] = bitmap
    }

    /**
     * 取得來源 bitmap：命中快取直接回傳，否則用 loader 解碼並存入。
     * loader 會在 renderExecutor 上執行（呼叫端需自行確保不在 UI thread 解碼）。
     */
    fun obtainSource(sourceKey: String, loader: () -> Bitmap?): Bitmap? {
        cachedSource(sourceKey)?.let { return it }
        val decoded = loader() ?: return null
        putCachedSource(sourceKey, decoded)
        return decoded
    }

    fun evictSource(sourceKey: String) {
        synchronized(this) { sourceCache.remove(sourceKey) }
    }

    // -----------------------------------------------------------------------
    // Preview
    // -----------------------------------------------------------------------

    /**
     * 預覽渲染。
     *
     * @param sourceBitmap 目前照片的來源 bitmap
     * @param sourceKey 穩定的來源識別（photoId + file identity，不可用 bitmap.hashCode）
     * @param recipe 目前配方
     */
    fun renderPreview(
        sourceBitmap: Bitmap,
        sourceKey: String,
        recipe: FilmRecipe,
        onComplete: (resultBitmap: Bitmap?, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier, route: RenderRoute) -> Unit
    ) {
        val requestId = requestCounter.incrementAndGet()
        currentTask?.cancel(true)
        val task = renderExecutor.submit {
            renderPreviewOnExecutor(requestId, sourceBitmap, sourceKey, recipe, onComplete)
        }
        currentTask = task
    }

    /**
     * 由來源檔渲染預覽：解碼只在快取未命中時發生一次。
     * 同一張照片連續調整參數時不會重複解碼。
     */
    fun renderPreviewFromFile(
        sourceFile: File,
        sourceKey: String,
        recipe: FilmRecipe,
        onComplete: (resultBitmap: Bitmap?, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier, route: RenderRoute) -> Unit
    ) {
        val requestId = requestCounter.incrementAndGet()
        currentTask?.cancel(true)
        val task = renderExecutor.submit {
            if (requestId != requestCounter.get()) return@submit
            val bitmap = obtainSource(sourceKey) {
                decodePreview(sourceFile, policy().previewMaxLongEdge)
            }
            if (bitmap == null) {
                mainHandler.post {
                    onComplete(null, EngineType.FAST, 0L, "無法解碼來源檔案: ${sourceFile.name}", RenderTier.FAST, RenderRoute.FAST)
                }
                return@submit
            }
            renderPreviewOnExecutor(requestId, bitmap, sourceKey, recipe, onComplete)
        }
        currentTask = task
    }

    /** 必須在 renderExecutor 上呼叫。 */
    private fun renderPreviewOnExecutor(
        requestId: Long,
        sourceBitmap: Bitmap,
        sourceKey: String,
        recipe: FilmRecipe,
        onComplete: (resultBitmap: Bitmap?, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier, route: RenderRoute) -> Unit
    ) {
        val t0 = System.currentTimeMillis()
        var outBitmap: Bitmap? = null
        var usedEngine = recipe.engineType
        var errorMsg: String? = null
        var route = RenderRoute.FAST
        var usedTier = if (recipe.engineType == EngineType.SPECTRAL) {
            RenderTier.SPECTRAL_PREVIEW
        } else {
            RenderTier.FAST
        }

        if (requestId != requestCounter.get()) return

        if (recipe.engineType == EngineType.SPECTRAL) {
            if (SpectralEngine.isVulkanAvailable && policy().canUseSpectral) {
                try {
                    val session = getOrCreateSessionLocked(sourceBitmap, sourceKey, recipe)
                    if (session != null) {
                        session.applyRecipe(recipe)

                        val filmFp = recipe.filmFingerprint()
                        val canReprint = hasRenderedOnce &&
                            lastFilmFingerprint == filmFp &&
                            persistentSourceKey == sourceKey

                        if (canReprint) {
                            outBitmap = session.reprint("live")
                            route = if (outBitmap != null) {
                                stats.reprintCount++
                                RenderRoute.PRINT_REPRINT
                            } else {
                                RenderRoute.FULL_FILM_RENDER
                            }
                            if (outBitmap == null) {
                                // reprint 失敗（例如負片不足）→ 完整 render
                                outBitmap = session.renderLive()
                            }
                        } else {
                            outBitmap = session.renderLive()
                            route = RenderRoute.FULL_FILM_RENDER
                        }

                        if (outBitmap != null) {
                            if (route == RenderRoute.FULL_FILM_RENDER) {
                                lastFilmFingerprint = filmFp
                                hasRenderedOnce = true
                                stats.fullRenderCount++
                            }
                        } else {
                            errorMsg = "SPECTRAL 預覽未產生像素"
                        }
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

        // SPECTRAL 失敗或選擇 FAST → ColorMatrix 預覽並標記實際模式
        if (outBitmap == null) {
            usedEngine = EngineType.FAST
            usedTier = RenderTier.FAST
            route = RenderRoute.FAST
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
            outBitmap = GlesFilmRenderer.applyFilm(sourceBitmap, preset, 1.0f)
        }

        val elapsed = System.currentTimeMillis() - t0
        stats.lastRenderMs = elapsed
        stats.lastRoute = route

        if (requestId == requestCounter.get()) {
            mainHandler.post {
                onComplete(outBitmap, usedEngine, elapsed, errorMsg, usedTier, route)
            }
        }
    }

    // -----------------------------------------------------------------------
    // Persistent session
    // -----------------------------------------------------------------------

    /** 必須在 renderExecutor 上呼叫。 */
    private fun getOrCreateSessionLocked(
        sourceBitmap: Bitmap,
        sourceKey: String,
        recipe: FilmRecipe
    ): SpectralSession? {
        val existing = persistentSession
        if (existing != null && !existing.isClosed && persistentSourceKey == sourceKey) {
            stats.sessionReuseCount++
            return existing
        }

        // 換照片：關閉舊 session，清掉舊的底片狀態
        existing?.close()
        persistentSession = null
        persistentSourceKey = null
        lastFilmFingerprint = 0
        hasRenderedOnce = false

        val opened = SpectralEngine.openSession(sourceBitmap) ?: return null
        persistentSession = opened
        persistentSourceKey = sourceKey
        stats.sessionOpenCount++
        try {
            opened.applyRecipe(recipe)
        } catch (_: Throwable) {
        }
        return opened
    }

    /**
     * 釋放 Session。內部排到 renderExecutor，避免在 UI thread 關閉
     * 正在被 worker 使用的 Session。
     */
    fun releaseSession() {
        requestCounter.incrementAndGet()
        currentTask?.cancel(true)
        renderExecutor.execute {
            persistentSession?.close()
            persistentSession = null
            persistentSourceKey = null
            lastFilmFingerprint = 0
            hasRenderedOnce = false
        }
    }

    /** 同步釋放（僅在確定沒有 render 在跑時使用）。 */
    fun releaseSessionNow() {
        persistentSession?.close()
        persistentSession = null
        persistentSourceKey = null
        lastFilmFingerprint = 0
        hasRenderedOnce = false
    }

    /**
     * 清除快取：先撤銷排隊中的渲染，再把 Session 關閉排到 render worker，
     * 避免在 UI thread 關閉正在被渲染使用的 Native Session。
     */
    fun clearCaches() {
        cancel()
        synchronized(this) { sourceCache.clear() }
        renderExecutor.execute {
            persistentSession?.close()
            persistentSession = null
            persistentSourceKey = null
            lastFilmFingerprint = 0
            hasRenderedOnce = false
        }
    }

    fun cacheStats(): String {
        val size = synchronized(this) { sourceCache.size }
        return "source_cache=$size/$MAX_SOURCE_CACHE, " +
            "session_open=${stats.sessionOpenCount}, session_reuse=${stats.sessionReuseCount}, " +
            "full_render=${stats.fullRenderCount}, reprint=${stats.reprintCount}, " +
            "last_render_ms=${stats.lastRenderMs}, last_route=${stats.lastRoute}"
    }

    // -----------------------------------------------------------------------
    // Full export
    // -----------------------------------------------------------------------

    /**
     * 完整品質成片輸出。
     *
     * 若 SPECTRAL 可用，在既有來源上開一個 full tier 的 Session（不從縮圖放大），
     * 由 Native 以 4:4:4 串流輸出 JPEG（含 ICC/EXIF）。失敗時才回退 FAST，
     * 並在 errorMsg 說明實際發生的原因。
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
            var usedTier = if (recipe.engineType == EngineType.SPECTRAL) {
                RenderTier.SPECTRAL_FULL
            } else {
                RenderTier.FAST
            }

            if (recipe.engineType == EngineType.SPECTRAL) {
                if (SpectralEngine.isVulkanAvailable && policy().canUseSpectral) {
                    try {
                        // 完整品質輸出必須用原始解析度，不可用 preview bitmap。
                        val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                        if (bitmap != null) {
                            val fullSession = SpectralEngine.openSession(bitmap)
                            if (fullSession != null) {
                                fullSession.use { s ->
                                    s.applyRecipe(recipe)
                                    val statsArr = s.exportJpeg(outputFile, quality = 95, tier = "full")
                                    if (statsArr != null && outputFile.exists() && outputFile.length() > 0) {
                                        success = true
                                        Log.i(
                                            TAG,
                                            "Native 4:4:4 JPEG 輸出成功: ${outputFile.name} " +
                                                "(${statsArr[0]}x${statsArr[1]}, ${statsArr[3]}ms)"
                                        )
                                    } else {
                                        errorMsg = "Native exportJpeg 輸出失敗或輸出檔長度為 0"
                                    }
                                }
                            } else {
                                errorMsg = "SpectralEngine.openSession 失敗 (full tier)"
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
}
