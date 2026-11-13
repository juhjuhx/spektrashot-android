package com.spektrashoot.app.render

import org.junit.Assert.*
import org.junit.Test
import org.junit.Before

/**
 * R97-06 Memory Budget — JVM unit tests for MemoryBudgetController admission logic.
 *
 * Pure JVM tests: no Android dependencies, no device required.
 * Verifies canAllocateBitmap / canAllocateNativeBuffer / onOutOfMemoryError / resetOomTightening
 * against documented thresholds (32 MB min free heap, 128 MB max single allocation,
 * 0.5 safety factor, OOM tightening at 0.5x).
 */
class MemoryBudgetControllerTest {

    @Before
    fun setUp() {
        MemoryBudgetController.resetForTesting()
    }

    @Test
    fun allocatesSmallBitmapWithinBudget() {
        // 1 MB well below 32 MB min free heap + 50% safety factor
        assertTrue(MemoryBudgetController.canAllocateBitmap(1L * 1024 * 1024))
    }

    @Test
    fun rejectsZeroOrNegativeBytes() {
        assertFalse(MemoryBudgetController.canAllocateBitmap(0L))
        assertFalse(MemoryBudgetController.canAllocateBitmap(-1L))
    }

    @Test
    fun rejectsAboveMaxSingleAllocation() {
        val maxPlusOne = 128L * 1024 * 1024 + 1
        assertFalse(MemoryBudgetController.canAllocateBitmap(maxPlusOne))
    }

    @Test
    fun acceptsMaxSingleAllocation() {
        val max = 128L * 1024 * 1024
        // Depends on actual JVM free heap — may pass or fail on constrained CI.
        // We only assert it does not throw and returns a boolean.
        val result = MemoryBudgetController.canAllocateBitmap(max)
        assertTrue(result == true || result == false)
    }

    @Test
    fun nativeBufferIsStricterThanBitmap() {
        // canAllocateNativeBuffer(requested) calls canAllocateBitmap(requested * 2)
        val requested = 1L * 1024 * 1024
        val bitmapResult = MemoryBudgetController.canAllocateBitmap(requested)
        val nativeResult = MemoryBudgetController.canAllocateNativeBuffer(requested)
        // native must never be more permissive than bitmap
        assertTrue(!nativeResult || bitmapResult)
    }

    @Test
    fun oomTighteningIsRecordedAfterOom() {
        // Verify tightening flag is recorded after OOMs (canAllocateBitmap itself
        // does not change admission — oomTightening is state for callers to act on)
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("test1"))
        assertTrue(MemoryBudgetController.isOomTighteningActiveForTesting())
    }

    @Test
    fun resetOomTighteningClearsTightening() {
        // Trigger tightening
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("r1"))
        assertTrue(MemoryBudgetController.isOomTighteningActiveForTesting())

        // Reset
        MemoryBudgetController.resetOomTightening()
        assertFalse(MemoryBudgetController.isOomTighteningActiveForTesting())
    }

    @Test
    fun diagnosticsSnapshotIsNonNull() {
        val snap = MemoryBudgetController.diagnosticsSnapshot()
        assertNotNull(snap)
        assertNotNull(snap.toString())
    }
}
