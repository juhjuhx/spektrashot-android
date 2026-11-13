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
        repo = FilmRollRepository(db, context)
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
        val staged = File(context.cacheDir, "e2e_src_${System.currentTimeMillis()}.jpg")
            .apply { writeBytes(ByteArray(2048) { (it % 251).toByte() }) }
        generatedFiles += staged
        val recipe = FilmRecipe(recipeName = "E2E", filmFormatMm = 35.0f)

        val outcome = useCase.captureWithoutDevelopment(staged, recipe, cameraId = "0", lensId = "0")
        assertTrue("first exposure must succeed", outcome.isSuccess)
        assertEquals("first exposure must reserve frame 1", 1, outcome.frameNumber)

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

    /**
     * R9.1 / P0-01 資料正確性：同時有多個可拍攝卷時，快門必須寫入
     * 「使用者選定的卷」（rollId 參數），而不是 getActiveRolls().firstOrNull()。
     * 沒有這條保證，選了 B 卷卻會把 Frame 加到 A 卷——實機最嚴重的靜默資料錯置。
     */
    @Test
    fun capture_targetsTheSelectedRoll_whenMultipleRollsExist() = runBlocking {
        val ts = System.currentTimeMillis()
        val rollA = "e2e_rollA_$ts"
        val rollB = "e2e_rollB_$ts"
        for ((id, name) in listOf(rollA to "A", rollB to "B")) {
            repo.createRoll(
                rollId = id, rollName = name, filmStock = "kodak_portra_400",
                iso = 400, filmFormat = "35mm", recipeId = null, capacity = 3
            )
        }
        val recipe = FilmRecipe(recipeName = "E2E", filmFormatMm = 35.0f)

        // Two captures on the EXPLICITLY selected roll B.
        for (i in 0..1) {
            val staged = File(context.cacheDir, "e2e_sel_${ts}_$i.jpg")
                .apply { writeBytes(ByteArray(512) { (it % 97).toByte() }) }
            generatedFiles += staged
            val out = useCase.captureWithoutDevelopment(staged, recipe, rollId = rollB)
            assertTrue("selected roll capture $i must succeed", out.isSuccess)
        }
        assertEquals("only the selected roll B gains frames", 2, repo.getPhotosByRoll(rollB).size)
        assertEquals("the other roll A must stay untouched", 0, repo.getPhotosByRoll(rollA).size)
        assertEquals(2, repo.getRoll(rollB)!!.exposedCount)
        assertEquals(0, repo.getRoll(rollA)!!.exposedCount)

        // An unknown selected roll id must fail honestly, never silently create/choose another.
        val staged = File(context.cacheDir, "e2e_unknown_$ts.jpg")
            .apply { writeBytes(ByteArray(256) { 1 }) }
        generatedFiles += staged
        val bad = useCase.captureWithoutDevelopment(staged, recipe, rollId = "no_such_roll")
        assertFalse("unknown roll must not succeed", bad.isSuccess)
        assertEquals("SELECTED_ROLL_NOT_FOUND", bad.failureReason)
        assertEquals("failed capture must not touch any roll", 2, repo.getPhotosByRoll(rollB).size)
    }
}
