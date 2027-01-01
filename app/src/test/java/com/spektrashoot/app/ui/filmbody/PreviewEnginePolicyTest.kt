package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.render.LiveFilmPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R11 C：預覽開關 + 有效引擎單一狀態。
 * 只有真 callback 證據（GPU ACTIVE 或 Applied frame）才可宣稱有效效果；
 * FULL/SPECTRAL 要求下，預覽仍如實以 FAST 顯示，不假稱光譜。
 */
class PreviewEnginePolicyTest {

    @Test
    fun effectiveEngineRequiresRealCallbackEvidence() {
        assertNull(
            PreviewEnginePolicy.effectiveEngine(
                PreviewEnginePolicy.State(
                    previewEnabled = true,
                    requestedEngine = EngineType.SPECTRAL,
                    gpuActive = false,
                    liveFrameApplied = false,
                    livePreviewActive = true
                )
            )
        )
        assertEquals(
            EngineType.FAST,
            PreviewEnginePolicy.effectiveEngine(
                PreviewEnginePolicy.State(
                    previewEnabled = true,
                    requestedEngine = EngineType.SPECTRAL,
                    gpuActive = true,
                    liveFrameApplied = false,
                    livePreviewActive = true
                )
            )
        )
        assertEquals(
            EngineType.FAST,
            PreviewEnginePolicy.effectiveEngine(
                PreviewEnginePolicy.State(
                    previewEnabled = true,
                    requestedEngine = EngineType.SPECTRAL,
                    gpuActive = false,
                    liveFrameApplied = true,
                    livePreviewActive = true
                )
            )
        )
    }

    @Test
    fun disabledPreviewIsIdentityEvenIfCallbacksWereActive() {
        val state = PreviewEnginePolicy.State(
            previewEnabled = false,
            requestedEngine = EngineType.SPECTRAL,
            gpuActive = true,
            liveFrameApplied = true,
            livePreviewActive = true
        )
        assertNull(PreviewEnginePolicy.effectiveEngine(state))
        assertFalse(PreviewEnginePolicy.gpuFilmEnabled(state))
        assertNull(PreviewEnginePolicy.gpuPreset(state, FilmPresets.all.first()))
        assertEquals(0f, PreviewEnginePolicy.gpuStrength(state, 0.8f), 0f)
        assertFalse(PreviewEnginePolicy.claimsLivePreview(state))
    }

    @Test
    fun reportedEngineIsFastWhenFullRequestedButOnlyFastPreviewEffectExists() {
        val fullWithFastGpu = PreviewEnginePolicy.State(
            previewEnabled = true,
            requestedEngine = EngineType.SPECTRAL,
            gpuActive = true,
            liveFrameApplied = false,
            livePreviewActive = true
        )
        assertEquals(EngineType.FAST, PreviewEnginePolicy.reportedEngine(fullWithFastGpu))
        assertEquals(EngineType.SPECTRAL, PreviewEnginePolicy.reportedEngine(fullWithFastGpu.copy(gpuActive = false)))
    }

    @Test
    fun fullRequestedWithGpuFrameShowsFastLabelNotSpectralApprox() {
        val label = PreviewStatusPolicy.liveLabel(
            engine = EngineType.SPECTRAL,
            liveActive = true,
            effectApplied = true,
            evidence = Evidence.GPU_FRAME
        )
        assertTrue("應如實顯示 FAST：$label", label.contains("FAST"))
        assertFalse("不得把 FULL requested 當成光譜預覽：$label", label.contains("近似"))
        assertEquals(
            LiveFilmPreview.plan(EngineType.FAST, liveActive = true, effectApplied = true).previewLabel,
            label
        )
    }

    @Test
    fun previewDisabledForcesUnavailableLabelEvenWithFrameEvidence() {
        for (evidence in listOf(Evidence.NONE, Evidence.STREAM_ONLY, Evidence.ANALYSIS_FRAME, Evidence.GPU_FRAME)) {
            val status = PreviewStatusPolicy.status(
                engine = EngineType.SPECTRAL,
                stageName = PreviewStatusPolicy.STAGE_GPU,
                evidence = evidence,
                liveActive = true,
                effectApplied = true,
                previewEnabled = false
            )
            assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, status.liveLabel)
            assertFalse(status.claimsLiveFilm)
        }
    }
}
