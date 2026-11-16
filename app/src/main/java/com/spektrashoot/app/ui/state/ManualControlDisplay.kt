package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.camera.ManualStartValuePolicy
import com.spektrashoot.app.camera.PreviewManualPolicy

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

    /**
     * 起點的來源說明。只有在使用者還沒動過滑桿、且確實有 provenance 時
     * 才有內容。
     *
     * 這條規則是 V13-C3-04 明寫的：不得把預設值呈現成硬體量測。ISO 400
     * 這個數字本身沒有說謊，但一個只顯示「要求 400」的面板會讓使用者以為
     * 那是相機量出來的。差別在於他下一步會不會去調整它。
     *
     * 回傳 null 代表不需要說明（例如使用者已經自己調過）。
     */
    fun startProvenance(exposure: ManualExposureUi): String? {
        val source = exposure.startSource ?: return null
        val detail = exposure.startExplanation?.takeIf { it.isNotBlank() }
        val label = when (source) {
            ManualStartValuePolicy.Source.MEASURED -> "起點：相機實測"
            ManualStartValuePolicy.Source.DEFAULT -> "起點：預設值（非實測）"
            ManualStartValuePolicy.Source.CAPABILITY_FLOOR -> "起點：能力下限（可能過暗）"
        }
        return if (detail != null) "$label — $detail" else label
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
    /**
     * R9.8-C3-05 (V13)：預覽有沒有跟著手動值走。
     *
     * 回 null 表示沒有需要提醒的事 —— 預覽等於成片。
     *
     * 為什麼要顯示這個：預覽吃不下長曝光時只套了對焦，使用者看到的
     * 畫面仍然是自動曝光的亮度。若不說明，他會以為按下快門得到的就是
     * 眼前這一幕，實際上是完全不同亮度的照片。
     */
    fun previewNotice(plan: PreviewManualPolicy.Plan): String? {
        if (plan.matchesCapture) return null
        val reason = plan.reason ?: return null
        return when {
            reason.startsWith("EXPOSURE_TOO_LONG_FOR_PREVIEW") ->
                "預覽未套用曝光（快門超過 1/30 秒），成片會比畫面暗"
            reason.startsWith("PREVIEW_UNSUPPORTED") ->
                "預覽不支援手動控制，成片仍會套用手動值"
            else -> "預覽與成片不一致：$reason"
        }
    }

    fun statusSuffix(status: ControlStatus): String = when (status) {
        ControlStatus.PENDING -> " (套用中…)"
        ControlStatus.FAILED -> " (失敗)"
        ControlStatus.UNSUPPORTED -> " (不支援)"
        // R9.8-C3-04d：不能寫「失敗」—— 照片拍成了，只是相機不回報。
        // 也不能留白 —— 留白等於宣稱確認。唯一誠實的第三種說法是「未證實」。
        ControlStatus.INCONCLUSIVE -> " (未證實)"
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
        // 逐項資訊優先；只有拿不到逐項資訊時才退回舊的字串判斷。
        val exposureInconclusive = when (val v = outcome.exposureVerdict) {
            null -> outcome.isInconclusive
            is com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict.Inconclusive -> true
            else -> false
        }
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
            // R9.8-C3-04d：這是 INCONCLUSIVE 不是 FAILED。原本走
            // onExposureFailed，於是每一張 JPEG 手動照拍完，UI 都說「失敗」——
            // 而 JPEG 路徑永遠拿不到 CaptureResult，等於永遠失敗。
            //
            // 有逐項資訊時以它為準：`exposure = NotRequested` 表示這次根本
            // 沒要求手動曝光，那就不該因為整張照片的 note 帶 inconclusive
            // 而把曝光標成未證實（MF-only 快門會踩到）。
            exposureInconclusive ->
                ManualControlTransitions.onExposureInconclusive(
                    next, generation,
                    reason = outcome.exposureVerdict?.problemMessage
                        ?: "無法證實手動值已套用（${outcome.note}）"
                )
            else -> next
        }
    }

    // ── 對焦 ──
    if (wantsFocus) {
        val focusInconclusive =
            outcome.focusVerdict is com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict.Inconclusive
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
            // focusVerdict 是自訂 getter，智慧轉型不成立，先取成區域變數。
            focusInconclusive ->
                ManualControlTransitions.onFocusInconclusive(
                    next, generation,
                    reason = outcome.focusVerdict?.problemMessage
                        ?: "無法證實手動對焦已套用（${outcome.note}）"
                )
            else -> next
        }
    }

    return next
}
