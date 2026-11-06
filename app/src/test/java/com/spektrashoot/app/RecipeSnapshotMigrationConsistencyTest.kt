package com.spektrashoot.app

import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B-03 — v2→v3 Migration 的「純 Kotlin 一致性」驗證（JVM 可跑）。
 *
 * Migration 的 SQL 以 SQLite `LENGTH(TEXT)`（Unicode code point 數）產生
 * legacySnapshotId 的長度前綴；Kotlin 版本是
 * [RecipeSnapshotKeyPolicy.legacySnapshotId]。兩者必須對所有合法 ID
 * 逐字一致（ASCII / 繁中 / 日文 / emoji / 混合 / null rollId），否則升級後
 * DB 的 snapshotId 與 Kotlin 預期不同。
 *
 * 真正的「開 DB 跑 migration」由 androidTest 的
 * FilmRollRoomMigrationInstrumentedTest 在實機/模擬器執行（RUNTIME_PENDING）。
 */
class RecipeSnapshotMigrationConsistencyTest {

    /** 與 FilmRollDatabase.MIGRATION_2_3 的 SQL 表達式等價的 JVM 實作。
     *  刻意用 codePointCount 而非 String.length，模擬 SQLite LENGTH(TEXT)。 */
    private fun sqlLegacyId(recipeId: String, rollId: String?, capturedAt: Long): String {
        val safeRoll = rollId ?: "unassigned"
        val rLen = safeRoll.codePointCount(0, safeRoll.length)
        val pLen = recipeId.codePointCount(0, recipeId.length)
        return "snap_legacy_" + pLen + "_" + recipeId + "_" +
            rLen + "_" + safeRoll + "_" + capturedAt
    }

    @Test
    fun `Kotlin legacySnapshotId matches SQL LENGTH for ASCII`() {
        val cases = listOf(
            Triple("portra_400", "roll_A", 1_000L),
            Triple("r", "x", 0L),
            Triple("a_b_c", "roll_with_underscore", 9_999_999L),
            Triple("portra_400", null, 2_000L)
        )
        cases.forEach { (r, roll, ts) ->
            assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId(r, roll, ts), sqlLegacyId(r, roll, ts))
        }
    }

    @Test
    fun `traditional chinese and japanese IDs match SQL LENGTH`() {
        val cases = listOf(
            Triple("配方_東京", "卷A", 1_000L),
            Triple("底片配方", "日本語ロール", 2_000L),
            Triple("繁中測試", null, 3_000L)
        )
        cases.forEach { (r, roll, ts) ->
            assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId(r, roll, ts), sqlLegacyId(r, roll, ts))
        }
    }

    @Test
    fun `emoji and mixed IDs match SQL LENGTH - the B-03 regression`() {
        // 卷B📷: SQLite LENGTH = 3 code points, Kotlin .length = 4 UTF-16 units.
        val emojiRoll = "卷B📷"
        assertEquals(3, RecipeSnapshotKeyPolicy.sqliteLength(emojiRoll))
        assertEquals(4, emojiRoll.length) // 舊的錯誤來源
        val cases = listOf(
            Triple("recipe_A", emojiRoll, 1_000L),
            Triple("配方😀", "卷A📷", 2_000L),
            Triple("😀😀", "A😀B東京", 3_000L),
            Triple("a😀b", null, 4_000L)
        )
        cases.forEach { (r, roll, ts) ->
            assertEquals(
                "SQL/Kotlin must agree for recipe=$r roll=$roll",
                RecipeSnapshotKeyPolicy.legacySnapshotId(r, roll, ts), sqlLegacyId(r, roll, ts)
            )
        }
    }

    @Test
    fun `null rollId uses the same unassigned sentinel in both languages`() {
        val a = RecipeSnapshotKeyPolicy.legacySnapshotId("r", null, 7L)
        assertEquals(a, sqlLegacyId("r", null, 7L))
        assertTrue(a.contains("unassigned"))
    }

    @Test
    fun `sqliteLength counts code points not UTF-16 units`() {
        assertEquals(3, RecipeSnapshotKeyPolicy.sqliteLength("卷B📷"))
        assertEquals(3, RecipeSnapshotKeyPolicy.sqliteLength("😀😀😀"))
        assertEquals(5, RecipeSnapshotKeyPolicy.sqliteLength("abcde"))
        assertEquals(2, RecipeSnapshotKeyPolicy.sqliteLength("東京"))
    }

    @Test
    fun `legacy and production namespaces never overlap`() {
        val legacy = RecipeSnapshotKeyPolicy.legacySnapshotId("r", "A", 1L)
        val prod = RecipeSnapshotKeyPolicy.snapshotId("capture_1_id")
        assertTrue(legacy.startsWith("snap_legacy_"))
        assertTrue(prod.startsWith("snap_photo_"))
    }

    @Test
    fun `length prefixes prevent delimiter collisions`() {
        val a = RecipeSnapshotKeyPolicy.legacySnapshotId("a_b", "c", 1L)
        val b = RecipeSnapshotKeyPolicy.legacySnapshotId("a", "b_c", 1L)
        assertFalse("a|bc 與 ab|c 不能產生相同 id", a == b)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `NUL character is rejected to avoid SQLite LENGTH truncation`() {
        RecipeSnapshotKeyPolicy.legacySnapshotId("bad\u0000id", "roll", 1L)
    }
}
