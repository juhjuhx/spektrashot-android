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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F-21-04 — **真正的 Room 開庫遷移驗證**（androidTest / Emulator / 實機）。
 *
 * 使用 androidx.room:room-testing 的 [MigrationTestHelper]：
 *  1. 以真實 v2 schema（與 MIGRATION_1_2 產生的結構一致）建立 DB，塞入
 *     film_rolls / photos / roll_frames / contact_sheets / recipe_snapshots 資料，
 *     含跨卷配方歷史、非 ASCII / emoji ID。
 *  2. `helper.runMigrationsAndValidate(...)` → Room 會真的 open v3 DB、
 *     以 TableInfo 比對**所有表 / 欄位 / 索引 / FK**，不一致即失敗。
 *  3. 驗證升級後資料完整（照片、幀、接觸印相、跨卷快照皆保留）。
 *  4. 另跑 v1→v2→v3 連續遷移並再次開庫驗證。
 *
 * 狀態：RUN_PENDING — 本環境無 Emulator / X200 Pro / MIAD01（`adb devices` 空、
 * 無 AVD、無 emulator.exe）。CI 目前只跑 JVM + assemble；此測試由
 * `:app:compileDebugAndroidTestKotlin` 編譯，並可在具備 Emulator 的 CI job 以
 *   ./gradlew :app:connectedDebugAndroidTest
 * 執行。**未實跑前不得宣稱 MIGRATION_VERIFIED。**
 */
@RunWith(AndroidJUnit4::class)
class FilmRollRoomMigrationInstrumentedTest {

    companion object {
        private const val DB_NAME = "filmroll_migration_test.db"

        // v2 schema：貼近 MIGRATION_1_2 與舊 entity，讓 Room 能驗證 v2→v3。
        private val V2_SQL = listOf(
            """CREATE TABLE IF NOT EXISTS `film_rolls` (`rollId` TEXT NOT NULL, `rollName` TEXT NOT NULL, `filmStock` TEXT NOT NULL, `iso` INTEGER NOT NULL, `filmFormat` TEXT NOT NULL, `recipeId` TEXT, `createdAt` INTEGER NOT NULL, `capacity` INTEGER NOT NULL, `exposedCount` INTEGER NOT NULL, `remainingCount` INTEGER NOT NULL, `coverImageUri` TEXT, `status` TEXT NOT NULL, `loadedAt` INTEGER, `finishedAt` INTEGER, `developedAt` INTEGER, `developmentRecipeId` TEXT, `cameraId` TEXT, `lensId` TEXT, PRIMARY KEY(`rollId`))""",
            """CREATE TABLE IF NOT EXISTS `photos` (`photoId` TEXT NOT NULL, `rollId` TEXT, `frameNumber` INTEGER NOT NULL, `originalAssetUri` TEXT, `processedAssetUri` TEXT, `recipeSnapshotJson` TEXT, `captureTimestamp` INTEGER NOT NULL, `renderStatus` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `mimeType` TEXT NOT NULL, `fileSize` INTEGER NOT NULL, `sha256` TEXT, `cameraId` TEXT, `lensId` TEXT, `focalLengthMm` REAL, `equivalentFocalLengthMm` REAL, `iso` INTEGER, `shutterSpeed` TEXT, PRIMARY KEY(`photoId`), FOREIGN KEY(`rollId`) REFERENCES `film_rolls`(`rollId`) ON UPDATE NO ACTION ON DELETE SET NULL )""",
            "CREATE INDEX IF NOT EXISTS `index_photos_rollId` ON `photos` (`rollId`)",
            "CREATE INDEX IF NOT EXISTS `index_photos_captureTimestamp` ON `photos` (`captureTimestamp`)",
            """CREATE TABLE IF NOT EXISTS `roll_frames` (`rollId` TEXT NOT NULL, `frameNumber` INTEGER NOT NULL, `photoId` TEXT, `originalAssetReference` TEXT, `processedAssetReference` TEXT, `recipeSnapshotJson` TEXT, `captureTimestamp` INTEGER NOT NULL, `renderStatus` TEXT NOT NULL, PRIMARY KEY(`rollId`, `frameNumber`), FOREIGN KEY(`rollId`) REFERENCES `film_rolls`(`rollId`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`photoId`) REFERENCES `photos`(`photoId`) ON UPDATE NO ACTION ON DELETE SET NULL )""",
            "CREATE INDEX IF NOT EXISTS `index_roll_frames_rollId` ON `roll_frames` (`rollId`)",
            "CREATE INDEX IF NOT EXISTS `index_roll_frames_photoId` ON `roll_frames` (`photoId`)",
            // v2 舊缺陷：recipeId 為 PK（REPLACE 會覆寫跨卷歷史）。
            """CREATE TABLE IF NOT EXISTS `recipe_snapshots` (`recipeId` TEXT NOT NULL, `rollId` TEXT, `recipeJson` TEXT NOT NULL, `capturedAt` INTEGER NOT NULL, PRIMARY KEY(`recipeId`))""",
            """CREATE TABLE IF NOT EXISTS `contact_sheets` (`sheetId` TEXT NOT NULL, `rollId` TEXT NOT NULL, `sheetName` TEXT NOT NULL, `columns` INTEGER NOT NULL, `rows` INTEGER NOT NULL, `thumbnailSizePx` INTEGER NOT NULL, `outputUri` TEXT, `createdAt` INTEGER NOT NULL, `status` TEXT NOT NULL, PRIMARY KEY(`sheetId`))""",
            "CREATE INDEX IF NOT EXISTS `index_contact_sheets_rollId` ON `contact_sheets` (`rollId`)"
        )

        /** v1 schema：與 MIGRATION_1_2 之前的版本一致（無 snapshots / sheets）。 */
        private val V1_SQL = listOf(
            """CREATE TABLE IF NOT EXISTS `film_rolls` (`rollId` TEXT NOT NULL, `rollName` TEXT NOT NULL, `filmStock` TEXT NOT NULL, `iso` INTEGER NOT NULL, `filmFormat` TEXT NOT NULL, `recipeId` TEXT, `createdAt` INTEGER NOT NULL, `capacity` INTEGER NOT NULL, `exposedCount` INTEGER NOT NULL, `remainingCount` INTEGER NOT NULL, `coverImageUri` TEXT, `status` TEXT NOT NULL, `loadedAt` INTEGER, `finishedAt` INTEGER, `developedAt` INTEGER, `developmentRecipeId` TEXT, `cameraId` TEXT, `lensId` TEXT, PRIMARY KEY(`rollId`))""",
            """CREATE TABLE IF NOT EXISTS `photos` (`photoId` TEXT NOT NULL, `rollId` TEXT, `frameNumber` INTEGER NOT NULL, `originalAssetUri` TEXT, `processedAssetUri` TEXT, `recipeSnapshotJson` TEXT, `captureTimestamp` INTEGER NOT NULL, `renderStatus` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, `mimeType` TEXT NOT NULL, `fileSize` INTEGER NOT NULL, `sha256` TEXT, `cameraId` TEXT, `lensId` TEXT, `focalLengthMm` REAL, `equivalentFocalLengthMm` REAL, `iso` INTEGER, `shutterSpeed` TEXT, PRIMARY KEY(`photoId`))""",
            """CREATE TABLE IF NOT EXISTS `roll_frames` (`rollId` TEXT NOT NULL, `frameNumber` INTEGER NOT NULL, `photoId` TEXT, `originalAssetReference` TEXT, `processedAssetReference` TEXT, `recipeSnapshotJson` TEXT, `captureTimestamp` INTEGER NOT NULL, `renderStatus` TEXT NOT NULL, PRIMARY KEY(`rollId`, `frameNumber`))"""
        )
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        FilmRollDatabase::class.java
    )

    @After
    fun tearDown() {
        ApplicationProvider.getApplicationContext<Context>().deleteDatabase(DB_NAME)
    }

    private fun seedV2(db: SupportSQLiteDatabase) {
        V2_SQL.forEach { db.execSQL(it) }
        db.execSQL("INSERT INTO film_rolls VALUES ('卷A','東京ロール','portra','400','35mm',NULL,1000,36,2,34,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'0','0')")
        db.execSQL("INSERT INTO film_rolls VALUES ('卷B📷','Emoji Roll','hp5','400','half-frame',NULL,2000,72,1,71,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'1','1')")
        db.execSQL("INSERT INTO photos VALUES ('ph_東京_📷','卷A',1,'/orig/a1.jpg',NULL,NULL,1000,'raw_only',0,0,'image/jpeg',100,NULL,NULL,NULL,NULL,NULL,NULL,NULL)")
        db.execSQL("INSERT INTO roll_frames VALUES ('卷A',1,'ph_東京_📷','/orig/a1.jpg',NULL,NULL,1000,'raw_only')")
        db.execSQL("INSERT INTO contact_sheets VALUES ('cs_1','卷A','A sheet',4,6,200,NULL,1000,'pending')")
        // 跨卷歷史：不同 recipeId（v2 PK），升級後兩列都必須保留。
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('recipe_A','卷A','{\"name\":\"A😀\"}',1000)")
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('recipe_B','卷B📷','{\"name\":\"B東京\"}',2000)")
    }

    @Test
    fun migrate2to3_opensRoomAndPreservesEverything() {
        val db = helper.createDatabase(DB_NAME, 2).apply { seedV2(this); close() }
        // 真正讓 Room open v3：會驗證所有表/欄位/索引/FK 的 TableInfo。
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true,
            FilmRollDatabase.MIGRATION_1_2,
            FilmRollDatabase.MIGRATION_2_3
        )
        // 資料完整性
        assertEquals(2, queryLong(migrated, "SELECT COUNT(*) FROM film_rolls"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM photos"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM roll_frames"))
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM contact_sheets"))
        assertEquals(2, queryLong(migrated, "SELECT COUNT(*) FROM recipe_snapshots"))
        // 非 ASCII / emoji ID 保留
        assertEquals("卷A", queryString(migrated, "SELECT rollId FROM film_rolls ORDER BY createdAt LIMIT 1"))
        assertEquals("卷B📷", queryString(migrated, "SELECT rollId FROM film_rolls ORDER BY createdAt DESC LIMIT 1"))
        // 跨卷配方歷史各自保留、recipeJson 不失真
        val snapA = queryString(migrated, "SELECT recipeJson FROM recipe_snapshots WHERE rollId='卷A'")
        val snapB = queryString(migrated, "SELECT recipeJson FROM recipe_snapshots WHERE rollId='卷B📷'")
        assertEquals("{\"name\":\"A😀\"}", snapA)
        assertEquals("{\"name\":\"B東京\"}", snapB)
        // legacy id 與 Kotlin 政策一致、命名空間正確
        val ids = queryStrings(migrated, "SELECT snapshotId FROM recipe_snapshots ORDER BY capturedAt")
        assertTrue(ids.all { it.startsWith("snap_legacy_") })
        assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId("recipe_A", "卷A", 1000L), ids[0])
        assertEquals(RecipeSnapshotKeyPolicy.legacySnapshotId("recipe_B", "卷B📷", 2000L), ids[1])
        // v3 新欄位 / 索引存在
        assertEquals(1, queryLong(migrated,
            "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='index_recipe_snapshots_rollId'"))
        migrated.close()
        db.close()
    }

    @Test
    fun migrate1to2to3_opensRoomAndPreservesCoreTables() {
        val v1 = helper.createDatabase(DB_NAME, 1).apply {
            V1_SQL.forEach { execSQL(it) }
            execSQL("INSERT INTO film_rolls VALUES ('卷A','Legacy','portra','400','35mm',NULL,1000,36,1,35,NULL,'EXPOSING',NULL,NULL,NULL,NULL,'0','0')")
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
        assertEquals(1, queryLong(migrated, "SELECT COUNT(*) FROM recipe_snapshots WHERE 0")) // 表存在（空）
        migrated.close()
        v1.close()
    }

    @Test
    fun migrationDoesNotCorruptPhotoFrameContactSheetLinkage() {
        val db = helper.createDatabase(DB_NAME, 2).apply { seedV2(this); close() }
        val migrated = helper.runMigrationsAndValidate(
            DB_NAME, 3, true,
            FilmRollDatabase.MIGRATION_1_2,
            FilmRollDatabase.MIGRATION_2_3
        )
        val joined = queryLong(migrated,
            "SELECT COUNT(*) FROM roll_frames f JOIN photos p ON f.photoId=p.photoId " +
                "JOIN film_rolls r ON f.rollId=r.rollId WHERE f.rollId='卷A'")
        assertEquals(1, joined)
        assertEquals("A sheet", queryString(migrated, "SELECT sheetName FROM contact_sheets WHERE rollId='卷A'"))
        migrated.close()
        db.close()
    }

    // ---- 小工具 ----
    private fun queryLong(db: SupportSQLiteDatabase, sql: String): Long =
        db.query(sql).use { if (it.moveToFirst()) it.getLong(0) else -1L }

    private fun queryString(db: SupportSQLiteDatabase, sql: String): String =
        db.query(sql).use { if (it.moveToFirst()) it.getString(0) else "" }

    private fun queryStrings(db: SupportSQLiteDatabase, sql: String): List<String> =
        db.query(sql).use { c ->
            val out = mutableListOf<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }
}
