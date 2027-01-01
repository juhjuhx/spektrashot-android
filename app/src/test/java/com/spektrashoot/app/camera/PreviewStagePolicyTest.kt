package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 #107 — 分層取景契約：
 * 冷啟動先只綁 Preview + ImageCapture（無 Analysis、無 GPU effect），串流起來後
 * 才逐層加 Analysis、再加 GPU effect；GPU 掛上但沒在時限內 swap 出畫面時，
 * 看門狗退到 WITH_ANALYSIS 並重綁，原生預覽永遠可見。
 */
class PreviewStagePolicyTest {

    private fun cameraManagerSource(): String {
        val candidates = listOf(
            "src/main/java/com/spektrashoot/app/camera/CameraManager.kt",
            "app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt",
            "../app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt"
        )
        for (c in candidates) {
            val f = java.io.File(c)
            if (f.exists()) return f.readText().replace("\r\n", "\n")
        }
        throw AssertionError("CameraManager.kt not found")
    }

    @Test
    fun nativeOnlyStageIsTheColdStartMinimumWithoutAnalysisGpu() {
        val stage = PreviewStagePolicy.Stage.NATIVE_ONLY
        assertFalse(PreviewStagePolicy.includesAnalysis(stage))
        assertFalse(PreviewStagePolicy.includesGpu(stage))
    }

    @Test
    fun stagesEscalateInOrderAndStopAtGpu() {
        assertEquals(
            PreviewStagePolicy.Stage.WITH_ANALYSIS,
            PreviewStagePolicy.next(PreviewStagePolicy.Stage.NATIVE_ONLY)
        )
        assertEquals(
            PreviewStagePolicy.Stage.WITH_GPU,
            PreviewStagePolicy.next(PreviewStagePolicy.Stage.WITH_ANALYSIS)
        )
        assertNull(PreviewStagePolicy.next(PreviewStagePolicy.Stage.WITH_GPU))
        assertTrue(PreviewStagePolicy.includesAnalysis(PreviewStagePolicy.Stage.WITH_ANALYSIS))
        assertTrue(PreviewStagePolicy.includesAnalysis(PreviewStagePolicy.Stage.WITH_GPU))
        assertFalse(PreviewStagePolicy.includesGpu(PreviewStagePolicy.Stage.WITH_ANALYSIS))
        assertTrue(PreviewStagePolicy.includesGpu(PreviewStagePolicy.Stage.WITH_GPU))
    }

    @Test
    fun gpuTimeoutFallsBackToAnalysisStageNotNativeReset() {
        assertEquals(
            PreviewStagePolicy.Stage.WITH_ANALYSIS,
            PreviewStagePolicy.afterGpuTimeout()
        )
        assertEquals(PreviewStagePolicy.Stage.NATIVE_ONLY, PreviewStagePolicy.from(false, false))
        assertEquals(PreviewStagePolicy.Stage.WITH_ANALYSIS, PreviewStagePolicy.from(true, false))
        assertEquals(PreviewStagePolicy.Stage.WITH_GPU, PreviewStagePolicy.from(true, true))
    }

    @Test
    fun cameraManagerStartsWithNativeOnlyStage() {
        val cm = cameraManagerSource()
        assertTrue(cm.contains("var previewStage: PreviewStagePolicy.Stage = PreviewStagePolicy.Stage.NATIVE_ONLY"))
        assertTrue(cm.contains("PreviewStagePolicy.includesAnalysis(previewStage)"))
        val gate = cm.indexOf("PreviewStagePolicy.includesAnalysis(previewStage)")
        val builder = cm.indexOf("ImageAnalysis.Builder()")
        assertTrue("analysis gate must precede ImageAnalysis.Builder()", gate in 0 until builder)
        assertTrue(cm.contains("!PreviewStagePolicy.includesGpu(previewStage)"))
        val gpuGate = cm.indexOf("!PreviewStagePolicy.includesGpu(previewStage)")
        val shouldAttach = cm.indexOf("GpuPreviewPolicy.shouldAttach(gpuPreviewStatus)")
        assertTrue("gpu stage gate must precede shouldAttach", gpuGate in 0 until shouldAttach)
    }

    @Test
    fun streamStartEscalatesOneStageAtATime() {
        val cm = cameraManagerSource()
        assertTrue(cm.contains("val nextStage = PreviewStagePolicy.next(previewStage)"))
        assertTrue(cm.contains("previewStage = nextStage"))
        assertTrue(cm.contains("if (epoch == bindEpoch) bindPreviewAndCapture(lifecycleOwner)"))
    }

    @Test
    fun gpuFirstFrameWatchdogDowngradesSilentBlackScreen() {
        val cm = cameraManagerSource()
        assertTrue(cm.contains("gpuEffect?.let { scheduleGpuFirstFrameWatchdog(epoch, it) }"))
        assertTrue(cm.contains("private fun scheduleGpuFirstFrameWatchdog(epoch: Long, effect: FilmPreviewEffect)"))
        assertTrue(cm.contains("val action = PreviewStagePolicy.watchdogAction("))
        assertTrue(cm.contains("if (action == PreviewStagePolicy.WatchdogAction.IGNORE) return"))
        assertTrue(cm.contains("previewStage = PreviewStagePolicy.afterGpuTimeout()"))
        assertTrue(cm.contains("previewDegradedReason = PreviewStagePolicy.REASON_GPU_FIRST_FRAME_TIMEOUT"))
        assertTrue(cm.contains("PreviewStagePolicy.GPU_FIRST_FRAME_TIMEOUT_MS"))
        assertEquals(
            "GPU_PREVIEW:FIRST_FRAME_TIMEOUT",
            PreviewStagePolicy.REASON_GPU_FIRST_FRAME_TIMEOUT
        )
    }

    @Test
    fun watchdogActionDefersRebindWhileCaptureIsPendingAndNeverDropsIt() {
        assertEquals(
            PreviewStagePolicy.WatchdogAction.IGNORE,
            PreviewStagePolicy.watchdogAction(active = true, sameEffect = true, sameEpoch = true, pendingCaptures = 0)
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.IGNORE,
            PreviewStagePolicy.watchdogAction(active = false, sameEffect = false, sameEpoch = true, pendingCaptures = 0)
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.IGNORE,
            PreviewStagePolicy.watchdogAction(active = false, sameEffect = true, sameEpoch = false, pendingCaptures = 0)
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.DEFER_REBIND,
            PreviewStagePolicy.watchdogAction(active = false, sameEffect = true, sameEpoch = true, pendingCaptures = 1)
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.REBIND_NOW,
            PreviewStagePolicy.watchdogAction(active = false, sameEffect = true, sameEpoch = true, pendingCaptures = 0)
        )
    }

    @Test
    fun watchdogRegistersDeferredRebindAndTimeoutReasonSurvivesItsOwnRebind() {
        val cm = cameraManagerSource()
        assertTrue(
            "pendingCaptures > 0 must register deferred rebind, not go dark",
            cm.contains("if (owner != null) gpuPendingRebindOwner = owner")
        )
        assertTrue(
            "bind must not erase FIRST_FRAME_TIMEOUT reason set by the watchdog",
            cm.contains("if (previewDegradedReason != PreviewStagePolicy.REASON_GPU_FIRST_FRAME_TIMEOUT) previewDegradedReason = null")
        )
    }

    @Test
    fun cameraManagerPausesWatchdogInBackgroundAndRearmsOnlyWhenStreamResumes() {
        val cm = cameraManagerSource()
        assertTrue(cm.contains("Lifecycle.Event.ON_STOP -> gpuWatchdog.pause()"))
        assertTrue(cm.contains("Lifecycle.Event.ON_START -> gpuWatchdog.resume(epoch, streaming = false)"))
        assertTrue(cm.contains("gpuWatchdog.resume(epoch, streaming = true)"))
        assertTrue(cm.contains("gpuWatchdog.disarm()"))
        assertTrue("watchdog must be armed through the pure state machine", cm.contains("gpuWatchdog.arm(epoch) { expiredEpoch -> handleGpuFirstFrameTimeout(expiredEpoch, effect) }"))
    }
}
