package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0 #107 lane A 第 2 項：STREAMING 不等於可見像素 —— 取景證據分級與「首幀」誠實性。
 */
class PreviewEvidencePolicyTest {

    private fun source(relative: String): String {
        val roots = listOf(
            File("app/src/main/java/com/spektrashoot/app/$relative"),
            File("src/main/java/com/spektrashoot/app/$relative")
        )
        return roots.first { it.isFile }.readText().replace("\r\n", "\n")
    }

    @Test
    fun streamStateAloneIsNotFrameEvidence() {
        val onlyStream = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = false, gpuFrameSeen = false
        )
        assertEquals(PreviewEvidencePolicy.Evidence.STREAM_ONLY, onlyStream)
        assertFalse(PreviewEvidencePolicy.isFrameEvidence(onlyStream))
    }

    @Test
    fun nothingStreamingMeansNoEvidenceAtAll() {
        assertEquals(
            PreviewEvidencePolicy.Evidence.NONE,
            PreviewEvidencePolicy.evidence(streaming = false, analysisFrameSeen = false, gpuFrameSeen = false)
        )
        assertFalse(PreviewEvidencePolicy.isFrameEvidence(PreviewEvidencePolicy.Evidence.NONE))
    }

    @Test
    fun analysisFrameOutranksStreamingAndIsRealEvidence() {
        val analysis = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = true, gpuFrameSeen = false
        )
        assertEquals(PreviewEvidencePolicy.Evidence.ANALYSIS_FRAME, analysis)
        assertTrue(PreviewEvidencePolicy.isFrameEvidence(analysis))
    }

    @Test
    fun gpuFirstFrameIsTheHighestEvidence() {
        val gpu = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = true, gpuFrameSeen = true
        )
        assertEquals(PreviewEvidencePolicy.Evidence.GPU_FRAME, gpu)
        assertTrue(PreviewEvidencePolicy.isFrameEvidence(gpu))
    }

    @Test
    fun labelsAreHumanReadableAndDistinct() {
        val labels = PreviewEvidencePolicy.Evidence.values().map { PreviewEvidencePolicy.label(it) }
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(labels.all { it.isNotBlank() })
        assertTrue(
            PreviewEvidencePolicy.label(PreviewEvidencePolicy.Evidence.STREAM_ONLY).contains("尚無像素證據")
        )
    }

    @Test
    fun optionalLayerFailuresNeverLockCapture() {
        // 只有底層條件成立即可拍；analysis／GPU 是否失敗不進入判斷。
        assertTrue(
            PreviewEvidencePolicy.captureUnblocked(
                streaming = true, hasImageCapture = true, hasCamera = true, previewGeometryConfirmed = true
            )
        )
        assertFalse(
            PreviewEvidencePolicy.captureUnblocked(
                streaming = false, hasImageCapture = true, hasCamera = true, previewGeometryConfirmed = true
            )
        )
        assertFalse(
            PreviewEvidencePolicy.captureUnblocked(
                streaming = true, hasImageCapture = false, hasCamera = true, previewGeometryConfirmed = true
            )
        )
        assertFalse(
            PreviewEvidencePolicy.captureUnblocked(
                streaming = true, hasImageCapture = true, hasCamera = true, previewGeometryConfirmed = false
            )
        )
    }

    @Test
    fun cameraManagerExposesEvidenceSnapshotAndTracksAnalysisFirstFrame() {
        val cm = source("camera/CameraManager.kt")
        assertTrue(cm.contains("fun previewEvidence(): PreviewEvidencePolicy.Evidence"))
        assertTrue(cm.contains("PreviewEvidencePolicy.evidence("))
        assertTrue(cm.contains("private var analysisFirstFrameEpoch: Long = -1L"))
        assertTrue(cm.contains("analysisFirstFrameEpoch = -1L"))
        // 分析器在幾何標記之後、交付影格之前記錄分析幀證據。
        val markIdx = cm.indexOf("markPreviewGeometry(width, height, PreviewGeometryPolicy.Source.ANALYSIS_FRAME, epoch)")
        val evidenceIdx = cm.indexOf("analysisFirstFrameEpoch = epoch")
        assertTrue(markIdx >= 0 && evidenceIdx > markIdx)
        assertTrue(cm.contains("logState(CameraState.FRAME_RECEIVED, message = \"首幀影格已接收（分析影格證據）\")"))
        // GPU 首幀 callback 也發一次 FRAME_RECEIVED。
        assertTrue(cm.contains("logState(CameraState.FRAME_RECEIVED, message = \"首幀影格已接收（GPU 首幀證據）\")"))
    }

    @Test
    fun streamingObserverNeverFakesFrameReceived() {
        val cm = source("camera/CameraManager.kt")
        val observerStart = cm.indexOf("previewView.previewStreamState.observe(lifecycleOwner)")
        val observerEnd = cm.indexOf("val nextStage = PreviewStagePolicy.next(previewStage)")
        assertTrue(observerStart >= 0 && observerEnd > observerStart)
        val observer = cm.substring(observerStart, observerEnd)
        assertFalse(
            "STREAMING 不得再直接發出 FRAME_RECEIVED（串流狀態 ≠ 可見像素）",
            observer.contains("logState(CameraState.FRAME_RECEIVED")
        )
        assertFalse(cm.contains("首幀影格已接收並顯示"))
    }
}
