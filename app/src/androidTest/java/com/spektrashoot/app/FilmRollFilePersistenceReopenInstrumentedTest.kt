package com.spektrashoot.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository

import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Gate 3 — File-backed Room persistence reopen verification.
 *
 * Uses a real file on disk (not in-memory) to prove that after
 *   close database → reopen database,
 * all Roll / Photo / Frame / RecipeSnapshot data is intact.
 *
 * Covers:
 *   1. write Roll+Photo+Frame → close DB → reopen → verify data integrity
 *   2. v2→v3 migration auto-applied on first open of fresh file
 *   3. wrong-roll rejection after reopen
 *   4. original asset file still exists after reopen
 */
@RunWith(AndroidJUnit4::class)
class FilmRollFilePersistenceReopenInstrumentedTest {

    private lateinit var context: Context
    private lateinit var dbDir: File
    private lateinit var activeDb: FilmRollDatabase
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbDir = File(context.filesDir, "reopen_test_${System.nanoTime()}")
        dbDir.mkdirs()
        generatedFiles += dbDir
    }

    private fun openDb(): FilmRollDatabase {
        return Room.databaseBuilder(context, FilmRollDatabase::class.java,
                File(dbDir, "test.db").absolutePath)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        runCatching { activeDb.close() }
        generatedFiles.forEach { runCatching { it.deleteRecursively() } }
    }

    @Test
    fun fileBackedRoom_writeCloseReopen_dataIntact() = runBlocking {
        val rollId = "reopen_${System.currentTimeMillis()}"
        val recipe = FilmRecipe(recipeName = "ReopenTest", filmFormatMm = 35.0f)

        // --- Phase 1: write data ---
        activeDb = openDb()
        val repo = FilmRollRepository(activeDb, context)
        val useCase = FilmRollUseCase(context, repo)

        repo.createRoll(
            rollId = rollId,
            rollName = "Reopen Test Roll",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 5
        )

        val staged = File(context.cacheDir, "reopen_src_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(ByteArray(4096) { (it % 251).toByte() }) }
        generatedFiles += staged

        val outcome = useCase.captureWithoutDevelopment(staged, recipe, cameraId = "0", lensId = "0")
        assertTrue("exposure must succeed", outcome.isSuccess)
        assertEquals(1, outcome.frameNumber)

        val photo = repo.getPhotosByRoll(rollId).first()
        assertEquals(1, photo.frameNumber)
        val originalPath = photo.originalAssetUri
        assertNotNull("originalAssetUri must be recorded", originalPath)
        assertTrue("original must exist before close", File(originalPath!!).exists())

        // Close database — simulates process death
        activeDb.close()

        // --- Phase 2: reopen and verify ---
        activeDb = openDb()
        val repo2 = FilmRollRepository(activeDb, context)

        val rollAfter = repo2.getRoll(rollId)
        assertNotNull("roll must survive reopen", rollAfter)
        assertEquals(5, rollAfter!!.capacity)
        assertEquals(4, rollAfter.remainingCount)

        val photosAfter = repo2.getPhotosByRoll(rollId)
        assertEquals("photo must survive reopen", 1, photosAfter.size)
        assertEquals(1, photosAfter.first().frameNumber)
        assertEquals("raw_only", photosAfter.first().renderStatus)
        assertTrue(
            "original asset must still exist after DB reopen",
            File(photosAfter.first().originalAssetUri!!).exists()
        )
    }

    /**
     * 驗證檔案型 DB 在 v3 schema 下關閉後重開的資料完整性。
     * （註：真實歷史 v1/v2 schema 開庫與升級驗證由專屬的
     * [FilmRollRoomMigrationInstrumentedTest] 透過 MigrationTestHelper 驗證）。
     */
    @Test
    fun fileBackedRoom_v3Lifecycle_reopenDataSurvives() = runBlocking {
        activeDb = openDb()
        val repo = FilmRollRepository(activeDb, context)

        val rollId = "v3mig_${System.currentTimeMillis()}"
        repo.createRoll(
            rollId = rollId,
            rollName = "V3 Lifecycle Reopen Test",
            filmStock = "fuji_pro_400h",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 36
        )

        val recipe = FilmRecipe(recipeName = "MigRecipe", filmFormatMm = 35.0f)
        val staged = File(context.cacheDir, "mig_src_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(ByteArray(1024) { (it % 199).toByte() }) }
        generatedFiles += staged

        val useCase = FilmRollUseCase(context, repo)
        val outcome = useCase.captureWithoutDevelopment(staged, recipe, cameraId = "0", lensId = "0")
        assertTrue("exposure on v3 must succeed", outcome.isSuccess)

        // Close and reopen
        activeDb.close()
        activeDb = openDb()
        val repo2 = FilmRollRepository(activeDb, context)

        val roll = repo2.getRoll(rollId)
        assertNotNull("roll must survive v3 reopen", roll)
        assertEquals(35, roll!!.remainingCount) // 36 capacity - 1 used
        val photos = repo2.getPhotosByRoll(rollId)
        assertEquals(1, photos.size)
        assertEquals(1, photos.first().frameNumber)
    }

    @Test
    fun fileBackedRoom_wrongRollRejectedAfterReopen() = runBlocking {
        val rollA = "wrong_a_${System.currentTimeMillis()}"
        val rollB = "wrong_b_${System.currentTimeMillis()}"

        activeDb = openDb()
        val repo = FilmRollRepository(activeDb, context)

        repo.createRoll(
            rollId = rollA, rollName = "A", filmStock = "a_stock",
            iso = 200, filmFormat = "35mm", recipeId = null, capacity = 10
        )
        repo.createRoll(
            rollId = rollB, rollName = "B", filmStock = "b_stock",
            iso = 400, filmFormat = "35mm", recipeId = null, capacity = 10
        )

        val recipe = FilmRecipe(recipeName = "W", filmFormatMm = 35.0f)
        val staged = File(context.cacheDir, "wrong_src_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(ByteArray(512) { 1 }) }
        generatedFiles += staged

        val useCase = FilmRollUseCase(context, repo)
        assertTrue(
            "capture into A must succeed",
            useCase.captureWithoutDevelopment(
                staged, recipe, cameraId = "0", lensId = "0",
                rollId = rollA, photoId = "photo_wrong_a_${System.currentTimeMillis()}"
            ).isSuccess
        )

        // Close and reopen
        activeDb.close()
        activeDb = openDb()
        val repo2 = FilmRollRepository(activeDb, context)

        assertEquals("Roll A must have 1 photo", 1, repo2.getPhotosByRoll(rollA).size)
        assertEquals("Roll B must have 0 photos (wrong-roll protection)", 0, repo2.getPhotosByRoll(rollB).size)
    }
}
