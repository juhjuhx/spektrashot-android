package com.spektrashoot.app

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.library.FilmRollDatabase
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * T04 — Room v4 migration instrumented test.
 *
 * Uses Room's MigrationTestHelper to verify:
 * 1. v3 database has pageUris but NOT pageStatuses.
 * 2. After running MIGRATION_3_4, v4 database has BOTH.
 * 3. Room schema validation passes at v4.
 */
class RoomV4MigrationInstrumentedTest {

    private lateinit var context: android.content.Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    }

    @Test
    fun v3toV4_migration_addsPageStatuses() {
        val helper = MigrationTestHelper(
            context,
            FilmRollDatabase::class.java
        )

        // Create a v3 database (has pageUris from MIGRATION_2_3, but not pageStatuses)
        val v3File = context.filesDir.resolve("test_rolls_v3.db")
        v3File.delete()
        context.filesDir.resolve("test_rolls_v3.db-journal")?.delete()

        val dbV3 = helper.createDatabase(v3File.absolutePath, 3)

        // Verify v3 schema: contact_sheets has pageUris but NOT pageStatuses
        assertColumnExists(dbV3, "contact_sheets", "pageUris")
        assertColumnMissing(dbV3, "contact_sheets", "pageStatuses")

        // Run MIGRATION_3_4 to get to v4
        helper.runMigrations(dbV3, FilmRollDatabase.Companion.MIGRATION_3_4)

        // Verify v4 schema: both pageUris and pageStatuses exist
        assertColumnExists(dbV3, "contact_sheets", "pageUris")
        assertColumnExists(dbV3, "contact_sheets", "pageStatuses")

        dbV3.close()
        v3File.delete()
    }

    @Test
    fun v4_room_validation_passes() {
        val v4File = context.filesDir.resolve("test_rolls_v4.db")
        v4File.delete()
        context.filesDir.resolve("test_rolls_v4.db-journal")?.delete()

        val db = Room.databaseBuilder(
            context,
            FilmRollDatabase::class.java,
            v4File.absolutePath
        )
            .addMigrations(
                FilmRollDatabase.Companion.MIGRATION_1_2,
                FilmRollDatabase.Companion.MIGRATION_2_3,
                FilmRollDatabase.Companion.MIGRATION_3_4
            )
            .allowMainThreadQueries()
            .build()

        // Room validates schema on open. If the entity and DB don't match,
        // IllegalStateException is thrown.
        assertNotNull("v4 database opened without schema validation error", db)

        db.close()
        v4File.delete()
    }

    private fun assertColumnExists(db: SupportSQLiteDatabase, table: String, column: String) {
        val stmt = db.rawQuery(
            "PRAGMA table_info($table)", null
        )
        var found = false
        while (stmt.moveToNext()) {
            val colName = stmt.getString(stmt.getColumnIndexOrThrow("name"))
            if (colName == column) {
                found = true
                break
            }
        }
        stmt.close()
        assertTrue("Column $column must exist in table $table", found)
    }

    private fun assertColumnMissing(db: SupportSQLiteDatabase, table: String, column: String) {
        val stmt = db.rawQuery(
            "PRAGMA table_info($table)", null
        )
        var found = false
        while (stmt.moveToNext()) {
            val colName = stmt.getString(stmt.getColumnIndexOrThrow("name"))
            if (colName == column) {
                found = true
                break
            }
        }
        stmt.close()
        assertFalse("Column $column must NOT exist in v3 $table", found)
    }
}
