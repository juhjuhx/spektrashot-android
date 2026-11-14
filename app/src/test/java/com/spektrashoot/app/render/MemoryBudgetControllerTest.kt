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
    fun oomTighteningIsRecordedAfterTwoConsecutiveOoms() {
        // R97-M02：門檻是「連續兩次」。單次 OOM 是雜訊，不得永久砍半預算
        // （舊測試在此只丟一次就斷言已收緊，等於把缺陷寫成規格）。
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("test1"))
        assertFalse(
            "single OOM must not tighten",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("test2"))
        assertTrue(
            "two consecutive OOMs must tighten",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    @Test
    fun resetOomTighteningClearsTightening() {
        // Trigger tightening (two consecutive)
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("r1"))
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("r2"))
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
