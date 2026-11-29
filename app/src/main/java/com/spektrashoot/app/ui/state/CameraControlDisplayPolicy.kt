package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.CameraControlPolicy

/**
 * RG-R99 camera feature-state — the display contract for zoom / EV controls.
 *
 * `CameraManager.currentZoomState()` / `currentEvUiState()` already derive an
 * honest requested/confirmed/status triple. This object turns that triple into
 * exactly what the UI must render, so the "thumb follows the user's request,
 * label reports only hardware-confirmed facts" rule is JVM-testable instead of
 * living implicitly inside a Composable.
 *
 * The old `CameraControlStrip` bound sliders to the *confirmed* ratio/index,
 * so the thumb snapped back on every drag and PENDING was never shown. This
 * policy is the single authority for both the slider position and its label.
 */
object CameraControlDisplayPolicy {

    /** The thumb follows what the user asked for (already clamped by the state policy). */
    fun zoomSliderValue(state: ZoomState): Float = state.requestedRatio

    /** The label reports only what hardware confirmed, plus an honest status suffix. */
    fun zoomValueText(state: ZoomState): String =
        CameraControlPolicy.zoomLabel(state.confirmedRatio) +
            ManualControlDisplay.statusSuffix(state.status)

    fun zoomUsable(state: ZoomState): Boolean = state.isUsable

    fun zoomUnavailableText(): String = "變焦：裝置未提供範圍"

    /** EV slider position is the requested offset in EV units. */
    fun evSliderValue(state: EvState): Float = state.requestedEvOffset

    /** EV label reports the confirmed index, never the requested one. */
    fun evValueText(state: EvState): String =
        CameraControlPolicy.evLabel(state.confirmedIndex, state.step) +
            ManualControlDisplay.statusSuffix(state.status)

    fun evUsable(state: EvState): Boolean = state.isUsable

    fun evUnavailableText(): String = "曝光補償：本鏡頭不支援（AE 自動）"
}
