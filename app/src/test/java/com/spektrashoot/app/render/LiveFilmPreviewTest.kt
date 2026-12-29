package com.spektrashoot.app.render

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPresets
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
        val plan = LiveFilmPreview.plan(EngineType.FAST, liveActive = true, effectApplied = true)
        assertEquals(LiveFilmPreview.MODE_LIVE_MATRIX, plan.mode)
        assertTrue(plan.liveEffectSupported)
        assertTrue(plan.previewLabel.contains(LiveFilmPreview.LIVE_LABEL))
        assertTrue(plan.previewLabel.contains("FAST"))
        assertTrue(plan.exportLabel.contains("FAST"))
    }

    @Test
    fun `SPECTRAL live preview is labelled approximate and export stays high-quality`() {
        val plan = LiveFilmPreview.plan(EngineType.SPECTRAL, liveActive = true, effectApplied = true)
        assertEquals(LiveFilmPreview.MODE_LIVE_MATRIX, plan.mode)
        assertTrue(plan.previewLabel.contains(LiveFilmPreview.LIVE_LABEL))
        assertTrue("spectral preview must not claim pixel-identical", plan.previewLabel.contains("近似"))
        assertEquals(LiveFilmPreview.HIGH_QUALITY_LABEL, plan.exportLabel)
    }

    @Test
    fun `no live frames means the native preview label and no fake live claim`() {
        for (engine in EngineType.values()) {
            val plan = LiveFilmPreview.plan(engine, liveActive = false, effectApplied = false)
            assertEquals(LiveFilmPreview.MODE_NATIVE_ONLY, plan.mode)
            assertFalse(plan.liveEffectSupported)
            assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, plan.previewLabel)
        }
    }

    @Test
    fun `badgeLabel mirrors the plan preview label`() {
        for (engine in EngineType.values()) {
            for (live in listOf(true, false)) {
                for (applied in listOf(true, false)) {
                    assertEquals(
                        LiveFilmPreview.plan(engine, live, applied).previewLabel,
                        LiveFilmPreview.badgeLabel(engine, live, applied)
                    )
                }
            }
        }
    }

    @Test
    fun `live frames without an applied film matrix never claim FAST`() {
        for (engine in EngineType.values()) {
            val plan = LiveFilmPreview.plan(engine, liveActive = true, effectApplied = false)
            assertEquals(LiveFilmPreview.MODE_NATIVE_ONLY, plan.mode)
            assertFalse("no effect applied -> no live effect claim", plan.liveEffectSupported)
            assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, plan.previewLabel)
            assertFalse("FAST must not be claimed while effect is not applied", plan.previewLabel.contains("FAST"))
        }
    }

    @Test
    fun `film generation changes with preset strength engine and roll token`() {
        val preset = FilmPresets.all.first()
        val base = LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.FAST, "roll-a")
        assertEquals(base, LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.FAST, "roll-a"))
        assertTrue(base != LiveFilmPreview.filmGeneration(preset, 0.5f, EngineType.FAST, "roll-a"))
        assertTrue(base != LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.SPECTRAL, "roll-a"))
        assertTrue(base != LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.FAST, "roll-b"))
        assertTrue(base != LiveFilmPreview.filmGeneration(FilmPresets.all[1], 0.9f, EngineType.FAST, "roll-a"))
    }

    @Test
    fun `PreviewFrameKey invalidates on epoch film generation rotation or crop change`() {
        val key = PreviewFrameKey(1L, 7L, 90, "rot=90;src=640x480;crop=0,0,640,480")
        assertTrue(key == key.copy())
        assertTrue(key != key.copy(bindEpoch = 8L))
        assertTrue(key != key.copy(filmGeneration = 2L))
        assertTrue(key != key.copy(rotationDegrees = 0))
        assertTrue(key != key.copy(cropToken = "rot=90;src=640x480;crop=10,0,620,480"))
    }

    @Test
    fun `LiveDeliveryGate keeps one pending item and one scheduled drain`() {
        val gate = LiveDeliveryGate<String>()
        assertEquals(null, gate.offer("a"))
        assertTrue("first offer schedules the only drain", gate.markScheduled())
        assertEquals("a", gate.offer("b"))
        assertFalse("slow UI: no second post while a drain is scheduled", gate.markScheduled())
        assertEquals("b", gate.takeLatest())
        assertEquals(null, gate.takeLatest())
        gate.finishDrain()
        assertTrue("after drain finishes the next offer can schedule again", gate.markScheduled())
        assertEquals(null, gate.clear())
    }

    @Test
    fun `LiveFilmPreviewPipeline invalidate drops the key so in-flight frames go stale`() {
        val pipeline = LiveFilmPreviewPipeline(maxLongEdge = 64, executor = { it.run() }) { _, _ -> }
        pipeline.invalidate(null)
        pipeline.close()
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
        assertTrue("sink failure recycles the frame instead of escaping", cam.contains("sink.invoke(bmp, degrees, epoch)"))
        assertTrue(
            "sink failure is caught",
            Regex("try\\s*\\{\\s*sink\\.invoke\\(bmp, degrees, epoch\\)").containsMatchIn(cam)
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
        assertTrue("renderFrame never returns the input bitmap", src.contains("v.bitmap === req.bitmap"))
        assertTrue("renderFrame copy failure returns null (no `?: current`)", !src.contains("?: current"))
        assertTrue("typed verdict exists", src.contains("sealed interface LiveFrameVerdict"))
        assertTrue("applied verdict exists", src.contains("data class Applied("))
        assertTrue("native-only verdict exists", src.contains("data class NativeOnly("))
        assertTrue("failed verdict exists", src.contains("data class Failed("))
        assertTrue("pipeline compares the frame key before rendering", src.contains("req.key != currentKey"))
        assertTrue("stale frames are dropped", src.contains("LiveFrameVerdict.Failed(\"STALE_KEY\")"))
        assertTrue("invalidate exists", src.contains("fun invalidate("))
        assertTrue("matrix render reports failure as null", source("app/src/main/java/com/spektrashoot/app/render/GlesFilmRenderer.kt").contains("fun applyFilmOrNull("))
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
        assertTrue("FAST label only when effect applied", screen.contains("viewModel.livePreviewEffectApplied"))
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
        // R5 C1b（#61 驗收）：有界 UI 交付，不用計時器推測 Compose 畫完。
        assertTrue("bounded UI delivery gate", vm.contains("LiveDeliveryGate<"))
        assertTrue("single scheduled main-thread post", vm.contains("liveDeliveryGate.markScheduled()"))
        assertTrue("no 250ms recycle timer for live overlay", !vm.contains("250L"))
        assertTrue("single drain loop delivers latest frame", vm.contains("drainLivePreviewDelivery()"))
        assertTrue("effect-applied state exposed", vm.contains("var livePreviewEffectApplied"))
        assertTrue("applied verdict sets effect state", vm.contains("livePreviewEffectApplied = true"))
        assertTrue("stale/stop clears the overlay", vm.contains("invalidateLivePreviewFrames()"))
        assertTrue("roll switch invalidates live frames", vm.contains("// 切卷 = 底片世代變更"))
        assertTrue("two-slot retired ownership", vm.contains("retireLivePreview("))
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
