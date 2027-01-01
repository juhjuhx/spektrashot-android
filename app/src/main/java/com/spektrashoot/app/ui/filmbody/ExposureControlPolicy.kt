package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ManualControlDisplay
import com.spektrashoot.app.ui.state.ManualControlState

/**
 * P0 急修（UI 切片）：EV／ISO／快門／補光／人臉快門的「能力 → 要求值 →
 * 確認值 → 不可用原因」四段式呈現。
 *
 * 鐵則：不支援就顯示限制，不冒充生效。要求值與確認值必須分開，EV 與手動
 * 曝光接管互斥時要說清楚誰接管了。
 */
object ExposureControlPolicy {

    /** EV 標籤：確認值 + 狀態；要求值不同時另標，不混為一談。 */
    fun evLabel(state: EvState): String {
        if (!state.isUsable) return "曝光補償：本鏡頭不支援（AE 自動）"
        val confirmed = CameraControlPolicy.evLabel(state.confirmedIndex, state.step)
        val suffix = ManualControlDisplay.statusSuffix(state.status)
        val requested = state.requestedEvOffset
        val confirmedEv = state.confirmedEvOffset
        val requestedNote = if (kotlin.math.abs(requested - confirmedEv) > 0.001f)
            String.format(java.util.Locale.US, " · 要求 %+.1f EV", requested) else ""
        val range = String.format(
            java.util.Locale.US, "%.1f…%+.1f EV", state.minEv, state.maxEv
        )
        return "$confirmed$suffix$requestedNote · $range"
    }

    /** EV 能力是否可用，以及不可用時的原因。 */
    fun evCapability(state: EvState): String =
        if (state.isUsable) "EV 可用（範圍 ${String.format(java.util.Locale.US, "%.1f…%+.1f EV", state.minEv, state.maxEv)}）"
        else "EV 不可用：本鏡頭未提供曝光補償範圍"

    /** ISO／快門：能力、要求、確認、不可用原因。 */
    fun exposureLines(manual: ManualControlState): List<String> {
        val out = ArrayList<String>(4)
        val caps = manual.capabilities
        val exp = manual.exposure
        if (caps == null) {
            out.add("ISO／快門：尚未讀到鏡頭能力")
        } else {
            val isoRange = caps.isoRange
            val expRange = caps.exposureTimeRangeNs
            val avail = manual.exposureAvailability
            when {
                avail == com.spektrashoot.app.camera.ManualExposurePolicy.Availability.AVAILABLE &&
                    isoRange != null && expRange != null -> {
                    out.add("ISO 能力：${isoRange.first}–${isoRange.last}")
                    out.add("快門能力：${ManualControlDisplay.shutter(exp)} 區間 " +
                        "${com.spektrashoot.app.camera.ManualExposurePolicy.formatShutter(expRange.first)}" +
                        "–${com.spektrashoot.app.camera.ManualExposurePolicy.formatShutter(expRange.last)}")
                }
                avail == com.spektrashoot.app.camera.ManualExposurePolicy.Availability.PARTIAL ->
                    out.add("ISO／快門：硬體支援手動但缺少必要範圍（不送出手動值）")
                else -> out.add("ISO／快門：此鏡頭不支援手動曝光（無 MANUAL_SENSOR）")
            }
        }
        if (exp.requestedIso != null || exp.requestedExposureTimeNs != null) {
            out.add("要求：ISO ${exp.requestedIso ?: "—"} · " +
                "${exp.requestedExposureTimeNs?.let { com.spektrashoot.app.camera.ManualExposurePolicy.formatShutter(it) } ?: "—"}")
        }
        if (exp.confirmedIso != null || exp.confirmedExposureTimeNs != null) {
            out.add("確認：ISO ${exp.confirmedIso ?: "—"} · " +
                "${exp.confirmedExposureTimeNs?.let { com.spektrashoot.app.camera.ManualExposurePolicy.formatShutter(it) } ?: "—"}")
        }
        exp.message?.takeIf { it.isNotBlank() }?.let { out.add("限制：$it") }
        return out
    }

    /**
     * 補光（持續光源 torch）的能力與狀態。
     * `hasFlash == false` 時不可用；已亮時顯示「已開」，未亮時顯示「可開」。
     */
    fun torchLine(
        hasFlash: Boolean,
        torchOn: Boolean,
        supported: Boolean = true,
        requestedOn: Boolean = torchOn,
        status: ControlStatus = ControlStatus.IDLE,
        reason: String? = null
    ): String = when {
        !supported -> "補光：本機未提供補光控制介面"
        !hasFlash -> "補光：本鏡頭無補光燈"
        status == ControlStatus.UNSUPPORTED ->
            "補光：未支援（${reason ?: "TORCH_NO_FLASH"}）"
        status == ControlStatus.FAILED ->
            "補光：未套用（${reason ?: "TORCH_FAILED"}）"
        status == ControlStatus.PENDING ->
            if (requestedOn != torchOn) "補光：請求中（要求${if (requestedOn) "開" else "關"}，等待硬體回讀）"
            else "補光：請求中"
        torchOn -> "補光：已開啟（持續光源）"
        else -> "補光：可用（關閉中）"
    }

    /**
     * 人臉快門（臉部觸發快門）的能力。
     * runtime 目前沒有臉部偵測介面，所以一律誠實顯示不支援，不假裝生效。
     */
    fun faceShutterLine(supported: Boolean): String =
        if (supported) "人臉快門：可用"
        else "人臉快門：本機不支援（無臉部偵測介面）"

    /**
     * 手動曝光接管時 EV／閃燈不可用（`previewManualPlan.applyExposure`）。
     * 回傳 null 代表沒有接管，兩者各自依能力顯示。
     */
    fun manualOverrideNote(applyExposure: Boolean): String? =
        if (applyExposure) "手動曝光已接管：EV 與閃燈不可用" else null
}
