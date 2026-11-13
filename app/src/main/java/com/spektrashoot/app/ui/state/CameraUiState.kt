package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.CaptureQualityDecision
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.ui.CaptureMode

enum class ControlStatus {
    IDLE,
    PENDING,
    CONFIRMED,
    UNSUPPORTED,
    FAILED
}

data class ZoomState(
    val requestedRatio: Float = 1.0f,
    val confirmedRatio: Float = 1.0f,
    val minRatio: Float = 1.0f,
    val maxRatio: Float = 1.0f,
    val status: ControlStatus = ControlStatus.IDLE
) {
    val isUsable: Boolean get() = maxRatio > minRatio
}

data class EvState(
    val requestedIndex: Int = 0,
    val confirmedIndex: Int = 0,
    val step: Float = 0.33333334f,
    val lowerIndex: Int = 0,
    val upperIndex: Int = 0,
    val status: ControlStatus = ControlStatus.IDLE
) {
    val isUsable: Boolean get() = lowerIndex != upperIndex
    val minEv: Float get() = lowerIndex * step
    val maxEv: Float get() = upperIndex * step
    val confirmedEvOffset: Float get() = confirmedIndex * step
    val requestedEvOffset: Float get() = requestedIndex * step
}

data class LensState(
    val requestedCameraId: String? = null,
    val confirmedCameraId: String? = null,
    val availableLenses: List<LensDescriptor> = emptyList(),
    val isBackFacing: Boolean = true,
    val mainEquivalentMm: Float? = null
)

data class CameraUiState(
    val zoom: ZoomState = ZoomState(),
    val exposure: EvState = EvState(),
    val lens: LensState = LensState(),
    val selectedAspectRatio: AspectRatioPolicy.Option = AspectRatioPolicy.Option.STOCK,
    val cropSpec: CropSpec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.STOCK),
    val activePreset: FilmPreset = FilmPresets.all.first(),
    val captureMode: CaptureMode = CaptureMode.SingleShot,
    val currentRoll: FilmRollEntity? = null,
    val qualityDecision: CaptureQualityDecision? = null,
    val flashMode: Int = 0,
    val captureFeedback: CaptureQueuePolicy.Feedback = CaptureQueuePolicy.Feedback.IDLE,
    val errorMessage: String? = null,
    val errorDiagnostic: DiagnosticInfo? = null,
    val showControlsSheet: Boolean = false,
    val showFilmSheet: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showDiagnosticsSheet: Boolean = false
)
