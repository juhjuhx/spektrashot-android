package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-21-02 — 快門目標卷的「時間點一致性」（不可變 Capture Context）。
 *
 * 缺陷：`captureWithFilmRollMode` / `recordPhotoToRoll` 在 `rollScope.launch { }`
 * 裡讀取可變 `activeRollId`；協程啟動後到 Durable Save / Frame Commit 之間
 * 若使用者切卷，該張曝光會被寫到新卷。
 *
 * 修復：快門動作開始當下把 (rollId, photoId, recipe, cameraId, lensId) 凍結成
 * 不可變 [CaptureContextPolicy.Context]；Capture / Durable Save / Frame Commit
 * 全部用同一個 context。提交時若原目標卷已滿/不可寫 → 明確拒絕，
 * 原圖保留可重試，不自動改寫新卷。
 */
class CaptureContextTest {

    private fun roll(id: String, status: String, remaining: Int) =
        CaptureContextPolicy.RollState(id, status, remaining)

    @Test
    fun `context freezes the roll at shutter time and a later switch cannot change it`() {
        val frozen = CaptureContextPolicy.freeze(
            rollId = "A", photoId = "capture_1_id", recipeSignature = "portra_400",
            cameraId = "0", lensId = "0"
        )
        // 非同步期間使用者切到 B：activeRollId 變成 B，但 context 不變。
        val activeRollIdAfterSwitch = "B"
        assertEquals("A", CaptureContextPolicy.targetRoll(frozen))
        assertEquals("A", CaptureContextPolicy.targetRoll(frozen)) // 冪等
        assertTrue("frozen context ignores the live activeRollId",
            activeRollIdAfterSwitch != CaptureContextPolicy.targetRoll(frozen))
    }

    @Test
    fun `switching rolls before file write still commits to the frozen roll A`() {
        val ctx = CaptureContextPolicy.freeze("A", "capture_1_id", "portra_400", "0", "0")
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.EXPOSING, 20),
            "B" to roll("B", FilmRollStatus.NEW, 36)
        )
        val decision = CaptureContextPolicy.commitDecision(ctx, rolls)
        assertTrue(decision.allowed)
        assertEquals("A", decision.rollId)
    }

    @Test
    fun `frozen roll A full at commit time is rejected - never auto-writes to B`() {
        val ctx = CaptureContextPolicy.freeze("A", "capture_1_id", "portra_400", "0", "0")
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.FULL, 0), // 快門後 A 被填滿
            "B" to roll("B", FilmRollStatus.NEW, 36)
        )
        val decision = CaptureContextPolicy.commitDecision(ctx, rolls)
        assertFalse("must reject when the original roll is full", decision.allowed)
        assertEquals("TARGET_ROLL_FULL_OR_NOT_EXPOSABLE", decision.reason)
        assertEquals("A", decision.rollId) // 明確指向原卷，不改成 B
        assertTrue("original must be preserved for recovery", decision.preserveOriginal)
    }

    @Test
    fun `frozen roll archived at commit time is rejected`() {
        val ctx = CaptureContextPolicy.freeze("A", "capture_1_id", "portra_400", "0", "0")
        val rolls = mapOf("A" to roll("A", FilmRollStatus.ARCHIVED, 10))
        val d = CaptureContextPolicy.commitDecision(ctx, rolls)
        assertFalse(d.allowed)
        assertTrue(d.preserveOriginal)
    }

    @Test
    fun `frozen roll missing at commit time is rejected`() {
        val ctx = CaptureContextPolicy.freeze("A", "capture_1_id", "portra_400", "0", "0")
        val d = CaptureContextPolicy.commitDecision(ctx, emptyMap())
        assertFalse(d.allowed)
        assertEquals("TARGET_ROLL_NOT_FOUND", d.reason)
        assertTrue(d.preserveOriginal)
    }

    @Test
    fun `multiple shutters across roll switches never mix rolls`() {
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.EXPOSING, 20),
            "B" to roll("B", FilmRollStatus.EXPOSING, 15)
        )
        // 模擬：快門1(A) → 切 B → 快門2(B) → 切回 A → 快門3(A)
        val c1 = CaptureContextPolicy.freeze("A", "c1", "r", "0", "0")
        val c2 = CaptureContextPolicy.freeze("B", "c2", "r", "0", "0")
        val c3 = CaptureContextPolicy.freeze("A", "c3", "r", "0", "0")
        val targets = listOf(c1, c2, c3).map { CaptureContextPolicy.targetRoll(it) }
        assertEquals(listOf("A", "B", "A"), targets)
        assertTrue(listOf(c1, c2, c3).all { CaptureContextPolicy.commitDecision(it, rolls).allowed })
    }

    @Test
    fun `context carries photoId and recipe signature unchanged`() {
        val ctx = CaptureContextPolicy.freeze("A", "capture_77_id", "ektar_100", "1", "2")
        assertEquals("capture_77_id", ctx.photoId)
        assertEquals("ektar_100", ctx.recipeSignature)
        assertEquals("1", ctx.cameraId)
        assertEquals("2", ctx.lensId)
    }
}
