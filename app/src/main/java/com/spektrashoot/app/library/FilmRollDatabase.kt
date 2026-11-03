package com.spektrashoot.app.library

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        FilmRollEntity::class,
        PhotoEntity::class,
        RollFrameEntity::class,
        RecipeSnapshotEntity::class,
        ContactSheetEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class FilmRollDatabase : RoomDatabase() {

    abstract fun filmRollDao(): FilmRollDao

    private volatile var INSTANCE: FilmRollDatabase? = null

    fun getInstance(context: Context): FilmRollDatabase {
        return INSTANCE ?: synchronized(this) {
            val instance = Room.databaseBuilder(
                context.applicationContext,
                FilmRollDatabase::class.java,
                "spektrashoot_rolls.db"
            )
                .addMigration(MIGRATION_1_2)
                .build()
            INSTANCE = instance
            instance
        }
    }

    // Migration from version 1 (initial schema) to version 2 (adds recipe_snapshots, contact_sheets)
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
                "status TEXT NOT NULL DEFAULT 'pending', " +
                "PRIMARY KEY(sheetId))"
            )
        }
    }

    fun close() {
        synchronized(this) {
            INSTANCE?.close()
            INSTANCE = null
        }
    }
}
