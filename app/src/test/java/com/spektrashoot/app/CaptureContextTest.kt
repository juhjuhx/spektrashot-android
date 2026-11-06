package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B-04 — 快門當下凍結 Capture Context 的回歸（純 JVM）。
 *
 * 情境：按快門 A → CameraX 尚未 onSuccess → 使用者切 B（或切 SingleShot）
 * → onSuccess → 該張仍必須歸屬 A / 仍走 FilmRoll 流程。
 */
class CaptureContextTest {

    private fun roll(id: String, status: String, remaining: Int) =
        CaptureContextPolicy.RollState(id, status, remaining)

    private val rolls = mapOf(
        "A" to roll("A", FilmRollStatus.EXPOSING, 20),
        "B" to roll("B", FilmRollStatus.NEW, 36)
    )

    @Test
    fun `context freezes mode and roll at shutter time`() {
        val ctx = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL, rollId = "A",
            photoId = "capture_1_id", recipeSignature = "portra_400",
            cameraId = "0", lensId = "0", capturedAtMs = 9_000L
        )
        assertEquals("A", CaptureContextPolicy.targetRoll(ctx))
        assertTrue(ctx.isFilmRoll)
        assertEquals("capture_1_id", ctx.photoId)
        assertEquals("portra_400", ctx.recipeSignature)
        assertEquals(9_000L, ctx.capturedAtMs)
    }

    @Test
    fun `shutter A then switch to B before onSuccess still commits to A`() {
        val frozen = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L
        )
        // 模擬 onSuccess 時 live activeRollId 已變成 B；決策只看 frozen。
        val liveActiveRollIdAfterSwitch = "B"
        val d = CaptureContextPolicy.commitDecision(frozen, rolls)
        assertTrue(d.allowed)
        assertEquals("A", d.rollId)
        assertTrue(liveActiveRollIdAfterSwitch != d.rollId)
    }

    @Test
    fun `FilmRoll shutter then switch to SingleShot before onSuccess must not use SingleShot flow`() {
        val frozen = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L
        )
        // 即使 live captureMode 現在是 SingleShot，frozen context 仍是 FilmRoll。
        val liveModeAfterSwitch = CaptureContextPolicy.Mode.SINGLE_SHOT
        assertTrue(frozen.isFilmRoll)
        assertTrue(CaptureContextPolicy.commitDecision(frozen, rolls).allowed)
        // 反證：若當場以 SingleShot 建立 context，則不得 Frame Commit。
        val single = CaptureContextPolicy.freeze(
            liveModeAfterSwitch, null, "c1", "r", "0", "0", 1L
        )
        assertFalse(single.isFilmRoll)
        assertFalse(CaptureContextPolicy.commitDecision(single, rolls).allowed)
        assertEquals("NOT_FILM_ROLL_CONTEXT",
            CaptureContextPolicy.commitDecision(single, rolls).reason)
    }

    @Test
    fun `frozen roll A full at commit time is rejected - never auto-writes to B`() {
        val ctx = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L
        )
        val d = CaptureContextPolicy.commitDecision(ctx,
            mapOf("A" to roll("A", FilmRollStatus.FULL, 0), "B" to roll("B", FilmRollStatus.NEW, 36)))
        assertFalse(d.allowed)
        assertEquals("A", d.rollId)
        assertEquals("TARGET_ROLL_FULL_OR_NOT_EXPOSABLE", d.reason)
        assertTrue(d.preserveOriginal)
    }

    @Test
    fun `frozen roll archived or missing at commit time is rejected and preserved`() {
        val archived = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L)
        val d1 = CaptureContextPolicy.commitDecision(archived,
            mapOf("A" to roll("A", FilmRollStatus.ARCHIVED, 10)))
        assertFalse(d1.allowed); assertTrue(d1.preserveOriginal)
        val d2 = CaptureContextPolicy.commitDecision(archived, emptyMap())
        assertFalse(d2.allowed); assertEquals("TARGET_ROLL_NOT_FOUND", d2.reason)
        assertTrue(d2.preserveOriginal)
    }

    @Test
    fun `multiple shutters across roll switches never mix rolls`() {
        val c1 = CaptureContextPolicy.freeze(CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L)
        val c2 = CaptureContextPolicy.freeze(CaptureContextPolicy.Mode.FILM_ROLL, "B", "c2", "r", "0", "0", 2L)
        val c3 = CaptureContextPolicy.freeze(CaptureContextPolicy.Mode.FILM_ROLL, "A", "c3", "r", "0", "0", 3L)
        assertEquals(listOf("A", "B", "A"), listOf(c1, c2, c3).map { CaptureContextPolicy.targetRoll(it) })
        assertTrue(listOf(c1, c2, c3).all { CaptureContextPolicy.commitDecision(it, rolls).allowed })
    }

    @Test
    fun `context carries cameraId lensId and recipe snapshot unchanged`() {
        val ctx = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "capture_77_id", "ektar_100", "1", "2", 5L)
        assertEquals("capture_77_id", ctx.photoId)
        assertEquals("ektar_100", ctx.recipeSignature)
        assertEquals("1", ctx.cameraId)
        assertEquals("2", ctx.lensId)
    }
}
