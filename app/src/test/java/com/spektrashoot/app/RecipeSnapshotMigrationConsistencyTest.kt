package com.spektrashoot.app

import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.5-C1-S2 — v2→v3 Migration 的「純 Kotlin 一致性」驗證（JVM 可跑）。
 *
 * Migration 的 SQL 在 FilmRollDatabase.MIGRATION_2_3 以 SQLite 字串組合
 * 產生 legacySnapshotId；production 的 Kotlin 版本是
 * [RecipeSnapshotKeyPolicy.legacySnapshotId]。兩者必須逐字一致，否則舊資料
 * 升級後會得到與 Kotlin 預期不同的主鍵，造成後續查詢 / 寫入錯位。
 *
 * 真正的「開 DB 跑 migration」由 androidTest 的
 * RecipeSnapshotMigrationInstrumentedTest 在實機/模擬器執行（RUN_PENDING）。
 */
class RecipeSnapshotMigrationConsistencyTest {

    /** 與 FilmRollDatabase.MIGRATION_2_3 的 SQL 表達式等價的 JVM 實作。 */
    private fun sqlLegacyId(recipeId: String, rollId: String?, capturedAt: Long): String {
        val safeRoll = rollId ?: "unassigned"
        return "snap_legacy_" + recipeId.length + "_" + recipeId + "_" +
            safeRoll.length + "_" + safeRoll + "_" + capturedAt
    }

    @Test
    fun `Kotlin legacySnapshotId matches the SQL migration expression`() {
        val cases = listOf(
            Triple("portra_400", "roll_A", 1_000L),
            Triple("portra_400", null, 2_000L),
            Triple("r", "x", 0L),
            Triple("a_b_c", "roll_with_underscore", 9_999_999L)
        )
        cases.forEach { (recipeId, rollId, ts) ->
            assertEquals(
                "SQL 與 Kotlin 必須對 recipeId=$recipeId rollId=$rollId 產生相同 id",
                RecipeSnapshotKeyPolicy.legacySnapshotId(recipeId, rollId, ts),
                sqlLegacyId(recipeId, rollId, ts)
            )
        }
    }

    @Test
    fun `legacy and production namespaces never overlap`() {
        val legacy = RecipeSnapshotKeyPolicy.legacySnapshotId("r", "A", 1L)
        val prod = RecipeSnapshotKeyPolicy.snapshotId("capture_1_id")
        assertTrue(legacy.startsWith("snap_legacy_"))
        assertTrue(prod.startsWith("snap_photo_"))
        assertTrue(!legacy.startsWith("snap_photo_") && !prod.startsWith("snap_legacy_"))
    }

    @Test
    fun `null rollId is normalized to the same sentinel in SQL and Kotlin`() {
        assertEquals(
            RecipeSnapshotKeyPolicy.legacySnapshotId("r", null, 7L),
            sqlLegacyId("r", null, 7L)
        )
        assertTrue(RecipeSnapshotKeyPolicy.legacySnapshotId("r", null, 7L).contains("unassigned"))
    }

    @Test
    fun `length prefixes prevent delimiter collisions`() {
        val a = RecipeSnapshotKeyPolicy.legacySnapshotId("a_b", "c", 1L)
        val b = RecipeSnapshotKeyPolicy.legacySnapshotId("a", "b_c", 1L)
        assertTrue("a|bc 與 ab|c 不能產生相同 id", a != b)
    }
}
