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
    FAILED,

    /**
     * R9.8-C3-04d — 快門拍成了，但我們無法證實硬體接受了這個值。
     *
     * 這個狀態存在的理由：JPEG 路徑走 CameraX 的 `ImageCapture`，而 CameraX
     * 不吐 `TotalCaptureResult`，所以手動 ISO／快門到底有沒有生效，程式
     * **根本看不到**。在那之前，唯一能說的誠實話就是「不知道」。
     *
     * 少了它，`applyManualOutcome` 只能把 inconclusive 塞進 [FAILED] ——
     * 而那是反方向的謊言：照片拍成了、值也很可能生效了，UI 卻說「失敗」，
     * 使用者於是去調一個其實已經正確的設定。這和把要求值當確認值顯示
     * （R97-07）是同一類錯誤，只是方向相反。
     *
     * 顯示上必須與 [CONFIRMED] 區分：不能讓使用者以為硬體回報過了。
     */
    INCONCLUSIVE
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
