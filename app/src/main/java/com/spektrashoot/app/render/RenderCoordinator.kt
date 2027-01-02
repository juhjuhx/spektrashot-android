package com.spektrashoot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.spektrashoot.app.diagnostics.DeviceCapabilityProfile
import com.spektrashoot.app.diagnostics.RenderBackendPolicy
import com.spektrashoot.app.imaging.ExifBitmapOrientation
import com.spektrashoot.app.imaging.ImageDecodePolicy
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.perf.DeviceMemoryProbe
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.RawLinearInput
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** R11 B-2：非 RAW 匯出解碼結果，攜帶實際尺寸與降級原因，不再只回 Bitmap?。 */
internal data class ExportDecodeResult(
    val bitmap: Bitmap?,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val sampleFactor: Int,
    val downsampled: Boolean,
    val reason: String?
)

/** 預檢失敗（單一明確 errorMsg；不與其他後端錯誤串接）。 */
private class ExportPreflightException(
    val failureReason: String,
    val status: FilmApplyStatus?
) : Exception(failureReason)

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
class RenderCoordinator private constructor(
    private val context: Context?,
    private val exportIo: RenderExportIo?
) {
    constructor(context: Context) : this(context, null)
    internal constructor(exportIo: RenderExportIo) : this(null, exportIo)

    /** Android Log stub 在 JVM 測試會拋例外；正式路徑行為不變。 */
    private fun logWarn(message: String, error: Throwable? = null) {
        try {
            if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error)
        } catch (_: Throwable) {
        }
    }

    private fun logInfo(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: Throwable) {
        }
    }

    private fun logError(message: String, error: Throwable? = null) {
        try {
            if (error == null) Log.e(TAG, message) else Log.e(TAG, message, error)
        } catch (_: Throwable) {
        }
    }

    /**
     * P01: scoped 12-stage contract trace. Only allocates when PerfLog is
     * opt-in enabled; the context is built after the block so it can carry
     * the measured resolution and the engine/tier that actually ran.
     */
    private inline fun stageTimed(
        stage: String,
        context: () -> RenderBenchmarkFixture.OperationContext,
        block: () -> Unit
    ) {
        if (!PerfLog.enabled) { block(); return }
        val t0 = System.nanoTime()
        block()
        val ms = (System.nanoTime() - t0) / 1_000_000L
        PerfLog.markStage(stage, context(), ms)
    }

    /** P01: value-returning variant for setup steps that open a session. */
    private inline fun <T> stageMeasured(
        stage: String,
        context: () -> RenderBenchmarkFixture.OperationContext,
        block: () -> T
    ): T {
        if (!PerfLog.enabled) return block()
        val t0 = System.nanoTime()
        val result = block()
        val ms = (System.nanoTime() - t0) / 1_000_000L
        PerfLog.markStage(stage, context(), ms)
        return result
    }

    /** Short SHA-256 digest (hex). Digests only — never a raw filename/path in traces. */
    private fun sha256Short(value: String): String = try {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.digest(value.toByteArray(Charsets.UTF_8)).take(6).joinToString("") { "%02x".format(it) }
    } catch (t: Throwable) {
        "unavailable"
    }

    /**
     * P01: immutable operation identity shared by every stage trace of one
     * render. Digests/opaque ids only; thermal is read once per operation.
     */
    private fun traceContext(
        operationId: String,
        sourceKey: String,
        recipe: FilmRecipe,
        engine: EngineType,
        tier: RenderTier,
        resolution: String,
        cacheEvent: String,
        coldWarm: String,
        thermalStatus: Int?
    ): RenderBenchmarkFixture.OperationContext =
        RenderBenchmarkFixture.OperationContext(
            operationId = operationId,
            sourceDigest = sha256Short(sourceKey),
            recipeDigest = sha256Short(
                "${recipe.filmFingerprint()}|${recipe.engineType.name}|${recipe.filmProfileId}|${recipe.paperProfileId}"
            ),
            profileDigest = sha256Short("${recipe.filmProfileId}|${recipe.paperProfileId}"),
            actualEngine = engine.name,
            tier = tier.name,
            resolution = resolution,
            thermalStatus = thermalStatus,
            cacheEvent = cacheEvent,
            coldWarm = coldWarm
        )

    companion object {
        private const val TAG = "RenderCoordinator"

        /**
         * 快取以「位元組」為主要預算，張數只是次要上限。
         * R8-F04：只限 2 張時，一張 24MP ARGB_8888（約 96 MB）就可能讓
         * 低記憶體機種在解第二張時 OOM。改成兩道閘門同時生效。
         */
        private const val MAX_SOURCE_CACHE_ENTRIES = 3
        private const val DEFAULT_SOURCE_CACHE_BYTES = 128L * 1024 * 1024

        /** 一次 Full Export 允許解碼的像素上限（0 = 不限制，見 policy）。 */
        private const val ABSOLUTE_EXPORT_MAX_PIXELS = 200_000_000L

        /**
         * Vulkan storage buffer 的保守像素上限（R8-F06）。
         * 真正的限制來自 `fitsStorageBuffer()`；這裡只是給降採樣迴圈一個
         * 上限，避免在極端裝置上無限倍增 sample。
         */
        private const val MAX_STORAGE_BUFFER_SCAN_PIXELS = 64_000_000L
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
        var lastRoute: RenderRoute = RenderRoute.FAST,
        /** D1: 最近一次 render 實際使用的引擎/層級與 SPECTRAL 退回原因（null = 無退回）。 */
        var lastEngine: EngineType = EngineType.FAST,
        var lastTier: RenderTier = RenderTier.FAST,
        var lastFallbackReason: String? = null,
        /** R11 B-1：最近一次 FAST 套用結果（APPLIED/IDENTITY/FAILED）。 */
        var lastApplyStatus: FilmApplyStatus? = null,
        var lastApplyReason: String? = null,
        /** R11 B-2：最近一次匯出尺寸規劃結果（實際輸出與降級原因）。 */
        var lastExportSizeStatus: ExportSizeStatus? = null,
        var lastExportSize: String? = null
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
    // R8-F04：以 LRU + 位元組預算淘汰。
    // B1-RAW-LINEAR: 最近一次 DNG 的 LibRaw 線性解碼結果（單筆；slider 變動不重跑 demosaic）。
    // 只在 renderExecutor 上存取，生命週期與持久 session 同步釋放。
    private var cachedRawKey: String? = null
    private var cachedRaw: RawLinearInput? = null
    /** 最近一次 preview RAW 准入拒絕原因（誠實回報用）。 */
    @Volatile
    private var lastRawAdmissionReason: String? = null

    /**
     * M01-R1：以 process-wide ledger 取得 RAW ingress 租約。generation 由
     * [MemoryBudgetController.nextGeneration] 這個 process-wide 配置器發出 — 不隨
     * RenderCoordinator 重建而重置，新舊 instance 的租約世代互相取代而不誤拒。
     * 回傳 null 代表預算不足/尺寸不合法/世代過期 — 呼叫端必須停止，不得繼續 decode。
     */
    private fun reserveRawLease(geom: RawAdmissionPolicy.Size, owner: String): ReservationLease? {
        val plan = RawAdmissionPolicy.allocationPlan(geom.width, geom.height, stage = owner) ?: return null
        return MemoryBudgetController.reserve(
            plan = plan,
            owner = owner,
            generation = MemoryBudgetController.nextGeneration(owner),
            ceilingBytes = MemoryBudgetController.effectiveCeilingBytes()
        )
    }

    private fun rawForPreview(sourceFile: File, sourceKey: String): RawLinearInput? {
        val existing = cachedRaw
        if (existing != null && cachedRawKey == sourceKey) return existing
        releaseCachedRaw()
        lastRawAdmissionReason = null
        // #43 8179431539：先讀幾何、對照預算准入，再決定要不要 decode/配置。
        val geom = RawAdmissionPolicy.readGeometry(sourceFile)
        if (geom == null) {
            lastRawAdmissionReason = RawAdmissionPolicy.REASON_METADATA_UNAVAILABLE
            return null
        }
        val decision = RawAdmissionPolicy.decide(
            width = geom.width,
            height = geom.height,
            ceilingBytes = MemoryBudgetController.effectiveCeilingBytes(),
            cancelled = Thread.currentThread().isInterrupted,
            reservedBytes = RawAdmissionPolicy.RawReservation.currentBytes()
        )
        if (!decision.admitted) {
            lastRawAdmissionReason = decision.reason
            Log.w(
                TAG,
                "RAW 預覽解碼前准入拒絕: ${decision.reason} ${geom.width}x${geom.height} " +
                    "est=${decision.estimatedBytes}B ceiling=${MemoryBudgetController.effectiveCeilingBytes()}B"
            )
            return null
        }
        val lease = reserveRawLease(geom, owner = "preview_raw")
        if (lease == null) {
            lastRawAdmissionReason =
                "${RawAdmissionPolicy.REASON_RESERVATION_DENIED}:OVER_CEILING_${MemoryBudgetController.effectiveCeilingBytes()}"
            Log.w(
                TAG,
                "RAW 預覽解碼前保留拒絕: $lastRawAdmissionReason ${geom.width}x${geom.height}"
            )
            return null
        }
        val loaded = RawLinearInput.loadNative(sourceFile, lease, geom)
        if (loaded == null) {
            lastRawAdmissionReason = if (Thread.currentThread().isInterrupted) {
                RawAdmissionPolicy.REASON_CANCELLED
            } else {
                RawAdmissionPolicy.REASON_LOAD_FAILED
            }
            return null
        }
        cachedRaw = loaded
        cachedRawKey = sourceKey
        return loaded
    }

    private fun releaseCachedRaw() {
        cachedRaw?.let { RawLinearInput.releaseAll(it) }
        cachedRaw = null
        cachedRawKey = null
    }
    private val sourceCache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            if (size > MAX_SOURCE_CACHE_ENTRIES) return true
            return sourceCacheBytes() > maxSourceCacheBytes()
        }
    }

    /** 目前在快取內的 bitmap 總位元組（依 Bitmap.byteCount，RGB_565 亦正確）。 */
    @Synchronized
    private fun sourceCacheBytes(): Long {
        var total = 0L
        for (b in sourceCache.values) {
            if (!b.isRecycled) total += b.byteCount.toLong()
        }
        return total
    }

    /**
     * 依裝置記憶體給出快取預算，最多佔 totalMem 的 15%。
     * 尚未偵測到 totalMem 時保守用 64 MB，避免在 device profile 就緒前
     * 就把整個 process 的記憶體吃光。
     */
    private fun maxSourceCacheBytes(): Long {
        val totalMemMb = cachedPolicy?.profile?.totalMemMb ?: 0L
        if (totalMemMb <= 0L) return 64L * 1024 * 1024
        val fifteenPercent = totalMemMb * 1024L * 1024L * 15L / 100L
        return fifteenPercent.coerceIn(32L * 1024 * 1024, 320L * 1024 * 1024)
    }

    private val renderExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private fun postMain(block: () -> Unit) {
        val io = exportIo
        if (io != null) io.deliver(block) else mainHandler.post(block)
    }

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
        val ctx = context
        val p = if (ctx != null) {
            RenderBackendPolicy(DeviceCapabilityProfile.collect(ctx))
        } else {
            // JVM 匯出測試沒有 Android context：SPECTRAL 不可用，走明確 FAST fallback。
            RenderBackendPolicy(
                DeviceCapabilityProfile(
                    apiLevel = 0,
                    abi = "jvm",
                    is64Bit = true,
                    totalMemMb = 8192,
                    isLowRamDevice = false,
                    vulkanAvailable = false,
                    vulkanDeviceName = null,
                    vulkanApiVersion = null,
                    maxStorageBufferRange = 0L,
                    maxComputeWorkGroupInvocations = 0,
                    deviceLocalHeapBytes = 0L,
                    cameraHasRaw = false,
                    cameraMaxJpegPixels = 0L
                )
            )
        }
        cachedPolicy = p
        logInfo("RenderBackendPolicy: ${p.describe()}")
        return p
    }

    /** 依裝置記憶體能力解碼預覽尺寸，避免整張 50MP 上傳 GPU。 */
    private fun decodePreview(file: File, maxLongEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // B5 殘留：BitmapFactory 連 header 都讀不到（部分 AVIF/HEIF）→ 直接走 ImageDecoder。
            return decodeWithImageDecoder(file, 1)?.let { scaleBitmapToPreviewLimit(it, maxLongEdge) }
        }
        var sample = 1
        var longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / 2 >= maxLongEdge) {
            sample *= 2
            longEdge /= 2
        }
        // T03: Memory budget admission gate — if heap headroom is too low,
        // increase inSampleSize to stay within budget.
        val safeSample = MemoryBudgetController.computeSafeInSampleSize(
            bounds.outWidth, bounds.outHeight, maxLongEdge
        )
        if (safeSample > sample) {
            Log.i(TAG, "T03 OOM gate: preview sample $sample → $safeSample (heap pressure)")
            sample = safeSample
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            val oriented = bmp?.let { applyExifOrientation(file, it) }
            if (oriented != null) {
                oriented
            } else {
                // B5：BitmapFactory 失敗（HEIC/HEIF 舊機、AVIF）→ ImageDecoder 軟體路徑。
                decodeWithImageDecoder(file, sample)?.let { software ->
                    scaleBitmapToPreviewLimit(software, maxLongEdge)
                } ?: run {
                    MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("preview decode returned null"))
                    null
                }
            }
        } catch (t: OutOfMemoryError) {
            MemoryBudgetController.onOutOfMemoryError(t)
            Log.w(TAG, "T03 OOM: preview decode OOM, sample=$sample — retry with 2x downscale")
            val retryOpts = BitmapFactory.Options().apply {
                inSampleSize = sample * 2
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            try {
                val retry = BitmapFactory.decodeFile(file.absolutePath, retryOpts)
                val retried = retry?.let { applyExifOrientation(file, it) }
                if (retried != null) {
                    MemoryBudgetController.resetOomTightening()
                    retried
                } else {
                    decodeWithImageDecoder(file, sample * 2)?.let { scaleBitmapToPreviewLimit(it, maxLongEdge) }
                }
            } catch (t2: OutOfMemoryError) {
                MemoryBudgetController.onOutOfMemoryError(t2)
                Log.w(TAG, "T03 OOM: retry also OOM, sample=${sample * 2} → give up")
                null
            }
        }
    }

    /**
     * 依像素預算解碼「輸出用」的來源 bitmap（R8-F06 / P1-D）。
     *
     * 為什麼不能直接 `BitmapFactory.decodeFile`：50 MP 的來源解成 ARGB_8888
     * 就是 200 MB，再加上 Native 端的上傳與輸出緩衝，低階機必定 OOM。
     * 過去的 exportMaxPixels 只存在於 RenderBackendPolicy，從來沒有真的
     * 被拿來限制解碼，等於只有文件上的保證。
     *
     * 策略：先用 inJustDecodeBounds 讀尺寸，再算 a. 裝置預算
     * （policy().exportMaxPixels，0 = 不限制）與 b. Native storage buffer
     * 上限（fitsStorageBuffer）兩者的交集；只有超過才降 sample。
     * 沒有 Vulkan 可用時 storage buffer 不構成限制，FAST 路徑也要吃同一個
     * 像素預算，否則「SPECTRAL 擋住、FAST 卻 OOM」這種不一致只會更難查。
     *
     * 回傳的 bitmap 一定 >= 1x1；解不出來回傳 null 由呼叫端報錯。
     */
    private fun decodeForExport(file: File): ExportDecodeResult {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // B5 殘留：BitmapFactory 讀不到 header → ImageDecoder 全尺寸軟體解碼。
            return decodeWithImageDecoder(file, 1)?.let { decoded ->
                ExportDecodeResult(
                    bitmap = decoded,
                    sourceWidth = 0,
                    sourceHeight = 0,
                    outputWidth = decoded.width,
                    outputHeight = decoded.height,
                    sampleFactor = 1,
                    downsampled = false,
                    reason = "IMAGE_DECODER_FALLBACK"
                )
            } ?: ExportDecodeResult(
                bitmap = null,
                sourceWidth = 0,
                sourceHeight = 0,
                outputWidth = 0,
                outputHeight = 0,
                sampleFactor = 1,
                downsampled = false,
                reason = "DECODE_BOUNDS_UNAVAILABLE"
            )
        }

        val policy = policy()
        // T03: Memory budget admission gate — if heap headroom is too low,
        // increase inSampleSize to stay within budget.
        // r10 B-1：匯出不得被預覽上限截斷；OOM gate 以原始長邊為上限（仍保留 heap headroom
        // 與 exportMaxPixels 檢查）。
        val safeSample = MemoryBudgetController.computeSafeInSampleSize(
            bounds.outWidth, bounds.outHeight, maxOf(bounds.outWidth, bounds.outHeight)
        )
        val storageLimit = if (SpectralEngine.isVulkanAvailable && policy.canUseSpectral) {
            { w: Int, h: Int -> policy.fitsStorageBuffer(w, h) }
        } else {
            null
        }
        val plan = ExportSizePolicy.plan(
            width = bounds.outWidth,
            height = bounds.outHeight,
            maxPixels = policy.exportMaxPixels,
            absoluteMaxPixels = ABSOLUTE_EXPORT_MAX_PIXELS,
            heapSample = safeSample,
            fitsStorageBuffer = storageLimit
        )
        if (plan.status == ExportSizeStatus.REJECTED) {
            Log.w(TAG, "Export 尺寸規劃拒絕: ${plan.describe()}")
            return ExportDecodeResult(
                bitmap = null,
                sourceWidth = bounds.outWidth,
                sourceHeight = bounds.outHeight,
                outputWidth = 0,
                outputHeight = 0,
                sampleFactor = plan.sampleFactor,
                downsampled = false,
                reason = plan.reason
            )
        }
        var sample = plan.sampleFactor
        if (sample > 1) {
            Log.i(TAG, "Export 降採樣: ${plan.describe()}")
        }

        fun wrapResult(decoded: Bitmap?, usedSample: Int, reasonOverride: String?): ExportDecodeResult {
            val actualW = decoded?.width ?: 0
            val actualH = decoded?.height ?: 0
            val down = decoded != null && (actualW < bounds.outWidth || actualH < bounds.outHeight)
            val reason = when {
                decoded == null -> reasonOverride ?: plan.reason ?: "DECODE_FAILED"
                down -> reasonOverride ?: plan.reason ?: "DOWNSAMPLED"
                else -> reasonOverride
            }
            return ExportDecodeResult(
                bitmap = decoded,
                sourceWidth = bounds.outWidth,
                sourceHeight = bounds.outHeight,
                outputWidth = actualW,
                outputHeight = actualH,
                sampleFactor = usedSample,
                downsampled = down,
                reason = reason
            )
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
            val oriented = bmp?.let { applyExifOrientation(file, it) }
            if (oriented != null) {
                wrapResult(oriented, sample, "IMAGE_DECODER_UNAVAILABLE")
            } else {
                // B5：BitmapFactory 失敗（HEIC/HEIF 舊機、AVIF）→ ImageDecoder 軟體路徑重試；
                // ImageDecoder 已套 EXIF 方向，不再重複 applyExifOrientation。
                val software = decodeWithImageDecoder(file, sample)
                if (software == null) {
                    MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("export decode returned null"))
                }
                wrapResult(software, sample, "IMAGE_DECODER_FALLBACK")
            }
        } catch (t: OutOfMemoryError) {
            MemoryBudgetController.onOutOfMemoryError(t)
            Log.w(TAG, "T03 OOM: export decode OOM, sample=$sample — retry with 2x downscale")
            val retryOpts = BitmapFactory.Options().apply {
                inSampleSize = sample * 2
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            try {
                val retry = BitmapFactory.decodeFile(file.absolutePath, retryOpts)
                val retried = retry?.let { applyExifOrientation(file, it) }
                if (retried != null) {
                    MemoryBudgetController.resetOomTightening()
                    wrapResult(retried, sample * 2, "OOM_RETRY_DOWNSCALE")
                } else {
                    wrapResult(decodeWithImageDecoder(file, sample * 2), sample * 2, "OOM_RETRY_IMAGE_DECODER")
                }
            } catch (t2: OutOfMemoryError) {
                MemoryBudgetController.onOutOfMemoryError(t2)
                Log.w(TAG, "T03 OOM: export retry also OOM, sample=${sample * 2} → give up")
                wrapResult(null, sample * 2, "OOM_DECODE_FAILED")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "decodeForExport 失敗 (sample=$sample): ${t.message}")
            wrapResult(null, sample, "DECODE_EXCEPTION:" + t.javaClass.simpleName)
        }
    }

    /**
     * 相簿匯入的預覽解碼（#107 lane B）：一定要求軟體配置（ALLOCATOR_SOFTWARE），
     * 由 ImageDecoder 套用 EXIF 方向並縮到 [maxLongEdge] 以內。硬體 bitmap 不可
     * compress、不可做原生像素存取，過去匯入因此直接失敗。失敗回傳 null。
     *
     * B6：不可把「未旋轉 bounds」算出的 targetSize 交給 ImageDecoder.setTargetSize——
     * EXIF Orientation 90/270 的圖片會被拉成錯誤長寬比。改用與方向無關的
     * [GalleryImportPolicy.decodeSampleSize] 先降記憶體，解碼後（ImageDecoder 已
     * 轉正）再依實際邊長精確縮到上限。
     */
    fun decodeImportPreview(file: File, maxLongEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            // B5 殘留：BitmapFactory 讀不到 header → 直接 ImageDecoder（已套 EXIF）再縮到預覽上限。
            return decodeWithImageDecoder(file, 1)?.let { software ->
                scaleBitmapToPreviewLimit(software, maxLongEdge)
            }
        }
        val sample = GalleryImportPolicy.decodeSampleSize(bounds.outWidth, bounds.outHeight, maxLongEdge)
        return decodeWithImageDecoder(file, sample)?.let { software ->
            scaleBitmapToPreviewLimit(software, maxLongEdge)
        }
    }

    /** B6：依解碼後（已轉正）的實際邊長等比縮到 [maxLongEdge] 以內；不需縮時原樣回傳。 */
    private fun scaleBitmapToPreviewLimit(bitmap: Bitmap, maxLongEdge: Int): Bitmap {
        val target = GalleryImportPolicy.previewTarget(bitmap.width, bitmap.height, maxLongEdge) ?: return bitmap
        if (target.width == bitmap.width && target.height == bitmap.height) return bitmap
        return try {
            val scaled = Bitmap.createScaledBitmap(bitmap, target.width, target.height, true)
            if (scaled !== bitmap) bitmap.recycle()
            scaled
        } catch (t: Throwable) {
            Log.w(TAG, "scaleBitmapToPreviewLimit 失敗: ${t.message}")
            bitmap
        }
    }

    /**
     * B5：BitmapFactory 對 HEIC/HEIF（舊機）與 AVIF（API < 31）可能回 null。
     * 以 ImageDecoder（軟體配置）重試；它預設已套用 EXIF 方向，呼叫端不得再套
     * [applyExifOrientation]。sample 只做 2 的冪等比取樣，不改變長寬比。
     */
    private fun decodeWithImageDecoder(file: File, sample: Int): Bitmap? {
        var currentSample = sample
        while (true) {
            try {
                val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                    decoder.allocator = if (GalleryImportPolicy.requireSoftwareAllocator()) {
                        ImageDecoder.ALLOCATOR_SOFTWARE
                    } else {
                        ImageDecoder.ALLOCATOR_DEFAULT
                    }
                    if (currentSample > 1) decoder.setTargetSampleSize(currentSample)
                }
                val config = when (decoded.config) {
                    Bitmap.Config.ARGB_8888 -> ImageDecodePolicy.DecodedConfig.ARGB_8888
                    Bitmap.Config.RGB_565 -> ImageDecodePolicy.DecodedConfig.RGB_565
                    Bitmap.Config.RGBA_F16 -> ImageDecodePolicy.DecodedConfig.RGBA_F16
                    Bitmap.Config.HARDWARE -> ImageDecodePolicy.DecodedConfig.HARDWARE
                    else -> ImageDecodePolicy.DecodedConfig.OTHER
                }
                val admission = ImageDecodePolicy.admit(
                    config = config,
                    width = decoded.width,
                    height = decoded.height,
                    sample = currentSample,
                    canAllocate = MemoryBudgetController::canAllocateBitmap
                )
                when (admission) {
                    is ImageDecodePolicy.Admission.Accept -> {
                        val plan = ImageDecodePolicy.planFor(config)
                        if (!plan.needsConversion) return decoded
                        val copy = decoded.copy(Bitmap.Config.ARGB_8888, false)
                        if (copy != null) {
                            decoded.recycle()
                            return copy
                        }
                        decoded.recycle()
                        Log.w(TAG, "decodeWithImageDecoder 轉 ARGB_8888 失敗: config=$config")
                        return null
                    }
                    is ImageDecodePolicy.Admission.Retry -> {
                        decoded.recycle()
                        Log.w(TAG, "decodeWithImageDecoder 記憶體准入重試: ${admission.reason}")
                        currentSample = admission.sample
                    }
                    is ImageDecodePolicy.Admission.GiveUp -> {
                        decoded.recycle()
                        Log.w(TAG, "decodeWithImageDecoder 放棄解碼: ${admission.reason}")
                        return null
                    }
                }
            } catch (oome: OutOfMemoryError) {
                ImageDecodePolicy.reportOutOfMemory({ MemoryBudgetController.onOutOfMemoryError(oome) }, oome)
                val next = ImageDecodePolicy.nextSample(currentSample)
                if (next == 0) {
                    Log.w(TAG, "decodeWithImageDecoder OOM，已達取樣上限 sample=$currentSample")
                    return null
                }
                Log.w(TAG, "decodeWithImageDecoder OOM，sample=$currentSample → $next")
                currentSample = next
            } catch (t: Throwable) {
                Log.w(TAG, "decodeWithImageDecoder 失敗: ${t.message}")
                return null
            }
        }
    }

    /**
     * 依 EXIF Orientation 把 bitmap 轉正。匯入原片不重壓 JPEG，方向只記在 EXIF；
     * 匯出與快取未命中時的重解碼都必須套用，否則輸出會轉 90 度。
     * 拍攝 JPEG（orientation NORMAL）直接原樣回傳，不多做一次複製。
     */
    /**
     * r10 B-3：匯出 JPEG（SPECTRAL exportJpeg 或 FAST compress）本身不帶 EXIF；
     * 由原始檔複製白名單欄位（拍攝時間、機型、曝光/ISO/焦距），方向固定為 1
     * （像素已由 applyExifOrientation / 原生管線轉正，複製原方向會二次旋轉）。
     */
    private fun attachExportExif(sourceFile: File, outputFile: File) {
        val tags = arrayOf(
            "DateTimeOriginal", "DateTimeDigitized", "DateTime", "Make", "Model",
            "FNumber", "ExposureTime", "ISOSpeedRatings", "PhotographicSensitivity",
            "FocalLength", "FocalLengthIn35mmFilm", "Flash", "WhiteBalance",
            "ExposureBiasValue", "ApertureValue", "ExposureProgram"
        )
        try {
            val src = ExifInterface(sourceFile.absolutePath)
            val dst = ExifInterface(outputFile.absolutePath)
            for (tag in tags) {
                val value = src.getAttribute(tag)
                if (!value.isNullOrBlank()) dst.setAttribute(tag, value)
            }
            dst.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
            dst.saveAttributes()
        } catch (t: Throwable) {
            logWarn("匯出 EXIF 寫入失敗: ${t.message}")
        }
    }

    /** R11 B-3：匯出檔必須是可解碼 JPEG、尺寸符合實際輸出、EXIF 方向固定為 1。 */
    private fun validateExportJpeg(file: File, expectedWidth: Int, expectedHeight: Int): String? {
        val jpegError = JpegOutputValidator.validate(file, expectedWidth, expectedHeight)
        if (jpegError != null) return jpegError
        val orientation = try {
            ExifInterface(file.absolutePath).getAttribute(ExifInterface.TAG_ORIENTATION)
        } catch (t: Throwable) {
            return "EXIF_READ_FAILED:" + t.javaClass.simpleName
        }
        if (orientation != "1") return "EXIF_ORIENTATION_NOT_NORMAL:${orientation ?: "MISSING"}"
        return null
    }

    private fun applyExifOrientation(file: File, bitmap: Bitmap): Bitmap =
        ExifBitmapOrientation.apply(file, bitmap)

    private fun defaultDecodePixels(file: File): ExportPixelDecode {
        val decoded = decodeForExport(file)
        val bmp = decoded.bitmap
            ?: return ExportPixelDecode(
                width = 0,
                height = 0,
                pixels = null,
                sourceWidth = decoded.sourceWidth,
                sourceHeight = decoded.sourceHeight,
                downsampled = decoded.downsampled,
                reason = decoded.reason
            )
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        return ExportPixelDecode(
            width = w,
            height = h,
            pixels = pixels,
            sourceWidth = decoded.sourceWidth,
            sourceHeight = decoded.sourceHeight,
            downsampled = decoded.downsampled,
            reason = decoded.reason
        )
    }

    private fun decodeExportPixels(file: File): ExportPixelDecode =
        exportIo?.decodePixels(file) ?: defaultDecodePixels(file)

    private fun defaultEncodeJpeg(
        pixels: IntArray,
        width: Int,
        height: Int,
        file: File
    ): Boolean {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return try {
            FileOutputStream(file).use { out ->
                // 檢查 Bitmap.compress Boolean 回傳：false 不得被當成成功提交。
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
        } finally {
            try {
                bitmap.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    private fun encodeExportJpeg(
        pixels: IntArray,
        width: Int,
        height: Int,
        file: File
    ): Boolean = exportIo?.encodeJpeg(pixels, width, height, file)
        ?: defaultEncodeJpeg(pixels, width, height, file)

    private fun postProcessExport(sourceFile: File, outputFile: File) {
        val io = exportIo
        if (io != null) io.postProcess(sourceFile, outputFile) else attachExportExif(sourceFile, outputFile)
    }

    private fun validateExportOutput(file: File, width: Int, height: Int): String? {
        val io = exportIo
        return if (io != null) io.validate(file, width, height) else validateExportJpeg(file, width, height)
    }

    /** 回傳輸出用 bitmap 實際會用到的像素預算描述，供診斷與 UI 顯示。 */
    fun exportBudgetDescription(): String {
        val p = policy()
        val budget = if (p.exportMaxPixels > 0) p.exportMaxPixels.toLong() else ABSOLUTE_EXPORT_MAX_PIXELS
        return "exportMaxPixels=${budget / 1_000_000}MP (policy=${p.exportMaxPixels / 1_000_000}MP, " +
            "absolute=${ABSOLUTE_EXPORT_MAX_PIXELS / 1_000_000}MP)"
    }

    init {
        val ctx = context
        if (ctx != null) {
            renderExecutor.execute {
                try {
                    SpectralEngine.initialize(ctx)
                } catch (t: Throwable) {
                    logWarn("SpectralEngine 背景預載入異常: ${t.message}")
                }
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
        synchronized(this) {
            val removed = sourceCache.remove(sourceKey)
            if (removed != null && !removed.isRecycled) removed.recycle()
        }
    }

    /**
     * 記憶體壓力回呼（R8-F04）。
     *
     * 系統發出 TRIM_MEMORY 時，UI 端的 previewBitmap 與這裡的 source cache
     * 是最大的兩塊。這裡先釋放非當前來源，再把預算砍半；
     * **不** 關閉 persistentSession，因為那是下一次 reprint 的關鍵，
     * 關掉會讓使用者下次拖 slider 直接掉回全光譜重算。
     */
    @Synchronized
    fun trimSourceCache(keepKey: String? = null): Int {
        var released = 0
        val iterator = sourceCache.entries.iterator()
        while (iterator.hasNext()) {
            val e = iterator.next()
            if (e.key == keepKey) continue
            if (!e.value.isRecycled) e.value.recycle()
            iterator.remove()
            released++
        }
        Log.i(TAG, "trimSourceCache: 釋放 $released 張，剩餘 ${sourceCache.size} 張 / ${sourceCacheBytes()} bytes")
        return released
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
        val submitNanos = System.nanoTime()
        val task = renderExecutor.submit {
            if (PerfLog.enabled) {
                val ctx = traceContext(
                    operationId = "preview-$requestId",
                    sourceKey = sourceKey,
                    recipe = recipe,
                    engine = recipe.engineType,
                    tier = if (recipe.engineType == EngineType.SPECTRAL) RenderTier.SPECTRAL_PREVIEW else RenderTier.FAST,
                    resolution = "${sourceBitmap.width}x${sourceBitmap.height}",
                    cacheEvent = "bitmap_direct",
                    coldWarm = if (hasRenderedOnce) "warm" else "cold",
                    thermalStatus = DeviceMemoryProbe.snapshot(null).thermalStatus
                )
                PerfLog.markStage("queue_wait", ctx, (System.nanoTime() - submitNanos) / 1_000_000L)
            }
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
        val submitNanos = System.nanoTime()
        val task = renderExecutor.submit {
            val operationId = "preview-$requestId"
            val requestedTier = if (recipe.engineType == EngineType.SPECTRAL) {
                RenderTier.SPECTRAL_PREVIEW
            } else {
                RenderTier.FAST
            }
            val thermal = if (PerfLog.enabled) DeviceMemoryProbe.snapshot(null).thermalStatus else null
            val cacheHit = cachedSource(sourceKey) != null ||
                (sourceFile.extension.lowercase() == "dng" && cachedRaw != null && cachedRawKey == sourceKey)
            val cacheEvent = if (cacheHit) "source_cache_hit" else "source_cache_miss"
            val coldWarm = if (hasRenderedOnce) "warm" else "cold"
            fun ctxFor(resolution: String) = traceContext(
                operationId, sourceKey, recipe, recipe.engineType, requestedTier,
                resolution, cacheEvent, coldWarm, thermal
            )
            if (PerfLog.enabled) {
                PerfLog.markStage("queue_wait", ctxFor("unknown"), (System.nanoTime() - submitNanos) / 1_000_000L)
            }
            if (requestId != requestCounter.get()) {
                if (PerfLog.enabled) {
                    PerfLog.markStage(
                        "total", ctxFor("unknown"), 0L,
                        RenderBenchmarkFixture.SampleState.CANCELLED, "superseded"
                    )
                }
                return@submit
            }
            if (sourceFile.extension.equals("dng", ignoreCase = true)) {
                // B1-RAW-LINEAR: DNG 走 LibRaw 真 RAW 線性 ingress；不落入 BitmapFactory 8-bit 路徑。
                var raw: RawLinearInput? = null
                stageTimed("decode", { ctxFor(raw?.let { "${it.width}x${it.height}" } ?: "unknown") }) {
                    raw = rawForPreview(sourceFile, sourceKey)
                }
                if (raw == null) {
                    val admission = lastRawAdmissionReason
                    if (PerfLog.enabled) {
                        PerfLog.markStage(
                            "total", ctxFor("unknown"), 0L,
                            RenderBenchmarkFixture.SampleState.FAILED,
                            admission?.let { "raw_admission" } ?: "raw_decode_failed"
                        )
                    }
                    val admissionError = if (admission != null) {
                        "RAW 解碼前准入拒絕（保留原檔）: $admission"
                    } else {
                        "RAW 解碼失敗（LibRaw 原生入口不可用或檔案損毀）: ${sourceFile.name}"
                    }
                    mainHandler.post {
                        if (requestId == requestCounter.get()) {
                            onComplete(null, recipe.engineType, 0L, admissionError, requestedTier, RenderRoute.FAST)
                        }
                    }
                    return@submit
                }
                renderPreviewOnExecutor(
                    requestId, null, sourceKey, recipe, onComplete, raw,
                    if (cacheHit) "raw_cache_hit" else "raw_cache_miss"
                )
                return@submit
            }
            var decoded: Bitmap? = null
            stageTimed("decode", { ctxFor(decoded?.let { "${it.width}x${it.height}" } ?: "unknown") }) {
                decoded = obtainSource(sourceKey) {
                    decodePreview(sourceFile, policy().previewMaxLongEdge)
                }
            }
            val bitmap = decoded
            if (bitmap == null) {
                if (PerfLog.enabled) {
                    PerfLog.markStage(
                        "total", ctxFor("unknown"), 0L,
                        RenderBenchmarkFixture.SampleState.FAILED, "decode_failed"
                    )
                }
                mainHandler.post {
                    if (requestId == requestCounter.get()) {
                        onComplete(null, EngineType.FAST, 0L, "無法解碼來源檔案: ${sourceFile.name}", RenderTier.FAST, RenderRoute.FAST)
                    }
                }
                return@submit
            }
            renderPreviewOnExecutor(requestId, bitmap, sourceKey, recipe, onComplete, cacheEvent = cacheEvent)
        }
        currentTask = task
    }

    /** 必須在 renderExecutor 上呼叫。 */
    private fun renderPreviewOnExecutor(
        requestId: Long,
        sourceBitmap: Bitmap?,
        sourceKey: String,
        recipe: FilmRecipe,
        onComplete: (resultBitmap: Bitmap?, actualEngine: EngineType, elapsedMs: Long, errorMsg: String?, tier: RenderTier, route: RenderRoute) -> Unit,
        rawSource: RawLinearInput? = null,
        cacheEvent: String = "bitmap_direct"
    ) {
        val t0 = System.currentTimeMillis()
        val operationId = "preview-$requestId"
        val thermal = if (PerfLog.enabled) DeviceMemoryProbe.snapshot(null).thermalStatus else null
        val coldWarm = if (hasRenderedOnce) "warm" else "cold"
        val resolution = when {
            sourceBitmap != null -> "${sourceBitmap.width}x${sourceBitmap.height}"
            rawSource != null -> "${rawSource.width}x${rawSource.height}"
            else -> "unknown"
        }
        var outBitmap: Bitmap? = null
        var usedEngine = recipe.engineType
        var errorMsg: String? = null
        var route = RenderRoute.FAST
        var usedTier = if (recipe.engineType == EngineType.SPECTRAL) {
            RenderTier.SPECTRAL_PREVIEW
        } else {
            RenderTier.FAST
        }
        // D1: 若請求 SPECTRAL 但實際退回 FAST，記下具體原因（token 無空白）。
        var fallbackReason: String? = null
        var applyStatus: FilmApplyStatus? = null
        var applyReason: String? = null

        fun previewCtx() = traceContext(
            operationId, sourceKey, recipe, usedEngine, usedTier, resolution, cacheEvent, coldWarm, thermal
        )

        if (requestId != requestCounter.get()) {
            if (PerfLog.enabled) {
                PerfLog.markStage(
                    "total", previewCtx(), System.currentTimeMillis() - t0,
                    RenderBenchmarkFixture.SampleState.CANCELLED, "superseded"
                )
            }
            return
        }

        if (recipe.engineType == EngineType.SPECTRAL) {
            if (SpectralEngine.isVulkanAvailable && policy().canUseSpectral) {
                try {
                    var session: SpectralSession? = null
                    var nativeInvalidated = false
                    stageTimed("spectral_setup", { previewCtx() }) {
                        session = if (rawSource != null) {
                            getOrCreateSessionLocked(rawSource, sourceKey, recipe)
                        } else {
                            getOrCreateSessionLocked(sourceBitmap!!, sourceKey, recipe)
                        }
                        session?.let { s ->
                            // R8-F03 / P1-A：套用配方的同時問 Native「這批參數是否讓負片失效」。
                            nativeInvalidated = s.applyRecipeWithInvalidation(recipe)
                        }
                    }
                    val s = session
                    if (s != null) {
                        val filmFp = recipe.filmFingerprint()
                        val canReprint = hasRenderedOnce &&
                            lastFilmFingerprint == filmFp &&
                            persistentSourceKey == sourceKey &&
                            !nativeInvalidated
                        if (nativeInvalidated && hasRenderedOnce) {
                            Log.i(TAG, "Native 回報負片已失效 → 走完整底片顯影")
                        }

                        stageTimed("negative_or_reprint", { previewCtx() }) {
                            if (canReprint) {
                                outBitmap = s.reprint("live")
                                route = if (outBitmap != null) {
                                    stats.reprintCount++
                                    RenderRoute.PRINT_REPRINT
                                } else {
                                    RenderRoute.FULL_FILM_RENDER
                                }
                                if (outBitmap == null) {
                                    // reprint 失敗（例如負片不足）→ 完整 render
                                    outBitmap = s.renderLive()
                                }
                            } else {
                                outBitmap = s.renderLive()
                                route = RenderRoute.FULL_FILM_RENDER
                            }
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
                        fallbackReason = "SPECTRAL_SESSION_NULL"
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "SPECTRAL 預覽渲染失敗: ${t.message}")
                    errorMsg = "SPECTRAL 異常: ${t.message}"
                    fallbackReason = "SPECTRAL_PREVIEW_EXCEPTION:" +
                        (t.message ?: t.javaClass.simpleName).replace(' ', '_')
                    outBitmap = null
                }
            } else {
                errorMsg = "Vulkan 核心未就緒 (${SpectralEngine.initError ?: "無可用 Vulkan Compute 設備"})"
                fallbackReason = "SPECTRAL_UNAVAILABLE:" +
                    (policy().spectralUnavailableReason ?: "vulkan_not_ready")
            }
        }

        // SPECTRAL 失敗或選擇 FAST → ColorMatrix 預覽並標記實際模式
        if (outBitmap == null) {
            if (recipe.engineType == EngineType.SPECTRAL && fallbackReason == null) {
                fallbackReason = "SPECTRAL_NO_PIXELS:" +
                    (errorMsg ?: "unknown").replace(' ', '_')
            }
            val fallbackBitmap = sourceBitmap ?: rawSource?.toFastFallbackBitmap(policy().previewMaxLongEdge)
            if (fallbackBitmap == null) {
                errorMsg = (errorMsg?.let { "$it; " } ?: "") + "RAW 無法轉換為 FAST 預覽來源"
            } else {
                usedEngine = EngineType.FAST
                usedTier = RenderTier.FAST
                route = RenderRoute.FAST
                // R11 B-1：未知底片不得默回 identity；以 FilmPresetResolver + 明確狀態區分。
                val resolution = FilmPresetResolver.resolve(recipe.filmProfileId)
                val preset = resolution.preset
                if (preset == null) {
                    applyStatus = FilmApplyStatus.FAILED
                    applyReason = resolution.failureReason ?: "UNKNOWN_FILM_PRESET"
                    // 未套用效果：回傳 null，絕不把原圖/副本當成預覽成功。
                    outBitmap = null
                    errorMsg = (errorMsg?.let { "$it; " } ?: "") + "ORIGINAL:$applyReason"
                    fallbackReason = "FILM_PRESET_UNAVAILABLE:$applyReason"
                } else {
                    val outcome = GlesFilmRenderer.applyFilmOutcome(fallbackBitmap, preset, recipe.filmStrength)
                    applyStatus = outcome.status
                    applyReason = outcome.reason
                    when (outcome.status) {
                        FilmApplyStatus.APPLIED -> outBitmap = outcome.bitmap
                        FilmApplyStatus.IDENTITY -> {
                            if (outcome.bitmap != null && outcome.bitmap !== fallbackBitmap) outcome.bitmap.recycle()
                            outBitmap = null
                            errorMsg = (errorMsg?.let { "$it; " } ?: "") +
                                "IDENTITY:${outcome.reason ?: "IDENTITY"}"
                            fallbackReason = "FILM_IDENTITY:${outcome.reason ?: "IDENTITY"}"
                        }
                        FilmApplyStatus.FAILED -> {
                            if (outcome.bitmap != null && outcome.bitmap !== fallbackBitmap) outcome.bitmap.recycle()
                            outBitmap = null
                            errorMsg = (errorMsg?.let { "$it; " } ?: "") +
                                "ORIGINAL:${outcome.reason ?: "RENDER_FAILED"}"
                            fallbackReason = "FILM_RENDER_FAILED:${outcome.reason ?: "UNKNOWN"}"
                        }
                    }
                }
            }
        }

        val elapsed = System.currentTimeMillis() - t0
        stats.lastRenderMs = elapsed
        stats.lastRoute = route
        stats.lastEngine = usedEngine
        stats.lastTier = usedTier
        stats.lastFallbackReason = fallbackReason
        stats.lastApplyStatus = applyStatus
        stats.lastApplyReason = applyReason
        if (PerfLog.enabled) {
            val fb = fallbackReason?.replace(' ', '_') ?: "NONE"
            PerfLog.mark(
                "bench_native_compute",
                "${elapsed}ms engine=${usedEngine.name} route=${route.name} fallback=$fb"
            )
            val ctx = previewCtx()
            val totalState = if (outBitmap == null || applyStatus == FilmApplyStatus.FAILED) {
                RenderBenchmarkFixture.SampleState.FAILED
            } else {
                RenderBenchmarkFixture.SampleState.MEASURED
            }
            PerfLog.mark(
                "bench_total",
                "${elapsed}ms tier=${usedTier.name} engine=${usedEngine.name} route=${route.name} fallback=$fb " +
                    ctx.tokens(includeEngineTier = false) + " state=${totalState.name}" +
                    (errorMsg?.let { " note=" + it.replace(Regex("[^A-Za-z0-9_.:-]"), "_") } ?: "")
            )
        }

        if (requestId == requestCounter.get()) {
            val resultBitmap = outBitmap
            val resultEngine = usedEngine
            val resultTier = usedTier
            val resultRoute = route
            val resultError = errorMsg
            mainHandler.post {
                // 取消/切換後才排到主執行緒的舊回呼也不得交付。
                if (requestId == requestCounter.get()) {
                    onComplete(resultBitmap, resultEngine, elapsed, resultError, resultTier, resultRoute)
                } else {
                    resultBitmap?.recycle()
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Persistent session
    // -----------------------------------------------------------------------

    /** 必須在 renderExecutor 上呼叫。 */
    private fun getOrCreateSessionLocked(
        sourceKey: String,
        recipe: FilmRecipe,
        encoding: SourceEncoding,
        open: () -> SpectralSession?
    ): SpectralSession? {
        val existing = persistentSession
        // 同一個 sourceKey 但 ingress 編碼不同（bitmap vs RAW linear）也不同 session：
        // source encoding 是 session identity 的一部分，不可重用。
        if (existing != null && !existing.isClosed && persistentSourceKey == sourceKey &&
            existing.sourceEncoding == encoding
        ) {
            stats.sessionReuseCount++
            return existing
        }

        // 換照片：關閉舊 session，清掉舊的底片狀態
        existing?.close()
        persistentSession = null
        persistentSourceKey = null
        lastFilmFingerprint = 0
        hasRenderedOnce = false

        val opened = open() ?: return null
        persistentSession = opened
        persistentSourceKey = sourceKey
        stats.sessionOpenCount++
        try {
            opened.applyRecipe(recipe)
        } catch (_: Throwable) {
        }
        return opened
    }

    /** 必須在 renderExecutor 上呼叫。 */
    private fun getOrCreateSessionLocked(
        sourceBitmap: Bitmap,
        sourceKey: String,
        recipe: FilmRecipe
    ): SpectralSession? = getOrCreateSessionLocked(sourceKey, recipe, SourceEncoding.SRGB_ENCODED) {
        SpectralEngine.openSession(sourceBitmap)
    }

    /** B1-RAW-LINEAR: 由 LibRaw 線性 float 輸入開 Session（spk_open 會複製像素）。 */
    private fun getOrCreateSessionLocked(
        raw: RawLinearInput,
        sourceKey: String,
        recipe: FilmRecipe
    ): SpectralSession? = getOrCreateSessionLocked(sourceKey, recipe, SourceEncoding.PROPHOTO_LINEAR) {
        val pixels = raw.directByteBuffer ?: return@getOrCreateSessionLocked null
        SpectralEngine.openSessionFromLinear(pixels, raw.width, raw.height)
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
            releaseCachedRaw()
        }
    }

    /** 同步釋放（僅在確定沒有 render 在跑時使用）。 */
    fun releaseSessionNow() {
        persistentSession?.close()
        persistentSession = null
        persistentSourceKey = null
        lastFilmFingerprint = 0
        hasRenderedOnce = false
        releaseCachedRaw()
    }

    /**
     * M1-D：徹底關閉此 RenderCoordinator 實例持有的資源。
     *
     * 只給「用完即丟」的呼叫端（例如 BatchDevelopmentCoordinator 的 worker
     * 為每卷 new 一個實例）使用。Activity/ViewModel 持有的長生命週期實例
     * **不要**呼叫，否則之後的 renderPreview/reprint 會被送到已 shutdown 的
     * executor 而拋 RejectedExecutionException。
     *
     * 順序：先撤銷排隊任務 → 在 renderExecutor 上同步關閉 native session →
     * shutdown executor。clearCaches() 已把關閉動作排到 executor，這裡補上
     * shutdown，確保該執行緒最終結束、不會每卷洩漏一條。
     */
    fun shutdown() {
        // R9.9-C: ExecutorService.shutdown() is idempotent by contract; make our
        // composite shutdown idempotent too. A second call otherwise re-runs
        // clearCaches(), which submits to an already-shutdown executor and throws
        // RejectedExecutionException (confirmed by 30-cycle instrumentation).
        if (!shutdownStarted.compareAndSet(false, true)) return
        cancel()
        clearCaches()
        renderExecutor.shutdown()
    }

    private val shutdownStarted = AtomicBoolean(false)

    /** True once shutdown() has begun (executor no longer accepts new work). */
    fun isShutdown(): Boolean = renderExecutor.isShutdown

    /** Block until the render executor has terminated; for lifecycle verification. */
    fun awaitTermination(timeoutMs: Long): Boolean =
        renderExecutor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)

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
            releaseCachedRaw()
        }
    }

    fun cacheStats(): String {
        val size = synchronized(this) { sourceCache.size }
        return "source_cache=$size/$MAX_SOURCE_CACHE_ENTRIES, " +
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
        val submitNanos = System.nanoTime()
        val requestId = requestCounter.incrementAndGet()
        currentTask?.cancel(true)
        val task = renderExecutor.submit task@{
            val t0 = System.currentTimeMillis()
            val isCancelled = { Thread.currentThread().isInterrupted || requestId != requestCounter.get() }
            var success = false
            var usedEngine = recipe.engineType
            var errorMsg: String? = null
            var usedTier = if (recipe.engineType == EngineType.SPECTRAL) {
                RenderTier.SPECTRAL_FULL
            } else {
                RenderTier.FAST
            }
            // R9.8-C4-02：記憶體准入若拒絕，記下原因供 trace 使用。
            // 降級本身已由 usedTier/usedEngine 傳給呼叫端；這裡補「為什麼」，
            // 否則事後只看到 FAST，不知緣由。
            var exportAdmissionReason: String? = null
            // D1: 若請求 SPECTRAL 但實際退回 FAST，記下具體原因（token 無空白）。
            var fallbackReason: String? = null
            // RAW 匯出：解碼前准入＋一次載入供 SPECTRAL/FAST 重用（不重載、不配置全尺寸 IntArray）。
            var rawExportRetained: RawLinearInput? = null
            var rawAdmissionReason: String? = null

            val operationId = "export-$submitNanos"
            val thermal = if (PerfLog.enabled) DeviceMemoryProbe.snapshot(null).thermalStatus else null
            val coldWarm = if (hasRenderedOnce) "warm" else "cold"
            var traceResolution = "unknown"
            fun exportCtx() = traceContext(
                operationId, sourceFile.absolutePath, recipe, usedEngine, usedTier,
                traceResolution, "source_cache_bypass", coldWarm, thermal
            )
            fun appendError(extra: String) {
                errorMsg = errorMsg?.takeIf { it.isNotBlank() }?.let { "$it; $extra" } ?: extra
            }
            if (PerfLog.enabled) {
                PerfLog.markStage("queue_wait", exportCtx(), (System.nanoTime() - submitNanos) / 1_000_000L)
            }
            if (isCancelled()) {
                postMain {
                    if (requestId == requestCounter.get()) {
                        onComplete(false, usedEngine, 0L, "CANCELLED", usedTier)
                    }
                }
                return@task
            }

            // r2 P0 / R9.9-G0：依 requested engine 分流預檢。
            // SPECTRAL 只驗 native profile/資產存在且支援（filmStrength 為 FAST-only，允許 0，
            // 不被 FAST matrix/identity 擋）；FAST（含 SPECTRAL 退回）才跑矩陣/強度檢查。
            val requestedEngine = recipe.engineType
            var preflightFailed = false
            if (requestedEngine == EngineType.SPECTRAL) {
                val spectralPreflight = FilmExportPreflight.evaluateForEngine(
                    EngineType.SPECTRAL, recipe.filmProfileId, recipe.filmStrength
                )
                if (!spectralPreflight.allowed) {
                    preflightFailed = true
                    val reason = spectralPreflight.failureReason ?: "NATIVE_PROFILE_UNAVAILABLE"
                    fallbackReason = reason
                    errorMsg = reason
                    stats.lastApplyStatus = spectralPreflight.applyStatus ?: FilmApplyStatus.FAILED
                    stats.lastApplyReason = spectralPreflight.failureReason
                }
            }
            if (requestedEngine == EngineType.SPECTRAL && !preflightFailed) {
                val backendRoute = ExportBackendRoutePolicy.decide(
                    nativeEngineStatus = SpectralEngine.nativeEngineLoadedStatus,
                    vulkanAvailable = SpectralEngine.isVulkanAvailable,
                    sessionPolicyAllowsFull = policy().canUseSpectral,
                    sessionPolicyReason = policy().spectralUnavailableReason
                )
                if (backendRoute.backend == ExportBackend.SPECTRAL_FULL) {
                    try {
                        // 完整品質輸出走原始解析度，但受裝置像素預算限制（R8-F06）。
                        // B1-RAW-LINEAR: DNG 由 LibRaw 線性解碼（ProPhoto linear），不經 BitmapFactory。
                        var decodedExport: ExportDecodeResult? = null
                        var rawExport: RawLinearInput? = null
                        stageTimed("decode", { exportCtx() }) {
                            if (sourceFile.extension.equals("dng", ignoreCase = true)) {
                                val geom = RawAdmissionPolicy.readGeometry(sourceFile)
                                if (geom == null) {
                                    rawAdmissionReason = RawAdmissionPolicy.REASON_METADATA_UNAVAILABLE
                                    fallbackReason = rawAdmissionReason
                                } else {
                                    val decision = RawAdmissionPolicy.decide(
                                        width = geom.width,
                                        height = geom.height,
                                        ceilingBytes = MemoryBudgetController.effectiveCeilingBytes(),
                                        cancelled = Thread.currentThread().isInterrupted,
                                        reservedBytes = RawAdmissionPolicy.RawReservation.currentBytes()
                                    )
                                    if (!decision.admitted) {
                                        rawAdmissionReason = decision.reason
                                        fallbackReason = decision.reason
                                        logWarn(
                                            "匯出 RAW 解碼前准入拒絕: ${decision.reason} ${geom.width}x${geom.height} " +
                                                "est=${decision.estimatedBytes}B ceiling=${MemoryBudgetController.effectiveCeilingBytes()}B"
                                        )
                                    } else {
                                        val lease = reserveRawLease(geom, owner = "export_raw")
                                        if (lease == null) {
                                            rawAdmissionReason =
                                                "${RawAdmissionPolicy.REASON_RESERVATION_DENIED}:OVER_CEILING_${MemoryBudgetController.effectiveCeilingBytes()}"
                                            fallbackReason = rawAdmissionReason
                                        } else {
                                            rawExport = RawLinearInput.loadNative(sourceFile, lease, geom)
                                            if (rawExport == null) {
                                                rawAdmissionReason = if (Thread.currentThread().isInterrupted) {
                                                    RawAdmissionPolicy.REASON_CANCELLED
                                                } else {
                                                    RawAdmissionPolicy.REASON_LOAD_FAILED
                                                }
                                                fallbackReason = rawAdmissionReason
                                            } else {
                                                rawExportRetained = rawExport
                                            }
                                        }
                                    }
                                }
                            } else {
                                val decoded = decodeForExport(sourceFile)
                                decodedExport = decoded
                                stats.lastExportSizeStatus = if (decoded.downsampled) ExportSizeStatus.DEGRADED else ExportSizeStatus.FULL
                                stats.lastExportSize = "${decoded.sourceWidth}x${decoded.sourceHeight}->${decoded.outputWidth}x${decoded.outputHeight}" +
                                    (decoded.reason?.let { ":$it" } ?: "")
                                if (decoded.downsampled) {
                                    appendError(
                                        "DEGRADED_SIZE:${decoded.outputWidth}x${decoded.outputHeight} " +
                                            "(source ${decoded.sourceWidth}x${decoded.sourceHeight}, ${decoded.reason})"
                                    )
                                    fallbackReason = "EXPORT_SIZE_DEGRADED:${decoded.outputWidth}x${decoded.outputHeight}"
                                }
                            }
                        }
                        val raw = rawExport
                        val bitmap = decodedExport?.bitmap
                        if (raw != null && stats.lastExportSizeStatus == null) {
                            stats.lastExportSizeStatus = ExportSizeStatus.FULL
                            stats.lastExportSize = "${raw.width}x${raw.height}"
                        }
                        if (decodedExport?.downsampled == true) {
                            // 來源已降採樣：不得宣稱 SPECTRAL_FULL。
                            usedTier = RenderTier.FAST
                        }
                        traceResolution = when {
                            bitmap != null -> "${bitmap.width}x${bitmap.height}"
                            raw != null -> "${raw.width}x${raw.height}"
                            else -> "unknown"
                        }
                        try {
                        if (raw != null || bitmap != null) {
                            // R9.8-C4-02 (V13)：開原生會話前先問記憶體。
                            // V15-P1-01：用持久 session 的真實狀態，而非硬編碼 false。
                            val session = persistentSession
                            val existingSessionActive = session != null && !session.isClosed
                            val sourceWidth = bitmap?.width ?: raw!!.width
                            val sourceHeight = bitmap?.height ?: raw!!.height
                            val exportAdmission = ExportSessionPolicy.decide(
                                width = sourceWidth,
                                height = sourceHeight,
                                budgetAllows = { bytes ->
                                    MemoryBudgetController.canAllocateNativeBuffer(bytes)
                                },
                                ceilingBytes = MemoryBudgetController.effectiveCeilingBytes(),
                                engineAvailable = SpectralEngine.isVulkanAvailable,
                                existingSessionActive = existingSessionActive
                            )
                            val fullSession = stageMeasured("spectral_setup", { exportCtx() }) {
                                val opened = when (exportAdmission) {
                                    is ExportSessionPolicy.Verdict.ProceedFull ->
                                        if (raw != null) {
                                            raw.directByteBuffer?.let {
                                                SpectralEngine.openSessionFromLinear(it, raw.width, raw.height)
                                            }
                                        } else {
                                            SpectralEngine.openSession(bitmap!!)
                                        }
                                    is ExportSessionPolicy.Verdict.UseFast -> {
                                        val note = ExportSessionPolicy.degradationNote(exportAdmission)
                                        Log.w(
                                            TAG,
                                            "匯出記憶體准入拒絕，改走 FAST: $note " +
                                                "(${sourceWidth}x${sourceHeight})"
                                        )
                                        exportAdmissionReason = note
                                        fallbackReason = "EXPORT_ADMISSION:" + (note?.replace(' ', '_') ?: "UNKNOWN")
                                        null
                                    }
                                }
                                opened?.also { session ->
                                    session.applyRecipe(recipe)
                                    // U03b：分帶執行由 render policy 決定（非使用者輸入）。
                                    // 真機 bit-identical parity 證據尚未取得（DEVICE_PENDING）→
                                    // parityVerified=false → OFF，不送任何 delta，舊路徑不變。
                                    val striped = StripedExecutionPolicy.decide(
                                        tier = RenderTier.SPECTRAL_FULL,
                                        width = sourceWidth,
                                        height = sourceHeight,
                                        budgetBytes = MemoryBudgetController.effectiveCeilingBytes(),
                                        parityVerified = false
                                    )
                                    if (session.applyStripedExecution(striped)) {
                                        Log.i(
                                            TAG,
                                            "striped executor policy: budget=${striped.stripBudgetBytes} " +
                                                "reason=${striped.reason} ($sourceWidth x $sourceHeight)"
                                        )
                                    }
                                }
                            }
                            if (fullSession != null) {
                                var nativeTemp: File? = null
                                var nativeWidth = 0
                                var nativeHeight = 0
                                try {
                                    fullSession.use { s ->
                                        if (isCancelled()) {
                                            errorMsg = "CANCELLED"
                                            return@use
                                        }
                                        val temp = ExportAtomicWriter.createTempFile(outputFile)
                                        if (temp == null) {
                                            errorMsg = "TEMP_CREATE_FAILED"
                                            return@use
                                        }
                                        nativeTemp = temp
                                        var exportStats: IntArray? = null
                                        stageTimed("encode", { exportCtx() }) {
                                            exportStats = s.exportJpeg(temp, quality = 95, tier = "full")
                                        }
                                        val statsArr = exportStats
                                        if (statsArr == null || statsArr.size < 4) {
                                            errorMsg = "Native exportJpeg 輸出失敗"
                                            return@use
                                        }
                                        if (!temp.exists() || temp.length() <= 0L) {
                                            errorMsg = "Native exportJpeg 輸出檔長度為 0"
                                            return@use
                                        }
                                        nativeWidth = statsArr[0]
                                        nativeHeight = statsArr[1]
                                    }
                                    val temp = nativeTemp
                                    if (errorMsg == null && temp != null) {
                                        val outcome = ExportAtomicWriter.commitExistingTemp(
                                            target = outputFile,
                                            temp = temp,
                                            expectedWidth = nativeWidth,
                                            expectedHeight = nativeHeight,
                                            cancelled = isCancelled,
                                            postProcess = { f -> attachExportExif(sourceFile, f) },
                                            validate = { f -> validateExportJpeg(f, nativeWidth, nativeHeight) }
                                        )
                                        if (outcome.committed) {
                                            success = true
                                            stats.lastApplyStatus = FilmApplyStatus.APPLIED
                                            stats.lastApplyReason = null
                                            Log.i(
                                                TAG,
                                                "Native 4:4:4 JPEG 輸出成功: ${outputFile.name} " +
                                                    "(${nativeWidth}x${nativeHeight})"
                                            )
                                        } else {
                                            appendError("Native 匯出提交失敗: ${outcome.error}")
                                        }
                                    }
                                } finally {
                                    if (!success) {
                                        nativeTemp?.let { t -> if (t.exists()) t.delete() }
                                    }
                                }
                            } else {
                                errorMsg = "SpectralEngine.openSession 失敗 (full tier)"
                            }
                        } else {
                            errorMsg = if (sourceFile.extension.equals("dng", ignoreCase = true)) {
                                if (rawAdmissionReason != null) {
                                    "RAW 解碼前准入拒絕（保留原檔）: $rawAdmissionReason"
                                } else {
                                    "RAW 解碼失敗（LibRaw 原生入口不可用或檔案損毀）: ${sourceFile.name}"
                                }
                            } else {
                                "無法解碼來源檔案: ${sourceFile.name}"
                            }
                        }
                        } finally {
                            // rawExportRetained 保留給 FAST 退路重用；函式尾端統一釋放。
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "SPECTRAL 原生導出失敗: ${t.message}", t)
                        errorMsg = "SPECTRAL 導出異常: ${t.message}"
                        fallbackReason = "SPECTRAL_EXPORT_EXCEPTION:" +
                            (t.message ?: t.javaClass.simpleName).replace(' ', '_')
                    }
                } else {
                    fallbackReason = backendRoute.fallbackReason ?: "SPECTRAL_UNAVAILABLE"
                    errorMsg = "SPECTRAL FULL 不可用（明示 FAST fallback）: $fallbackReason"
                }
            }

            // FAST 模式或 SPECTRAL 退回路徑
            if (!success && !preflightFailed) {
                if (recipe.engineType == EngineType.SPECTRAL && fallbackReason == null) {
                    fallbackReason = "SPECTRAL_EXPORT_FAILED:" +
                        (errorMsg ?: "unknown").replace(' ', '_')
                }
                val fastT0 = if (PerfLog.enabled) System.nanoTime() else 0L
                try {
                    usedEngine = EngineType.FAST
                    usedTier = RenderTier.FAST
                    if (isCancelled()) throw IllegalStateException("CANCELLED")
                    val fastPreflight = FilmExportPreflight.evaluateForEngine(
                        EngineType.FAST, recipe.filmProfileId, recipe.filmStrength
                    )
                    if (!fastPreflight.allowed) {
                        throw ExportPreflightException(
                            fastPreflight.failureReason ?: "FILM_PRESET_UNAVAILABLE",
                            fastPreflight.applyStatus
                        )
                    }
                    val preset = fastPreflight.preset
                        ?: FilmPresetResolver.resolve(recipe.filmProfileId).preset
                        ?: throw ExportPreflightException("FILM_PRESET_UNAVAILABLE", FilmApplyStatus.FAILED)
                    val isDng = sourceFile.extension.equals("dng", ignoreCase = true)
                    var rawFastPixels: RawFastPixels? = null
                    var decodedPixels: ExportPixelDecode? = null
                    if (isDng) {
                        // 重用 SPECTRAL 階段已載入的 RAW；若之前未載入（Vulkan 不可用 / 准入拒絕）
                        // 先做同樣的幾何＋預算准入，拒絕就明確失敗保留原檔，不重載全尺寸 RAW。
                        val raw = rawExportRetained ?: run {
                            if (rawAdmissionReason != null) {
                                throw IllegalStateException("RAW 記憶體准入拒絕（保留原檔，不重載）: $rawAdmissionReason")
                            }
                            val geom = RawAdmissionPolicy.readGeometry(sourceFile)
                                ?: throw IllegalStateException("RAW 幾何讀取失敗（保留原檔）: ${RawAdmissionPolicy.REASON_METADATA_UNAVAILABLE}")
                            val decision = RawAdmissionPolicy.decide(
                                width = geom.width,
                                height = geom.height,
                                ceilingBytes = MemoryBudgetController.effectiveCeilingBytes(),
                                cancelled = Thread.currentThread().isInterrupted,
                                reservedBytes = RawAdmissionPolicy.RawReservation.currentBytes()
                            )
                            if (!decision.admitted) {
                                throw IllegalStateException("RAW 記憶體准入拒絕（保留原檔，不重載）: ${decision.reason}")
                            }
                            val lease = reserveRawLease(geom, owner = "fast_raw")
                                ?: throw IllegalStateException(
                                    "RAW 記憶體准入拒絕（保留原檔，不重載）: " +
                                        "${RawAdmissionPolicy.REASON_RESERVATION_DENIED}:OVER_CEILING_${MemoryBudgetController.effectiveCeilingBytes()}"
                                )
                            val loaded = RawLinearInput.loadNative(sourceFile, lease, geom)
                                ?: throw IllegalStateException("RAW 無法解碼: ${sourceFile.name}")
                            rawExportRetained = loaded
                            loaded
                        }
                        try {
                            // R11 B-2：原始尺寸 + 匯出預算 + 既有 RAW lease；不以預覽長邊上限冒充 FULL。
                            val p = policy()
                            val heapSample = MemoryBudgetController.computeSafeInSampleSize(
                                raw.width, raw.height, maxOf(raw.width, raw.height)
                            )
                            val fits: ((Int, Int) -> Boolean)? = if (
                                SpectralEngine.isVulkanAvailable && p.canUseSpectral
                            ) {
                                { w, h -> p.fitsStorageBuffer(w, h) }
                            } else {
                                null
                            }
                            val plan = raw.planFastExport(
                                maxPixels = p.exportMaxPixels,
                                heapSample = heapSample,
                                fitsStorageBuffer = fits
                            )
                            val converted = raw.toFastFallbackPixelsForExport(plan)
                            rawFastPixels = converted
                            if (converted.status == ExportSizeStatus.REJECTED || converted.pixels == null) {
                                stats.lastExportSizeStatus = ExportSizeStatus.REJECTED
                                stats.lastExportSize = plan.describe()
                                throw IllegalStateException(
                                    "RAW 匯出尺寸拒絕（保留原檔）: ${converted.reason ?: plan.reason}"
                                )
                            }
                            stats.lastExportSizeStatus = converted.status
                            stats.lastExportSize = "${converted.sourceWidth}x${converted.sourceHeight}->" +
                                "${converted.width}x${converted.height}" +
                                (converted.reason?.let { ":$it" } ?: "")
                            traceResolution = "${converted.width}x${converted.height}"
                            if (converted.downsampled) {
                                appendError(
                                    "DEGRADED_SIZE:${converted.width}x${converted.height} " +
                                        "(source ${converted.sourceWidth}x${converted.sourceHeight}, ${converted.reason})"
                                )
                                fallbackReason = ((fallbackReason?.let { "$it;" } ?: "") +
                                    "EXPORT_SIZE_DEGRADED:${converted.width}x${converted.height}")
                            }
                        } finally {
                            RawLinearInput.releaseAll(raw)
                            if (rawExportRetained === raw) rawExportRetained = null
                        }
                    } else {
                        val decoded = decodeExportPixels(sourceFile)
                        decodedPixels = decoded
                        if (decoded.pixels == null) {
                            throw IllegalStateException(
                                "無法讀取原始影像檔案: ${decoded.reason ?: "DECODE_FAILED"}"
                            )
                        }
                        stats.lastExportSizeStatus = if (decoded.downsampled) {
                            ExportSizeStatus.DEGRADED
                        } else {
                            ExportSizeStatus.FULL
                        }
                        stats.lastExportSize = "${decoded.sourceWidth}x${decoded.sourceHeight}->" +
                            "${decoded.width}x${decoded.height}" +
                            (decoded.reason?.let { ":$it" } ?: "")
                        traceResolution = "${decoded.width}x${decoded.height}"
                        if (decoded.downsampled) {
                            appendError(
                                "DEGRADED_SIZE:${decoded.width}x${decoded.height} " +
                                    "(source ${decoded.sourceWidth}x${decoded.sourceHeight}, ${decoded.reason})"
                            )
                            fallbackReason = ((fallbackReason?.let { "$it;" } ?: "") +
                                "EXPORT_SIZE_DEGRADED:${decoded.width}x${decoded.height}")
                        }
                    }

                    if (isCancelled()) throw IllegalStateException("CANCELLED")

                    val sourceWidth: Int
                    val sourceHeight: Int
                    val sourcePixels: IntArray
                    if (isDng) {
                        val converted = rawFastPixels
                            ?: throw IllegalStateException("RAW FAST 像素結果為空")
                        sourceWidth = converted.width
                        sourceHeight = converted.height
                        sourcePixels = converted.pixels
                            ?: throw IllegalStateException("RAW FAST 像素轉換失敗")
                    } else {
                        val decoded = decodedPixels
                            ?: throw IllegalStateException("無法讀取原始影像檔案")
                        sourceWidth = decoded.width
                        sourceHeight = decoded.height
                        sourcePixels = decoded.pixels
                            ?: throw IllegalStateException("無法讀取原始影像檔案: ${decoded.reason ?: "DECODE_FAILED"}")
                    }
                    // G0：正式 FAST 呼叫鏈直接走 FastExportFileRenderer.render，
                    // 不再由 RenderCoordinator 直接 FastFilmProcessor.process 繞過。
                    // render 內部共用 FastFilmProcessor.process(...) 像素矩陣與
                    // FastExportFileRenderer.writeProcessed(...)（ExportAtomicWriter.writeAtomically(
                    // 編碼 Boolean、尺寸/EXIF、原子提交）邊界。
                    val fastResult = FastExportFileRenderer.render(
                        pixels = sourcePixels,
                        width = sourceWidth,
                        height = sourceHeight,
                        preset = preset,
                        customStrength = recipe.filmStrength,
                        outputFile = outputFile,
                        cancelled = isCancelled,
                        postProcess = { temp -> postProcessExport(sourceFile, temp) },
                        validate = { f -> validateExportOutput(f, sourceWidth, sourceHeight) },
                        encode = { px, w, h, temp -> encodeExportJpeg(px, w, h, temp) }
                    )
                    stats.lastApplyStatus = fastResult.status
                    stats.lastApplyReason = fastResult.reason
                    when (fastResult.status) {
                        FilmApplyStatus.APPLIED -> {
                            if (fastResult.success) {
                                success = true
                                if (PerfLog.enabled) {
                                    PerfLog.markStage(
                                        "encode", exportCtx(), (System.nanoTime() - fastT0) / 1_000_000L,
                                        RenderBenchmarkFixture.SampleState.MEASURED, "fast_fallback"
                                    )
                                }
                            } else {
                                appendError("FAST 輸出失敗（未提交）: ${fastResult.reason}")
                            }
                        }
                        FilmApplyStatus.IDENTITY -> {
                            appendError("IDENTITY:${fastResult.reason ?: "IDENTITY"}")
                            fallbackReason = ((fallbackReason?.let { "$it;" } ?: "") +
                                "FILM_IDENTITY:${fastResult.reason ?: "IDENTITY"}")
                        }
                        FilmApplyStatus.FAILED -> {
                            if (fastResult.writeOutcome != null) {
                                appendError("FAST 輸出失敗（未提交）: ${fastResult.reason}")
                            } else {
                                appendError("ORIGINAL:${fastResult.reason ?: "RENDER_FAILED"}")
                                fallbackReason = ((fallbackReason?.let { "$it;" } ?: "") +
                                    "FILM_RENDER_FAILED:${fastResult.reason ?: "UNKNOWN"}")
                            }
                        }
                    }
                } catch (pre: ExportPreflightException) {
                    errorMsg = pre.failureReason
                    fallbackReason = if (recipe.engineType == EngineType.SPECTRAL) {
                        ((fallbackReason?.let { "$it;" } ?: "") + pre.failureReason)
                    } else {
                        pre.failureReason
                    }
                    stats.lastApplyStatus = pre.status ?: FilmApplyStatus.FAILED
                    stats.lastApplyReason = pre.failureReason
                    if (PerfLog.enabled) {
                        PerfLog.markStage(
                            "encode", exportCtx(), (System.nanoTime() - fastT0) / 1_000_000L,
                            RenderBenchmarkFixture.SampleState.FAILED, "fast_fallback"
                        )
                    }
                } catch (t: Throwable) {
                    logError("FAST 輸出亦發生錯誤: ${t.message}", t)
                    val msg = t.message ?: t.javaClass.simpleName
                    when {
                        msg.contains("ORIGINAL:") || msg.contains("IDENTITY:") ||
                            msg == "CANCELLED" -> appendError(msg)
                        else -> appendError("FAST 輸出錯誤: $msg")
                    }
                    if (PerfLog.enabled) {
                        PerfLog.markStage(
                            "encode", exportCtx(), (System.nanoTime() - fastT0) / 1_000_000L,
                            RenderBenchmarkFixture.SampleState.FAILED, "fast_fallback"
                        )
                    }
                }
            }
            rawExportRetained?.let { RawLinearInput.releaseAll(it) }
            rawExportRetained = null

            // r10 B-3：匯出成片 EXIF 白名單（方向固定 1，像素已轉正）已在原子提交前
            // 由 postProcess 套用；不在提交後重寫，避免破壞原子性與重複 I/O。

            // R9.8-C4-01: 匯出結束後把用不到的裝置記憶體還回去。
            //
            // 匯出是這個 App 唯一會把整個 arena 撐到最大的地方（Full tier，
            // 12MP 就要 96MB），而使用者匯出完通常就離開畫面了。等到
            // spk_engine_destroy 才清等於整段使用期間都握著它。
            //
            // 決策交給 NativePoolTrimPolicy：此刻這個協調器自己沒有開著的
            // session（session 在上面的 try/finally 裡已經關掉），所以
            // NORMAL 壓力下就是 IDLE_AFTER_USE。若系統已經在報壓力，
            // 政策會給 0（全清）或 32MB（留一份）。
            val trimDecision = NativePoolTrimPolicy.decide(
                pressure = if (MemoryBudgetController.isOomTighteningActive()) {
                    NativePoolTrimPolicy.Pressure.WARN
                } else {
                    NativePoolTrimPolicy.Pressure.NORMAL
                },
                activeSessions = 0,
                activeQueries = 0
            )
            val trimmedBytes = when (trimDecision) {
                is NativePoolTrimPolicy.Decision.Trim ->
                    SpectralEngine.trimIdleMemory(trimDecision.keepBytes)
                is NativePoolTrimPolicy.Decision.Skip -> {
                    try {
                        Log.d(TAG, "跳過池回收: ${trimDecision.reason}")
                    } catch (_: Throwable) {
                    }
                    0L
                }
            }

            val elapsed = System.currentTimeMillis() - t0
            val exportRoute = if (success && usedEngine == EngineType.SPECTRAL) {
                RenderRoute.FULL_FILM_RENDER
            } else {
                RenderRoute.FAST
            }
            stats.lastRenderMs = elapsed
            stats.lastRoute = exportRoute
            stats.lastEngine = usedEngine
            stats.lastTier = usedTier
            stats.lastFallbackReason = fallbackReason
            if (isCancelled() && success) {
                // 取消發生在提交後的最後窗口：不宣稱成功（已提交檔案不動）。
                success = false
                appendError("CANCELLED")
            }
            if (PerfLog.enabled) {
                val fb = fallbackReason?.replace(' ', '_') ?: "NONE"
                val ctx = exportCtx()
                PerfLog.mark("bench_encode", "${elapsed}ms total")
                val totalState = if (success) {
                    RenderBenchmarkFixture.SampleState.MEASURED
                } else {
                    RenderBenchmarkFixture.SampleState.FAILED
                }
                PerfLog.mark(
                    "bench_total",
                    "${elapsed}ms tier=${usedTier.name} engine=${usedEngine.name} " +
                        "route=${exportRoute.name} fallback=$fb success=$success " +
                        ctx.tokens(includeEngineTier = false) + " state=${totalState.name}" +
                        (exportAdmissionReason?.let { " admission=$it" } ?: "") +
                        (if (trimmedBytes > 0L) " trimmed=${trimmedBytes}B" else "")
                )
            }
            postMain {
                // 已取消或被新請求取代時不得回呼：否則舊回呼會清掉新請求的 busy/
                // 狀態，讓較新的匯出被舊結果覆寫。
                if (requestId == requestCounter.get()) {
                    onComplete(success, usedEngine, elapsed, errorMsg, usedTier)
                }
            }
        }
        currentTask = task
    }
}
