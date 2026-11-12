package com.spektrashoot.app.render

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * T03 — MemoryBudgetController JVM tests.
 *
 * Tests the core admission logic without Android dependencies:
 * - canAllocateBitmap rejects oversized requests
 * - canAllocateBitmap respects OOM tightening
 * - computeSafeInSampleSize returns appropriate downscale factors
 * - OOM error recording and reset
 */
class MemoryBudgetControllerTest {

    @Before
    fun setUp() {
        MemoryBudgetController.resetForTesting()
    }

    // -- canAllocateBitmap --

    @Test
    fun canAllocateBitmap_rejectsNegativeSize() {
        assertFalse(MemoryBudgetController.canAllocateBitmap(-1L))
        assertFalse(MemoryBudgetController.canAllocateBitmap(0L))
    }

    @Test
    fun canAllocateBitmap_rejectsOversizedRequest() {
        // MAX_SINGLE_ALLOCATION_BYTES = 128 MB; 512 MB must be rejected
        val request = 512L * 1024 * 1024
        assertFalse(MemoryBudgetController.canAllocateBitmap(request))
    }

    @Test
    fun canAllocateBitmap_acceptsSmallRequest() {
        // 1 MB should always be acceptable on JVM test heap
        val request = 1L * 1024 * 1024
        assertTrue(MemoryBudgetController.canAllocateBitmap(request))
    }

    @Test
    fun canAllocateBitmap_respectsOomTightening() {
        MemoryBudgetController.resetForTesting()
        assertFalse(MemoryBudgetController.isOomTighteningActiveForTesting())

        // Simulate OOM
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("test"))
        assertTrue(MemoryBudgetController.isOomTighteningActiveForTesting())

        // 64 MB should still be OK after tightening (tightened max = 128 * 0.5 = 64)
        val request = 32L * 1024 * 1024
        assertTrue(MemoryBudgetController.canAllocateBitmap(request))

        // 100 MB > tightened max (64 MB) → reject
        val bigRequest = 100L * 1024 * 1024
        assertFalse(MemoryBudgetController.canAllocateBitmap(bigRequest))
    }

    @Test
    fun resetOomTightening_clearsFlag() {
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("test"))
        assertTrue(MemoryBudgetController.isOomTighteningActiveForTesting())

        MemoryBudgetController.resetOomTightening()
        assertFalse(MemoryBudgetController.isOomTighteningActiveForTesting())
    }

    // -- canAllocateNativeBuffer --

    @Test
    fun canAllocateNativeBuffer_usesDoubleCheck() {
        // canAllocateNativeBuffer(requestedBytes) → canAllocateBitmap(requestedBytes * 2)
        // 100 MB native → checks 200 MB bitmap budget → reject (200 > 128)
        val request = 100L * 1024 * 1024
        assertFalse(MemoryBudgetController.canAllocateNativeBuffer(request))

        // 20 MB native → checks 40 MB bitmap → accept
        val small = 20L * 1024 * 1024
        assertTrue(MemoryBudgetController.canAllocateNativeBuffer(small))
    }

    // -- computeSafeInSampleSize --

    @Test
    fun computeSafeInSampleSize_respectsMaxLongEdge() {
        // 12 MP photo (4000x3000), maxLongEdge=2048
        val sample = MemoryBudgetController.computeSafeInSampleSize(4000, 3000, 2048)
        // 4000/2=2000 <= 2048 → sample=1 would keep long edge at 4000 > 2048
        // Actually maxLongEdge is applied first: effW = 4000 * (2048/4000) = 2048
        // so sample=1 with adjusted 2048x1536 = 3.1 MP * 4 bytes = ~12.5 MB → should accept
        assertTrue("sample=$sample should be <= 2 for 12MP", sample <= 2)
    }

    @Test
    fun computeSafeInSampleSize_50mpPhoto() {
        // 50 MP photo (10000x8000), maxLongEdge=2560
        val sample = MemoryBudgetController.computeSafeInSampleSize(10000, 8000, 2560)
        // 10000/4=2500 <= 2560, 8000/4=2000 → sample=4 gives ~20 MP which is large
        // But memory budget may push it higher
        assertTrue("sample=$sample should be >= 1", sample >= 1)
        assertTrue("sample=$sample should be a power of 2", sample and (sample - 1) == 0)
    }

    @Test
    fun computeSafeInSampleSize_invalidDimensions() {
        assertEquals(1, MemoryBudgetController.computeSafeInSampleSize(0, 0))
        assertEquals(1, MemoryBudgetController.computeSafeInSampleSize(-1, 1000))
    }

    @Test
    fun computeSafeInSampleSize_noMaxLongEdge() {
        val sample = MemoryBudgetController.computeSafeInSampleSize(1000, 800, 999999)
        // 1000x800 = 3.2 MB * 4 bytes = ~12.8 MB — always within budget
        assertEquals(1, sample)
    }

    // -- diagnosticsSnapshot --

    @Test
    fun diagnosticsSnapshot_returnsExpectedFormat() {
        val snap = MemoryBudgetController.diagnosticsSnapshot()
        assertTrue(snap.contains("heap used="))
        assertTrue(snap.contains("free="))
        assertTrue(snap.contains("max="))
        assertTrue(snap.contains("oomTightening="))
    }
}
