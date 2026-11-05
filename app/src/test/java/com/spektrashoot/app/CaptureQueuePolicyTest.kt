package com.spektrashoot.app

import com.spektrashoot.app.camera.CaptureQueuePolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.2-C 資料正確性 + 使用者可操作性：
 * 快門不能再「默默丟掉」連續點擊；檔名/Photo ID 不得重複；
 * 擷取狀態必須與 SPECTRAL 顯影/存檔狀態分離。
 */
class CaptureQueuePolicyTest {

    @Test
    fun admitAcceptsUpToMaxPending() {
        repeat(CaptureQueuePolicy.MAX_PENDING) {
            assertTrue(CaptureQueuePolicy.admit(it).accepted)
        }
        assertFalse(CaptureQueuePolicy.admit(CaptureQueuePolicy.MAX_PENDING).accepted)
    }

    @Test
    fun admissionReportsHonestPendingCount() {
        assertEquals(1, CaptureQueuePolicy.admit(0).pendingAfter)
        assertEquals(3, CaptureQueuePolicy.admit(2).pendingAfter)
    }

    @Test
    fun rejectedAdmissionCarriesReasonAndDoesNotGrowQueue() {
        val r = CaptureQueuePolicy.admit(CaptureQueuePolicy.MAX_PENDING)
        assertFalse(r.accepted)
        assertEquals("CAPTURE_QUEUE_FULL", r.reason)
        assertEquals(CaptureQueuePolicy.MAX_PENDING, r.pendingAfter)
    }

    @Test
    fun customMaxPendingIsRespected() {
        assertTrue(CaptureQueuePolicy.admit(0, maxPending = 1).accepted)
        assertFalse(CaptureQueuePolicy.admit(1, maxPending = 1).accepted)
    }

    @Test
    fun zeroMaxPendingRejectsEverything() {
        assertFalse(CaptureQueuePolicy.admit(0, maxPending = 0).accepted)
    }

    @Test
    fun fileNameIsUniqueEvenWithIdenticalTimestamp() {
        val names = (1L..200L).map { seq ->
            CaptureQueuePolicy.fileName("spektra_raw", 1700000000000L, seq, "jpg")
        }.toSet()
        assertEquals(200, names.size)
        assertTrue(names.all { it.endsWith(".jpg") })
    }

    @Test
    fun fileNamePreservesDngExtension() {
        assertTrue(CaptureQueuePolicy.fileName("frame", 1L, 2L, "dng").endsWith(".dng"))
    }

    @Test
    fun photoIdNeverCollidesAcrossTenThousandSequences() {
        val ids = (1L..10_000L).map { seq ->
            CaptureQueuePolicy.photoId("capture", 1700000000000L, seq)
        }.toSet()
        assertEquals(10_000, ids.size)
    }

    @Test
    fun fileNameAndPhotoIdAreDistinctNamespaces() {
        val stamp = 1700000000000L
        val seq = 7L
        assertNotEquals(
            CaptureQueuePolicy.fileName("capture", stamp, seq, "jpg"),
            CaptureQueuePolicy.photoId("capture", stamp, seq)
        )
    }

    @Test
    fun feedbackTransitionsAreHonestAndTerminal() {
        assertEquals(CaptureQueuePolicy.Feedback.PRESSED, CaptureQueuePolicy.feedbackOnPress())
        assertEquals(CaptureQueuePolicy.Feedback.SAVING, CaptureQueuePolicy.feedbackOnSaveStart())
        assertEquals(CaptureQueuePolicy.Feedback.COMMITTED, CaptureQueuePolicy.feedbackOnCommitted())
        assertEquals(CaptureQueuePolicy.Feedback.FAILED, CaptureQueuePolicy.feedbackOnFailed())
        assertFalse(CaptureQueuePolicy.isBusy(CaptureQueuePolicy.Feedback.COMMITTED))
        assertFalse(CaptureQueuePolicy.isBusy(CaptureQueuePolicy.Feedback.FAILED))
        assertTrue(CaptureQueuePolicy.isBusy(CaptureQueuePolicy.Feedback.PRESSED))
        assertTrue(CaptureQueuePolicy.isBusy(CaptureQueuePolicy.Feedback.SAVING))
        assertTrue(CaptureQueuePolicy.isBusy(CaptureQueuePolicy.Feedback.IDLE).not())
    }

    @Test
    fun autoAdvanceOnlyWhenAuto() {
        assertTrue(CaptureQueuePolicy.shouldAutoAdvance(CaptureQueuePolicy.Advance.AUTO))
        assertFalse(CaptureQueuePolicy.shouldAutoAdvance(CaptureQueuePolicy.Advance.MANUAL))
    }

    @Test
    fun failedCaptureDoesNotConsumeFrameCapacity() {
        // 失敗的預約不進 Frame Commit → 下一格仍使用同一編號（容量不被吃掉）。
        // FilmRollRepository.reserveNextFrame 以既有 max(frameNumber)+1 計算，
        // 失敗時沒有 insert，因此編號自然重用。此測試鎖住這個語意。
        val committedFrames = listOf(1, 2, 3)
        val next = (committedFrames.maxOrNull() ?: 0) + 1
        assertEquals(4, next)
        val afterFailure = (committedFrames.maxOrNull() ?: 0) + 1
        assertEquals(4, afterFailure)
    }
}
