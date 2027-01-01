package com.spektrashoot.app.render

/** R11 B-2：匯出尺寸規劃結果。FULL 僅在未降採樣時成立；降級必帶原因與實際輸出尺寸。 */
enum class ExportSizeStatus {
    FULL,
    DEGRADED,
    REJECTED
}

data class ExportSizePlan(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val outputWidth: Int,
    val outputHeight: Int,
    val sampleFactor: Int,
    val status: ExportSizeStatus,
    val reason: String?,
    val budgetPixels: Long = 0L
) {
    val downsampled: Boolean get() = sampleFactor > 1 || outputWidth < sourceWidth || outputHeight < sourceHeight
    val outputPixels: Long get() = outputWidth.toLong() * outputHeight.toLong()
    fun describe(): String =
        "${sourceWidth}x${sourceHeight}->${outputWidth}x${outputHeight}(sample=$sampleFactor,status=$status" +
            (reason?.let { ",reason=$it" } ?: "") + ")"
}

/**
 * 匯出專用尺寸決策（純 JVM）。
 *
 * 不讀 previewMaxLongEdge；以原始尺寸 + 匯出像素預算（profile exportMaxPixels 與
 * 絕對上限取小） + heap 取樣 +（可選）storage buffer 上限共同決定。
 * 任何降採樣都回 [ExportSizeStatus.DEGRADED] 並明示實際尺寸與原因；無法滿足則 REJECTED。
 *
 * @param maxPixels profile 預算；<= 0 表示無 profile 上限（DeviceCapabilityProfile 語意），
 *                  但仍受 absoluteMaxPixels 約束。
 * @param absoluteMaxPixels 絕對上限；<= 0 視為無效 → REJECTED。
 * @param heapSample > 1 表示呼叫端已因 heap 壓力要求降採樣。
 * @param fitsStorageBuffer 可選 storage buffer 檢查。
 */
object ExportSizePolicy {
    const val ABSOLUTE_EXPORT_MAX_PIXELS = 200_000_000L

    fun effectiveBudget(profileMaxPixels: Long, absoluteMaxPixels: Long = ABSOLUTE_EXPORT_MAX_PIXELS): Long {
        if (absoluteMaxPixels <= 0L) return 0L
        return if (profileMaxPixels > 0L) minOf(profileMaxPixels, absoluteMaxPixels) else absoluteMaxPixels
    }

    fun plan(
        width: Int,
        height: Int,
        maxPixels: Long,
        absoluteMaxPixels: Long = ABSOLUTE_EXPORT_MAX_PIXELS,
        heapSample: Int = 1,
        fitsStorageBuffer: ((Int, Int) -> Boolean)? = null
    ): ExportSizePlan {
        if (width <= 0 || height <= 0) {
            return ExportSizePlan(width, height, 0, 0, 1, ExportSizeStatus.REJECTED, "INVALID_SOURCE_DIMENSIONS")
        }
        val sourcePixels = width.toLong() * height.toLong()
        if (sourcePixels <= 0L) {
            return ExportSizePlan(width, height, 0, 0, 1, ExportSizeStatus.REJECTED, "SOURCE_PIXELS_OVERFLOW")
        }
        val budget = effectiveBudget(maxPixels, absoluteMaxPixels)
        if (budget <= 0L) {
            return ExportSizePlan(width, height, 0, 0, 1, ExportSizeStatus.REJECTED, "INVALID_EXPORT_BUDGET")
        }

        val reasons = ArrayList<String>(3)
        var sample = 1
        val requestedHeapSample = heapSample.coerceAtLeast(1)
        if (requestedHeapSample > 1) {
            sample = requestedHeapSample
            reasons.add("HEAP_BUDGET_SAMPLE:$requestedHeapSample")
        }

        fun outW(s: Int): Int = if (s <= 1) width else ((width.toLong() + s - 1L) / s.toLong()).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        fun outH(s: Int): Int = if (s <= 1) height else ((height.toLong() + s - 1L) / s.toLong()).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        // 先套用像素預算；以 2 倍 sample 遞增直到符合或到 1x1。
        var budgetGuard = 0
        var budgetTriggered = false
        while (outW(sample).toLong() * outH(sample).toLong() > budget && budgetGuard++ < 32) {
            if (outW(sample) <= 1 && outH(sample) <= 1) break
            budgetTriggered = true
            sample = if (sample > Int.MAX_VALUE / 2) Int.MAX_VALUE else sample * 2
        }
        if (budgetTriggered) {
            val w = outW(sample)
            val h = outH(sample)
            if (w.toLong() * h.toLong() <= budget) {
                reasons.add("EXPORT_PIXEL_BUDGET:${width}x${height}->${w}x${h}<=$budget")
            }
        }
        var w = outW(sample)
        var h = outH(sample)
        if (w.toLong() * h.toLong() > budget) {
            return ExportSizePlan(
                width, height, 0, 0, sample, ExportSizeStatus.REJECTED,
                "EXPORT_PIXEL_BUDGET_UNSATISFIED:${width}x${height}>$budget", budget
            )
        }

        if (fitsStorageBuffer != null) {
            var guard = 0
            var resized = false
            while (guard++ < 16) {
                if (w <= 0 || h <= 0) break
                if (w.toLong() * h.toLong() <= ABSOLUTE_EXPORT_MAX_PIXELS && fitsStorageBuffer(w, h)) break
                resized = true
                if (w <= 1 && h <= 1) break
                sample = if (sample > Int.MAX_VALUE / 2) Int.MAX_VALUE else sample * 2
                w = outW(sample)
                h = outH(sample)
                if (w.toLong() * h.toLong() > budget) break
            }
            if (resized && w.toLong() * h.toLong() <= budget && fitsStorageBuffer(w, h)) {
                reasons.add("STORAGE_BUFFER_LIMIT:${width}x${height}->${w}x${h}")
            }
            if (w.toLong() * h.toLong() > budget) {
                return ExportSizePlan(
                    width, height, 0, 0, sample, ExportSizeStatus.REJECTED,
                    "STORAGE_BUFFER_BUDGET_UNSATISFIED:${width}x${height}>$budget", budget
                )
            }
            if (w <= 0 || h <= 0 || !fitsStorageBuffer(w, h)) {
                return ExportSizePlan(
                    width, height, 0, 0, sample, ExportSizeStatus.REJECTED,
                    "STORAGE_BUFFER_UNSATISFIED:${width}x${height}", budget
                )
            }
        }

        val down = sample > 1 || w < width || h < height
        return if (!down) {
            ExportSizePlan(width, height, width, height, 1, ExportSizeStatus.FULL, null, budget)
        } else {
            ExportSizePlan(
                sourceWidth = width,
                sourceHeight = height,
                outputWidth = w,
                outputHeight = h,
                sampleFactor = sample,
                status = ExportSizeStatus.DEGRADED,
                reason = reasons.joinToString(";") + ";SIZE=${w}x${h}",
                budgetPixels = budget
            )
        }
    }
}

/** R11 B-2：FULL 後端路由。原生庫缺失/未通過時必須明示 FAST fallback，不得宣稱 FULL。 */
enum class ExportBackend {
    SPECTRAL_FULL,
    FAST_FALLBACK
}

data class ExportBackendRoute(
    val backend: ExportBackend,
    val fallbackReason: String?
)

object ExportBackendRoutePolicy {
    fun decide(
        nativeEngineStatus: String?,
        vulkanAvailable: Boolean,
        sessionPolicyAllowsFull: Boolean,
        sessionPolicyReason: String? = null
    ): ExportBackendRoute {
        val status = nativeEngineStatus?.takeIf { it.isNotBlank() } ?: "NOT_TESTED"
        if (status != "PASS") {
            return ExportBackendRoute(
                ExportBackend.FAST_FALLBACK,
                "NATIVE_ENGINE_MISSING:NATIVE_STATUS=$status"
            )
        }
        if (!vulkanAvailable) {
            return ExportBackendRoute(ExportBackend.FAST_FALLBACK, "VULKAN_UNAVAILABLE")
        }
        if (!sessionPolicyAllowsFull) {
            val reason = (sessionPolicyReason ?: "SESSION_POLICY_DENIED")
                .replace(' ', '_')
                .replace(Regex("[^A-Za-z0-9_.:()\\-]"), "_")
            return ExportBackendRoute(ExportBackend.FAST_FALLBACK, "EXPORT_ADMISSION:$reason")
        }
        return ExportBackendRoute(ExportBackend.SPECTRAL_FULL, null)
    }
}
