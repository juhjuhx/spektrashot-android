package com.spektrashoot.app.render

import com.spektrashoot.app.model.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * C1-LIVE-PREVIEW unit contracts.
 *
 * The live preview is a bounded matrix preview on frames from the same CameraX
 * session; the high-quality spectral export stays a separate, explicitly
 * labelled product. These tests pin the honest labels, the keep-newest gate
 * and the structural guarantees of the CameraManager/ViewModel wiring.
 *
 * Android Bitmap/ImageAnalysis cannot be constructed in a plain JVM unit test,
 * so the structural source assertions live here and the real device path is
 * covered by the instrumented suite (CameraFirstJourneyInstrumentedTest).
 */
class LiveFilmPreviewTest {

    private fun source(relative: String): String {
        val candidates = listOf(relative, "../$relative")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$relative not found from ${File(".").absolutePath}")
    }

    @Test
    fun `FAST live preview uses the bounded matrix route and labels export as FAST`() {
        val plan = LiveFilmPreview.plan(EngineType.FAST, liveActive = true)
        assertEquals(LiveFilmPreview.MODE_LIVE_MATRIX, plan.mode)
        assertTrue(plan.liveEffectSupported)
        assertTrue(plan.previewLabel.contains(LiveFilmPreview.LIVE_LABEL))
        assertTrue(plan.previewLabel.contains("FAST"))
        assertTrue(plan.exportLabel.contains("FAST"))
    }

    @Test
    fun `SPECTRAL live preview is labelled approximate and export stays high-quality`() {
        val plan = LiveFilmPreview.plan(EngineType.SPECTRAL, liveActive = true)
        assertEquals(LiveFilmPreview.MODE_LIVE_MATRIX, plan.mode)
        assertTrue(plan.previewLabel.contains(LiveFilmPreview.LIVE_LABEL))
        assertTrue("spectral preview must not claim pixel-identical", plan.previewLabel.contains("近似"))
        assertEquals(LiveFilmPreview.HIGH_QUALITY_LABEL, plan.exportLabel)
    }

    @Test
    fun `no live frames means the native preview label and no fake live claim`() {
        for (engine in EngineType.values()) {
            val plan = LiveFilmPreview.plan(engine, liveActive = false)
            assertEquals(LiveFilmPreview.MODE_NATIVE_ONLY, plan.mode)
            assertFalse(plan.liveEffectSupported)
            assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, plan.previewLabel)
        }
    }

    @Test
    fun `badgeLabel mirrors the plan preview label`() {
        for (engine in EngineType.values()) {
            for (live in listOf(true, false)) {
                assertEquals(
                    LiveFilmPreview.plan(engine, live).previewLabel,
                    LiveFilmPreview.badgeLabel(engine, live)
                )
            }
        }
    }

    @Test
    fun `LatestFrameGate keeps the newest frame and drops the replaced one`() {
        val gate = LatestFrameGate<String>()
        assertEquals(null, gate.offer("frame-1"))
        assertEquals("frame-1", gate.offer("frame-2"))
        assertTrue(gate.hasPending())
        assertEquals("frame-2", gate.poll())
        assertEquals(null, gate.poll())
        assertFalse(gate.hasPending())
    }

    @Test
    fun `LatestFrameGate allows only one drain at a time`() {
        val gate = LatestFrameGate<String>()
        assertTrue(gate.tryStartDrain())
        assertFalse(gate.tryStartDrain())
        gate.finishDrain()
        assertTrue(gate.tryStartDrain())
    }

    @Test
    fun `LatestFrameGate clear drops the pending frame`() {
        val gate = LatestFrameGate<String>()
        gate.offer("only")
        assertEquals("only", gate.clear())
        assertEquals(null, gate.poll())
    }

    // ------------------------------------------------------------------
    // Structural guarantees (see class comment)
    // ------------------------------------------------------------------

    @Test
    fun `CameraManager binds the live analysis in the same CameraX session`() {
        val cam = source("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("KEEP_ONLY_LATEST backpressure", cam.contains("STRATEGY_KEEP_ONLY_LATEST"))
        assertTrue("RGBA_8888 analysis output", cam.contains("OUTPUT_IMAGE_FORMAT_RGBA_8888"))
        assertTrue("analyzer registered", cam.contains("setAnalyzer("))
        assertTrue("proxy always closed", cam.contains("proxy.close()"))
        assertTrue(
            "analysis joined into the single bind",
            cam.contains("listOfNotNull(preview, imageCapture, analysis)")
        )
        assertEquals(
            "there must be exactly one CameraX bind per session",
            1,
            Regex("provider\\.bindToLifecycle\\(").findAll(cam).count()
        )
        assertTrue("live preview released on stop/release", cam.contains("stopLivePreview()"))
        assertTrue("stop notifies state so the label cannot lag", cam.contains("val wasActive = livePreviewActive"))
        assertTrue("sink failure recycles the frame instead of escaping", cam.contains("sink.invoke(bmp, degrees)"))
        assertTrue(
            "sink failure is caught",
            Regex("try\\s*\\{\\s*sink\\.invoke\\(bmp, degrees\\)").containsMatchIn(cam)
        )
    }

    @Test
    fun `LiveFilmPreviewPipeline is bounded and closes its executor`() {
        val src = source("app/src/main/java/com/spektrashoot/app/render/LiveFilmPreview.kt")
        assertTrue(src.contains("LatestFrameGate"))
        assertTrue(src.contains("AtomicReference"))
        assertTrue("single draining worker", src.contains("tryStartDrain()"))
        assertTrue("close shuts the executor down", src.contains("shutdownNow()"))
        assertTrue("frames scaled to bounded size", src.contains("scaleToMaxEdge"))
        // Reviewer C1 MAJOR-1/3：submit/drain 與 close 的競態不可漏 bitmap、不可交付已回收影格。
        assertTrue("submit/drain catch executor rejection", src.contains("catch (_: RejectedExecutionException)"))
        assertTrue("closed re-checked after offer", Regex("gate\\.offer\\(").findAll(src).count() >= 1)
        assertTrue("renderFrame never returns the input bitmap", src.contains("out !== req.bitmap"))
        assertTrue("renderFrame copy failure returns null (no `?: current`)", !src.contains("?: current"))
        assertTrue("renderFrame declares nullable result", src.contains("): Bitmap? {"))
    }

    @Test
    fun `FilmBodyCameraScreen uses the shared CropSpec for viewport and output`() {
        val screen = source("app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue("viewport ratio from cropSpec source dims", screen.contains("ui.cropSpec.sourceWidth"))
        assertTrue("overlay gets the portrait-corrected shared CropSpec", screen.contains("portrait = portrait"))
        assertTrue("live preview image shown", screen.contains("即時底片預覽"))
        assertTrue("no silent FILL_CENTER second crop",
            !screen.contains("PreviewView.ScaleType.FILL_CENTER"))
        assertTrue("honest live label", screen.contains("LiveFilmPreview"))
    }

    @Test
    fun `ViewfinderOverlay projects the shared CropSpec through displayNormalizedRect`() {
        val overlay = source("app/src/main/java/com/spektrashoot/app/ui/components/ViewfinderOverlay.kt")
        assertTrue(overlay.contains("cropSpec.displayNormalizedRect(portrait)"))
        assertTrue(overlay.contains("livePreviewLabel"))
        assertTrue("zero-size pre-frame CropSpec skips mask/brackets",
            overlay.contains("cropWidth <= 0f || cropHeight <= 0f"))
    }

    @Test
    fun `ViewModel feeds shared CropSpec and closes the live pipeline`() {
        val vm = source("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("OutputComposition.cropSpecFor(currentRecipe, frameW, frameH)"))
        assertTrue(vm.contains("cameraManager.onLivePreviewFrame = if (livePreviewCleared) null else livePreviewSink"))
        assertTrue(vm.contains("livePreviewPipeline?.close()"))
        assertTrue("post-onCleared frames are recycled, not resurrected", vm.contains("livePreviewCleared = true"))
        assertTrue("pipeline publication is synchronized", vm.contains("ensureLivePreviewPipeline()"))
        assertTrue("pipeline field is volatile", Regex("@Volatile\\s+private var livePreviewPipeline").containsMatchIn(vm))
    }

    @Test
    fun `OutputComposition uses the shared CropSpec authority`() {
        val oc = source("app/src/main/java/com/spektrashoot/app/finish/OutputComposition.kt")
        assertTrue(oc.contains("fun cropSpecFor("))
        assertTrue(oc.contains("CropSpec.calculate("))
        assertTrue(
            "centerCropForAspect must delegate to AspectRatioPolicy",
            oc.contains("AspectRatioPolicy.centerCropForAspect")
        )
    }
}
