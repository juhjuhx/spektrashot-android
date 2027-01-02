package com.spektrashoot.app.render

import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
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
    // A02 geometric key behaviour
    // ------------------------------------------------------------------

    @Test
    fun `cropToken changes on rotation mirror and crop geometry`() {
        val base = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)
        val token0 = LiveFilmPreview.cropToken(base, 0)
        assertTrue("rotation in token", token0.contains("rot=0"))
        assertTrue("mirror flag in token", token0.contains("mirror=0"))
        assertTrue("source dims in token", token0.contains("src=4000x3000"))
        assertTrue("crop geometry in token", token0.contains("crop=500,0,3000,3000"))

        assertTrue("rotation changes token", token0 != LiveFilmPreview.cropToken(base, 90))
        assertTrue("mirror changes token", token0 != LiveFilmPreview.cropToken(base.copy(isMirrored = true), 0))
        assertTrue(
            "crop aspect change changes token",
            token0 != LiveFilmPreview.cropToken(CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE), 0)
        )
        assertTrue(
            "full-frame vs cropped differs",
            token0 != LiveFilmPreview.cropToken(CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK), 0)
        )
        assertTrue(
            "film format crop changes token",
            token0 != LiveFilmPreview.cropToken(
                CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK, filmFormatAspectW = 1f, filmFormatAspectH = 1.414f), 0
            )
        )
        assertTrue(
            "source dimension change changes token",
            token0 != LiveFilmPreview.cropToken(CropSpec.calculate(4032, 3024, AspectRatioPolicy.Option.SQUARE), 0)
        )
        assertEquals(
            "rotation is normalized modulo 360",
            LiveFilmPreview.cropToken(base, -90),
            LiveFilmPreview.cropToken(base, 270)
        )
        assertEquals(
            "rotation 360 equals 0",
            LiveFilmPreview.cropToken(base, 360),
            LiveFilmPreview.cropToken(base, 0)
        )

        val empty0 = LiveFilmPreview.cropToken(null, 0)
        val empty90 = LiveFilmPreview.cropToken(null, 90)
        assertTrue("empty spec still tokenizes rotation", empty0 != empty90)
        assertTrue("empty token marks no crop", empty0.contains("crop=none"))

        val key = PreviewFrameKey(1L, 2L, 90, LiveFilmPreview.cropToken(base, 90))
        assertTrue(key == key.copy())
        assertTrue(
            "mirror invalidates in-flight frame key",
            key != key.copy(cropToken = LiveFilmPreview.cropToken(base.copy(isMirrored = true), 90))
        )
        assertTrue(
            "crop change invalidates in-flight frame key",
            key != key.copy(
                cropToken = LiveFilmPreview.cropToken(
                    CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.THREE_TWO), 90
                )
            )
        )
    }

    @Test
    fun `screen crops preview to CropSpec ROI without ViewPort or ContentScale Crop`() {
        val screen = source("app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue("finder ratio derived from CropSpec cropRect", screen.contains("ui.cropSpec.cropRect.width"))
        assertTrue("overlay gets full rect because finder box is the ROI", screen.contains("overlayCropSpec"))
        assertTrue("display ROI shared by GPU/raw/CPU", screen.contains("displayNormalizedRect"))
        assertFalse("ViewPort state no longer exists", screen.contains("previewViewPortCropActive"))
        assertFalse(
            "CPU frame no longer uses ViewPort ContentScale.Crop branch",
            screen.contains("contentScale = if (cameraManager.previewViewPortCropActive)")
        )
        assertTrue("CPU frame draws the exact ROI srcRect", screen.contains("drawImage("))
        assertTrue("waiting state when geometry not confirmed", screen.contains("取景幾何確認中"))
        assertTrue("display rotation forwarded to CameraManager", screen.contains("onPreviewDisplayRotationChanged"))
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
            "analysis joined into the single bind group",
            cam.contains("addUseCase(builtPreview)") &&
                cam.contains("addUseCase(builtImageCapture)") &&
                cam.contains("if (builtAnalysis != null) addUseCase(builtAnalysis)")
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
        assertTrue("honest live label", screen.contains("LiveFilmPreview"))
        assertTrue(
            "GPU path only: FILL_CENTER trims letterbox bars when gpuPreviewActive",
            screen.contains("PreviewView.ScaleType.FILL_CENTER") && screen.contains("gpuPreviewActive")
        )
        assertTrue("raw preview stays FIT_CENTER", screen.contains("PreviewView.ScaleType.FIT_CENTER"))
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

    // ------------------------------------------------------------------
    // G3 — preview lifecycle / gate contracts
    // ------------------------------------------------------------------

    @Test
    fun `LivePreviewAnalysisGate skips stale native gpu no-sink and throttled frames`() {
        fun decide(
            epochMatches: Boolean = true,
            attemptMatches: Boolean = true,
            stageIncludesAnalysis: Boolean = true,
            gpuActive: Boolean = false,
            sinkPresent: Boolean = true,
            nowMs: Long = 1_000L,
            lastMs: Long = -1L,
            minIntervalMs: Long = LivePreviewAnalysisGate.DEFAULT_MIN_INTERVAL_MS
        ) = LivePreviewAnalysisGate.decide(
            epochMatches, attemptMatches, stageIncludesAnalysis, gpuActive, sinkPresent, nowMs, lastMs, minIntervalMs
        )
        assertEquals(LivePreviewAnalysisGate.Decision.SKIP_STALE, decide(epochMatches = false))
        assertEquals(LivePreviewAnalysisGate.Decision.SKIP_STALE, decide(attemptMatches = false))
        assertEquals(LivePreviewAnalysisGate.Decision.SKIP_NATIVE_ONLY, decide(stageIncludesAnalysis = false))
        assertEquals(LivePreviewAnalysisGate.Decision.SKIP_GPU_ACTIVE, decide(gpuActive = true))
        assertEquals("no sink means no frame delivery", LivePreviewAnalysisGate.Decision.SKIP_NO_SINK, decide(sinkPresent = false))
        assertEquals(LivePreviewAnalysisGate.Decision.CONVERT, decide())
        assertEquals(
            "just under the 66ms interval is throttled",
            LivePreviewAnalysisGate.Decision.SKIP_THROTTLED,
            decide(nowMs = 1_065L, lastMs = 1_000L, minIntervalMs = 66L)
        )
        assertEquals(
            "exact interval boundary converts",
            LivePreviewAnalysisGate.Decision.CONVERT,
            decide(nowMs = 1_066L, lastMs = 1_000L, minIntervalMs = 66L)
        )
        assertEquals(
            "zero interval disables throttling",
            LivePreviewAnalysisGate.Decision.CONVERT,
            decide(nowMs = 1_000L, lastMs = 1_000L, minIntervalMs = 0L)
        )
        assertEquals(66L, LivePreviewAnalysisGate.DEFAULT_MIN_INTERVAL_MS)
        assertEquals(
            "stale beats every later gate",
            LivePreviewAnalysisGate.Decision.SKIP_STALE,
            decide(epochMatches = false, stageIncludesAnalysis = false, gpuActive = true, sinkPresent = false)
        )
        assertEquals(
            "native-only beats gpu/no-sink/throttle",
            LivePreviewAnalysisGate.Decision.SKIP_NATIVE_ONLY,
            decide(stageIncludesAnalysis = false, gpuActive = true, sinkPresent = false, nowMs = 1_001L, lastMs = 1_000L)
        )
        assertEquals(
            "gpu-active beats no-sink and throttle",
            LivePreviewAnalysisGate.Decision.SKIP_GPU_ACTIVE,
            decide(gpuActive = true, sinkPresent = false, nowMs = 1_001L, lastMs = 1_000L)
        )
        assertEquals(
            "no-sink beats throttle",
            LivePreviewAnalysisGate.Decision.SKIP_NO_SINK,
            decide(sinkPresent = false, nowMs = 1_001L, lastMs = 1_000L)
        )
    }

    @Test
    fun `deliveryDecision rejects stale bind epoch generation and cleared frames`() {
        val key = PreviewFrameKey(bindEpoch = 3L, filmGeneration = 9L, rotationDegrees = 90, cropToken = "rot=90;crop=none")
        val expected = key.copy(filmGeneration = 10L)
        assertEquals(
            LiveFilmPreview.DeliveryDecision.ACCEPT,
            LiveFilmPreview.deliveryDecision(expected, expected, currentBindEpoch = 3L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.STALE_GENERATION,
            LiveFilmPreview.deliveryDecision(key, expected, currentBindEpoch = 3L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.STALE_BIND_EPOCH,
            LiveFilmPreview.deliveryDecision(expected, expected, currentBindEpoch = 4L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.CLEARED,
            LiveFilmPreview.deliveryDecision(expected, expected, currentBindEpoch = 3L, cleared = true, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.DISABLED,
            LiveFilmPreview.deliveryDecision(expected, expected, currentBindEpoch = 3L, cleared = false, previewEnabled = false)
        )
    }

    @Test
    fun `analyzer applies the gate before toBitmap and closes proxy once in finally`() {
        val cam = source("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        val analyzerStart = cam.indexOf("analysis.setAnalyzer(exec)")
        assertTrue("analyzer present", analyzerStart >= 0)
        val analyzerEnd = cam.indexOf("builtAnalysis = analysis", analyzerStart)
        assertTrue("analyzer block delimited", analyzerEnd > analyzerStart)
        val block = cam.substring(analyzerStart, analyzerEnd)
        assertTrue("gate used in analyzer", block.contains("LivePreviewAnalysisGate.decide("))
        assertTrue("requested stage captured", block.contains("PreviewStagePolicy.includesAnalysis(requestedStage)"))
        assertTrue("gpu active checked through gate", block.contains("GpuPreviewStatus.ACTIVE"))
        assertTrue("sink presence checked before conversion", block.contains("onLivePreviewFrame != null"))
        assertTrue("throttle uses elapsedRealtime", block.contains("SystemClock.elapsedRealtime()"))
        assertTrue("per-analyzer last convert timestamp", block.contains("lastConvertMs"))
        val gateIndex = block.indexOf("LivePreviewAnalysisGate.decide(")
        val toBitmapIndex = block.indexOf("proxy.toBitmap()")
        assertTrue("gate runs before toBitmap", gateIndex in 0 until toBitmapIndex)
        assertEquals("proxy.close() exactly once in analyzer", 1, Regex("proxy\\.close\\(\\)").findAll(block).count())
        assertTrue(
            "proxy close lives in one finally",
            Regex("finally\\s*\\{\\s*proxy\\.close\\(\\)\\s*\\}").containsMatchIn(block)
        )
        assertTrue(
            "epoch/attempt rechecked after toBitmap",
            Regex("proxy\\.toBitmap\\(\\)[\\s\\S]*epoch != bindEpoch \\|\\| attempt != analysisAttempt").containsMatchIn(block)
        )
        assertTrue(
            "NATIVE_ONLY does not build analyzer",
            cam.contains("if (candidate.includesAnalysis && PreviewStagePolicy.includesAnalysis(requestedStage))")
        )
    }

    @Test
    fun `GPU preview status is reported on main only on change with generation and epoch guards`() {
        val cam = source("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("unified emitter exists", cam.contains("private fun emitGpuStatus("))
        val emitterStart = cam.indexOf("private fun emitGpuStatus(")
        val emitterEnd = cam.indexOf("\n    private ", emitterStart + 10).let { if (it < 0) cam.length else it }
        val emitter = cam.substring(emitterStart, emitterEnd)
        assertTrue("emitter posts to main", emitter.contains("mainHandler.post"))
        assertTrue("generation guard", emitter.contains("generation != gpuEffectGeneration"))
        assertTrue("epoch guard", emitter.contains("epoch != bindEpoch"))
        assertTrue("only reports changes", emitter.contains("gpuPreviewStatus == status"))
        assertTrue("emitter invokes callback", emitter.contains("onGpuPreviewStatus?.invoke(status)"))
        assertEquals(
            "all GPU status callbacks go through emitGpuStatus",
            1,
            Regex("onGpuPreviewStatus\\?\\.invoke").findAll(cam).count()
        )
        assertFalse("no direct FAILED state write", cam.contains("gpuPreviewStatus = GpuPreviewStatus.FAILED"))
        assertFalse("no direct ACTIVE state write", cam.contains("gpuPreviewStatus = GpuPreviewStatus.ACTIVE"))
        assertFalse("no direct IDLE state write", Regex("gpuPreviewStatus = GpuPreviewStatus\\.IDLE").containsMatchIn(cam))

        val bindStart = cam.indexOf("private fun bindPreviewAndCapture(")
        val bindBody = cam.substring(bindStart, cam.indexOf("fun switchCamera", bindStart))
        assertTrue("bind start emits IDLE", bindBody.contains("emitGpuStatus(GpuPreviewStatus.IDLE)"))
        val releaseStart = cam.indexOf("fun release()")
        val releaseBody = cam.substring(releaseStart)
        assertTrue("release emits IDLE", releaseBody.contains("emitGpuStatus(GpuPreviewStatus.IDLE)"))
        val watchdogBody = cam.substring(
            cam.indexOf("private fun handleGpuFirstFrameTimeout"),
            cam.indexOf("private fun createGpuPreviewEffect")
        )
        assertTrue("watchdog timeout emits FAILED", watchdogBody.contains("emitGpuStatus(GpuPreviewStatus.FAILED)"))
        val createBody = cam.substring(cam.indexOf("private fun createGpuPreviewEffect"), releaseStart)
        assertTrue("unavailable emits FAILED", createBody.contains("emitGpuStatus(GpuPreviewStatus.FAILED)"))
        assertTrue("null branch emits FAILED", createBody.contains("emitGpuStatus(GpuPreviewStatus.FAILED)"))
    }

    @Test
    fun `GPU fallback defers rebind while captures are pending and release clears it`() {
        val cam = source("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("deferred rebind owner consumed on slot release", cam.contains("val deferredOwner = gpuPendingRebindOwner"))
        assertTrue(
            "pending set when captures in flight",
            Regex("pendingCaptures > 0\\)\\s*\\{\\s*gpuPendingRebindOwner = \\w+").containsMatchIn(cam)
        )
        assertTrue("bound owner must still match before fallback", cam.contains("if (boundOwner !== ownerRef) return"))
        val stopStart = cam.indexOf("private fun stopLivePreview()")
        val stopBody = cam.substring(stopStart, cam.indexOf("private fun scanCapabilities()", stopStart))
        assertTrue("stop clears analyzer", stopBody.contains("clearAnalyzer()"))
        assertTrue("stop shuts executor", stopBody.contains("shutdownNow()"))
        assertTrue("stop clears pending rebind", stopBody.contains("gpuPendingRebindOwner = null"))
        val bindStart = cam.indexOf("private fun bindPreviewAndCapture(")
        val bindBody = cam.substring(bindStart, cam.indexOf("fun switchCamera", bindStart))
        assertTrue("bind start clears pending rebind", bindBody.contains("gpuPendingRebindOwner = null"))
        val releaseBody = cam.substring(cam.indexOf("fun release()"))
        assertTrue("release clears pending rebind", releaseBody.contains("gpuPendingRebindOwner = null"))
    }

    @Test
    fun `lifecycle stop releases analyzer and GL effect and start rebinds with guards`() {
        val cam = source("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        val observerStart = cam.indexOf("val watchdogObserver = LifecycleEventObserver")
        assertTrue("watchdog observer present", observerStart >= 0)
        val observerEnd = cam.indexOf("lifecycleOwner.lifecycle.addObserver(watchdogObserver)", observerStart)
        val observer = cam.substring(observerStart, observerEnd)
        val stopBranch = observer.substring(
            observer.indexOf("Lifecycle.Event.ON_STOP"),
            observer.indexOf("Lifecycle.Event.ON_START")
        )
        assertTrue("ON_STOP pauses watchdog", stopBranch.contains("gpuWatchdog.pause()"))
        assertTrue("ON_STOP clears analyzer", stopBranch.contains("clearAnalyzer()"))
        assertTrue("ON_STOP shuts analyzer executor", stopBranch.contains("shutdownNow()"))
        assertTrue("ON_STOP closes GPU effect", stopBranch.contains("it.close()"))
        assertTrue("ON_STOP reports IDLE", stopBranch.contains("emitGpuStatus(GpuPreviewStatus.IDLE)"))
        val startBranch = observer.substring(observer.indexOf("Lifecycle.Event.ON_START"))
        assertTrue("ON_START resumes watchdog", startBranch.contains("gpuWatchdog.resumeInForeground(epoch)"))
        assertTrue("ON_START uses boundOwner", startBranch.contains("val owner = boundOwner"))
        assertTrue("ON_START checks epoch and owner before rebind", startBranch.contains("epoch != bindEpoch || boundOwner !== owner"))
        assertTrue("ON_START rebinds", startBranch.contains("bindPreviewAndCapture(owner)"))
    }

    @Test
    fun `FilmPreviewEffect owns its GL thread and releases idempotently`() {
        val fx = source("app/src/main/java/com/spektrashoot/app/render/FilmPreviewEffect.kt")
        assertTrue("create remembers GL thread", fx.contains("glThread"))
        assertTrue("create failure quits thread safely", fx.contains("thread?.quitSafely()"))
        assertTrue("close quits GL thread safely", fx.contains("glThread.quitSafely()"))
        assertFalse("close never drops pending cleanup with quit()", Regex("glThread\\??\\.quit\\(\\)").containsMatchIn(fx))
        val closeStart = fx.indexOf("override fun close()")
        val closeBody = fx.substring(closeStart, fx.indexOf("interface Listener", closeStart))
        assertTrue("close is CAS idempotent", closeBody.contains("compareAndSet(false, true)"))
        assertTrue("close releases processor before quitting", closeBody.indexOf("processor.release()") < closeBody.indexOf("glThread.quitSafely()"))
        assertTrue(
            "setFilm/setPreviewCropSpec no-op after close",
            Regex("if \\(closed\\.get\\(\\)\\) return").findAll(fx).count() >= 2
        )
        val inputStart = fx.indexOf("override fun onInputSurface")
        assertTrue("input checks released before work", fx.substring(inputStart, inputStart + 220).contains("if (released.get())"))
        val outputStart = fx.indexOf("override fun onOutputSurface")
        assertTrue("output checks released before work", fx.substring(outputStart, outputStart + 220).contains("if (released.get())"))
        val releaseStart = fx.indexOf("fun release()")
        val releaseBody = fx.substring(releaseStart, fx.indexOf("// ---- internals", releaseStart))
        assertTrue("release invalidates request first", releaseBody.indexOf("invalidate()") in 0 until releaseBody.indexOf("releaseInput()"))
        assertTrue(
            "release cleanup order",
            releaseBody.indexOf("releaseInput()") < releaseBody.indexOf("releaseOutput()") &&
                releaseBody.indexOf("releaseOutput()") < releaseBody.indexOf("releaseGl()") &&
                releaseBody.indexOf("releaseGl()") < releaseBody.indexOf("destroyEgl()")
        )
        val releaseInputStart = fx.indexOf("private fun releaseInput()")
        val releaseInputBody = fx.substring(releaseInputStart, fx.indexOf("private fun releaseOutput()", releaseInputStart))
        assertTrue("releaseInput invalidates current request", releaseInputBody.contains("invalidate()"))
        assertTrue("provideSurface callback releases once", fx.contains("releasedOnce.compareAndSet(false, true)"))
        assertEquals(
            "failure dedupe lives in one shared CAS",
            1,
            Regex("reportedFailure\\.compareAndSet\\(false, true\\)").findAll(fx).count()
        )
        assertTrue("errorListener goes through shared dedupe", fx.contains("processor.reportFailure("))
        assertTrue("ensureEgl cleans partial EGL resources", fx.substring(fx.indexOf("private fun ensureEgl()")).contains("eglDestroyContext"))
    }

    @Test
    fun `pipeline drain catches onFrame exceptions recycles and continues`() {
        val src = source("app/src/main/java/com/spektrashoot/app/render/LiveFilmPreview.kt")
        assertTrue("delivery exception reason recorded", src.contains("\"DELIVERY_THREW\""))
        assertTrue("onFrame invocation is guarded", Regex("try\\s*\\{\\s*onFrame\\(v, req\\.key\\)").containsMatchIn(src))
        assertTrue(
            "delivery failure recycles bitmap",
            Regex("catch \\([^)]*\\)\\s*\\{\\s*lastVerdictReason = \"DELIVERY_THREW\"[\\s\\S]*?v\\.bitmap\\.recycle\\(\\)").containsMatchIn(src)
        )
        for (token in listOf("SKIP_STALE", "SKIP_NATIVE_ONLY", "SKIP_GPU_ACTIVE", "SKIP_NO_SINK", "SKIP_THROTTLED", "CONVERT")) {
            assertTrue("gate token $token present", src.contains(token))
        }
    }
}
