package com.spektrashoot.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.ContactSheetConfig
import com.spektrashoot.app.library.ContactSheetRepository
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * R9-12 — on-device E2E scaffold for the core Film Roll journey.
 *
 * create roll → capture WITHOUT per-shot development → verify the original is
 * persisted outside cacheDir → atomically commit a developed frame → create a
 * Contact Sheet record. This exercises the real Room schema, the real file
 * persistence policy and the real status machine on an Android runtime —
 * things the 80+ pure JVM tests cannot prove.
 *
 * Status: RUN_PENDING — no emulator/device is attached in this workspace, and
 * the R9 CI workflow only runs `:app:testDebugUnitTest` (JVM) plus
 * `:app:assembleDebug`. This test is compiled by
 * `:app:compileDebugAndroidTestKotlin` and by `lintAnalyzeDebugAndroidTest`,
 * but it is NOT executed here. On an X200 Pro / emulator run with:
 *   ./gradlew :app:connectedDebugAndroidTest
 *
 * It deliberately uses an in-memory Room database + the app's external files
 * dir, so it never touches the user's real rolls.
 */
@RunWith(AndroidJUnit4::class)
class FilmRollJourneyInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: FilmRollDatabase
    private lateinit var repo: FilmRollRepository
    private lateinit var useCase: FilmRollUseCase
    private lateinit var sheetRepo: ContactSheetRepository
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, FilmRollDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = FilmRollRepository(db)
        useCase = FilmRollUseCase(context, repo)
        sheetRepo = ContactSheetRepository(context, db)
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { it.delete() }
        db.close()
    }

    @Test
    fun fullJourney_createCapturePersistDevelopContactSheet() = runBlocking {
        // ---- 1. create a roll (status NEW) --------------------------------
        val rollId = "e2e_roll_${System.currentTimeMillis()}"
        repo.createRoll(
            rollId = rollId,
            rollName = "E2E 135 roll",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 3
        )
        val created = repo.getRoll(rollId)
        assertNotNull("roll must be persisted", created)
        assertEquals(FilmRollStatus.NEW, created!!.status)
        assertEquals(3, created.remainingCount)

        // ---- 2. a NEW roll must be exposable (R9-12 regression) -----------
        assertTrue("fresh NEW roll must be exposable", FilmRollStatus.canExpose(created.status))
        assertTrue("capacity gate must allow exposure", repo.canExpose(rollId).first)

        // ---- 3. capture WITHOUT per-shot SPECTRAL development -------------
        // Simulate CameraManager writing the JPEG into cacheDir.
        val stagedBytes = ByteArray(2048) { (it % 251).toByte() }
        val staged = File(context.cacheDir, "e2e_src_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(stagedBytes) }
        generatedFiles += staged
        val recipe = FilmRecipe(recipeName = "E2E", filmFormatMm = 35.0f)

        val capture = useCase.captureWithoutDevelopment(staged, recipe, cameraId = "0", lensId = "0")
        assertTrue("capture must commit a frame", capture is com.spektrashoot.app.library.CaptureWithoutDevelopmentResult.Committed)
        assertEquals(
            "first exposure must reserve frame 1",
            1,
            (capture as com.spektrashoot.app.library.CaptureWithoutDevelopmentResult.Committed).frameNumber
        )

        // ---- 4. frame + photo persisted, original outside cacheDir --------
        val photos = repo.getPhotosByRoll(rollId)
        assertEquals(1, photos.size)
        val photo = photos.first()
        assertEquals(1, photo.frameNumber)
        assertEquals("raw_only", photo.renderStatus)
        val originalPath = photo.originalAssetUri
        assertNotNull("originalAssetUri must be recorded", originalPath)
        val originalFile = File(originalPath!!)
        assertTrue("persisted original must exist on disk", originalFile.exists())
        assertEquals("original bytes must be preserved", stagedBytes.toList(), originalFile.readBytes().toList())
        assertFalse(
            "original must NOT remain in cacheDir (P0 data-loss fix)",
            CaptureAssetPolicy.isUnderCache(originalFile, context.cacheDir)
        )
        generatedFiles += originalFile

        val frames = repo.getFramesByRoll(rollId)
        assertEquals(1, frames.size)
        assertEquals(1, frames.first().frameNumber)

        // ---- 5. atomic developed-frame commit (M1-B transaction) ----------
        val developed = File(context.filesDir, "e2e_developed_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(ByteArray(1024) { 7 }) }
        generatedFiles += developed
        repo.startDevelopment(rollId, "e2e_recipe")
        repo.commitDevelopedFrame(rollId, 1, developed.absolutePath, "developed")
        val developedPhoto = repo.getPhotosByRoll(rollId).first()
        assertEquals("developed", developedPhoto.renderStatus)
        assertEquals(developed.absolutePath, developedPhoto.processedAssetUri)
        val developedFrame = repo.getFramesByRoll(rollId).first()
        assertEquals(developed.absolutePath, developedFrame.processedAssetReference)
        assertEquals("developed", developedFrame.renderStatus)
        repo.completeDevelopment(rollId)
        assertEquals(FilmRollStatus.DEVELOPED, repo.getRoll(rollId)!!.status)

        // ---- 5b. Darkroom edit saves a durable derivative and recipe ----
        val editedBytes = ByteArray(1536) { (it % 239).toByte() }
        val editedCacheFile = File(context.cacheDir, "e2e_edited_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(editedBytes) }
        generatedFiles += editedCacheFile
        val editedRecipe = recipe.copy(filmExposureEV = 1.25f)
        val editSave = useCase.persistDevelopedFrame(photo.photoId, editedCacheFile, editedRecipe)
        assertTrue(
            "roll-backed darkroom export must update the frame",
            editSave is com.spektrashoot.app.library.DevelopedFrameSaveResult.Saved
        )
        val savedEdit = editSave as com.spektrashoot.app.library.DevelopedFrameSaveResult.Saved
        generatedFiles += savedEdit.file
        val updatedPhoto = repo.getPhotoById(photo.photoId)
        assertNotNull(updatedPhoto)
        assertEquals("editing must never replace the original", originalPath, updatedPhoto!!.originalAssetUri)
        assertEquals(savedEdit.file.absolutePath, updatedPhoto.processedAssetUri)
        assertEquals(editedRecipe, FilmRecipe.fromJsonString(updatedPhoto.recipeSnapshotJson!!))
        assertEquals(editedBytes.toList(), savedEdit.file.readBytes().toList())
        assertFalse(CaptureAssetPolicy.isUnderCache(savedEdit.file, context.cacheDir))
        val updatedFrame = repo.getFramesByRoll(rollId).first()
        assertEquals(savedEdit.file.absolutePath, updatedFrame.processedAssetReference)
        assertEquals(editedRecipe, FilmRecipe.fromJsonString(updatedFrame.recipeSnapshotJson!!))
        assertEquals(stagedBytes.toList(), originalFile.readBytes().toList())

        // ---- 6. Contact Sheet record (no spectral re-develop) -------------
        val config = ContactSheetConfig(
            rollId = rollId,
            sheetName = "E2E sheet",
            columns = 2,
            rows = 2,
            thumbnailSizePx = 120
        )
        val sheetId = sheetRepo.createSheet(config)
        assertEquals(sheetId, config.sheetId)
        val sheet = db.filmRollDao().getContactSheet(sheetId)
        assertNotNull("contact sheet record must exist", sheet)
        assertEquals(rollId, sheet!!.rollId)
        assertEquals("pending", sheet.status)
    }

    @Test
    fun concurrentFrameCommitsAreAtomicAndRespectRollCapacity() = runBlocking {
        val rollId = "e2e_atomic_roll_${System.currentTimeMillis()}"
        repo.createRoll(
            rollId = rollId,
            rollName = "E2E one-frame roll",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 1
        )
        val recipe = FilmRecipe(recipeName = "Atomic E2E", filmFormatMm = 35.0f)
        val originals = listOf("atomic_a", "atomic_b").map { name ->
            File(context.filesDir, "${name}_${System.nanoTime()}.jpg").apply {
                writeBytes(ByteArray(128) { 17 })
                generatedFiles += this
            }
        }

        val commits = originals.mapIndexed { index, file ->
            async(Dispatchers.IO) {
                repo.commitNextPhotoToRoll(
                    rollId = rollId,
                    photoId = "atomic_photo_$index",
                    originalAssetUri = file.absolutePath,
                    processedAssetUri = null,
                    recipeSnapshot = recipe,
                    captureTimestamp = System.currentTimeMillis(),
                    renderStatus = "raw_only",
                    fileSize = file.length()
                )
            }
        }.awaitAll()

        assertEquals("only one commit fits the one-frame roll", 1, commits.count { it != null })
        assertEquals(1, commits.filterNotNull().single().frameNumber)
        assertEquals(1, repo.getPhotosByRoll(rollId).size)
        assertEquals(1, repo.getFramesByRoll(rollId).size)
        val roll = repo.getRoll(rollId)!!
        assertEquals(1, roll.exposedCount)
        assertEquals(0, roll.remainingCount)
    }
}
