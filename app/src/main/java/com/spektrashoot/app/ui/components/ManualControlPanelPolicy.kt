package com.spektrashoot.app.ui.components

import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.ui.state.ManualControlState

/**
 * P1-3 — 手動控制面板的「整片停用 + 原因」判定。
 *
 * 背景（REVIEW_107 P1-3）：`ManualControlPanel` 過去只把 ISO／快門滑桿藏起來，
 * 只要 `hasAnyManualControl` 為真（例如對焦可用、曝光不支援），「手動」切換
 * 仍然可以按下去，使用者切到 MANUAL 只看到一片失敗；`UNSUPPORTED` 與
 * `PARTIAL` 也只在滑桿的位置顯示一行小字，不是「面板不可操作」。
 *
 * 這條規則的選擇（依工單要求：不支援 ISO／快門時**整個面板停用**並顯示原因）：
 * 手動曝光不可用時，整個面板（含「手動」切換與所有滑桿）一律不可操作，
 * 並顯示明確原因；只有曝光能力完整（`AVAILABLE` + ISO 範圍 + 快門範圍）時
 * 面板才啟用。對焦滑桿在面板啟用後依自己的可用性決定。
 *
 * 刻意不讀 `CameraUiState` 的其它欄位：面板的啟用只取決於能力事實，
 * 這樣政策在純 JVM 測試裡就能完整覆蓋，也不必把 ViewModel 拉進來。
 */
object ManualControlPanelPolicy {

    /**
     * 面板是否可操作。
     *
     * 條件是「曝光能力完整」：`AVAILABLE` 且 ISO 與快門範圍都有值。
     * 對焦是否可用不影響這個判斷——對焦不可用時面板仍啟用，只是對焦滑桿
     * 不出現並顯示對焦的原因。
     */
    fun isEnabled(state: ManualControlState): Boolean {
        val caps = state.capabilities ?: return false
        return state.exposureAvailability == ManualExposurePolicy.Availability.AVAILABLE &&
            caps.isoRange != null &&
            caps.exposureTimeRangeNs != null
    }

    /** 面板停用時的原因；啟用時回 null。 */
    fun disabledReason(state: ManualControlState): String? {
        if (isEnabled(state)) return null
        val caps = state.capabilities ?: return "手動控制：尚未讀到鏡頭能力"
        val availability = state.exposureAvailability
        return when {
            availability != ManualExposurePolicy.Availability.AVAILABLE ->
                "手動曝光：${availabilityText(availability)}（ISO／快門不可操作）"
            caps.isoRange == null && caps.exposureTimeRangeNs == null ->
                "手動曝光：鏡頭未回報 ISO 與快門範圍（ISO／快門不可操作）"
            caps.isoRange == null ->
                "手動曝光：鏡頭未回報 ISO 範圍（ISO／快門不可操作）"
            caps.exposureTimeRangeNs == null ->
                "手動曝光：鏡頭未回報快門範圍（ISO／快門不可操作）"
            else ->
                "手動曝光：能力不完整（${caps.diagnostic}）"
        }
    }

    /** 對焦滑桿是否可用（只在面板已啟用時才有意義）。 */
    fun isFocusEnabled(state: ManualControlState): Boolean {
        val caps = state.capabilities ?: return false
        return state.focusAvailability == ManualExposurePolicy.Availability.AVAILABLE &&
            caps.minFocusDistanceDiopters != null
    }

    /** 對焦不可用時的原因；可用時回 null。 */
    fun focusDisabledReason(state: ManualControlState): String? {
        if (isFocusEnabled(state)) return null
        val caps = state.capabilities ?: return "手動對焦：尚未讀到鏡頭能力"
        val availability = state.focusAvailability
        return when {
            availability != ManualExposurePolicy.Availability.AVAILABLE ->
                "手動對焦：${availabilityText(availability)}"
            caps.minFocusDistanceDiopters == null ->
                "手動對焦：鏡頭未回報最近對焦距離"
            else ->
                "手動對焦：能力不完整（${caps.diagnostic}）"
        }
    }

    /**
     * 曝光可用性的文字說明。
     *
     * 與 `ManualControlPanel` 原本的 `availabilityExplanation` 是同一套字，
     * 放在這裡是為了讓原因字串能在 JVM 測試裡被固定，而不是只有 Compose 裡
     * 才看得到。
     */
    fun availabilityText(availability: ManualExposurePolicy.Availability): String =
        when (availability) {
            ManualExposurePolicy.Availability.AVAILABLE -> "可用"
            ManualExposurePolicy.Availability.PARTIAL -> "硬體部分支援，但缺少必要範圍"
            ManualExposurePolicy.Availability.UNSUPPORTED -> "此鏡頭不支援"
        }

    /** 給呼叫端用的能力摘要；不參與任何判斷。 */
    fun capabilitySummary(caps: ManualCameraCapabilities?): String =
        caps?.diagnostic?.takeIf { it.isNotBlank() } ?: "（無診斷資訊）"
}
