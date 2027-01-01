package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.render.LiveFilmPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0 #107 lane D（UI 接真狀態）：取景層 + 像素證據的誠實呈現。
 * 純行為斷言（非 source 字串）：NONE / STREAM_ONLY 不得宣稱即時底片。
 */
class PreviewStatusPolicyTest {

    @Test
    fun noneAndStreamOnlyNeverClaimLiveFilm() {
        for (evidence in listOf(Evidence.NONE, Evidence.STREAM_ONLY)) {
            for (engine in listOf(EngineType.FAST, EngineType.SPECTRAL)) {
                val label = PreviewStatusPolicy.liveLabel(
                    engine = engine,
                    liveActive = true,
                    effectApplied = true,
                    evidence = evidence
                )
                assertEquals("evidence=$evidence engine=$engine", LiveFilmPreview.UNAVAILABLE_LABEL, label)
                assertFalse("$evidence 不可宣稱即時底片", PreviewStatusPolicy.claimsLiveFilm(label))
            }
        }
    }

    @Test
    fun frameEvidenceAllowsLiveFilmClaim() {
        for (evidence in listOf(Evidence.ANALYSIS_FRAME, Evidence.GPU_FRAME)) {
            val label = PreviewStatusPolicy.liveLabel(
                engine = EngineType.FAST,
                liveActive = true,
                effectApplied = true,
                evidence = evidence
            )
            assertTrue("evidence=$evidence 應可宣稱即時底片：$label", PreviewStatusPolicy.claimsLiveFilm(label))
        }
    }

    @Test
    fun frameEvidenceWithoutEffectStillDoesNotClaimFast() {
        val label = PreviewStatusPolicy.liveLabel(
            engine = EngineType.FAST,
            liveActive = true,
            effectApplied = false,
            evidence = Evidence.ANALYSIS_FRAME
        )
        assertFalse(label.contains("FAST"))
    }

    @Test
    fun statusLineSeparatesStageFromEvidence() {
        val status = PreviewStatusPolicy.status(
            engine = EngineType.FAST,
            stageName = PreviewStatusPolicy.STAGE_NATIVE,
            evidence = Evidence.STREAM_ONLY,
            liveActive = true,
            effectApplied = false
        )
        assertTrue(status.stageLabel.contains("原生預覽"))
        assertTrue(status.evidenceLabel.contains("尚無像素證據"))
        assertTrue(status.line.contains(" · "))
        assertFalse(status.claimsLiveFilm)
        assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, status.liveLabel)
    }

    @Test
    fun stageLabelsCoverThreeStages() {
        assertTrue(PreviewStatusPolicy.stageLabel("WITH_GPU").contains("GPU"))
        assertTrue(PreviewStatusPolicy.stageLabel("WITH_ANALYSIS").contains("分析"))
        assertTrue(PreviewStatusPolicy.stageLabel("NATIVE_ONLY").contains("原生"))
        // 未知值也不能假裝成 GPU 層
        assertFalse(PreviewStatusPolicy.stageLabel("SOMETHING_ELSE").contains("GPU"))
    }

    @Test
    fun controlNoteBlankMeansNoLine() {
        assertNull(PreviewStatusPolicy.controlNoteLine(""))
        assertNull(PreviewStatusPolicy.controlNoteLine("   "))
        assertNull(PreviewStatusPolicy.controlNoteLine(null))
        assertEquals("控制未套用：鏡頭未曝光", PreviewStatusPolicy.controlNoteLine("鏡頭未曝光"))
    }

    @Test
    fun torchDisabledWithoutFlashAndWhileBusy() {
        assertFalse(PreviewStatusPolicy.torchEnabled(busy = false, hasFlash = false, torchOn = false))
        assertTrue(PreviewStatusPolicy.torchEnabled(busy = false, hasFlash = true, torchOn = false))
        assertFalse(PreviewStatusPolicy.torchEnabled(busy = true, hasFlash = true, torchOn = true))
        assertTrue("已亮時仍可關閉", PreviewStatusPolicy.torchEnabled(busy = false, hasFlash = false, torchOn = true))
    }

    @Test
    fun screenConsumesHonestPreviewFieldsFromUiState() {
        val screen = repoFile("app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue(screen.contains("stageName = ui.previewStage"))
        assertTrue(screen.contains("evidence = ui.previewEvidence"))
        assertTrue(screen.contains("PreviewStatusPolicy.controlNoteLine(ui.controlNote)"))
        assertTrue(screen.contains("previewLabel = previewStatus.liveLabel"))
        assertTrue(screen.contains("previewStatusLine = previewStatus.line"))
        assertTrue(screen.contains("controlNote = controlNoteLine"))
        assertTrue(screen.contains("livePreviewLabel = previewStatus.liveLabel"))
        assertTrue(screen.contains("PreviewStatusPolicy.torchEnabled(busy, ui.finder.flash, ui.finder.torch)"))
    }

    private fun repoFile(rel: String): String {
        val candidates = listOf(rel, "app/../$rel", "../$rel")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: error("repo file not found: $rel (cwd=${File(".").absolutePath})")
    }
}
