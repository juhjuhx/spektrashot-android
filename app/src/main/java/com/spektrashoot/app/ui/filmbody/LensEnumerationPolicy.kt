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
 *  - 光學切換 vs 數位裁切**依真實 verdict** 判定（codex findings 5107331145）：
 *    `LogicalZoom` 也用於 generic 2×/3×/5×（expectedPhysicalId == null），那是
 *    系統選取、不是光學。只有 `CONFIRMED_PHYSICAL` 才標光學切換；
 *    `SYSTEM_SELECTED`／`PENDING`／`expectedPhysicalId == null` → 系統選取（未確認實體）；
 *    `DIGITAL_CROP` → 數位裁切；`DIFFERENT_PHYSICAL` → 由其他實體鏡頭服務，不標光學。
 *  - 只有 `R5LensRoute.Unavailable` 才是真正不可用；其他 route 的
 *    verdict=UNAVAILABLE 只是「目前未綁定」（findings 5107331157），仍可點選切換，
 *    顯示「未綁定（切換後確認）」。
 */
object LensEnumerationPolicy {

    enum class Kind { OPTICAL_SWITCH, SYSTEM_SELECTED, DIGITAL_CROP, OTHER_PHYSICAL, UNAVAILABLE }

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

    /**
     * 依 route ＋真實 verdict 判定類別。verdict 為 null（未給）一律不當光學——
     * 沒有 `CONFIRMED_PHYSICAL` 就沒有光學切換的證據。
     */
    fun kindOf(route: R5LensRoute, verdict: R5PhysicalVerdict? = null): Kind = when (route) {
        is R5LensRoute.Unavailable -> Kind.UNAVAILABLE
        is R5LensRoute.DigitalCrop -> Kind.DIGITAL_CROP
        is R5LensRoute.DirectExposed, is R5LensRoute.LogicalZoom -> when {
            route is R5LensRoute.LogicalZoom && route.expectedPhysicalId == null ->
                Kind.SYSTEM_SELECTED
            verdict == R5PhysicalVerdict.CONFIRMED_PHYSICAL -> Kind.OPTICAL_SWITCH
            verdict == R5PhysicalVerdict.DIGITAL_CROP -> Kind.DIGITAL_CROP
            verdict == R5PhysicalVerdict.DIFFERENT_PHYSICAL -> Kind.OTHER_PHYSICAL
            else -> Kind.SYSTEM_SELECTED
        }
    }

    /**
     * 把 runtime 給的 stop 清單轉成 UI 清單。
     * 不新增 stop、不改倍率、不改可用性；只補上「光學／數位」的標籤語意。
     */
    fun stops(runtimeStops: List<R5Stop>, verdicts: Map<String, R5PhysicalVerdict>): List<Stop> =
        runtimeStops.map { stop ->
            val verdict = verdicts[stop.stableId] ?: R5PhysicalVerdict.PENDING
            val kind = kindOf(stop.route, verdict)
            val routeUnavailable = stop.route is R5LensRoute.Unavailable
            Stop(
                id = stop.stableId,
                label = stop.label,
                kind = kind,
                ratio = stop.ratio,
                // 只有 route 本身不可用才禁選；「未綁定」仍可點來切鏡（切換後才確認）。
                enabled = !routeUnavailable,
                confirmed = !routeUnavailable &&
                    (verdict == R5PhysicalVerdict.CONFIRMED_PHYSICAL ||
                        verdict == R5PhysicalVerdict.DIGITAL_CROP),
                pending = verdict == R5PhysicalVerdict.PENDING ||
                    (verdict == R5PhysicalVerdict.UNAVAILABLE && !routeUnavailable),
                description = "${stop.label}：" + when {
                    routeUnavailable -> "目前不可用"
                    verdict == R5PhysicalVerdict.UNAVAILABLE -> "未綁定（切換後確認）"
                    verdict == R5PhysicalVerdict.CONFIRMED_PHYSICAL -> "已確認光學鏡頭"
                    verdict == R5PhysicalVerdict.SYSTEM_SELECTED -> "系統選取（未確認實體）"
                    verdict == R5PhysicalVerdict.DIFFERENT_PHYSICAL -> "由其他實體鏡頭服務"
                    verdict == R5PhysicalVerdict.DIGITAL_CROP -> "數位裁切（非光學）"
                    else -> "等待確認"
                } + when (kind) {
                    Kind.OPTICAL_SWITCH -> " · 光學切換"
                    Kind.DIGITAL_CROP -> " · 數位裁切"
                    Kind.OTHER_PHYSICAL -> " · 非本鏡頭實體"
                    Kind.SYSTEM_SELECTED, Kind.UNAVAILABLE -> ""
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
