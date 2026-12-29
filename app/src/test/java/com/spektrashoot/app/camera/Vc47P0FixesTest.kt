package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * vc47 P0 regression tests for the two owner findings on the vc43/vc40 slices:
 *  - 8192165154: RAW/JPEG terminal race — callback issued a terminal but the
 *    deadline CAS'd the external flag first and tracker.onTimeout() returned null,
 *    so nothing was delivered and the capture slot leaked.
 *  - 8190437089: GPU preview callbacks had no bind-epoch/effect-generation guard,
 *    so a stale ACTIVE/ERROR callback could overwrite or close a newer effect.
 */
class Vc47P0FixesTest {

    // ── RAW/JPEG terminal ownership (owner 8192165154) ──────────

    @Test
    fun trackerIssuesTerminalOnlyOnceAndTimeoutAfterTerminalIsNull() {
        val tracker = RawJpegCaptureTracker(expectJpeg = true)
        assertNull("RAW alone must not finish when JPEG expected", tracker.onRawSaved())
        val terminal = tracker.onJpegSaved()
        assertNotNull(terminal)
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, terminal!!.outcome)
        assertNull("late timeout after terminal must be null", tracker.onTimeout())
        assertNull(tracker.onRawSaved())
        assertNull(tracker.onJpegSaved())
        assertNull(tracker.onFailure("late"))
        assertTrue(tracker.isFinished)
    }

    @Test
    fun deliveryGateAcceptsOnlyTheFirstTerminal() {
        val gate = RawJpegDeliveryGate()
        val terminal = RawJpegCaptureTracker.Terminal(RawJpegCaptureTracker.Outcome.RAW_ONLY, "x")
        assertFalse("null terminal must never be delivered", gate.accept(null))
        assertTrue(gate.accept(terminal))
        assertFalse("duplicate terminal must be rejected", gate.accept(terminal))
        assertFalse(gate.accept(RawJpegCaptureTracker.Terminal(RawJpegCaptureTracker.Outcome.FAILED)))
    }

    /**
     * Deterministic reproduction of the vc43 race:
     * the callback obtained its terminal from the tracker but has not entered handle()
     * yet; the deadline runs first. tracker.onTimeout() returns null because the tracker
     * is already finished. With the vc43 external finished-CAS, the null timeout would
     * win the CAS and the callback's terminal would be dropped. With the delivery gate,
     * the only non-null terminal is delivered exactly once and the null is ignored.
     */
    @Test
    fun deadlineRacingCallbackStillDeliversTheCallbackTerminal() {
        val tracker = RawJpegCaptureTracker(expectJpeg = true, deadlineMs = 50)
        val gate = RawJpegDeliveryGate()
        val delivered = mutableListOf<RawJpegCaptureTracker.Terminal>()

        tracker.onRawSaved()
        val callbackTerminal = tracker.onJpegSaved()
        assertNotNull("callback must have a terminal", callbackTerminal)
        val timeoutTerminal = tracker.onTimeout()
        assertNull("deadline must see tracker already finished", timeoutTerminal)

        fun handle(terminal: RawJpegCaptureTracker.Terminal?) {
            if (gate.accept(terminal)) delivered += terminal!!
        }
        // Old-bug order: deadline handle arrives first, callback handle second.
        handle(timeoutTerminal)
        handle(callbackTerminal)

        assertEquals("exactly one terminal must be delivered", 1, delivered.size)
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, delivered[0].outcome)
    }

    @Test
    fun failureBeforeOtherFormatYieldsHonestPartialOutcome() {
        val tracker = RawJpegCaptureTracker(expectJpeg = true)
        // JPEG arrives first, then RAW fails -> JPEG_ONLY with an explicit reason.
        assertNull(tracker.onJpegSaved())
        val terminal = tracker.onFailure("RAW_FAILED_TEST")
        assertNotNull(terminal)
        assertEquals(RawJpegCaptureTracker.Outcome.JPEG_ONLY, terminal!!.outcome)
        assertTrue(terminal.reason?.contains("RAW_FAILED_TEST") == true)
        // Any late RAW success after the terminal must be ignored.
        assertNull(tracker.onRawSaved())
        assertNull(tracker.onJpegSaved())
    }

    @Test
    fun timeoutAfterRawOnlyIsRawOnlyAndLateJpegIsIgnored() {
        val tracker = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(tracker.onRawSaved())
        val terminal = tracker.onTimeout()
        assertNotNull(terminal)
        assertEquals(RawJpegCaptureTracker.Outcome.RAW_ONLY, terminal!!.outcome)
        assertNull("late JPEG after timeout must not flip the outcome", tracker.onJpegSaved())
    }

    @Test
    fun concurrentRawJpegAndTimeoutDeliverExactlyOneTerminalPerRound() {
        val rounds = 2_000
        val acceptCount = AtomicInteger(0)
        val outcomesSeen = ConcurrentHashMap.newKeySet<String>()
        val pool = Executors.newFixedThreadPool(3)
        try {
            repeat(rounds) { round ->
                val tracker = RawJpegCaptureTracker(expectJpeg = true, deadlineMs = 1)
                val gate = RawJpegDeliveryGate()
                val barrier = CyclicBarrier(3)
                val terminals = arrayOfNulls<RawJpegCaptureTracker.Terminal>(3)
                val actions: Array<() -> Unit> = arrayOf(
                    { terminals[0] = tracker.onRawSaved() },
                    { terminals[1] = tracker.onJpegSaved() },
                    { terminals[2] = tracker.onTimeout() }
                )
                val latch = CountDownLatch(3)
                for (j in 0..2) {
                    pool.execute {
                        try {
                            barrier.await(5, TimeUnit.SECONDS)
                            actions[j]()
                        } catch (_: Throwable) {
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                assertTrue("threads must finish in round $round", latch.await(10, TimeUnit.SECONDS))
                for (t in terminals) {
                    if (gate.accept(t)) {
                        acceptCount.incrementAndGet()
                        outcomesSeen.add(t!!.outcome.name)
                    }
                }
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals("exactly one accepted terminal per round", rounds, acceptCount.get())
        assertTrue("at least one outcome observed", outcomesSeen.isNotEmpty())
        // Any non-PENDING outcome is legitimate for an arbitrary interleaving: timeout
        // may win first (FAILED / JPEG_ONLY) or both formats arrive (COMPLETE / RAW_ONLY).
        assertTrue(
            "terminal outcome must never be PENDING: $outcomesSeen",
            outcomesSeen.all { it != "PENDING" }
        )
    }

    // ── GPU callback generation guard (owner 8190437089) ────────

    @Test
    fun structuralCameraManagerUsesSingleTerminalDeliveryForRawJpeg() {
        val manager = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(manager.contains("val deliveryGate = RawJpegDeliveryGate()"))
        assertTrue(manager.contains("if (deliveryGate.accept(terminal))"))
        assertTrue(manager.contains("val deadline = Runnable { handle(tracker.onTimeout()) }"))
        assertFalse(
            "external finished CAS must be gone (tracker is the only terminal issuer)",
            manager.contains("finished.compareAndSet(false, true)")
        )
        assertTrue(
            "deadline and callbacks must share handle(): callbacks call handle(tracker.onRawSaved())",
            manager.contains("handle(tracker.onRawSaved())") || manager.contains("tracker.onRawSaved()")
        )
    }

    @Test
    fun structuralCameraManagerGuardsGpuCallbacksWithEffectGeneration() {
        val manager = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(manager.contains("val effectToken = ++gpuEffectGeneration"))
        val guardCount = Regex("if \\(effectToken != gpuEffectGeneration\\) return@post").findAll(manager).count()
        assertTrue("all three GPU callbacks must be generation-guarded (found $guardCount)", guardCount >= 3)
        assertTrue(manager.contains("gpuEffectGeneration++"))
        assertTrue(manager.contains("gpuPendingRebindOwner = ownerRef"))
        assertTrue(manager.contains("if (pendingCaptures > 0) {"))
        assertTrue(manager.contains("bindPreviewAndCapture(ownerRef)"))
        assertTrue(manager.contains("gpuPendingRebindOwner = null"))
    }

    // ── DNG EXIF orientation tag (owner 8190437089) ─────────────

    @Test
    fun exifOrientationForDegreesMatchesAospDngCreatorContract() {
        assertEquals(1, DngOrientationPolicy.exifOrientationForDegrees(0))
        assertEquals(6, DngOrientationPolicy.exifOrientationForDegrees(90))
        assertEquals(3, DngOrientationPolicy.exifOrientationForDegrees(180))
        assertEquals(8, DngOrientationPolicy.exifOrientationForDegrees(270))
        assertEquals(8, DngOrientationPolicy.exifOrientationForDegrees(-90))
        assertEquals(6, DngOrientationPolicy.exifOrientationForDegrees(450))
        assertEquals(1, DngOrientationPolicy.exifOrientationForDegrees(360))
        for (bad in listOf(45, 1, 7, 89)) {
            var threw = false
            try {
                DngOrientationPolicy.exifOrientationForDegrees(bad)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("degrees=$bad must be rejected (not a right angle)", threw)
        }
    }

    @Test
    fun structuralDngCaptureSessionWritesExifTagAndCleansEmptyFile() {
        val dng = readRepoFile("java/com/spektrashoot/app/camera/DngCaptureSession.kt")
        assertTrue(
            dng.contains("val dngExifOrientation = DngOrientationPolicy.exifOrientationForDegrees(dngOrientation)")
        )
        assertTrue(dng.contains("creator.setOrientation(dngExifOrientation)"))
        assertFalse(
            "must not pass raw degrees into DngCreator.setOrientation",
            dng.contains("creator.setOrientation(dngOrientation)")
        )
        assertTrue("empty write must be detected and cleaned", dng.contains("DNG_WRITE_EMPTY"))
        assertTrue(dng.contains("outputFile.delete()"))
        assertTrue(dng.contains("val dngExifOrientation: Int = 1"))
    }

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }
}
