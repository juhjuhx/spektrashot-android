package com.spektrashoot.app.imaging

/**
 * P1-2 — ImageDecoder 軟體解碼結果的「非 ARGB_8888 安全轉換」與記憶體准入決策。
 *
 * 背景（REVIEW_107 P1-2）：`RenderCoordinator.decodeWithImageDecoder` 過去只處理
 * `config == Bitmap.Config.HARDWARE`，其他非 ARGB_8888 的配置（`RGB_565`、
 * `RGBA_F16`、以及未來新增的配置）會被原封不動回傳給下游；下游假設 4 bytes/px
 * 的 ARGB_8888，於是像素格式與預算兩邊都不對。而且 `catch (Throwable) { null }`
 * 沒有把 OOM 記進 `MemoryBudgetController.onOutOfMemoryError`，連續 OOM 的
 * 收緊機制因此收不到訊號，也沒有 2x 降取樣重試。
 *
 * 這個 object 只做判定，不碰 Android API（連 `Bitmap.Config` 都不碰），
 * 所以每一條分支都能在純 JVM 測試裡固定。Android 端的對應由
 * `RenderCoordinator` 的 adapter 把真實 `Bitmap.Config` 映射到 [DecodedConfig]。
 */
object ImageDecodePolicy {

    /** 與 `MemoryBudgetController.computeSafeInSampleSize` 相同的取樣上限。 */
    const val MAX_SAMPLE: Int = 64

    /** ARGB_8888 每像素位元組數；下游所有預算計算都以此為基準。 */
    const val ARGB_BYTES_PER_PIXEL: Long = 4L

    /**
     * 解碼器可能回傳的配置。
     *
     * 刻意不直接用 `Bitmap.Config`：unit test 的 android.jar 是 stub，
     * `Bitmap.Config` 的靜態成員在 JVM 上不可靠，這個 enum 讓政策能在
     * 純 JVM 測試裡完整覆蓋。
     */
    enum class DecodedConfig {
        /** 下游期望的目標配置。 */
        ARGB_8888,
        /** 16-bit 色彩，沒有 alpha。 */
        RGB_565,
        /** 16-bit 浮點，每像素 8 bytes。 */
        RGBA_F16,
        /** GPU 專用配置，無法直接讀像素，必須複製。 */
        HARDWARE,
        /** 未知或未列舉的配置（含 null）。 */
        OTHER
    }

    /** 一次轉換的判定。 */
    data class ConversionPlan(
        val needsConversion: Boolean,
        val target: DecodedConfig,
        /** 給診斷訊息與 log 用；不參與邏輯判斷。 */
        val note: String
    )

    /**
     * 這個配置是否需要轉成 [DecodedConfig.ARGB_8888]。
     *
     * 除了 `ARGB_8888` 本身以外**全部**都要轉——包含 `null`（解碼器沒回報配置）
     * 與 `OTHER`。舊程式碼只轉 `HARDWARE`，其餘直接放行，這正是 P1-2 的缺陷。
     */
    fun planFor(config: DecodedConfig?): ConversionPlan = when (config) {
        DecodedConfig.ARGB_8888 -> ConversionPlan(
            needsConversion = false,
            target = DecodedConfig.ARGB_8888,
            note = "已是一致配置"
        )
        DecodedConfig.HARDWARE -> ConversionPlan(
            needsConversion = true,
            target = DecodedConfig.ARGB_8888,
            note = "HARDWARE bitmap 無法讀像素，必須複製到 ARGB_8888"
        )
        DecodedConfig.RGB_565 -> ConversionPlan(
            needsConversion = true,
            target = DecodedConfig.ARGB_8888,
            note = "RGB_565 無 alpha 且每像素 2 bytes，下游預算以 4 bytes/px 計算"
        )
        DecodedConfig.RGBA_F16 -> ConversionPlan(
            needsConversion = true,
            target = DecodedConfig.ARGB_8888,
            note = "RGBA_F16 每像素 8 bytes，超出下游預算"
        )
        DecodedConfig.OTHER, null -> ConversionPlan(
            needsConversion = true,
            target = DecodedConfig.ARGB_8888,
            note = "未知配置不得放行，一律轉成 ARGB_8888"
        )
    }

    /**
     * 轉換後 ARGB_8888 bitmap 的位元組估算。
     *
     * 任何一邊不是正數（解碼失敗、尺寸未回報）都回 0，讓准入判定拒絕
     * 而不是算出一個負數預算。
     */
    fun estimatedBytes(width: Int, height: Int): Long {
        if (width <= 0 || height <= 0) return 0L
        return width.toLong() * height.toLong() * ARGB_BYTES_PER_PIXEL
    }

    /** 下一個重試取樣（2 的冪）。已到上限時回 0，表示沒有下一次。 */
    fun nextSample(sample: Int): Int {
        if (sample < 1 || sample >= MAX_SAMPLE) return 0
        val doubled = sample * 2
        return if (doubled > MAX_SAMPLE) 0 else doubled
    }

    /** 這個取樣值還能不能再降（有下一次重試）。 */
    fun canRetry(sample: Int): Boolean = nextSample(sample) != 0

    /** 記憶體准入的判定結果。 */
    sealed class Admission {
        /** 可以配置；`needsConversion` 來自 [planFor]。 */
        data class Accept(val needsConversion: Boolean) : Admission()

        /** 預算不足，應以 [sample] 重解一次。 */
        data class Retry(val sample: Int, val reason: String) : Admission()

        /** 已到取樣上限仍不足，或尺寸不合法；不得再嘗試。 */
        data class GiveUp(val reason: String) : Admission()
    }

    /**
     * 決定這個解碼結果能不能配置、或該怎麼降級。
     *
     * `canAllocate` 由呼叫端注入，通常直接接
     * `MemoryBudgetController.canAllocateBitmap`——這裡不自己重算堆積餘裕，
     * 避免出現第二套預算數學。
     *
     * @param config 解碼器回報的配置（可為 null）
     * @param width 解碼後寬度（轉正後）
     * @param height 解碼後高度
     * @param sample 目前這次解碼用的取樣
     * @param canAllocate 位元組准入查詢
     */
    fun admit(
        config: DecodedConfig?,
        width: Int,
        height: Int,
        sample: Int,
        canAllocate: (Long) -> Boolean
    ): Admission {
        val plan = planFor(config)
        if (width <= 0 || height <= 0) {
            return Admission.GiveUp("INVALID_DIMENSIONS: ${width}x$height")
        }
        val bytes = estimatedBytes(width, height)
        if (canAllocate(bytes)) {
            return Admission.Accept(plan.needsConversion)
        }
        val next = nextSample(sample)
        if (next == 0) {
            return Admission.GiveUp(
                "MEMORY_REJECTED_AT_MAX_SAMPLE: bytes=$bytes sample=$sample（已達取樣上限）"
            )
        }
        return Admission.Retry(
            sample = next,
            reason = "MEMORY_REJECTED: bytes=$bytes sample=$sample → retry sample=$next"
        )
    }

    /**
     * 把 OOM 事件回報給呼叫端注入的 hook。
     *
     * 政策本身不持有任何全域狀態；`RenderCoordinator` 接上
     * `MemoryBudgetController.onOutOfMemoryError`，連續 OOM 的收緊才收得到訊號。
     */
    fun reportOutOfMemory(hook: (OutOfMemoryError) -> Unit, oome: OutOfMemoryError) {
        hook(oome)
    }
}
