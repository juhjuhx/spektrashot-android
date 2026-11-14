package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * R97-M01/M02 — 記憶體預算：低記憶體裝置與 OOM 收緊門檻。
 *
 * 兩個真實缺陷（R9.7 實際源碼）：
 *
 * 1. `MemoryBudgetController.initialise(totalMemMb, isLowRamDevice, deviceLocalHeapBytes)`
 *    **從來沒有任何呼叫點**（全專案 grep 只有定義本身）。因此
 *    `isLowRamDevice` 與 `totalMemMb` 是死參數：一台 2GB 的低階機
 *    與 16GB 旗艦拿到完全一樣的准入預算。Android 明確提供
 *    `ActivityManager.isLowRamDevice()` 就是為了這種情境。
 *
 * 2. `OOM_TIGHTEN_THRESHOLD = 2` 宣告了卻從未使用。KDoc 寫的是
 *    「if we see N OOMs in a row, we tighten the budget」，實作卻在
 *    **第一次** OOM 就永久收緊一半，直到有人呼叫 reset。
 *    一次瞬時 OOM（例如系統其他程序短暫搶記憶體）就會讓整個行程
 *    之後都用一半預算，這是與文件不符的行為。
 */
class MemoryBudgetPolicyTest {

    @Before
    fun setUp() {
        MemoryBudgetController.resetForTesting()
    }

    // -------------------------------------------------- Low-RAM 裝置

    @Test
    fun lowRamDeviceGetsStricterBudgetThanFlagship() {
        // 同一筆請求，低記憶體裝置必須比旗艦更嚴格（或至少不更寬鬆）。
        MemoryBudgetController.initialiseForTesting(
            totalMemMb = 16_384,
            isLowRamDevice = false,
            deviceLocalHeapBytes = 512L * 1024 * 1024
        )
        val flagshipMax = MemoryBudgetController.maxSingleAllocationBytesForTesting()

        MemoryBudgetController.initialiseForTesting(
            totalMemMb = 2_048,
            isLowRamDevice = true,
            deviceLocalHeapBytes = 128L * 1024 * 1024
        )
        val lowRamMax = MemoryBudgetController.maxSingleAllocationBytesForTesting()

        assertTrue(
            "low-RAM max ($lowRamMax) must be strictly below flagship max ($flagshipMax)",
            lowRamMax < flagshipMax
        )
    }

    @Test
    fun lowRamDeviceRejectsAllocationFlagshipAccepts() {
        // 具體後果：一個 64MB 的 bitmap 在旗艦可過、在低階機必須被拒。
        val request = 64L * 1024 * 1024

        MemoryBudgetController.initialiseForTesting(
            totalMemMb = 16_384, isLowRamDevice = false,
            deviceLocalHeapBytes = 512L * 1024 * 1024
        )
        val flagshipAllowed = MemoryBudgetController.canAllocateBitmap(request)

        MemoryBudgetController.initialiseForTesting(
            totalMemMb = 2_048, isLowRamDevice = true,
            deviceLocalHeapBytes = 128L * 1024 * 1024
        )
        val lowRamAllowed = MemoryBudgetController.canAllocateBitmap(request)

        assertTrue("flagship must allow 64MB", flagshipAllowed)
        assertFalse("low-RAM device must reject 64MB", lowRamAllowed)
    }

    @Test
    fun lowRamFlagAloneTightensEvenWithLargeHeap() {
        // 即使裝置宣告大 heap，只要 ActivityManager 說 isLowRamDevice，
        // 就必須收緊：該旗標代表系統整體記憶體吃緊，不只是本行程 heap。
        MemoryBudgetController.initialiseForTesting(
            totalMemMb = 4_096, isLowRamDevice = true,
            deviceLocalHeapBytes = 512L * 1024 * 1024
        )
        val lowRamMax = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertTrue("low-RAM flag must cap below the absolute 128MB ceiling",
            lowRamMax < 128L * 1024 * 1024)
    }

    @Test
    fun initialiseIsIdempotentAndResettable() {
        MemoryBudgetController.initialiseForTesting(2_048, true, 128L * 1024 * 1024)
        val tightened = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        MemoryBudgetController.initialiseForTesting(16_384, false, 512L * 1024 * 1024)
        val restored = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertTrue("re-initialising must restore the wider budget", restored > tightened)
    }

    // ------------------------------------------------ OOM 收緊門檻

    @Test
    fun singleOomDoesNotTightenBudget() {
        // 一次 OOM 是雜訊，不該永久砍半整個行程的預算。
        assertFalse(MemoryBudgetController.isOomTighteningActiveForTesting())
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("transient"))
        assertFalse(
            "a single OOM must not tighten the budget (threshold is 2 consecutive)",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    @Test
    fun twoConsecutiveOomsTightenBudget() {
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("first"))
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("second"))
        assertTrue(
            "two consecutive OOMs must tighten the budget",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    @Test
    fun successfulAllocationResetsConsecutiveOomCounter() {
        // 「連續」的語意：中間有一次成功配置，計數就要歸零。
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("first"))
        MemoryBudgetController.noteAllocationSucceeded()
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("second"))
        assertFalse(
            "OOMs separated by a success are not consecutive",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    @Test
    fun tighteningHalvesTheCeilingOnce() {
        MemoryBudgetController.initialiseForTesting(16_384, false, 512L * 1024 * 1024)
        val before = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("a"))
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("b"))
        val after = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertEquals("tightening must halve the ceiling", before / 2, after)
    }

    @Test
    fun resetClearsBothTighteningAndCounter() {
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("a"))
        MemoryBudgetController.resetOomTightening()
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("b"))
        assertFalse(
            "reset must clear the consecutive counter too",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    // ------------------------------------------- inSampleSize 契約

    @Test
    fun inSampleSizeKeepsDecodeInsideBudget() {
        MemoryBudgetController.initialiseForTesting(16_384, false, 512L * 1024 * 1024)
        val sample = MemoryBudgetController.computeSafeInSampleSize(4000, 3000, 2560)
        assertTrue("sample must be a positive power of two, was $sample", sample >= 1)
        assertTrue("sample must be power of two, was $sample", Integer.bitCount(sample) == 1)
    }

    @Test
    fun inSampleSizeHandlesDegenerateInput() {
        assertEquals(1, MemoryBudgetController.computeSafeInSampleSize(0, 0, 2560))
        assertEquals(1, MemoryBudgetController.computeSafeInSampleSize(-5, 100, 2560))
    }

    @Test
    fun inSampleSizeRespectsMaxLongEdge() {
        // 8000x6000 來源、上限 2560 → 至少降採樣到長邊 <= 2560。
        MemoryBudgetController.initialiseForTesting(16_384, false, 512L * 1024 * 1024)
        val sample = MemoryBudgetController.computeSafeInSampleSize(8000, 6000, 2560)
        val longEdgeAfter = maxOf(8000 / sample, 6000 / sample)
        assertTrue(
            "long edge after sampling ($longEdgeAfter) must be <= 2560, sample=$sample",
            longEdgeAfter <= 2560
        )
    }
}
