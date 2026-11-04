package com.spektrashoot.app

import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9-12 — regression for the "new roll cannot be exposed" bug.
 *
 * createRoll() persists status NEW and no UI calls loadRoll()/startExposing();
 * the DAO's incrementExposedCount() even has an explicit `WHEN status='NEW'
 * THEN 'EXPOSING'` branch. canExpose() excluding NEW therefore made the entire
 * create-roll → shoot → add-frame journey silently return null.
 */
class FilmRollStatusTest {

    @Test
    fun `a freshly created NEW roll can be exposed`() {
        assertTrue(FilmRollStatus.canExpose(FilmRollStatus.NEW))
    }

    @Test
    fun `LOADED and EXPOSING rolls remain exposable`() {
        assertTrue(FilmRollStatus.canExpose(FilmRollStatus.LOADED))
        assertTrue(FilmRollStatus.canExpose(FilmRollStatus.EXPOSING))
    }

    @Test
    fun `finished, developing and archived rolls cannot be exposed`() {
        listOf(
            FilmRollStatus.FULL,
            FilmRollStatus.FINISHED_EARLY,
            FilmRollStatus.AWAITING_DEVELOPMENT,
            FilmRollStatus.DEVELOPING,
            FilmRollStatus.DEVELOPED,
            FilmRollStatus.PARTIALLY_DEVELOPED,
            FilmRollStatus.ARCHIVED,
            FilmRollStatus.ERROR
        ).forEach { status ->
            assertFalse("status $status must not be exposable", FilmRollStatus.canExpose(status))
        }
    }

    @Test
    fun `isActive still tracks the same three pre-development states`() {
        assertTrue(FilmRollStatus.isActive(FilmRollStatus.NEW))
        assertTrue(FilmRollStatus.isActive(FilmRollStatus.LOADED))
        assertTrue(FilmRollStatus.isActive(FilmRollStatus.EXPOSING))
        assertFalse(FilmRollStatus.isActive(FilmRollStatus.FULL))
        assertFalse(FilmRollStatus.isActive(FilmRollStatus.DEVELOPED))
    }
}
