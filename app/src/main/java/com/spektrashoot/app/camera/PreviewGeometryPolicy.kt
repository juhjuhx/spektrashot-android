package com.spektrashoot.app.camera

/**
 * P0 急修：預覽幾何的純規則（JVM 可測）。
 *
 * 幾何只認「由公開 CameraX API 確認」的尺寸：
 *  - `BOUND_PREVIEW`：`preview.resolutionInfo.resolution`（綁定成功後立即取得）
 *  - `ANALYSIS_FRAME`：ImageAnalysis 的一幀（可能要等影格抵達；且可能被縮放）
 *
 * 每筆寫入都帶著寫入當下的 bind epoch；舊 session 的 callback（晚到的分析幀、
 * 已解除綁定的旋轉變更）不能寫進新 session。同一個 epoch 內 `BOUND_PREVIEW`
 * 優先於 `ANALYSIS_FRAME`：分析幀尺寸常被 inSampleSize 縮過，不能蓋掉真的
 * 綁定尺寸。
 */
object PreviewGeometryPolicy {

    /** 串流已起但公開 API 仍讀不到幾何尺寸時，給 UI 的降級原因。 */
    const val REASON_UNCONFIRMED = "GEOMETRY:UNCONFIRMED"

    /**
     * 幾何後到確認時，只清除暫時性的「未確認」原因；真正的 GPU／分析降級原因
     * 必須保留到重綁或使用者按重試為止。
     */
    fun clearTransientReasonOnConfirmed(reason: String?): String? =
        if (reason == REASON_UNCONFIRMED) null else reason

    enum class Source { NONE, BOUND_PREVIEW, ANALYSIS_FRAME }

    data class Geometry(
        val width: Int,
        val height: Int,
        val source: Source,
        val epoch: Long
    ) {
        val confirmed: Boolean
            get() = width > 0 && height > 0 && source != Source.NONE

        fun confirmedAt(currentEpoch: Long): Boolean = confirmed && epoch == currentEpoch
    }

    val NONE = Geometry(0, 0, Source.NONE, -1L)

    /**
     * 回傳套用一筆觀察後的幾何。忽略：非正尺寸、過期 epoch（不等於目前的 bind
     * epoch）、以及同 epoch 內要被 BOUND_PREVIEW 守住的分析幀。
     */
    fun apply(
        current: Geometry,
        width: Int,
        height: Int,
        source: Source,
        epoch: Long,
        currentBindEpoch: Long
    ): Geometry {
        if (source == Source.NONE) return current
        if (width <= 0 || height <= 0) return current
        if (epoch != currentBindEpoch) return current
        if (source == Source.ANALYSIS_FRAME &&
            current.source == Source.BOUND_PREVIEW &&
            current.epoch == epoch
        ) {
            return current
        }
        return Geometry(width, height, source, epoch)
    }
}
