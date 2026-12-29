package com.spektrashoot.app

import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-21-04（JVM 可跑部分）— v1→v2→v3 連續遷移的 id 穩定性與非 ASCII / emoji。
 *
 * 真正的 Room 開庫驗證在 FilmRollRoomMigrationInstrumentedTest（RUN_PENDING）；
 * 這裡先在 JVM 證明：legacy id 推導對非 ASCII / emoji ID 穩定、不會碰撞，
 * 且 v1→v2→v3 路徑上兩條 migration 都註冊（靜態契約）。
 */
class MigrationChainNonAsciiTest {

    @Test
    fun `legacy snapshot ids are stable for non-ascii and emoji roll ids`() {
        val a = RecipeSnapshotKeyPolicy.legacySnapshotId("配方_東京", "卷A📷", 1_000L)
        val b = RecipeSnapshotKeyPolicy.legacySnapshotId("配方_東京", "卷A📷", 1_000L)
        val c = RecipeSnapshotKeyPolicy.legacySnapshotId("配方_東京", "卷B📷", 1_000L)
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.contains("卷A📷"))
    }

    @Test
    fun `length prefixes are computed on code points, preventing delimiter collisions with unicode`() {
        // B-03：改以 Unicode code point 數（= SQLite LENGTH）計算，與 SQL 一致。
        val a = RecipeSnapshotKeyPolicy.legacySnapshotId("配", "東京", 1L)
        val b = RecipeSnapshotKeyPolicy.legacySnapshotId("配_", "京", 1L)
        assertNotEquals(a, b)
        assertEquals(2, RecipeSnapshotKeyPolicy.sqliteLength("東京"))
    }

    @Test
    fun `v1 to v2 to v3 to v4 to v5 chain keeps all migrations registered`() {
        val f = java.io.File("app/src/main/java/com/spektrashoot/app/library/FilmRollDatabase.kt")
        val db = (if (f.isFile) f else java.io.File("src/main/java/com/spektrashoot/app/library/FilmRollDatabase.kt")).readText()
        assertTrue(db.contains("val MIGRATION_1_2 = object : Migration(1, 2)"))
        assertTrue(db.contains("val MIGRATION_2_3 = object : Migration(2, 3)"))
        assertTrue(db.contains("val MIGRATION_3_4 = object : Migration(3, 4)"))
        assertTrue(db.contains("val MIGRATION_4_5 = object : Migration(4, 5)"))
        assertTrue(db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)"))
        assertTrue("version 5", db.contains("version = 5"))
    }

    @Test
    fun `production snapshot id supports non-ascii photo ids without collision`() {
        val a = RecipeSnapshotKeyPolicy.snapshotId("capture_東京_📷_1_id")
        val b = RecipeSnapshotKeyPolicy.snapshotId("capture_東京_📷_2_id")
        assertNotEquals(a, b)
        assertTrue(a.startsWith("snap_photo_"))
    }

    @Test
    fun `legacy and production ids never collide even with unicode content`() {
        val legacy = RecipeSnapshotKeyPolicy.legacySnapshotId("配", "卷", 1L)
        val prod = RecipeSnapshotKeyPolicy.snapshotId("snap_legacy_配_卷_1")
        assertTrue(legacy.startsWith("snap_legacy_"))
        assertTrue(prod.startsWith("snap_photo_"))
        assertNotEquals(legacy, prod)
    }
}
