package com.spektrashoot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.5-C1-S2 — 防止「Entity 宣告的 index 與 Migration 建立的 index 不一致」。
 *
 * Room 以 TableInfo 比對 migrated DB 與 entity 預期 schema；若 entity 宣告
 * `indices = [Index("rollId")]` 而 MIGRATION_2_3 沒有建立同名 index（或反過來），
 * 實機升級會在 open 時拋 `Migration didn't properly handle` — JVM 測試抓不到，
 * instrumented test 又是 RUN_PENDING。這裡以原始碼靜態契約把兩邊綁在一起：
 * 讀 FilmRollDatabase.kt 與 FilmRollEntity.kt 的文字，驗證約定同時存在。
 *
 * 誠實說明：這是靜態契約檢查，不是 SQLite 執行驗證；後者由
 * RecipeSnapshotMigrationInstrumentedTest（RUN_PENDING）負責。
 */
class RecipeSnapshotSchemaContractTest {

    private fun source(name: String): String {
        val rel = "com/spektrashoot/app/library/$name"
        val candidates = listOf(
            File("app/src/main/java/$rel"),   // Gradle test cwd = project root
            File("src/main/java/$rel")        // cwd = :app module dir
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: error("source file $name not found in ${candidates.map { it.absolutePath }}")
        return f.readText()
    }

    @Test
    fun `entity declares rollId index and migration creates the same index name`() {
        val entity = source("FilmRollEntity.kt")
        val db = source("FilmRollDatabase.kt")
        assertTrue("entity must declare Index(\"rollId\") for recipe_snapshots",
            entity.contains("indices = [Index(\"rollId\")]"))
        assertTrue("migration must create index_recipe_snapshots_rollId",
            db.contains("CREATE INDEX IF NOT EXISTS index_recipe_snapshots_rollId"))
        assertTrue("migration must put it on recipe_snapshots(rollId)",
            db.contains("ON recipe_snapshots(rollId)"))
    }

    @Test
    fun `database is at version 5 with all migrations registered`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue("version must be 5", db.contains("version = 5"))
        assertTrue("MIGRATION_1_2 must still be registered (v1 upgrade path)",
            db.contains("MIGRATION_1_2") && db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)"))
        assertTrue("MIGRATION_2_3 must be defined", db.contains("MIGRATION_2_3") &&
            db.contains("object : Migration(2, 3)"))
    }

    @Test
    fun `migration creates the new table with snapshotId primary key`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue(db.contains("recipe_snapshots_new"))
        assertTrue(db.contains("snapshotId TEXT NOT NULL"))
        assertTrue(db.contains("PRIMARY KEY(snapshotId)"))
    }

    @Test
    fun `migration preserves all legacy columns and uses INSERT OR IGNORE`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue("must not drop data", db.contains("INSERT OR IGNORE INTO recipe_snapshots_new"))
        assertTrue(db.contains("recipeJson, capturedAt"))
        assertTrue(db.contains("FROM recipe_snapshots"))
        assertEquals("must rename new table back", 1,
            Regex("ALTER TABLE recipe_snapshots_new RENAME TO recipe_snapshots").findAll(db).count())
    }

    @Test
    fun `migration 3 to 4 adds pageUris pageStatuses totalPages columns`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue(db.contains("object : Migration(3, 4)"))
        assertTrue(db.contains("ALTER TABLE contact_sheets ADD COLUMN pageUris TEXT"))
        assertTrue(db.contains("ALTER TABLE contact_sheets ADD COLUMN pageStatuses TEXT"))
        assertTrue(db.contains("ALTER TABLE contact_sheets ADD COLUMN totalPages INTEGER"))
        assertTrue("version must be 5", db.contains("version = 5"))
    }

    @Test
    fun `migration 4 to 5 adds companionJpegAssetUri column on photos`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue(db.contains("object : Migration(4, 5)"))
        assertTrue(db.contains("ALTER TABLE photos ADD COLUMN companionJpegAssetUri TEXT"))
        assertTrue(db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)"))
    }

    @Test
    fun `migration 2 to 3 is registered for the correct version range`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue(db.contains("object : Migration(2, 3)"))
        assertTrue(db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)"))
    }
}
