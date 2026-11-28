package com.spektrashoot.app

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.RecipeSnapshotKeyPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R9.5-C1-S2 — v2→v3 Room Migration 升級測試（實機 / 模擬器）。
 *
 * 直接對一個 v2 schema 的 SupportSQLiteDatabase 執行
 * [FilmRollDatabase.MIGRATION_2_3]，驗證兩筆「跨卷歷史快照」都保留、
 * recipeJson 不失真、各自有唯一 snapshotId。刻意不經
 * `Room.databaseBuilder().build()` 的完整 schema 驗證（那需要把所有 v3
 * entity / FK / index 都手動建對，反而讓「只測這條 migration」變脆弱）；
 * 這裡以 FrameworkSQLiteOpenHelperFactory 建立隔離 DB，精確測 SQL 本身。
 *
 * 狀態：RUN_PENDING — 本環境無 X200 Pro / MIAD01 實機，CI 只跑 JVM +
 * assemble。此測試由 :app:compileDebugAndroidTestKotlin 編譯，實機以
 *   ./gradlew :app:connectedDebugAndroidTest
 * 執行。使用獨立 DB 檔名，不碰使用者真實資料。
 */
@RunWith(AndroidJUnit4::class)
class RecipeSnapshotMigrationInstrumentedTest {

    private val dbName = "migration_test_v2.db"
    private var helper: SupportSQLiteOpenHelper? = null

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        helper?.close()
        context().deleteDatabase(dbName)
    }

    @Test
    fun migration2to3_preservesCrossRollSnapshots() {
        val ctx = context()
        ctx.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    // v2 的 recipe_snapshots：PK 只有 recipeId（缺陷來源）。
                    db.execSQL(
                        "CREATE TABLE recipe_snapshots (" +
                            "recipeId TEXT NOT NULL, rollId TEXT, " +
                            "recipeJson TEXT NOT NULL, capturedAt INTEGER NOT NULL, " +
                            "PRIMARY KEY(recipeId))"
                    )
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper!!.writableDatabase

        // 兩卷各自的歷史快照（同一類配方情境；舊 REPLACE 會互相覆寫）。
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('portra_A','roll_A','{\"name\":\"A\"}',1000)")
        db.execSQL("INSERT INTO recipe_snapshots VALUES ('portra_B','roll_B','{\"name\":\"B\"}',2000)")

        // ---- 執行 v2→v3 migration ----
        FilmRollDatabase.MIGRATION_2_3.migrate(db)

        val cursor = db.query(
            "SELECT snapshotId, recipeId, rollId, recipeJson, capturedAt " +
                "FROM recipe_snapshots ORDER BY capturedAt"
        )
        val rows = mutableListOf<List<String>>()
        cursor.use {
            while (it.moveToNext()) {
                rows.add(
                    listOf(
                        it.getString(0), it.getString(1), it.getString(2),
                        it.getString(3), it.getLong(4).toString()
                    )
                )
            }
        }
        assertEquals("兩筆跨卷歷史快照都必須保留", 2, rows.size)
        assertEquals("{\"name\":\"A\"}", rows[0][3])
        assertEquals("{\"name\":\"B\"}", rows[1][3])
        assertEquals("roll_A", rows[0][2])
        assertEquals("roll_B", rows[1][2])
        assertTrue("snapshotId 必須唯一", rows[0][0] != rows[1][0])
        assertTrue("必須是 legacy 命名空間", rows[0][0].startsWith("snap_legacy_"))
        assertEquals(
            RecipeSnapshotKeyPolicy.legacySnapshotId("portra_A", "roll_A", 1000L),
            rows[0][0]
        )
        assertEquals(
            RecipeSnapshotKeyPolicy.legacySnapshotId("portra_B", "roll_B", 2000L),
            rows[1][0]
        )
    }
}
