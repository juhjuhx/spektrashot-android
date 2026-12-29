package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.graphics.Matrix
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
 */
object LiveFilmPreview {
    const val PREVIEW_MAX_LONG_EDGE = 640
    const val MODE_LIVE_MATRIX = "LIVE_MATRIX_PREVIEW"
    const val MODE_NATIVE_ONLY = "NATIVE_PREVIEW_ONLY"
    const val LIVE_LABEL = "即時底片預覽"
    const val HIGH_QUALITY_LABEL = "完整光譜高品質（成片）"
    const val UNAVAILABLE_LABEL = "原生預覽（無即時底片效果）"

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
     */
    fun plan(engine: EngineType, liveActive: Boolean): Plan {
        if (!liveActive) {
            return Plan(
                liveEffectSupported = false,
                mode = MODE_NATIVE_ONLY,
                previewLabel = UNAVAILABLE_LABEL,
                exportLabel = if (engine == EngineType.SPECTRAL) HIGH_QUALITY_LABEL else "FAST 成片",
                note = "此裝置未提供可用的即時分析影格流；取景器維持 CameraX 原生預覽。"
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

    fun badgeLabel(engine: EngineType, liveActive: Boolean): String = plan(engine, liveActive).previewLabel

    fun scaleToMaxEdge(source: Bitmap, maxLongEdge: Int): Bitmap {
        val longEdge = max(source.width, source.height)
        if (maxLongEdge <= 0 || longEdge <= maxLongEdge) return source
        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val w = max(1, (source.width * scale).roundToInt())
        val h = max(1, (source.height * scale).roundToInt())
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    /**
     * 把一幀相機緩衝（感測器方向）轉正成顯示方向，縮到預覽用長邊，再套用底片色彩矩陣。
     *
     * 回傳的 Bitmap 一定與 `source` 是不同物件（或 null，代表無法安全產出新影格）；
     * `source` 不會被修改，也不會被本函式回收，呼叫端可安全回收 `source`。
     */
    fun renderFrame(
        source: Bitmap,
        preset: FilmPreset,
        strength: Float,
        rotationDegrees: Int,
        maxLongEdge: Int = PREVIEW_MAX_LONG_EDGE
    ): Bitmap? {
        var current = source
        var owned: Bitmap? = null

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
        val graded = GlesFilmRenderer.applyFilm(current, preset, strength)
        val result = if (graded === current) {
            // applyFilm 在失敗路徑回傳輸入本身；呼叫端需要自有 bitmap。
            try {
                current.copy(Bitmap.Config.ARGB_8888, true)
            } catch (_: Throwable) {
                null
            }
        } else {
            graded
        }
        if (result == null) {
            // 無法取得與輸入分離的 bitmap：回收自己建立的中介影格，回傳 null，
            // 由呼叫端回收 source（絕不把 source 當成輸出交出去）。
            if (owned != null && !owned.isRecycled) owned.recycle()
            return null
        }
        if (owned != null && owned !== result && !owned.isRecycled) owned.recycle()
        return result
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
 * 有界即時預覽管線：CameraX analyzer → 最新一格閘門 → 單執行緒矩陣轉換 → 回呼。
 *
 * 任何時刻最多一個排程中的工作與一格待處理影格；被丟棄的影格立即 recycle。
 * 呼叫 [close] 之後不再輸出任何影格，且釋放待處理影格與執行緒。
 */
class LiveFilmPreviewPipeline(
    private val maxLongEdge: Int = LiveFilmPreview.PREVIEW_MAX_LONG_EDGE,
    private val executor: Executor = defaultExecutor(),
    private val onFrame: (Bitmap) -> Unit
) {
    private data class Request(
        val bitmap: Bitmap,
        val rotationDegrees: Int,
        val preset: FilmPreset,
        val strength: Float
    )

    private val gate = LatestFrameGate<Request>()
    private val closed = AtomicBoolean(false)

    /** 提交一幀。所有權轉移給本管線：被丟棄或處理後會 recycle。 */
    fun submit(bitmap: Bitmap, rotationDegrees: Int, preset: FilmPreset, strength: Float) {
        if (closed.get()) {
            if (!bitmap.isRecycled) bitmap.recycle()
            return
        }
        val replaced = gate.offer(Request(bitmap, rotationDegrees, preset, strength))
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

    private fun drain() {
        try {
            while (!closed.get()) {
                val req = gate.poll() ?: break
                val out = try {
                    LiveFilmPreview.renderFrame(
                        req.bitmap, req.preset, req.strength, req.rotationDegrees, maxLongEdge
                    )
                } catch (_: Throwable) {
                    null
                }
                // renderFrame 保證回傳的 bitmap 與輸入是不同物件；只有輸出不是輸入本身時
                // 才回收輸入（若相同，所有權直接轉移給 onFrame，不可回收）。
                if (out !== req.bitmap && !req.bitmap.isRecycled) req.bitmap.recycle()
                if (out != null) {
                    if (closed.get()) {
                        if (!out.isRecycled) out.recycle()
                    } else {
                        onFrame(out)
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
