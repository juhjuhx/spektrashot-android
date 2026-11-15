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

/**
 * R9.8-C3-02 (V13) — 把一次快門的逐項結論套進 UI 狀態。
 *
 * ## 為什麼要抽成純函式
 *
 * 舊版這段邏輯住在 `MainActivity` 的 `onManualCaptureResult` 裡，只有
 * 「更新曝光」一條路徑。要斷言「對焦確認時曝光不被誤標」就必須開相機，
 * 而那正是最難重現的情境。
 *
 * 抽出來之後，七種組合都能在 JVM 裡斷言：
 * 曝光 only、對焦 only、兩者都有、對焦成功但曝光無法證實、曝光成功但
 * 對焦分歧、兩者都失敗、兩者都沒要求。
 *
 * ## 三條規則
 *
 * 1. **一項失敗不抹掉另一項的成功。** 對焦分歧時曝光仍寫入 confirmed。
 * 2. **MF-only 不得被報成曝光失敗。** 沒要求曝光時，曝光欄位不動。
 * 3. **寫入的值來自快門時的 context。** 呼叫端傳進來的 planned 值，
 *    不是它自己手上的「當下」值。
 */
internal fun applyManualOutcome(
    state: ManualControlState,
    outcome: com.spektrashoot.app.camera.ManualCaptureOutcome,
    generation: Long,
    wantsExposure: Boolean,
    wantsFocus: Boolean,
    plannedIso: Int?,
    plannedExposureTimeNs: Long?,
    plannedFocusDiopters: Float?
): ManualControlState {
    // 整體失敗（一項都沒拍成）才兩項一起標失敗。
    if (!outcome.applied) {
        val reason = outcome.failureReason ?: "手動拍攝失敗"
        var next = state
        if (wantsExposure) next = ManualControlTransitions.onExposureFailed(next, generation, reason)
        if (wantsFocus) next = ManualControlTransitions.onFocusFailed(next, generation, reason)
        return next
    }

    var next = state

    // ── 曝光 ──
    if (wantsExposure) {
        next = when {
            outcome.isExposureConfirmed && plannedIso != null && plannedExposureTimeNs != null ->
                ManualControlTransitions.onExposureConfirmed(
                    next, generation, iso = plannedIso, exposureTimeNs = plannedExposureTimeNs
                )
            // 對焦失敗不代表曝光失敗；只有「曝光自己」沒被證實才算。
            outcome.isExposureFailure ->
                ManualControlTransitions.onExposureFailed(
                    next, generation,
                    reason = outcome.exposureVerdict?.problemMessage ?: "手動曝光未套用"
                )
            outcome.isInconclusive || outcome.exposureVerdict
                is com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict.Inconclusive ->
                ManualControlTransitions.onExposureFailed(
                    next, generation,
                    reason = outcome.exposureVerdict?.problemMessage
                        ?: "無法證實手動值已套用（${outcome.note}）"
                )
            else -> next
        }
    }

    // ── 對焦 ──
    if (wantsFocus) {
        next = when {
            outcome.isFocusConfirmed && plannedFocusDiopters != null ->
                ManualControlTransitions.onFocusConfirmed(
                    next, generation, diopters = plannedFocusDiopters
                )
            outcome.isFocusFailure ->
                ManualControlTransitions.onFocusFailed(
                    next, generation,
                    reason = outcome.focusVerdict?.problemMessage ?: "手動對焦未套用"
                )
            else -> next
        }
    }

    return next
}
