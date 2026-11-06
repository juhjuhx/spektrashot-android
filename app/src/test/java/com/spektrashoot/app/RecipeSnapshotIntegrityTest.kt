package com.spektrashoot.app

import com.spektrashoot.app.library.RecipeSnapshotEntity
import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.5-C1-S2 — 配方快照主鍵的資料完整性回歸。
 *
 * 缺陷：`RecipeSnapshotEntity` 舊版 `primaryKeys = ["recipeId"]` +
 * `OnConflictStrategy.REPLACE`。同一配方（recipeId）被 A / B 兩卷使用時，
 * 後者 REPLACE 掉前者那一列的 rollId / capturedAt / recipeJson →
 * A 卷歷史配方失真，無法回溯「當時」設定。
 *
 * 修復：改以一格曝光一筆、由全域唯一 photoId 推導的 snapshotId 為主鍵，
 * 寫入 ABORT；v2→v3 Migration 為舊列推導 legacy id 並保留全部資料。
 */
class RecipeSnapshotIntegrityTest {

    private fun snapshot(photoId: String, rollId: String, json: String, ts: Long) =
        RecipeSnapshotEntity(
            snapshotId = RecipeSnapshotKeyPolicy.snapshotId(photoId),
            recipeId = "portra_400",
            rollId = rollId,
            recipeJson = json,
            capturedAt = ts
        )

    @Test
    fun `same recipe used by two rolls produces two distinct snapshot ids`() {
        val a = RecipeSnapshotKeyPolicy.snapshotId("capture_9000_1_id")
        val b = RecipeSnapshotKeyPolicy.snapshotId("capture_9000_2_id")
        assertNotEquals("cross-roll snapshots must not collide", a, b)
    }

    @Test
    fun `snapshot id is stable for the same exposure (idempotent retry)`() {
        val a = RecipeSnapshotKeyPolicy.snapshotId("capture_1_id")
        val b = RecipeSnapshotKeyPolicy.snapshotId("capture_1_id")
        assertEquals(a, b)
    }

    @Test
    fun `eight concurrent same-millisecond exposures get eight distinct snapshot rows`() {
        val ids = (1..8).map { RecipeSnapshotKeyPolicy.snapshotId("capture_9000_${it}_id") }
        assertEquals(8, ids.toSet().size)
    }

    @Test
    fun `two exposures of the same roll and recipe keep their own history`() {
        val s1 = snapshot("capture_1_id", "roll_A", "{\"name\":\"A1\"}", 1_000L)
        val s2 = snapshot("capture_2_id", "roll_A", "{\"name\":\"A2\"}", 2_000L)
        assertNotEquals("per-frame history must not be overwritten", s1.snapshotId, s2.snapshotId)
        assertEquals("{\"name\":\"A1\"}", s1.recipeJson)
        assertEquals("{\"name\":\"A2\"}", s2.recipeJson)
    }

    @Test
    fun `cross-roll snapshots keep their own roll and recipe json`() {
        val a = snapshot("capture_1_id", "roll_A", "{\"name\":\"A\"}", 1_000L)
        val b = snapshot("capture_2_id", "roll_B", "{\"name\":\"B\"}", 2_000L)
        val rows = listOf(a, b) // 模擬 ABORT-by-snapshotId：兩列共存
        assertEquals(2, rows.size)
        assertEquals(2, rows.map { it.snapshotId }.toSet().size)
        assertEquals("{\"name\":\"A\"}", rows.first { it.rollId == "roll_A" }.recipeJson)
        assertEquals("{\"name\":\"B\"}", rows.first { it.rollId == "roll_B" }.recipeJson)
    }

    @Test
    fun `migration derives a deterministic unique id for v2 legacy rows`() {
        val old1 = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", "roll_A", 1_000L, "{\"v\":1}")
        val old2 = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", "roll_B", 2_000L, "{\"v\":2}")
        assertNotEquals(old1.snapshotId, old2.snapshotId)
        assertEquals("portra_400", old1.recipeId)
        assertEquals("roll_A", old1.rollId)
        assertEquals("{\"v\":1}", old1.recipeJson)
        assertEquals(1_000L, old1.capturedAt)
        assertTrue(old1.snapshotId.isNotBlank())
        assertTrue(old1.snapshotId.startsWith("snap_legacy_"))
    }

    @Test
    fun `legacy ids are stable and never collide with production snapshot ids`() {
        val a = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", null, 1_000L)
        val b = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", null, 1_000L)
        assertEquals(a.snapshotId, b.snapshotId)
        val c = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", null, 2_000L)
        assertNotEquals(a.snapshotId, c.snapshotId)
        val prod = RecipeSnapshotKeyPolicy.snapshotId("capture_1_id")
        assertTrue("namespaces must be disjoint",
            !prod.startsWith("snap_legacy_") && !a.snapshotId.startsWith("snap_photo_"))
    }

    @Test
    fun `legacy rows with null rollId still get unique ids per capturedAt`() {
        val a = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", null, 1_000L)
        val c = RecipeSnapshotKeyPolicy.fromLegacy("portra_400", null, 2_000L)
        assertNotEquals(a.snapshotId, c.snapshotId)
        assertEquals("unassigned" in a.snapshotId, true)
    }
}
