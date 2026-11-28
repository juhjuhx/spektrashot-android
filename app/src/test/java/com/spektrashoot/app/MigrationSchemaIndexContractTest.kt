package com.spektrashoot.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B-02 — 防止「Migration 建立的 index」與「Entity 宣告的 index」不一致。
 *
 * 實機 Emulator 的 FilmRollRoomMigrationInstrumentedTest 抓到一條真實缺陷：
 * MIGRATION_1_2 建立 `index_contact_sheets_rollId`，但 ContactSheetEntity
 * 沒有宣告該 index → v1→v2→v3 升級時 Room TableInfo 驗證拋
 * `Migration didn't properly handle: contact_sheets`。
 *
 * 這個 JVM 靜態契約把兩邊綁在一起；真正的 SQLite/Room 執行驗證仍由
 * Emulator 上的 instrumented test 負責。
 */
class MigrationSchemaIndexContractTest {

    private fun source(name: String): String {
        val rel = "com/spektrashoot/app/library/$name"
        val f = listOf(File("app/src/main/java/$rel"), File("src/main/java/$rel"))
            .firstOrNull { it.isFile }
            ?: error("source $name not found")
        return f.readText()
    }

    @Test
    fun `ContactSheetEntity declares the rollId index that MIGRATION_1_2 creates`() {
        val entity = source("ContactSheetEntity.kt")
        val db = source("FilmRollDatabase.kt")
        assertTrue("entity must declare Index(\"rollId\") for contact_sheets",
            entity.contains("indices = [Index(\"rollId\")]"))
        assertTrue("MIGRATION_1_2 must create the index",
            db.contains("CREATE INDEX IF NOT EXISTS index_contact_sheets_rollId"))
    }

    @Test
    fun `v2 and v3 schema JSONs both carry the contact_sheets index`() {
        val base = listOf(
            File("app/schemas/com.spektrashoot.app.library.FilmRollDatabase/2.json"),
            File("schemas/com.spektrashoot.app.library.FilmRollDatabase/2.json")
        ).firstOrNull { it.isFile } ?: error("v2 schema json not found")
        val v2 = base.readText()
        assertTrue(v2.contains("index_contact_sheets_rollId"))
        val v3 = File(base.parentFile, "3.json")
        assertTrue("v3 schema must carry the index too",
            v3.isFile && v3.readText().contains("index_contact_sheets_rollId"))
    }

    @Test
    fun `v1 schema JSON has no contact_sheets or recipe_snapshots table`() {
        val base = listOf(
            File("app/schemas/com.spektrashoot.app.library.FilmRollDatabase/1.json"),
            File("schemas/com.spektrashoot.app.library.FilmRollDatabase/1.json")
        ).firstOrNull { it.isFile } ?: error("v1 schema json not found")
        val t = base.readText()
        assertTrue("v1 must not already contain contact_sheets", !t.contains("contact_sheets"))
        assertTrue("v1 must not already contain recipe_snapshots", !t.contains("recipe_snapshots"))
    }

    @Test
    fun `exportSchema is enabled and schema assets are configured`() {
        val db = source("FilmRollDatabase.kt")
        assertTrue("exportSchema must be true for MigrationTestHelper",
            db.contains("exportSchema = true"))
        val gradle = listOf(File("app/build.gradle.kts"), File("build.gradle.kts"))
            .firstOrNull { it.isFile }?.readText() ?: ""
        assertTrue("room.schemaLocation must be configured",
            gradle.contains("room.schemaLocation"))
        assertTrue("androidTest assets must point at schemas",
            gradle.contains("assets.srcDirs(\"schemas\")"))
    }
}
