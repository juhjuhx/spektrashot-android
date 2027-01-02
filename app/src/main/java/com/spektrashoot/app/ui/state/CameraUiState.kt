package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQualityDecision
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.camera.PreviewEvidencePolicy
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
    val status: ControlStatus = ControlStatus.IDLE,
    /** vc91：EV 被拒／失敗的明示原因（null = 無）；requested 不因失敗冒充 confirmed。 */
    val reason: String? = null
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
    val mainEquivalentMm: Float? = null,
    /**
     * R9.9-A / B03 — 目錄是否已掃描完成。
     *
     * 畫面需要區分「還沒掃到鏡頭」與「掃到了但只有一顆」：前者不該顯示
     * 任何焦距標籤，後者要誠實顯示單一光學焦距。`cameraManager.catalog`
     * 是 plain var，這個布林值是它的可觀察投影。
     */
    val catalogReady: Boolean = false,
    /**
     * R9.9-A / B03 — 主後置鏡的短標籤（例如 "1.0×"）。
     *
     * 單鏡頭機種要顯示「單一光學鏡頭 · <標籤>」。標籤的換算留在
     * [LensDescriptor.shortLabel]，這裡只帶結果，畫面不需要碰 catalog。
     */
    val mainBackLensLabel: String? = null
)

data class FinderReadback(
    val epoch: Long = 0,
    val ready: Boolean = false,
    val facts: com.spektrashoot.app.camera.BoundCameraFacts = com.spektrashoot.app.camera.BoundCameraFacts(),
    val logical: Boolean? = null,
    val physical: String? = null,
    val cameraX: Set<String> = emptySet(),
    val camera2: String = "",
    val still: String? = null,
    val hold: Boolean = false,
    val flash: Boolean = false,
    val torch: Boolean = false,
    /** C2：使用者要求的補光狀態（requested）與實際回讀分開。 */
    val torchRequested: Boolean = false,
    val torchStatus: ControlStatus = ControlStatus.IDLE,
    val torchReason: String? = null,
    val lockSupported: Boolean = false,
    val locked: Boolean? = null,
    val daylightSupported: Boolean = false,
    val daylight: Boolean? = null,
    val note: String = "",
    /** vc91：拍照閃燈的 requested / confirmed / status / reason（與常亮 torch 分開）。 */
    val flashRequestedMode: Int = 0,
    val flashConfirmedMode: Int = -1,
    val flashStatus: ControlStatus = ControlStatus.IDLE,
    val flashReason: String? = null
)

data class CameraUiState(
    val zoom: ZoomState = ZoomState(),
    val exposure: EvState = EvState(),
    val lens: LensState = LensState(),
    val selectedAspectRatio: AspectRatioPolicy.Option = AspectRatioPolicy.Option.STOCK,
    val cropSpec: CropSpec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.STOCK),
    /**
     * C1-LIVE-PREVIEW — 同一 CameraX session 的即時底片預覽是否真的收到影格。
     * false 時畫面必須明示原生預覽、無即時效果，不能假裝有套用。
     */
    val livePreviewActive: Boolean = false,
    val activePreset: FilmPreset = FilmPresets.all.first(),
    val captureMode: CaptureMode = CaptureMode.SingleShot,
    val currentRoll: FilmRollEntity? = null,
    val qualityDecision: CaptureQualityDecision? = null,
    /**
     * R9.9-A / B03 — 對焦狀態。
     *
     * `CameraManager.focusStatus` 是 plain var，畫面過去直接讀它、靠 revision
     * 變化硬逼重組。改成放進這個可觀察快照後，對焦狀態的變化本身就是重組
     * 訊號，不需要「先變 revision 再重畫」這種間接約定。
     */
    val focusStatus: CameraControlPolicy.FocusStatus = CameraControlPolicy.FocusStatus.IDLE,
    /**
     * R9.9-A / B03 — 相機狀態機的當前值。
     *
     * 權限未授權時畫面要顯示替代視圖，判斷依據就是它。同樣原本是 plain var。
     */
    val cameraState: CameraState = CameraState.INITIALIZING,
    val flashMode: Int = 0,
    val captureFeedback: CaptureQueuePolicy.Feedback = CaptureQueuePolicy.Feedback.IDLE,
    val errorMessage: String? = null,
    val errorDiagnostic: DiagnosticInfo? = null,
    val showControlsSheet: Boolean = false,
    val showFilmSheet: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showDiagnosticsSheet: Boolean = false,
    val finder: FinderReadback = FinderReadback(),
    /** P0 #107 C：控制被拒／未支援的明示原因（空字串 = 無）。 */
    val controlNote: String = "",
    /** P0 #107 A：分層取景所在層（NATIVE_ONLY / WITH_ANALYSIS / WITH_GPU）。 */
    val previewStage: String = "NATIVE_ONLY",
    /** P0 #107 A：取景證據分級（串流狀態不等於可見像素）。 */
    val previewEvidence: PreviewEvidencePolicy.Evidence = PreviewEvidencePolicy.Evidence.NONE,
    /**
     * P0 急修：可選功能（GPU 底片效果／即時分析）無法加入本次綁定時的降級原因。
     * null = 完整綁定。畫面必須明示降級，不能假裝有即時底片效果。
     */
    val previewDegradedReason: String? = null,
    /** P0 急修：最近一次綁定失敗訊息（null = 沒有失敗）；畫面據此顯示錯誤與重試。 */
    val bindError: String? = null,
    /** vc91：本次綁定要求的 stage 與實際成功候選（diagnostics / UI 短狀態）。 */
    val previewRequestedStage: String = "NATIVE_ONLY",
    val previewCandidate: String? = null,
    /** vc91：首幀實際套用來源（analysis / gpu）與本輪候選嘗試摘要。 */
    val previewFirstAppliedFrame: String? = null,
    val previewBindAttempts: String = "",
    /** vc91：手動曝光（AE_MODE_OFF）是否生效中；EV / 閃燈與其互斥。 */
    val manualExposureActive: Boolean = false
)
