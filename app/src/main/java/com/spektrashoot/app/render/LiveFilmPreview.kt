package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.graphics.Matrix
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 單幀即時預覽的型別化渲染結果（R5 C1b，回應 #61 驗收）：
 *  - [Applied]：底片色彩矩陣確實套用在這一幀（只有這種影格可以顯示 FAST 即時效果）。
 *  - [NativeOnly]：只有原生相機像素（旋轉/縮放），矩陣未套用（強度 0 或渲染失敗）。
 *  - [Failed]：無法產生自有的輸出影格；呼叫端只能丟棄，不可退回輸入 bitmap。
 */
sealed interface LiveFrameVerdict {
    data class Applied(val bitmap: Bitmap) : LiveFrameVerdict
    data class NativeOnly(val bitmap: Bitmap, val reason: String) : LiveFrameVerdict
    data class Failed(val reason: String) : LiveFrameVerdict
}

/**
 * 一幀預覽所屬的世代鍵：底片世代、相機綁定 epoch、旋轉/畫幅幾何。
 * 任一欄位變更即代表舊影格已過時，不可再交付到 UI。
 */
data class PreviewFrameKey(
    val filmGeneration: Long,
    val bindEpoch: Long,
    val rotationDegrees: Int,
    val cropToken: String
)

/**
 * C1-LIVE-PREVIEW — 同一個 CameraX session 內的即時底片效果。
 *
 * 設計約束（Issue #43 C1 工單）：
 *  - 影格來源是既有 bindToLifecycle 的 CameraX ImageAnalysis（KEEP_ONLY_LATEST、
 *    RGBA_8888、低解析度 ResolutionSelector）。不另開 Camera2、不建第二個光譜引擎。
 *  - 每一幀只在下滑時保留最新一格（[LatestFrameGate]）：被取代的舊影格立即 recycle，
 *    明確回收（frame close）在 CameraManager 的 analyzer 內以 `proxy.close()` 完成。
 *  - 預覽與 FAST 成片套用同一個 [FilmPreset.matrix]；完整光譜成片是另一個高品質
 *    輸出，UI 必須以不同標籤呈現，不能聲稱與即時預覽像素級相同。
 *  - 無可用分析影格流的裝置（或 Vulkan 不可用且引擎為 SPECTRAL 時）明示
 *    [UNAVAILABLE_LABEL]，不假裝有即時底片效果。
 *  - 只有 [LiveFrameVerdict.Applied] 的影格可以聲稱即時底片效果；[LiveFrameVerdict.NativeOnly]
 *    與 [LiveFrameVerdict.Failed] 不可讓 UI 顯示 FAST。
 */
object LiveFilmPreview {
    const val PREVIEW_MAX_LONG_EDGE = 640
    const val MODE_LIVE_MATRIX = "LIVE_MATRIX_PREVIEW"
    const val MODE_NATIVE_ONLY = "NATIVE_PREVIEW_ONLY"
    const val LIVE_LABEL = "即時底片預覽"
    const val HIGH_QUALITY_LABEL = "完整光譜高品質（成片）"
    const val UNAVAILABLE_LABEL = "原生預覽（無即時底片效果）"
    const val EXPORT_FAST_LABEL = "FAST 成片"

    data class Plan(
        val liveEffectSupported: Boolean,
        val mode: String,
        val previewLabel: String,
        val exportLabel: String,
        val note: String
    )

    /**
     * 目前引擎與影格流狀態下的誠實標示。
     *
     * @param liveActive CameraX 分析影格是否真的流入（false = 裝置不支援/未啟動）
     * @param effectApplied 最新交付的影格是否真的套用了當前底片世代（[LiveFrameVerdict.Applied]）
     */
    fun plan(engine: EngineType, liveActive: Boolean, effectApplied: Boolean): Plan {
        if (!liveActive) {
            return Plan(
                liveEffectSupported = false,
                mode = MODE_NATIVE_ONLY,
                previewLabel = UNAVAILABLE_LABEL,
                exportLabel = exportLabel(engine),
                note = "此裝置未提供可用的即時分析影格流；取景器維持 CameraX 原生預覽。"
            )
        }
        if (!effectApplied) {
            return Plan(
                liveEffectSupported = false,
                mode = MODE_NATIVE_ONLY,
                previewLabel = UNAVAILABLE_LABEL,
                exportLabel = exportLabel(engine),
                note = "已收到相機分析影格，但底片矩陣尚未套用到目前世代（或渲染失敗）；只顯示原生相機預覽，不顯示 FAST 即時效果。"
            )
        }
        return if (engine == EngineType.FAST) {
            Plan(
                liveEffectSupported = true,
                mode = MODE_LIVE_MATRIX,
                previewLabel = "$LIVE_LABEL · FAST",
                exportLabel = "FAST 成片（與預覽同矩陣）",
                note = "預覽與 FAST 成片套用同一個 preset 色彩矩陣；低解析度即時影格僅供構圖與色調參考。"
            )
        } else {
            Plan(
                liveEffectSupported = true,
                mode = MODE_LIVE_MATRIX,
                previewLabel = "$LIVE_LABEL（近似）",
                exportLabel = HIGH_QUALITY_LABEL,
                note = "預覽為即時色彩矩陣近似；成片由完整光譜引擎輸出，並非與預覽像素級相同。"
            )
        }
    }

    private fun exportLabel(engine: EngineType): String =
        if (engine == EngineType.SPECTRAL) HIGH_QUALITY_LABEL else EXPORT_FAST_LABEL

    fun badgeLabel(engine: EngineType, liveActive: Boolean, effectApplied: Boolean): String =
        plan(engine, liveActive, effectApplied).previewLabel

    /**
     * 底片世代指紋：preset、強度、引擎、底片卷與選中配方任一變更就會產生不同的鍵。
     * 舊世代的在途影格在交付前因鍵不符而被丟棄。
     */
    fun filmGeneration(
        preset: FilmPreset,
        strength: Float,
        engine: EngineType,
        rollToken: String?,
        recipeToken: String? = null
    ): Long {
        var h = 17L
        h = h * 31 + preset.id.hashCode()
        h = h * 31 + strength.toBits().toLong()
        h = h * 31 + engine.ordinal.toLong()
        h = h * 31 + (rollToken?.hashCode() ?: 0)
        h = h * 31 + (recipeToken?.hashCode() ?: 0)
        return h
    }

    enum class DeliveryDecision { ACCEPT, CLEARED, DISABLED, STALE_BIND_EPOCH, STALE_GENERATION }

    /**
     * 交付閘門的純判定：取消/停用/rebind/世代切換後，舊回呼一律不得覆蓋目前影格。
     * ViewModel 與像素測試共用此判定，避免把原圖或舊世代當成新幀成功。
     */
    fun deliveryDecision(
        deliveredKey: PreviewFrameKey,
        expectedKey: PreviewFrameKey,
        currentBindEpoch: Long,
        cleared: Boolean,
        previewEnabled: Boolean
    ): DeliveryDecision = when {
        cleared -> DeliveryDecision.CLEARED
        !previewEnabled -> DeliveryDecision.DISABLED
        deliveredKey.bindEpoch != currentBindEpoch -> DeliveryDecision.STALE_BIND_EPOCH
        deliveredKey != expectedKey -> DeliveryDecision.STALE_GENERATION
        else -> DeliveryDecision.ACCEPT
    }

    /** 幾何鍵：旋轉角度 + 前鏡 mirror + 共用 CropSpec 的來源尺寸與裁切矩形。 */
    fun cropToken(cropSpec: CropSpec?, rotationDegrees: Int): String {
        val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
        val mirror = if (cropSpec?.isMirrored == true) 1 else 0
        if (cropSpec == null || cropSpec.sourceWidth <= 0 || cropSpec.sourceHeight <= 0) {
            return "rot=$normalizedRotation;mirror=$mirror;crop=none"
        }
        val r = cropSpec.cropRect
        return "rot=$normalizedRotation;mirror=$mirror;src=${cropSpec.sourceWidth}x${cropSpec.sourceHeight};" +
            "crop=${r.left},${r.top},${r.width},${r.height}"
    }

    /** 預覽縮圖尺寸（純 JVM，供測試與 scaleToMaxEdge 共用）：長邊不超過 maxLongEdge。 */
    fun scaledDimensions(width: Int, height: Int, maxLongEdge: Int): Pair<Int, Int> {
        val longEdge = max(width, height)
        if (maxLongEdge <= 0 || longEdge <= maxLongEdge) return width to height
        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }
    fun scaleToMaxEdge(source: Bitmap, maxLongEdge: Int): Bitmap {
        val (w, h) = scaledDimensions(source.width, source.height, maxLongEdge)
        if (w == source.width && h == source.height) return source
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    /**
     * 把一幀相機緩衝（感測器方向）轉正成顯示方向，縮到預覽用長邊，再套用底片色彩矩陣，
     * 回傳型別化的 [LiveFrameVerdict]。
     *
     * 回傳的 bitmap（若有）一定與 `source` 是不同物件；`source` 不會被修改，也不會被本函式回收。
     */
    fun renderFrameVerdict(
        source: Bitmap,
        preset: FilmPreset,
        strength: Float,
        rotationDegrees: Int,
        maxLongEdge: Int = PREVIEW_MAX_LONG_EDGE
    ): LiveFrameVerdict {
        var current = source
        var owned: Bitmap? = null
        try {
            val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
            if (normalizedRotation != 0) {
                val matrix = Matrix().apply { postRotate(normalizedRotation.toFloat()) }
                val rotated = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                if (rotated !== current) {
                    owned?.recycle()
                    owned = rotated
                    current = rotated
                }
            }
            val scaled = scaleToMaxEdge(current, maxLongEdge)
            if (scaled !== current) {
                owned?.recycle()
                owned = scaled
                current = scaled
            }
            val graded = GlesFilmRenderer.applyFilmOrNull(current, preset, strength)
            if (graded != null && graded !== current) {
                if (owned != null && owned !== graded && !owned.isRecycled) owned.recycle()
                return LiveFrameVerdict.Applied(graded)
            }
            // 矩陣未套用（強度 0 或渲染失敗）：只剩原生像素。
            val ownedFrame = owned
            if (ownedFrame != null && ownedFrame === current) {
                owned = null
                return LiveFrameVerdict.NativeOnly(ownedFrame, "FILM_MATRIX_NOT_APPLIED")
            }
            val copy = try {
                current.copy(Bitmap.Config.ARGB_8888, true)
            } catch (_: Throwable) {
                null
            }
            if (owned != null && !owned.isRecycled) owned.recycle()
            return if (copy != null) {
                LiveFrameVerdict.NativeOnly(copy, "FILM_MATRIX_NOT_APPLIED")
            } else {
                LiveFrameVerdict.Failed("NATIVE_COPY_FAILED")
            }
        } catch (_: Throwable) {
            if (owned != null && !owned.isRecycled) owned.recycle()
            return LiveFrameVerdict.Failed("RENDER_EXCEPTION")
        }
    }

    /**
     * 舊版相容包裝：只回傳 bitmap（NativeOnly 也會回傳），無法安全產出時回 null。
     * 新程式碼應使用 [renderFrameVerdict] 以保留「是否真的套用效果」的資訊。
     */
    fun renderFrame(
        source: Bitmap,
        preset: FilmPreset,
        strength: Float,
        rotationDegrees: Int,
        maxLongEdge: Int = PREVIEW_MAX_LONG_EDGE
    ): Bitmap? = when (val verdict = renderFrameVerdict(source, preset, strength, rotationDegrees, maxLongEdge)) {
        is LiveFrameVerdict.Applied -> verdict.bitmap
        is LiveFrameVerdict.NativeOnly -> verdict.bitmap
        is LiveFrameVerdict.Failed -> null
    }
}

/**
 * G3 純 Kotlin analyzer 前置閘門（JVM 可測）。
 * 決策順序固定：stale → native-only → gpu-active → no-sink → throttled → convert。
 */
object LivePreviewAnalysisGate {
    const val DEFAULT_MIN_INTERVAL_MS = 66L

    enum class Decision {
        SKIP_STALE,
        SKIP_NATIVE_ONLY,
        SKIP_GPU_ACTIVE,
        SKIP_NO_SINK,
        SKIP_THROTTLED,
        CONVERT
    }

    fun decide(
        epochMatches: Boolean,
        attemptMatches: Boolean,
        stageIncludesAnalysis: Boolean,
        gpuActive: Boolean,
        sinkPresent: Boolean,
        nowMs: Long,
        lastMs: Long,
        minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS
    ): Decision = when {
        !epochMatches || !attemptMatches -> Decision.SKIP_STALE
        !stageIncludesAnalysis -> Decision.SKIP_NATIVE_ONLY
        gpuActive -> Decision.SKIP_GPU_ACTIVE
        !sinkPresent -> Decision.SKIP_NO_SINK
        lastMs >= 0L && minIntervalMs > 0L && nowMs - lastMs < minIntervalMs -> Decision.SKIP_THROTTLED
        else -> Decision.CONVERT
    }
}

/**
 * 只保留最新一格的閘門（單消費者）。
 *
 * `offer()` 回傳被取代的舊項目，呼叫端負責釋放它（影格則 recycle）。
 */
class LatestFrameGate<T : Any> {
    private val pending = AtomicReference<T?>(null)
    private val draining = AtomicBoolean(false)

    fun offer(item: T): T? = pending.getAndSet(item)

    fun tryStartDrain(): Boolean = draining.compareAndSet(false, true)

    fun poll(): T? = pending.getAndSet(null)

    fun hasPending(): Boolean = pending.get() != null

    fun finishDrain() {
        draining.set(false)
    }

    fun clear(): T? = pending.getAndSet(null)
}

/**
 * 有界 UI 交付閘門：最多 1 格待交付、最多 1 個已排程的 UI drain。
 *
 * 生產者執行緒（渲染/分析執行緒）呼叫 [offer] + [markScheduled]，
 * 只有 CAS 成功的唯一一次需要 post 到主執行緒；主執行緒 [takeLatest] 取最新，
 * 佇列不會隨主執行緒阻塞而成長（慢 UI 不會累積 bitmap）。
 */
class LiveDeliveryGate<T : Any> {
    private val pending = AtomicReference<T?>(null)
    private val scheduled = AtomicBoolean(false)

    /** 回傳被取代的項目（呼叫端負責釋放）；沒有被取代則回 null。 */
    fun offer(item: T): T? = pending.getAndSet(item)

    /** 只有目前沒有排程中的 UI drain 時回 true；呼叫端據此 post 唯一一次 drain。 */
    fun markScheduled(): Boolean = scheduled.compareAndSet(false, true)

    fun takeLatest(): T? = pending.getAndSet(null)

    fun hasPending(): Boolean = pending.get() != null

    fun finishDrain() {
        scheduled.set(false)
    }

    fun clear(): T? = pending.getAndSet(null)
}

/**
 * 有界即時預覽管線：CameraX analyzer → 最新一格閘門 → 單執行緒矩陣轉換 → 型別化回呼。
 *
 * 任何時刻最多一個排程中的工作與一格待處理影格；被丟棄的影格立即 recycle。
 * 每個請求都帶著 [PreviewFrameKey]：在渲染前與交付前都比對最新鍵，
 * 切鏡（bindEpoch）、切卷/preset（filmGeneration）、畫幅/旋轉（cropToken）
 * 變更後，舊影格一律丟棄，不會交付到 UI。
 * 呼叫 [close] 之後不再輸出任何影格，且釋放待處理影格與執行緒。
 */
class LiveFilmPreviewPipeline(
    private val maxLongEdge: Int = LiveFilmPreview.PREVIEW_MAX_LONG_EDGE,
    private val executor: Executor = defaultExecutor(),
    private val onFrame: (LiveFrameVerdict, PreviewFrameKey) -> Unit
) {
    private data class Request(
        val bitmap: Bitmap,
        val rotationDegrees: Int,
        val preset: FilmPreset,
        val strength: Float,
        val key: PreviewFrameKey
    )

    private val gate = LatestFrameGate<Request>()
    private val closed = AtomicBoolean(false)

    /** 最新提交的世代鍵；null 代表已失效（停止/rebind/切卷）。 */
    @Volatile
    private var currentKey: PreviewFrameKey? = null

    /** 最近一次在 pipeline 執行緒實際耗時，供 UI 顯示真實預覽成本。 */
    @Volatile
    var lastRenderMs: Long = 0L
        private set

    /** 最近一次判定的結果原因（NativeOnly / Failed）；Applied 清為 null。 */
    @Volatile
    var lastVerdictReason: String? = null
        private set

    /** 提交一幀。所有權轉移給本管線：被丟棄或處理後會 recycle。 */
    fun submit(
        bitmap: Bitmap,
        rotationDegrees: Int,
        preset: FilmPreset,
        strength: Float,
        key: PreviewFrameKey
    ) {
        if (closed.get()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        // 新提交的鍵立即生效：較舊世代正在渲染的影格完成後會被丟棄。
        currentKey = key
        val replaced = gate.offer(Request(bitmap, rotationDegrees, preset, strength, key))
        if (replaced != null && replaced.bitmap !== bitmap && !replaced.bitmap.isRecycled) {
            replaced.bitmap.recycle()
        }
        // close() 可能剛好在 offer 之後執行；重新檢查避免把影格留在閘門裡沒人回收。
        if (closed.get()) {
            gate.clear()?.let { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            return
        }
        if (gate.tryStartDrain()) {
            try {
                executor.execute { drain() }
            } catch (_: RejectedExecutionException) {
                // close() 已 shutdown executor：放棄這次排程並回收待處理影格。
                gate.finishDrain()
                gate.clear()?.let { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            }
        }
    }

    /** 停止/rebind/切卷：丟掉待處理影格，並讓在途的舊鍵影格在交付前失效。 */
    fun invalidate(key: PreviewFrameKey? = null) {
        currentKey = key
        gate.clear()?.let { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
    }

    private fun drain() {
        try {
            while (!closed.get()) {
                val req = gate.poll() ?: break
                val startedMs = System.currentTimeMillis()
                val verdict = if (req.key != currentKey) {
                    LiveFrameVerdict.Failed("STALE_KEY")
                } else {
                    try {
                        LiveFilmPreview.renderFrameVerdict(
                            req.bitmap, req.preset, req.strength, req.rotationDegrees, maxLongEdge
                        )
                    } catch (_: Throwable) {
                        LiveFrameVerdict.Failed("RENDER_THREW")
                    }
                }
                lastRenderMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                lastVerdictReason = when (verdict) {
                    is LiveFrameVerdict.Applied -> null
                    is LiveFrameVerdict.NativeOnly -> verdict.reason
                    is LiveFrameVerdict.Failed -> verdict.reason
                }
                when (val v = verdict) {
                    is LiveFrameVerdict.Failed -> {
                        if (!req.bitmap.isRecycled) req.bitmap.recycle()
                    }
                    is LiveFrameVerdict.Applied -> {
                        if (v.bitmap === req.bitmap || closed.get() || req.key != currentKey) {
                            // 永不由輸入頂替輸出；關閉或過時則回收。
                            if (!v.bitmap.isRecycled) v.bitmap.recycle()
                            if (v.bitmap !== req.bitmap && !req.bitmap.isRecycled) req.bitmap.recycle()
                        } else {
                            if (!req.bitmap.isRecycled) req.bitmap.recycle()
                            try {
                                onFrame(v, req.key)
                            } catch (_: Throwable) {
                                lastVerdictReason = "DELIVERY_THREW"
                                if (!v.bitmap.isRecycled) v.bitmap.recycle()
                            }
                        }
                    }
                    is LiveFrameVerdict.NativeOnly -> {
                        if (v.bitmap === req.bitmap || closed.get() || req.key != currentKey) {
                            if (!v.bitmap.isRecycled) v.bitmap.recycle()
                            if (v.bitmap !== req.bitmap && !req.bitmap.isRecycled) req.bitmap.recycle()
                        } else {
                            if (!req.bitmap.isRecycled) req.bitmap.recycle()
                            try {
                                onFrame(v, req.key)
                            } catch (_: Throwable) {
                                lastVerdictReason = "DELIVERY_THREW"
                                if (!v.bitmap.isRecycled) v.bitmap.recycle()
                            }
                        }
                    }
                }
            }
        } finally {
            gate.finishDrain()
        }
        // 關閉前一刻可能又有影格進來；避免 lost wakeup。
        if (!closed.get() && gate.hasPending() && gate.tryStartDrain()) {
            try {
                executor.execute { drain() }
            } catch (_: RejectedExecutionException) {
                gate.finishDrain()
                gate.clear()?.let { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
            }
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        currentKey = null
        gate.clear()?.let { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        (executor as? ExecutorService)?.shutdownNow()
    }

    companion object {
        private fun defaultExecutor(): Executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "spk-live-preview").apply { isDaemon = true }
            }
    }
}
