package com.spektrashoot.app

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B-01 / B-02 / B-03 — **真正的 Room 開庫遷移驗證**（androidTest / Emulator / 實機）。
 *
 * 使用 androidx.room:room-testing 的 [MigrationTestHelper]：
 *  - [helper] 以 `MigrationTestHelper(Instrumentation, FilmRollDatabase::class.java)`
 *    建構，會從 androidTest assets 的
 *    `com.spektrashoot.app.library.FilmRollDatabase/{1,2,3}.json` 載入**真正匯出**
 *    的 schema。`exportSchema = true` + `room.schemaLocation` + assets srcDirs
 *    已於 app/build.gradle.kts 設定；v1/v2 是依歷史 Git commit / Entity /
 *    MIGRATION_1_2 重建的正式舊版 schema（不是拿 v3 冒充）。
 *  - `helper.createDatabase(DB_NAME, 1/2)` 依舊版 JSON **建立真正的舊版 DB**
 *    （B-02），我們只塞測試資料，不再手寫 CREATE TABLE。
 *  - `runMigrationsAndValidate(...)` → Room 真的 open v3，並以 SchemaBundle
 *    比對所有表 / 欄位 / 索引 / FK。
 *  - B-01：明確驗證 recipe_snapshots 表存在、5 個欄位、rollId index 正確。
 *  - B-03：驗證非 ASCII / emoji ID 的 legacy snapshotId 與 Kotlin 政策一致。
 *
 * 狀態：MIGRATION_RUNTIME_PENDING — 本環境無 Emulator / X200 Pro / MIAD01
 * （`adb devices` 空、無 AVD、無 emulator.exe）。CI 目前只跑 JVM + assemble；
 * 此測試由 `:app:compileDebugAndroidTestKotlin` 編譯，可在具 Emulator 的 CI /
 * 實機以 `./gradlew :app:connectedDebugAndroidTest` 執行。
 * **未實跑前不得宣稱 MIGRATION_VERIFIED。**
 */
@RunWith(AndroidJUnit4::class)
class FilmRollRoomMigrationInstrumentedTest {

    companion object {
        private const val DB_NAME = "filmroll_migration_test.db"
    }

    /** assetsFolder = FilmRollDatabase 的 canonical name（Room 2.8.5 預設）。 */
    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        FilmRollDatabase::class.java
    )

    @After
    fun tearDown() {
        ApplicationProvider.getApplicationContext<Context>().deleteDatabase(DB_NAME)
    }

    /** 在 createDatabase 建立的真正舊版 DB 上塞資料（不寫任何 DDL）。 */
    private fun seedV2(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO film_rolls VALUES ('卷A','東京ロール','portra',400,'35mm',NULL,1000,36,2,34,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'0','0')")
        db.execSQL("INSERT INTO film_rolls VALUES ('卷B📷','Emoji Roll','hp5',400,'half-frame',NULL,2000,72,1,71,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'1','1')")
        db.execSQL("INSERT INTO photos VALUES ('ph_東京_📷','卷A',1,'/orig/a1.jpg',NULL,NULL,1000,'raw_only',0,0,'image/jpeg',100,NULL,NULL,NULL,NULL,NULL,NULL,NULL)")
        db.execSQL("INSERT INTO roll_frames VALUES ('卷A',1,'ph_東京_📷','/orig/a1.jpg',NULL,NULL,1000,'raw_only')")
        db.execSQL("INSERT INTO contact_sheets VALUES ('cs_1','卷A','A sheet',4,6,200,NULL,1000,'pending')")
        // 跨卷配方歷史（v2 PK = recipeId；升級後兩列都必須保留）。
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('recipe_A','卷A','{\"name\":\"A😀\"}',1000)")
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('recipe_B','卷B📷','{\"name\":\"B東京\"}',2000)")
    }

    @Test
    fun migrate2to3_opensRoomAndPreservesEverything() {
        // B-02：createDatabase 會依匯出的 2.json 建立真正的 v2 DB。
        helper.createDatabase(DB_NAME, 2).apply { seedV2(this); close() }

        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true,
            FilmRollDatabase.MIGRATION_1_2,
            FilmRollDatabase.MIGRATION_2_3
        )
        assertEquals(2, queryLong(migrated, "SELECT COUNT(*) FROM film_rolls"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM photos"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM roll_frames"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM contact_sheets"))
        assertEquals(2, queryLong(migrated, "SELECT COUNT(*) FROM recipe_snapshots"))
        assertEquals("卷A", queryString(migrated, "SELECT rollId FROM film_rolls ORDER BY createdAt LIMIT 1"))
        assertEquals("卷B📷", queryString(migrated, "SELECT rollId FROM film_rolls ORDER BY createdAt DESC LIMIT 1"))
        assertEquals("{\"name\":\"A😀\"}",
            queryString(migrated, "SELECT recipeJson FROM recipe_snapshots WHERE rollId='卷A'"))
        assertEquals("{\"name\":\"B東京\"}",
            queryString(migrated, "SELECT recipeJson FROM recipe_snapshots WHERE rollId='卷B📷'"))
        // B-03：emoji rollId 的 legacy id 必須與 Kotlin 的 code-point 長度政策一致。
        val ids = queryStrings(migrated, "SELECT snapshotId FROM recipe_snapshots ORDER BY capturedAt")
        assertTrue(ids.all { it.startsWith("snap_legacy_") })
        assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId("recipe_A", "卷A", 1000L), ids[0])
        assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId("recipe_B", "卷B📷", 2000L), ids[1])
        // B-01：真正驗證 v3 表 / 欄位 / 索引。
        assertRecipeSnapshotsSchema(migrated)
        migrated.close()
    }

    @Test
    fun migrate1to2to3_opensRoomAndPreservesCoreTables() {
        // B-02：createDatabase 會依匯出的 1.json 建立真正的 v1 DB。
        helper.createDatabase(DB_NAME, 1).apply {
            execSQL("INSERT INTO film_rolls VALUES ('卷A','Legacy','portra',400,'35mm',NULL,1000,36,1,35,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'0','0')")
            execSQL("INSERT INTO photos VALUES ('ph_old','卷A',1,'/orig/old.jpg',NULL,NULL,1000,'raw_only',0,0,'image/jpeg',100,NULL,NULL,NULL,NULL,NULL,NULL,NULL)")
            close()
        }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true,
            FilmRollDatabase.MIGRATION_1_2,
            FilmRollDatabase.MIGRATION_2_3
        )
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM film_rolls"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM photos"))
        assertEquals("卷A", queryString(migrated, "SELECT rollId FROM film_rolls"))
        // B-01：v1 鏈沒有配方快照列 → 誠實預期 0，但表必須存在且結構正確。
        assertEquals(0, queryLong(migrated, "SELECT COUNT(*) FROM recipe_snapshots"))
        assertEquals(0, queryLong(migrated, "SELECT COUNT(*) FROM contact_sheets"))
        assertRecipeSnapshotsSchema(migrated)
        migrated.close()
    }

    @Test
    fun migrate3to4_contactSheetsGetsPageColumnsPreservesExistingRows() {
        helper.createDatabase(DB_NAME, 3).apply {
            execSQL("INSERT INTO contact_sheets VALUES ('cs_v3','卷A','A sheet',4,6,200,'/out/a1.jpg',1000,'exported')")
            close()
        }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 4, true,
            FilmRollDatabase.MIGRATION_3_4
        )
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM contact_sheets"))
        assertEquals("cs_v3", queryString(migrated, "SELECT sheetId FROM contact_sheets"))
        assertEquals("A sheet", queryString(migrated, "SELECT sheetName FROM contact_sheets WHERE sheetId='cs_v3'"))
        assertEquals("exported", queryString(migrated, "SELECT status FROM contact_sheets WHERE sheetId='cs_v3'"))
        val pageUris = queryString(migrated, "SELECT pageUris FROM contact_sheets WHERE sheetId='cs_v3'")
        val pageStatuses = queryString(migrated, "SELECT pageStatuses FROM contact_sheets WHERE sheetId='cs_v3'")
        val pageErrors = queryString(migrated, "SELECT pageErrors FROM contact_sheets WHERE sheetId='cs_v3'")
        val totalPages = queryLong(migrated, "SELECT totalPages FROM contact_sheets WHERE sheetId='cs_v3'")
        // legacy 單頁列：新欄位保持 NULL（不是空字串），由
        // ContactSheetRepository.splitToListOrEmptyIfNull() 解讀為「無分頁」。
        assertNull("legacy row must keep pageUris NULL", pageUris)
        assertNull("legacy row must keep pageStatuses NULL", pageStatuses)
        assertNull("legacy row must keep pageErrors NULL", pageErrors)
        assertEquals(-1L, totalPages)
        val names = mutableListOf<String>()
        migrated.query("PRAGMA table_info(contact_sheets)").use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) names.add(c.getString(idx))
        }
        assertTrue("pageUris column must exist in v4", names.contains("pageUris"))
        assertTrue("pageStatuses column must exist in v4", names.contains("pageStatuses"))
        assertTrue("pageErrors column must exist in v4", names.contains("pageErrors"))
        assertTrue("totalPages column must exist in v4", names.contains("totalPages"))
        migrated.close()
    }

    @Test
    fun migrate4to5_photosGetsCompanionColumnPreservesExistingRows() {
        // R5/B3(ii): v4 photos row (no companion column) survives 4→5 intact and
        // reads companionJpegAssetUri = NULL; the additive column exists afterwards.
        helper.createDatabase(DB_NAME, 4).apply {
            execSQL(
                "INSERT INTO photos (photoId, rollId, frameNumber, originalAssetUri, processedAssetUri, " +
                    "recipeSnapshotJson, captureTimestamp, renderStatus, width, height, mimeType, fileSize, " +
                    "sha256, cameraId, lensId, focalLengthMm, equivalentFocalLengthMm, iso, shutterSpeed) " +
                    "VALUES ('ph_v4', NULL, 1, '/orig/v4.dng', NULL, NULL, 1000, 'raw_only', 0, 0, " +
                    "'image/dng', 200, NULL, NULL, NULL, NULL, NULL, NULL, NULL)"
            )
            close()
        }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 5, true,
            FilmRollDatabase.MIGRATION_4_5
        )
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM photos"))
        assertEquals("ph_v4", queryString(migrated, "SELECT photoId FROM photos WHERE photoId='ph_v4'"))
        assertEquals("/orig/v4.dng", queryString(migrated, "SELECT originalAssetUri FROM photos WHERE photoId='ph_v4'"))
        assertNull(
            "legacy v4 photo must keep companionJpegAssetUri NULL",
            queryString(migrated, "SELECT companionJpegAssetUri FROM photos WHERE photoId='ph_v4'")
        )
        val names = mutableListOf<String>()
        migrated.query("PRAGMA table_info(photos)").use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) names.add(c.getString(idx))
        }
        assertTrue("companionJpegAssetUri column must exist in v5", names.contains("companionJpegAssetUri"))
        migrated.close()
    }

    @Test
    fun migrationDoesNotCorruptPhotoFrameContactSheetLinkage() {
        helper.createDatabase(DB_NAME, 2).apply { seedV2(this); close() }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true,
            FilmRollDatabase.MIGRATION_1_2,
            FilmRollDatabase.MIGRATION_2_3
        )
        val joined = queryLong(migrated,
            "SELECT COUNT(*) FROM roll_frames f JOIN photos p ON f.photoId=p.photoId " +
                "JOIN film_rolls r ON f.rollId=r.rollId WHERE f.rollId='卷A'")
        assertEquals(1, joined)
        assertEquals("A sheet",
            queryString(migrated, "SELECT sheetName FROM contact_sheets WHERE rollId='卷A'"))
        migrated.close()
    }

    /** B-01：明確驗證 recipe_snapshots 的表 / 欄位 / 索引，而非假裝測到 schema。 */
    private fun assertRecipeSnapshotsSchema(db: SupportSQLiteDatabase) {
        assertEquals("recipe_snapshots table must exist", 1, queryLong(db,
            "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='recipe_snapshots'"))
        val names = mutableListOf<String>()
        db.query("PRAGMA table_info(recipe_snapshots)").use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) names.add(c.getString(idx))
        }
        assertEquals(listOf("snapshotId", "recipeId", "rollId", "recipeJson", "capturedAt"), names)
        assertEquals("recipe_snapshots rollId index must exist", 1, queryLong(db,
            "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='index_recipe_snapshots_rollId'"))
    }

    /**
     * R97-09：SQLite Cursor.getLong() 對 NULL 欄位回傳 0，會把「沒有值」
     * 誤判成「值為 0」。ALTER TABLE 新增且未給 DEFAULT 的欄位在既有列上是
     * NULL（totalPages 正是如此），因此必須先 isNull() 再取值，
     * 否則測試會把 legacy 列的 NULL 讀成 0 並誤報 migration 缺陷。
     */
    private fun queryLong(db: SupportSQLiteDatabase, sql: String): Long =
        db.query(sql).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L }

    /**
     * R97-09：欄位本身是 nullable（例如 MIGRATION_3_4 為既有單頁列新增的
     * pageUris / pageStatuses / pageErrors 保持 NULL 作為 legacy 相容），
     * 因此查詢必須回傳 String?，不能假設非空。原本回傳 String 會讓
     * Cursor.getString() 的 null 在 use{} 邊界觸發
     * "NullPointerException: use(...) must not be null" —— 這是測試輔助函式的
     * 假設錯誤，不是 migration 的缺陷。
     */
    private fun queryString(db: SupportSQLiteDatabase, sql: String): String? =
        db.query(sql).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun queryStrings(db: SupportSQLiteDatabase, sql: String): List<String> =
        db.query(sql).use { c ->
            val out = mutableListOf<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }
}
