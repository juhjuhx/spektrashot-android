package com.spektrashoot.app

import com.spektrashoot.app.library.CapturePersistencePolicy
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-02 / F-21-07 — 所有 Frame Commit 失敗都必須安全保留原圖。
 *
 * 不變式：CAPTURED → DURABLE_ORIGINAL → ROOM_COMMIT / RECOVERABLE_PENDING。
 * 任何拒絕（第一階段容量閘門、第二階段 canExpose、交易內容量競爭 Rejected、
 * Roll 封存/移除、SQLite rollback、process death、metadata 寫入失敗）都不得
 * 默默留下只有 Cache 的原圖。
 */
class CapturePersistenceInvariantTest {

    private fun ctx(photoId: String = "p1") = CapturePersistencePolicy.Context(
        photoId = photoId, rollId = "A", recipeSnapshotJson = "{}",
        recipeSignature = "r", capturedAtMs = 1_000L
    )

    @Test
    fun `happy path order is capture then durable original then room commit`() {
        val phases = CapturePersistencePolicy.happyPathOrder()
        assertEquals(listOf("CAPTURED", "DURABLE_ORIGINAL", "ROOM_COMMIT"), phases)
    }

    @Test
    fun `first stage capacity gate rejection still requires a durable original`() {
        val r = CapturePersistencePolicy.onReject(
            stage = CapturePersistencePolicy.Stage.FIRST_CAPACITY_GATE,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            context = ctx(), durableOriginalAlready = false
        )
        assertTrue(r.needsDurableSave)
        assertTrue(r.needsPendingRecord)
        assertFalse(r.commit)
        assertFalse(r.mayReportSavedWithoutDurable)
    }

    @Test
    fun `second stage canExpose rejection still requires a durable original`() {
        val r = CapturePersistencePolicy.onReject(
            stage = CapturePersistencePolicy.Stage.SECOND_CAN_EXPOSE,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            context = ctx(), durableOriginalAlready = false
        )
        assertTrue(r.needsDurableSave)
        assertTrue(r.needsPendingRecord)
    }

    @Test
    fun `transaction capacity race rejection reuses the already durable original`() {
        // 交易內容量競爭：原圖已在 DURABLE_ORIGINAL 階段持久化，
        // 只需以該檔建立恢復記錄，不必無條件複製第二份。
        val r = CapturePersistencePolicy.onReject(
            stage = CapturePersistencePolicy.Stage.ROOM_COMMIT_REJECTED,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            context = ctx(), durableOriginalAlready = true
        )
        assertFalse("must NOT copy a second time", r.needsDurableSave)
        assertTrue("must still create a recovery record", r.needsPendingRecord)
        assertTrue(r.reuseExistingDurable)
    }

    @Test
    fun `archived or removed roll rejection preserves the original`() {
        for (reason in listOf("TARGET_ROLL_NOT_FOUND", "TARGET_ROLL_FULL_OR_NOT_EXPOSABLE")) {
            val r = CapturePersistencePolicy.onReject(
                CapturePersistencePolicy.Stage.ROOM_COMMIT_REJECTED, reason,
                ctx(), durableOriginalAlready = true
            )
            assertTrue(r.needsPendingRecord)
            assertFalse(r.commit)
            assertFalse(r.autoRedirectToOtherRoll)
            assertFalse(r.deleteUnassociatedOriginal)
        }
    }

    @Test
    fun `sqlite rollback or constraint rejection preserves the original`() {
        val r = CapturePersistencePolicy.onReject(
            CapturePersistencePolicy.Stage.ROOM_COMMIT_EXCEPTION,
            "FRAME_CONFLICT: SQLiteConstraintException", ctx(), durableOriginalAlready = true
        )
        assertTrue(r.needsPendingRecord)
        assertFalse(r.deleteUnassociatedOriginal)
        assertEquals("FRAME_CONFLICT: SQLiteConstraintException", r.reason)
    }

    @Test
    fun `process death after durable but before room commit is recoverable`() {
        val r = CapturePersistencePolicy.onProcessDeath(
            context = ctx(), durableOriginalAlready = true
        )
        assertTrue(r.needsPendingRecord)
        assertFalse(r.needsDurableSave)
        assertTrue(r.reuseExistingDurable)
        assertFalse(r.deleteUnassociatedOriginal)
    }

    @Test
    fun `pending metadata failure still keeps the durable original and never claims saved`() {
        val r = CapturePersistencePolicy.onMetadataFailure(
            context = ctx(), durableOriginalAlready = true
        )
        assertTrue("原圖仍持久", r.durableOriginalKept)
        assertFalse("不得回報已安全保存（恢復資訊不完整）", r.mayReportSavedWithoutDurable)
        assertTrue(r.retryable)
    }

    @Test
    fun `durable save failure must not report the original as safely saved`() {
        val r = CapturePersistencePolicy.onDurableFailure(reason = "DURABLE_COPY_FAILED")
        assertFalse(r.mayReportSavedWithoutDurable)
        assertFalse(r.commit)
        assertTrue(r.retryable)
    }

    @Test
    fun `concurrent last frame - only one commit, second is recoverable pending`() {
        // A 卷只剩一格，兩個快門同時拍攝。
        val c1 = ctx("capture_1_id")
        val c2 = ctx("capture_2_id")
        val outcomes = CapturePersistencePolicy.resolveConcurrentLastFrame(
            capacityRemaining = 1, contexts = listOf(c1, c2)
        )
        assertEquals(2, outcomes.size)
        assertEquals(1, outcomes.count { it.commit })
        assertEquals(1, outcomes.count { it.needsPendingRecord })
        assertFalse(outcomes[1].autoRedirectToOtherRoll)
        assertTrue(outcomes[1].durableOriginalKept)
        assertNotEqualsPhotoIds(outcomes)
    }

    private fun assertNotEqualsPhotoIds(o: List<CapturePersistencePolicy.Outcome>) {
        assertEquals(2, o.map { it.photoId }.toSet().size)
    }

    @Test
    fun `no auto redirect and no deletion on any rejection stage`() {
        for (stage in CapturePersistencePolicy.Stage.values()) {
            val r = CapturePersistencePolicy.onReject(
                stage, "X", ctx(), durableOriginalAlready = true
            )
            assertFalse("stage $stage must not auto-redirect", r.autoRedirectToOtherRoll)
            assertFalse("stage $stage must not delete original", r.deleteUnassociatedOriginal)
        }
    }

    @Test
    fun `already durable original reuses the file - no unconditional second copy`() {
        // 交易內競爭 / rollback：原圖已 DURABLE_ORIGINAL → 只建立恢復記錄。
        val r = CapturePersistencePolicy.onReject(
            CapturePersistencePolicy.Stage.ROOM_COMMIT_REJECTED,
            "ROLL_FULL_OR_NOT_EXPOSABLE", ctx(), durableOriginalAlready = true
        )
        assertFalse("must NOT copy a second time", r.needsDurableSave)
        assertTrue(r.reuseExistingDurable)
        assertTrue(r.needsPendingRecord)
        assertTrue(r.durableOriginalKept)
    }

    @Test
    fun `pending metadata contains all required recovery fields`() {
        val c = ctx("capture_77_id")
        val m = CapturePersistencePolicy.metadata(
            context = c,
            originalPath = "/pictures/SpektraShot/pending_captures/frame_1_pending.jpg",
            sizeBytes = 2048L,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            recoveryStatus = "RECOVERABLE_PENDING"
        )
        assertTrue(m.contains("capture_77_id"))       // Photo ID
        assertTrue(m.contains("roll_A") || m.contains("\"A\"")) // 原目標卷
        assertTrue(m.contains("r"))                   // 配方快照識別
        assertTrue(m.contains("/pictures/SpektraShot/pending_captures/frame_1_pending.jpg")) // 原圖路徑
        assertTrue(m.contains("2048"))                // 檔案長度
        assertTrue(m.contains("ROLL_FULL_OR_NOT_EXPOSABLE")) // 失敗原因
        assertTrue(m.contains("RECOVERABLE_PENDING")) // 恢復狀態
        assertTrue(m.contains("MARK_ONLY_NO_DELETE"))
    }

    @Test
    fun `metadata escapes quotes and special chars producing valid json`() {
        val c = CapturePersistencePolicy.Context(
            photoId = "p_\"quote\"_\\slash",
            rollId = "roll_\n_special_\u6771\u4eac",
            recipeSnapshotJson = "{\"tone\":\"cool\\\"dark\"}",
            recipeSignature = "sig_\"test\"",
            capturedAtMs = 9999L
        )
        val m = CapturePersistencePolicy.metadata(
            context = c,
            originalPath = "/path/\"with\"/quotes/orig.jpg",
            sizeBytes = 4096L,
            reason = "REASON: \"FAILED\"\nLine2",
            recoveryStatus = "RECOVERABLE_PENDING"
        )
        val json = org.json.JSONObject(m)
        assertEquals("RECOVERABLE_PENDING", json.getString("kind"))
        assertEquals("p_\"quote\"_\\slash", json.getString("photoId"))
        assertEquals("roll_\n_special_\u6771\u4eac", json.getString("originalRollId"))
        assertEquals("REASON: \"FAILED\"\nLine2", json.getString("reason"))
        assertEquals(4096L, json.getLong("sizeBytes"))
    }
}
