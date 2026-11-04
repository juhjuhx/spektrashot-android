package com.spektrashoot.app

import com.spektrashoot.app.library.DevelopmentStatusPolicy as P
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R8.2 / M1 — 批次顯影狀態真相表的 JVM 單元測試。
 * 純 Kotlin object，無需 Robolectric / 實機，隨 `testDebugUnitTest` 執行。
 */
class DevelopmentStatusPolicyTest {

    @Test
    fun `terminal developed accepts both real and fast variants`() {
        assertTrue(P.isTerminalDeveloped(P.FRAME_DEVELOPED))
        assertTrue(P.isTerminalDeveloped(P.FRAME_DEVELOPED_FAST))
        assertFalse(P.isTerminalDeveloped(P.FRAME_PENDING))
        assertFalse(P.isTerminalDeveloped(P.FRAME_DEVELOPING))
        assertFalse(P.isTerminalDeveloped(P.FRAME_FAILED))
        assertFalse(P.isTerminalDeveloped(null))
    }

    @Test
    fun `failed frame is marked failed regardless of engine`() {
        assertEquals(P.FRAME_FAILED, P.frameRenderStatus(false, true, true))
        assertEquals(P.FRAME_FAILED, P.frameRenderStatus(false, true, false))
        assertEquals(P.FRAME_FAILED, P.frameRenderStatus(false, false, false))
    }

    @Test
    fun `spectral request degraded to fast is honest`() {
        assertEquals(
            P.FRAME_DEVELOPED_FAST,
            P.frameRenderStatus(true, true, false)
        )
    }

    @Test
    fun `spectral full or genuine fast is plain developed`() {
        assertEquals(P.FRAME_DEVELOPED, P.frameRenderStatus(true, true, true))
        // 配方本来就要求 FAST，没有「降级」可言 → 不算假成功
        assertEquals(P.FRAME_DEVELOPED, P.frameRenderStatus(true, false, false))
        assertEquals(P.FRAME_DEVELOPED, P.frameRenderStatus(true, false, true))
    }

    @Test
    fun `roll all frames success no fallback is developed`() {
        assertEquals(
            FilmRollStatus.DEVELOPED,
            P.rollStatus(totalFrames = 12, alreadyDone = 0, newlySucceeded = 12, newlyFailed = 0, anyFastFallback = false)
        )
    }

    @Test
    fun `roll all frames success with fallback still completed but not full quality`() {
        // 目前状态模型里 DEVELOPED 是「可用成片」；品质差异靠 FRAME_DEVELOPED_FAST 持久化。
        assertEquals(
            FilmRollStatus.DEVELOPED,
            P.rollStatus(totalFrames = 12, alreadyDone = 0, newlySucceeded = 12, newlyFailed = 0, anyFastFallback = true)
        )
    }

    @Test
    fun `partial success is partially developed not error`() {
        assertEquals(
            FilmRollStatus.PARTIALLY_DEVELOPED,
            P.rollStatus(totalFrames = 12, alreadyDone = 0, newlySucceeded = 8, newlyFailed = 4, anyFastFallback = false)
        )
        assertEquals(
            FilmRollStatus.PARTIALLY_DEVELOPED,
            P.rollStatus(totalFrames = 12, alreadyDone = 5, newlySucceeded = 3, newlyFailed = 0, anyFastFallback = false)
        )
    }

    @Test
    fun `nothing succeeded is error`() {
        assertEquals(
            FilmRollStatus.ERROR,
            P.rollStatus(totalFrames = 12, alreadyDone = 0, newlySucceeded = 0, newlyFailed = 12, anyFastFallback = false)
        )
        assertEquals(
            FilmRollStatus.ERROR,
            P.rollStatus(totalFrames = 12, alreadyDone = 0, newlySucceeded = 0, newlyFailed = 0, anyFastFallback = false)
        )
    }

    @Test
    fun `resumed roll counts already-done frames toward completion`() {
        assertEquals(
            FilmRollStatus.DEVELOPED,
            P.rollStatus(totalFrames = 12, alreadyDone = 7, newlySucceeded = 5, newlyFailed = 0, anyFastFallback = false)
        )
    }

    @Test
    fun `finalWorkState and isSuccessOutcome agree`() {
        assertEquals("completed", P.finalWorkState(FilmRollStatus.DEVELOPED))
        assertEquals("partially_completed", P.finalWorkState(FilmRollStatus.PARTIALLY_DEVELOPED))
        assertEquals("failed", P.finalWorkState(FilmRollStatus.ERROR))
        assertTrue(P.isSuccessOutcome(FilmRollStatus.DEVELOPED))
        assertTrue(P.isSuccessOutcome(FilmRollStatus.PARTIALLY_DEVELOPED))
        assertFalse(P.isSuccessOutcome(FilmRollStatus.ERROR))
    }
}
