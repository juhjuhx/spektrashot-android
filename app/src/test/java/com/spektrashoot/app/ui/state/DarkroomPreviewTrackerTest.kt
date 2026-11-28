package com.spektrashoot.app.ui.state

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-B — latest-wins preview queue with source-identity + generation checks.
 *
 * A darkroom preview call is async. If one request is still in flight when the
 * user opens a different photo or issues a newer render, the old callback must
 * not be allowed to overwrite the newer preview / resultPhoto. The coordinator
 * already dedupes by requestId internally, but switching photos issues no new
 * render, so the ViewModel needs its own generation + sourceKey gate.
 */
class DarkroomPreviewTrackerTest {

    @Test
    fun latestRequestWinsAndOlderTokenIsRejected() {
        val tracker = DarkroomPreviewTracker()
        val t1 = tracker.request("photo-A")
        assertTrue(tracker.accept(t1, "photo-A"))

        val t2 = tracker.request("photo-A") // slider moved: newer request same source
        assertFalse("older token must be rejected", tracker.accept(t1, "photo-A"))
        assertTrue(tracker.accept(t2, "photo-A"))
    }

    @Test
    fun switchingSourceInvalidatesInFlightRequest() {
        val tracker = DarkroomPreviewTracker()
        val t1 = tracker.request("photo-A")
        tracker.switchSource("photo-B") // user opened a different photo

        assertFalse(
            "a callback for A must not land after the user switched to B",
            tracker.accept(t1, "photo-A")
        )
    }

    @Test
    fun sourceIdentityMustMatchEvenForCurrentGeneration() {
        val tracker = DarkroomPreviewTracker()
        val t1 = tracker.request("photo-A")
        // Same generation, but a callback arriving for a different source key is stale.
        assertFalse("source identity mismatch must be rejected", tracker.accept(t1, "photo-B"))
    }

    @Test
    fun supersededRequestsAreCounted() {
        val tracker = DarkroomPreviewTracker()
        tracker.request("photo-A")
        tracker.request("photo-A")
        tracker.switchSource("photo-B")
        assertTrue("stale requests should be merged/counted", tracker.supersededCount >= 2L)
    }

    @Test
    fun clearInvalidatesAllInFlightCallbacks() {
        // RG-R99-02: back / retake / import / leaving the darkroom must
        // invalidate any callback still in flight, so it cannot resurrect the
        // old screen or clear a newer request's busy flag.
        val tracker = DarkroomPreviewTracker()
        val t1 = tracker.request("photo-A")
        tracker.clear()
        assertFalse("callback after clear must not write UI", tracker.accept(t1, "photo-A"))
    }

    @Test
    fun requestAfterClearIsAcceptedAndOldTokenStaysRejected() {
        val tracker = DarkroomPreviewTracker()
        val t1 = tracker.request("photo-A")
        tracker.clear()
        val t2 = tracker.request("photo-B")
        assertFalse("pre-clear token must stay rejected", tracker.accept(t1, "photo-A"))
        assertTrue("post-clear token must be accepted", tracker.accept(t2, "photo-B"))
    }

    @Test
    fun clearCountsAsSuperseded() {
        val tracker = DarkroomPreviewTracker()
        tracker.request("photo-A")
        val before = tracker.supersededCount
        tracker.clear()
        assertTrue("clear must count superseded callbacks", tracker.supersededCount > before)
    }
}
