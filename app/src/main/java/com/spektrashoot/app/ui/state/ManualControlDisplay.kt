package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualExposurePolicy

/**
 * R9.8-C3-04 — 手動控制面板要顯示什麼。
 *
 * 抽成純函式而不是留在 Composable 裡，因為這裡有一條必須被釘住的規則：
 *
 * > **要求值永遠不得顯示成已確認值。**
 *
 * R97-07 的缺陷正是這一條被違反 —— 滑桿把使用者拉到的值直接寫進
 * `zoomRatio`（確認值欄位），UI 顯示「2.0×」而硬體實際還在 1.0×。
 * 這裡把它變成一個可以在 JVM 裡斷言的函式，而不是一段沒人測得到的
 * 字串拼接。
 */
object ManualControlDisplay {

    /**
     * ISO 顯示字串。
     *
     * 優先序：確認值 > 要求值 > 「—」。狀態不是 CONFIRMED 時一定附上
     * 狀態後綴，讓使用者知道現在看到的數字是哪一種。
     */
    fun iso(exposure: ManualExposureUi): String {
        val suffix = statusSuffix(exposure.status)
        return when {
            exposure.confirmedIso != null -> "ISO ${exposure.confirmedIso}$suffix"
            exposure.requestedIso != null -> "要求 ${exposure.requestedIso}$suffix"
            else -> "—"
        }
    }

    /** 快門顯示字串，規則同 [iso]。 */
    fun shutter(exposure: ManualExposureUi): String {
        val suffix = statusSuffix(exposure.status)
        val confirmed = exposure.confirmedExposureTimeNs
        val requested = exposure.requestedExposureTimeNs
        return when {
            confirmed != null ->
                ManualExposurePolicy.formatShutter(confirmed) + suffix
            requested != null ->
                "要求 ${ManualExposurePolicy.formatShutter(requested)}$suffix"
            else -> "—"
        }
    }

    /** 對焦顯示字串，以公尺表示（屈光度對使用者沒有意義）。 */
    fun focus(focus: ManualFocusUi): String {
        val suffix = statusSuffix(focus.status)
        val confirmedMetres = focus.confirmedFocusDistanceM
        val requestedDiopters = focus.requestedDiopters
        return when {
            confirmedMetres != null -> "%.2fm%s".format(confirmedMetres, suffix)
            requestedDiopters != null && requestedDiopters > 0f ->
                "要求 %.2fm%s".format(1f / requestedDiopters, suffix)
            // 屈光度 0 = 無限遠，不是「沒有值」。
            requestedDiopters != null -> "要求 ∞$suffix"
            else -> "—"
        }
    }

    /** 狀態後綴；CONFIRMED 與 IDLE 不加後綴，其餘明確標示。 */
    fun statusSuffix(status: ControlStatus): String = when (status) {
        ControlStatus.PENDING -> " (套用中…)"
        ControlStatus.FAILED -> " (失敗)"
        ControlStatus.UNSUPPORTED -> " (不支援)"
        ControlStatus.CONFIRMED, ControlStatus.IDLE -> ""
    }
}
