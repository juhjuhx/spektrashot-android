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
    version = 5,
    exportSchema = true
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
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { INSTANCE = it }
            }

        // v1 → v2：加入配方快照與 Contact Sheet 表。
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS recipe_snapshots (" +
                        "recipeId TEXT NOT NULL, " +
                        "rollId TEXT, " +
                        "recipeJson TEXT NOT NULL, " +
                        "capturedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(recipeId))"
                )
                db.execSQL(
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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_contact_sheets_rollId " +
                        "ON contact_sheets(rollId)"
                )
                // v1 的 photos / roll_frames 沒有 FK 索引，補上以免 Room 的
                // schema 驗證在升級後判定不一致。
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_photos_rollId ON photos(rollId)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_photos_captureTimestamp " +
                        "ON photos(captureTimestamp)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_roll_frames_rollId " +
                        "ON roll_frames(rollId)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_roll_frames_photoId " +
                        "ON roll_frames(photoId)"
                )
            }
        }

        /**
         * R9.5-C1-S2 — v2 → v3：recipe_snapshots 由 (recipeId) 主鍵改為
         * (snapshotId) 主鍵，修復「同一配方跨卷／跨幀 REPLACE 覆寫歷史」。
         *
         * 作法：建立新表 → 逐列由舊欄位推導穩定 snapshotId 並搬移（保留
         * recipeJson / rollId / capturedAt，不丟任何資料）→ 刪除舊表 → 改名。
         * 純 SQL，無需 Kotlin 讀取；同一舊列重跑會得到同一 snapshotId（冪等）。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS recipe_snapshots_new (" +
                        "snapshotId TEXT NOT NULL, " +
                        "recipeId TEXT NOT NULL, " +
                        "rollId TEXT, " +
                        "recipeJson TEXT NOT NULL, " +
                        "capturedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(snapshotId))"
                )
                // legacySnapshotId = 'snap_legacy_' || length(recipeId) || '_' ||
                //   recipeId || '_' || length(COALESCE(rollId,'unassigned')) || '_' ||
                //   COALESCE(rollId,'unassigned') || '_' || capturedAt
                // 與 RecipeSnapshotKeyPolicy.legacySnapshotId() 完全一致；
                // 命名空間 'snap_legacy_' 與 production 'snap_photo_' 不重疊。
                db.execSQL(
                    "INSERT OR IGNORE INTO recipe_snapshots_new " +
                        "(snapshotId, recipeId, rollId, recipeJson, capturedAt) " +
                        "SELECT " +
                        "  'snap_legacy_' || LENGTH(recipeId) || '_' || recipeId || '_' || " +
                        "  LENGTH(COALESCE(rollId,'unassigned')) || '_' || " +
                        "  COALESCE(rollId,'unassigned') || '_' || capturedAt, " +
                        "  recipeId, rollId, recipeJson, capturedAt " +
                        "FROM recipe_snapshots"
                )
                db.execSQL("DROP TABLE recipe_snapshots")
                db.execSQL("ALTER TABLE recipe_snapshots_new RENAME TO recipe_snapshots")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_recipe_snapshots_rollId " +
                        "ON recipe_snapshots(rollId)"
                )
            }
        }

        /**
         * R9.5-C1-S2 — v3 → v4：contact_sheets 新增 pageUris / pageStatuses / totalPages
         * 欄位（R9.5 F-03 Contact Sheet 多頁）。單頁舊表以 NULL 保留相容。
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE contact_sheets ADD COLUMN pageUris TEXT")
                db.execSQL("ALTER TABLE contact_sheets ADD COLUMN pageStatuses TEXT")
                db.execSQL("ALTER TABLE contact_sheets ADD COLUMN totalPages INTEGER")
                db.execSQL("ALTER TABLE contact_sheets ADD COLUMN pageErrors TEXT")
            }
        }

        /**
         * R5/B3(ii) — v4 → v5：photos 新增 companionJpegAssetUri 欄位
         * （CameraX RAW+JPEG 的 JPEG 伴生檔持久路徑；舊列為 NULL，不影響既有資料）。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN companionJpegAssetUri TEXT")
            }
        }
    }
}
