package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQualityDecision
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.ui.CaptureMode

/**
 * R9.9-A / B03 — 把 `CameraManager` 的當下值組成一份可觀察快照。
 *
 * ## 為什麼要這個函式
 *
 * `CameraManager` 的 `catalog` / `activeLens` / `qualityDecision` /
 * `focusStatus` / `currentState` 都是 **非 observable 的 plain var**。畫面
 * 過去直接讀它們，於是唯一的更新訊號是外部硬塞的 `cameraRevision` 整數 ——
 * 一種「說好會變」的約定，編譯器無法檢查，忘了傳就靜默不更新（B01 就是
 * 這樣壞掉的）。
 *
 * 這個函式把「讀 plain var」這件事集中到一個地方，輸出 `CameraUiState`
 * 這個 Compose 會追蹤的物件。消費端讀快照，資料本身就是重組訊號。
 *
 * ## 為什麼是純函式
 *
 * 真正的 `refreshCameraUiState(cameraManager)` 需要 Android 的
 * `CameraManager`，無法在 JVM 測試裡跑。把映射邏輯抽出來後，「每個欄位都
 * 真的被搬進快照」與「沒變的欄位不會被清空」這兩條契約就能用一般單元測試
 * 釘住，不需要模擬器。
 *
 * 這裡刻意不做任何決策：不判斷能不能用、不推導狀態、不呼叫政策。它只搬值。
 * 任何判斷都留在原本的擁有者（CameraControlStatePolicy / AspectRatioPolicy…）。
 */
object CameraSnapshotPolicy {

    /**
     * 以 [previous] 為底，把這一輪的相機值寫進去。
     *
     * 只覆寫相機相關欄位；UI 自己擁有的開關（`showControlsSheet`、
     * `errorMessage` 等）保持原值 —— 否則每次 revision 變化都會把使用者
     * 剛打開的面板關掉。
     */
    fun refresh(
        previous: CameraUiState,
        zoom: ZoomState,
        exposure: EvState,
        lens: LensState,
        qualityDecision: CaptureQualityDecision?,
        focusStatus: CameraControlPolicy.FocusStatus,
        cameraState: CameraState,
        flashMode: Int,
        captureFeedback: CaptureQueuePolicy.Feedback,
        selectedAspectRatio: AspectRatioPolicy.Option,
        activePreset: FilmPreset,
        captureMode: CaptureMode,
        currentRoll: FilmRollEntity?,
        /** C1：共用 CropSpec（預覽 viewport 與輸出裁切同一份計算）。 */
        cropSpec: CropSpec = previous.cropSpec,
        /** C1：即時底片預覽是否真的收到影格。 */
        livePreviewActive: Boolean = previous.livePreviewActive,
        /** P0 急修：可選功能降級原因（null = 完整綁定）；UI 必須明示降級。 */
        previewDegradedReason: String? = previous.previewDegradedReason,
        /** P0 急修：最近一次綁定失敗訊息（null = 沒有失敗）；UI 據此顯示錯誤與重試。 */
        bindError: String? = previous.bindError,
        /** P0 #107 C：控制被拒／未支援的明示原因（空字串 = 無）。 */
        controlNote: String = previous.controlNote,
        /** P0 #107 A：分層取景所在層。 */
        previewStage: String = previous.previewStage,
        /** P0 #107 A：取景證據分級（串流／分析幀／GPU 首幀）。 */
        previewEvidence: com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence = previous.previewEvidence,
        /** vc91：requested stage / 成功候選 / 首幀套用來源 / 嘗試摘要。 */
        previewRequestedStage: String = previous.previewRequestedStage,
        previewCandidate: String? = previous.previewCandidate,
        previewFirstAppliedFrame: String? = previous.previewFirstAppliedFrame,
        previewBindAttempts: String = previous.previewBindAttempts,
        manualExposureActive: Boolean = previous.manualExposureActive
    ): CameraUiState = previous.copy(
        zoom = zoom,
        exposure = exposure,
        lens = lens,
        qualityDecision = qualityDecision,
        focusStatus = focusStatus,
        cameraState = cameraState,
        flashMode = flashMode,
        captureFeedback = captureFeedback,
        selectedAspectRatio = selectedAspectRatio,
        activePreset = activePreset,
        captureMode = captureMode,
        currentRoll = currentRoll,
        cropSpec = cropSpec,
        livePreviewActive = livePreviewActive,
        previewDegradedReason = previewDegradedReason,
        bindError = bindError,
        controlNote = controlNote,
        previewStage = previewStage,
        previewEvidence = previewEvidence,
        previewRequestedStage = previewRequestedStage,
        previewCandidate = previewCandidate,
        previewFirstAppliedFrame = previewFirstAppliedFrame,
        previewBindAttempts = previewBindAttempts,
        manualExposureActive = manualExposureActive
    )
}
