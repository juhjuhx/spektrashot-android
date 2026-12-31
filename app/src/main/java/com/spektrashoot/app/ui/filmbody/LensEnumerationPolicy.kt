package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.R5LensRoute
import com.spektrashoot.app.camera.R5PhysicalVerdict
import com.spektrashoot.app.camera.R5Stop

/**
 * P0 急修（UI 切片）：鏡頭焦段列舉與「光學切換 vs 數位裁切」的區分。
 *
 * 規則（來自 P0 工單第 2 項）：
 *  - 只顯示**實際枚舉到**的可用焦段，不生成硬體沒有的倍率（3.7x 只在硬體
 *    支援時出現）。
 *  - 連續倍率範圍用真實 min–max（來自 `CameraUiState.zoom.minRatio/maxRatio`）。
 *  - `R5LensRoute.LogicalZoom`（同一 logical 相機內的實體子鏡頭）與
 *    `R5LensRoute.DirectExposed`（直接曝露的另一顆鏡頭）＝光學切換；
 *    `R5LensRoute.DigitalCrop` ＝數位裁切，絕不標成光學。
 *  - `R5LensRoute.Unavailable` 顯示原因、不可選。
 */
object LensEnumerationPolicy {

    enum class Kind { OPTICAL_SWITCH, DIGITAL_CROP, UNAVAILABLE }

    data class Stop(
        val id: String,
        val label: String,
        val kind: Kind,
        val ratio: Float?,
        val enabled: Boolean,
        val confirmed: Boolean,
        val pending: Boolean,
        val description: String
    )

    fun kindOf(route: R5LensRoute): Kind = when (route) {
        is R5LensRoute.DirectExposed, is R5LensRoute.LogicalZoom -> Kind.OPTICAL_SWITCH
        is R5LensRoute.DigitalCrop -> Kind.DIGITAL_CROP
        is R5LensRoute.Unavailable -> Kind.UNAVAILABLE
    }

    /**
     * 把 runtime 給的 stop 清單轉成 UI 清單。
     * 不新增 stop、不改倍率、不改可用性；只補上「光學／數位」的標籤語意。
     */
    fun stops(runtimeStops: List<R5Stop>, verdicts: Map<String, R5PhysicalVerdict>): List<Stop> =
        runtimeStops.map { stop ->
            val verdict = verdicts[stop.stableId] ?: R5PhysicalVerdict.PENDING
            val kind = kindOf(stop.route)
            Stop(
                id = stop.stableId,
                label = stop.label,
                kind = kind,
                ratio = stop.ratio,
                enabled = verdict != R5PhysicalVerdict.UNAVAILABLE,
                confirmed = verdict == R5PhysicalVerdict.CONFIRMED_PHYSICAL ||
                    verdict == R5PhysicalVerdict.DIGITAL_CROP,
                pending = verdict == R5PhysicalVerdict.PENDING,
                description = "${stop.label}：" + when (verdict) {
                    R5PhysicalVerdict.CONFIRMED_PHYSICAL -> "已確認光學鏡頭"
                    R5PhysicalVerdict.SYSTEM_SELECTED -> "系統選取（未確認實體）"
                    R5PhysicalVerdict.DIFFERENT_PHYSICAL -> "由其他實體鏡頭服務"
                    R5PhysicalVerdict.DIGITAL_CROP -> "數位裁切（非光學）"
                    R5PhysicalVerdict.UNAVAILABLE -> "目前不可用"
                    R5PhysicalVerdict.PENDING -> "等待確認"
                } + when (kind) {
                    Kind.OPTICAL_SWITCH -> " · 光學切換"
                    Kind.DIGITAL_CROP -> " · 數位裁切"
                    Kind.UNAVAILABLE -> ""
                }
            )
        }

    /**
     * 連續倍率範圍的人話。範圍無效時明說「沒有連續變焦」，而不是顯示 1.0×~1.0×。
     */
    fun zoomRangeText(min: Float, max: Float): String {
        if (!min.isFinite() || !max.isFinite() || min <= 0f || max <= min) {
            return "沒有連續變焦範圍"
        }
        return String.format(java.util.Locale.US, "%.1f×–%.1f×", min, max)
    }

    /** 目前焦段的確認文字：只報確認值，要求值另標，不混在一起。 */
    fun zoomStatusText(
        requestedRatio: Float,
        confirmedRatio: Float,
        statusName: String,
        min: Float,
        max: Float
    ): String {
        val range = zoomRangeText(min, max)
        val confirmed = String.format(java.util.Locale.US, "%.1f×", confirmedRatio)
        val suffix = when (statusName) {
            "PENDING" -> "（套用中…）"
            "FAILED" -> "（變焦異常）"
            "CONFIRMED" -> ""
            else -> "（未確認）"
        }
        val requested = String.format(java.util.Locale.US, "%.1f×", requestedRatio)
        val requestedNote = if (kotlin.math.abs(requestedRatio - confirmedRatio) > 0.05f)
            " · 要求 $requested" else ""
        return "$confirmed$suffix$requestedNote · $range"
    }

    /**
     * 是否有硬體沒有的「額外倍率」被偷偷塞進清單。
     * 3.7x 這類倍率只允許出現在真實 min–max 內、且由 runtime stop 清單給出。
     */
    fun allWithinRange(stops: List<Stop>, min: Float, max: Float): Boolean {
        val lo = min - 0.08f
        val hi = max + 0.08f
        return stops.all { s -> s.ratio == null || (s.ratio >= lo && s.ratio <= hi) }
    }
}
