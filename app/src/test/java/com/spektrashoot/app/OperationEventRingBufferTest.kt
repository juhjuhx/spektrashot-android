package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.OperationEventCode
import com.spektrashoot.app.diagnostics.OperationEventName
import com.spektrashoot.app.diagnostics.OperationEventOutcome
import com.spektrashoot.app.diagnostics.OperationEventRingBuffer
import com.spektrashoot.app.diagnostics.OperationTraceEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationEventRingBufferTest {
    @Test
    fun ringRetainsNewestEventsAndCountsEvictions() {
        val ring = OperationEventRingBuffer(capacity = 2)
        ring.add(OperationTraceEvent(1, OperationEventName.SHUTTER_PRESSED, OperationEventOutcome.OBSERVED, OperationEventCode.NONE))
        ring.add(OperationTraceEvent(2, OperationEventName.IMAGE_CAPTURE, OperationEventOutcome.STARTED, OperationEventCode.NONE))
        ring.add(OperationTraceEvent(3, OperationEventName.ORIGINAL_ASSET_PERSISTED, OperationEventOutcome.SUCCEEDED, OperationEventCode.NONE))

        assertEquals(listOf(2L, 3L), ring.snapshot().map { it.timestampMs })
        assertEquals(1L, ring.droppedCount())
        assertTrue(ring.toJsonArray().contains("ORIGINAL_ASSET_PERSISTED"))
        assertFalse(ring.toJsonArray().contains("file://"))
    }

    @Test
    fun restoreKeepsMostRecentEntriesAndExistingDropCount() {
        val ring = OperationEventRingBuffer(capacity = 2)
        ring.restore(
            (1L..3L).map {
                OperationTraceEvent(it, OperationEventName.FRAME_COMMITTED, OperationEventOutcome.SUCCEEDED, OperationEventCode.NONE)
            },
            droppedCount = 4
        )
        assertEquals(listOf(2L, 3L), ring.snapshot().map { it.timestampMs })
        assertEquals(5L, ring.droppedCount())
    }

    @Test(expected = IllegalArgumentException::class)
    fun capacityMustBePositive() {
        OperationEventRingBuffer(capacity = 0)
    }
}
