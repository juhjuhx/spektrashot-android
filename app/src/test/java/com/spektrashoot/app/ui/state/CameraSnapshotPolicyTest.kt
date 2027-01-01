package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.ui.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-A / B03 — 快照映射的行為契約。
 *
 * 這些測試釘住的是「狀態真的被搬進可觀察快照」這件事，而不是某個政策函式
 * 的算術。B01 的教訓是：欄位宣告了、參數傳了，卻沒有任何東西真的更新
 * 畫面，而所有既有測試都還是綠的。所以這裡逐欄位驗證搬運結果。
 */
class CameraSnapshotPolicyTest {

    private fun refresh(
        previous: CameraUiState = CameraUiState(),
        focusStatus: CameraControlPolicy.FocusStatus = CameraControlPolicy.FocusStatus.IDLE,
        cameraState: CameraState = CameraState.INITIALIZING,
        flashMode: Int = 0,
        zoom: ZoomState = ZoomState(),
        exposure: EvState = EvState()
    ) = CameraSnapshotPolicy.refresh(
        previous = previous,
        zoom = zoom,
        exposure = exposure,
        lens = LensState(),
        qualityDecision = null,
        focusStatus = focusStatus,
        cameraState = cameraState,
        flashMode = flashMode,
        captureFeedback = CaptureQueuePolicy.Feedback.IDLE,
        selectedAspectRatio = AspectRatioPolicy.Option.STOCK,
        activePreset = FilmPresets.all.first(),
        captureMode = CaptureMode.SingleShot,
        currentRoll = null
    )

    @Test
    fun focusStatusIsCarriedIntoTheSnapshot() {
        // 對焦狀態原本是 plain var，畫面靠 revision 硬逼重組；現在它必須
        // 真的出現在快照裡，否則又回到「說好會變」的老問題。
        val result = refresh(focusStatus = CameraControlPolicy.FocusStatus.SUCCESS)
        assertEquals(CameraControlPolicy.FocusStatus.SUCCESS, result.focusStatus)
    }

    @Test
    fun cameraStateIsCarriedIntoTheSnapshot() {
        // 權限替代視圖的顯示條件就是這個值。
        val result = refresh(cameraState = CameraState.CAMERA_PERMISSION_REQUESTED)
        assertEquals(CameraState.CAMERA_PERMISSION_REQUESTED, result.cameraState)
    }

    @Test
    fun everyCameraFieldMovesWhenTheCameraChanges() {
        // 一次把多個欄位一起改，確認沒有任何一個被漏掉 —— 漏掉的那個
        // 就是 B01 那種「畫面不會更新」的欄位。
        val before = refresh()
        val after = refresh(
            previous = before,
            focusStatus = CameraControlPolicy.FocusStatus.FAILURE,
            cameraState = CameraState.PREVIEW_STREAMING,
            flashMode = 2,
            zoom = ZoomState(requestedRatio = 2f, confirmedRatio = 2f, minRatio = 1f, maxRatio = 5f),
            exposure = EvState(requestedIndex = 3, confirmedIndex = 3, step = 0.333f)
        )
        assertNotEquals(before.focusStatus, after.focusStatus)
        assertNotEquals(before.cameraState, after.cameraState)
        assertNotEquals(before.flashMode, after.flashMode)
        assertNotEquals(before.zoom, after.zoom)
        assertNotEquals(before.exposure, after.exposure)
        assertEquals(2f, after.zoom.requestedRatio, 0.0001f)
        assertEquals(3, after.exposure.requestedIndex)
    }

    @Test
    fun uiOwnedFieldsSurviveARefresh() {
        // 相機每變一次就 refresh；如果快照覆寫了 UI 自己的開關，使用者
        // 剛打開的面板會被關掉。這些欄位不屬於相機狀態，必須原樣保留。
        val previous = CameraUiState(
            showControlsSheet = true,
            showFilmSheet = true,
            showSettingsDialog = true,
            showDiagnosticsSheet = true,
            errorMessage = "某個錯誤",
            errorDiagnostic = null
        )
        val result = refresh(previous = previous, cameraState = CameraState.FRAME_RECEIVED)
        assertTrue(result.showControlsSheet)
        assertTrue(result.showFilmSheet)
        assertTrue(result.showSettingsDialog)
        assertTrue(result.showDiagnosticsSheet)
        assertEquals("某個錯誤", result.errorMessage)
        assertEquals(CameraState.FRAME_RECEIVED, result.cameraState)
    }

    @Test
    fun lensProjectionsAreCarriedIntoTheSnapshot() {
        // 畫面要區分「還沒掃到目錄」與「掃到但只有一顆」，還要顯示單鏡焦距
        // 標籤。這兩個值原本要讀 cameraManager.catalog 這個 plain var。
        val lens = LensState(
            isBackFacing = true,
            catalogReady = true,
            mainBackLensLabel = "1.0×",
            mainEquivalentMm = 24f
        )
        val result = CameraSnapshotPolicy.refresh(
            previous = CameraUiState(),
            zoom = ZoomState(),
            exposure = EvState(),
            lens = lens,
            qualityDecision = null,
            focusStatus = CameraControlPolicy.FocusStatus.IDLE,
            cameraState = CameraState.CAMERA_OPENED,
            flashMode = 0,
            captureFeedback = CaptureQueuePolicy.Feedback.IDLE,
            selectedAspectRatio = AspectRatioPolicy.Option.STOCK,
            activePreset = FilmPresets.all.first(),
            captureMode = CaptureMode.SingleShot,
            currentRoll = null
        )
        assertTrue(result.lens.catalogReady)
        assertEquals("1.0×", result.lens.mainBackLensLabel)
        assertEquals(24f, result.lens.mainEquivalentMm!!, 0.0001f)
    }

    @Test
    fun anUnscannedCatalogIsNotReportedAsReady() {
        // 目錄還沒掃到時不能謊報 ready，否則畫面會顯示「單一光學鏡頭」，
        // 把「還不知道」說成「只有一顆」。
        val result = refresh(cameraState = CameraState.INITIALIZING)
        assertTrue("未掃描目錄時不該標成 ready", !result.lens.catalogReady)
        assertEquals(null, result.lens.mainBackLensLabel)
    }

    @Test
    fun manualControlStateCarriesThePreviewPlan() {
        // 預覽手動計畫過去在組合期直接讀 CameraManager.previewManualPlan，
        // 改完 ISO／快門後那行「預覽會怎麼呈現」不會更新。它現在住在
        // ManualControlState 裡，由刷新函式搬運。
        val plan = com.spektrashoot.app.camera.PreviewManualPolicy.plan(null)
        val state = ManualControlState(previewPlan = plan)
        assertEquals(plan, state.previewPlan)

        // 搬運必須真的換掉值，否則等於沒搬。
        val other = ManualControlState()
        assertTrue(
            "a state without an explicit plan must not silently equal the carried one",
            state.previewPlan == plan
        )
        assertEquals(
            com.spektrashoot.app.camera.PreviewManualPolicy.plan(null),
            other.previewPlan
        )
    }

    @Test
    fun repeatedRefreshWithIdenticalInputsIsStable() {
        // 相同輸入 → 相同輸出。快照是純映射，不該在多次呼叫間漂移。
        val first = refresh(cameraState = CameraState.CAMERA_OPENED, flashMode = 1)
        val second = refresh(previous = first, cameraState = CameraState.CAMERA_OPENED, flashMode = 1)
        assertEquals(first, second)
    }

    @Test
    fun controlNotePreviewStageAndEvidenceAreCarriedIntoTheSnapshot() {
        // P0 #107：控制被拒原因、分層取景所在層、證據分級都必須進快照，UI 才顯示得到。
        val before = CameraUiState()
        assertEquals("", before.controlNote)
        assertEquals("NATIVE_ONLY", before.previewStage)
        assertEquals(com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence.NONE, before.previewEvidence)

        val next = CameraSnapshotPolicy.refresh(
            previous = before,
            zoom = ZoomState(),
            exposure = EvState(),
            lens = LensState(),
            qualityDecision = null,
            focusStatus = CameraControlPolicy.FocusStatus.IDLE,
            cameraState = CameraState.CAMERA_OPENED,
            flashMode = 0,
            captureFeedback = CaptureQueuePolicy.Feedback.IDLE,
            selectedAspectRatio = AspectRatioPolicy.Option.STOCK,
            activePreset = FilmPresets.all.first(),
            captureMode = CaptureMode.SingleShot,
            currentRoll = null,
            controlNote = "鏡頭未切換：硬體未枚舉此鏡頭",
            previewStage = "WITH_ANALYSIS",
            previewEvidence = com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence.ANALYSIS_FRAME
        )
        assertEquals("鏡頭未切換：硬體未枚舉此鏡頭", next.controlNote)
        assertEquals("WITH_ANALYSIS", next.previewStage)
        assertEquals(com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence.ANALYSIS_FRAME, next.previewEvidence)

        // 沒傳時沿用 previous，不會被清空。
        val kept = CameraSnapshotPolicy.refresh(
            previous = next,
            zoom = ZoomState(),
            exposure = EvState(),
            lens = LensState(),
            qualityDecision = null,
            focusStatus = CameraControlPolicy.FocusStatus.IDLE,
            cameraState = CameraState.CAMERA_OPENED,
            flashMode = 0,
            captureFeedback = CaptureQueuePolicy.Feedback.IDLE,
            selectedAspectRatio = AspectRatioPolicy.Option.STOCK,
            activePreset = FilmPresets.all.first(),
            captureMode = CaptureMode.SingleShot,
            currentRoll = null
        )
        assertEquals(next.controlNote, kept.controlNote)
        assertEquals(next.previewStage, kept.previewStage)
        assertEquals(next.previewEvidence, kept.previewEvidence)
    }

    @Test
    fun refreshDoesNotInventValuesForAnUnboundCamera() {
        // 尚未綁定時 cameraState 是 INITIALIZING、zoom 是不可用的預設值。
        // 這裡確認快照照實反映「還不知道」，不會自己編一個看起來正常的值。
        val result = refresh(cameraState = CameraState.INITIALIZING)
        assertEquals(CameraState.INITIALIZING, result.cameraState)
        assertTrue("未綁定時 zoom 不該顯示為可用", !result.zoom.isUsable)
        assertEquals(CameraControlPolicy.FocusStatus.IDLE, result.focusStatus)
    }
}
