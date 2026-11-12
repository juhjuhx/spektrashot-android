package com.spektrashoot.app.library

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Film Roll 資料庫（R8.1）。
 *
 * 設計決策（見 docs/ADR/0003-film-roll-room.md）：
 *  Film Roll 與 Frame 是結構化資料，且會隨拍攝成長到數千列，
 *  不適合放在 SharedPreferences 的單一 JSON Array（舊 RecipeRepository 的做法）。
 *  這裡用 Room 取得查詢、外鍵與遷移保證；配方本身仍以 JSON 快照保存，
 *  讓每一格能還原「當時」的配方，不受日後編輯影響。
 */
@Database(
    entities = [
        FilmRollEntity::class,
        PhotoEntity::class,
        RollFrameEntity::class,
        RecipeSnapshotEntity::class,
        ContactSheetEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class FilmRollDatabase : RoomDatabase() {

    abstract fun filmRollDao(): FilmRollDao

    companion object {
        private const val DB_NAME = "spektrashoot_rolls.db"

        // 注意：INSTANCE 必須是 companion（行程級單例），
        // 若宣告成實例欄位，每次呼叫 getInstance 都會開一個新連線，
        // 造成 SQLite 檔案鎖競爭與重複的 migration 開銷。
        @Volatile
        private var INSTANCE: FilmRollDatabase? = null

        fun getInstance(context: Context): FilmRollDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FilmRollDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }

        // v1 → v2：加入配方快照與 Contact Sheet 表。
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS recipe_snapshots (" +
                        "recipeId TEXT NOT NULL, " +
                        "rollId TEXT, " +
                        "recipeJson TEXT NOT NULL, " +
                        "capturedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(recipeId))"
                )
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS contact_sheets (" +
                        "sheetId TEXT NOT NULL, " +
                        "rollId TEXT NOT NULL, " +
                        "sheetName TEXT NOT NULL, " +
                        "columns INTEGER NOT NULL, " +
                        "rows INTEGER NOT NULL, " +
                        "thumbnailSizePx INTEGER NOT NULL, " +
                        "outputUri TEXT, " +
                        "createdAt INTEGER NOT NULL, " +
                        "status TEXT NOT NULL, " +
                        "PRIMARY KEY(sheetId))"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_contact_sheets_rollId " +
                        "ON contact_sheets(rollId)"
                )
                // v1 的 photos / roll_frames 沒有 FK 索引，補上以免 Room 的
                // schema 驗證在升級後判定不一致。
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_photos_rollId ON photos(rollId)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_photos_captureTimestamp " +
                        "ON photos(captureTimestamp)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_roll_frames_rollId " +
                        "ON roll_frames(rollId)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_roll_frames_photoId " +
                        "ON roll_frames(photoId)"
                )
            }
        }

        // v2 → v3：加入 contact_sheets.pageUris，保留多頁輸出的全部頁面 URI。
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE contact_sheets ADD COLUMN pageUris TEXT"
                )
            }
        }

        // v3 → v4：加入 contact_sheets.pageStatuses（與 pageUris 對應的每頁狀態）。
        // T04 Room v4 migration：ContactSheetEntity.pageStatuses 在 v3 時尚未加入
        // DB schema，Room 啟動會拋 "Migration didn't properly handle: contact_sheets"。
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "ALTER TABLE contact_sheets ADD COLUMN pageStatuses TEXT"
                )
            }
        }
    }
}
