package com.spektrashoot.app

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.ExportStatePolicy
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository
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
 * R97-QA-02 — 產品回歸：整卷拍攝 → 顯影 → 匯出 → 重啟 → 恢復。
 *
 * 為什麼需要這一層：JVM 測試跑在 NTFS + JVM 的 fake 檔案系統上，
 * 證明不了三件只有 Android 才成立的事 ——
 *  1. `getExternalFilesDir(DIRECTORY_PICTURES)` 真的存在且可寫；
 *  2. 12 / 36 / 72 格的整卷匯出在真實檔案系統上不會因 I/O 而掉格；
 *  3. 匯出後**重建 repository 實例**（模擬 App 重啟）仍能從磁碟事實恢復，
 *     而不是靠記憶體裡的狀態。
 *
 * 這裡用的是真實 Room（檔案型，非 in-memory）與真實 external files dir，
 * 但每條測試都建立自己的 rollId，且結束時清掉自己的產物，
 * 不會碰到使用者真正的膠卷。
 */
@RunWith(AndroidJUnit4::class)
class ProductRegressionInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: FilmRollDatabase
    private lateinit var repo: FilmRollRepository
    private lateinit var useCase: FilmRollUseCase
    private val cleanupFiles = mutableListOf<File>()
    private val cleanupDirs = mutableListOf<File>()
    private var dbFile: File? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // 檔案型 Room：重啟後資料必須還在，in-memory 證明不了這件事。
        val f = File(context.cacheDir, "qa02_${System.nanoTime()}.db")
        dbFile = f
        db = Room.databaseBuilder(context, FilmRollDatabase::class.java, f.absolutePath)
            .allowMainThreadQueries()
            .build()
        repo = FilmRollRepository(db, context)
        useCase = FilmRollUseCase(context, repo)
    }

    @After
    fun tearDown() = runBlocking {
        db.close()
        cleanupFiles.forEach { runCatching { it.delete() } }
        cleanupDirs.forEach { d -> d.walkBottomUp().forEach { runCatching { it.delete() } } }
        dbFile?.let { runCatching { it.delete() } }
        Unit
    }

    // ------------------------------------------------------------- helpers

    /** 一段結構合法的最小 JPEG：SOI ... EOI，讓 JpegIntegrity 判定為 VALID。 */
    private fun jpegBytes(size: Int = 4096, seed: Int = 0): ByteArray {
        val b = ByteArray(size) { ((it + seed) % 251).toByte() }
        b[0] = 0xFF.toByte(); b[1] = 0xD8.toByte(); b[2] = 0xFF.toByte()
        b[size - 2] = 0xFF.toByte(); b[size - 1] = 0xD9.toByte()
        return b
    }

    private fun developedFile(rollId: String, frame: Int): File {
        val f = File(context.filesDir, "qa02_${rollId}_f$frame.jpg")
        f.writeBytes(jpegBytes(seed = frame))
        cleanupFiles += f
        return f
    }

    private fun stagedFile(rollId: String, frame: Int): File {
        val f = File(context.cacheDir, "qa02_src_${rollId}_$frame.jpg")
        f.writeBytes(jpegBytes(1024, frame))
        cleanupFiles += f
        return f
    }

    private fun exportDir(rollId: String): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)!!, "SpektraShot/exports/$rollId")

    /**
     * 建立一卷、拍滿 frames 格、把每一格都標成已顯影。
     * 回傳 rollId。
     */
    private suspend fun buildDevelopedRoll(rollId: String, frames: Int): String {
        repo.createRoll(
            rollId = rollId,
            rollName = "QA02 $frames",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = frames
        )
        val recipe = FilmRecipe(recipeName = "QA02", filmFormatMm = 35.0f)
        for (n in 1..frames) {
            val staged = stagedFile(rollId, n)
            val out = useCase.captureWithoutDevelopment(staged, recipe, rollId = rollId)
            assertTrue("capture $n on $rollId must succeed (reason=${out.failureReason})", out.isSuccess)
            assertEquals("frame numbers must be sequential", n, out.frameNumber)
        }
        assertEquals("all frames must be reserved", frames, repo.getPhotosByRoll(rollId).size)

        repo.startDevelopment(rollId, "qa02_recipe")
        for (n in 1..frames) {
            repo.commitDevelopedFrame(rollId, n, developedFile(rollId, n).absolutePath, "developed")
        }
        repo.completeDevelopment(rollId)
        assertEquals(
            "every frame must be terminal-developed",
            frames,
            repo.getPhotosByRoll(rollId).count { ExportStatePolicy.isExportEligible(it.renderStatus) }
        )
        return rollId
    }

    // ------------------------------------------------------- 整卷匯出

    @Test
    fun fullRoll_12_36_72_allFramesExported() = runBlocking {
        for (frames in listOf(12, 36, 72)) {
            val rollId = "qa02_full_${frames}_${System.nanoTime()}"
            cleanupDirs += exportDir(rollId)
            buildDevelopedRoll(rollId, frames)

            val result = repo.exportRoll(rollId)

            assertEquals("[$frames] every developed frame must be attempted", frames, result.totalDeveloped)
            assertEquals("[$frames] no frame may fail", 0, result.failedCount)
            assertEquals("[$frames] every frame must be exported", frames, result.exportedCount)
            assertEquals("[$frames] nothing was already exported yet", 0, result.alreadyExportedCount)
            assertEquals("[$frames] result must list every frame", frames, result.frames.size)

            // 磁碟事實：每一格的成品都在，且是完整 JPEG。
            val dir = exportDir(rollId)
            for (n in 1..frames) {
                val f = File(dir, ExportStatePolicy.exportFileName(rollId, n))
                assertTrue("[$frames] frame $n output must exist", f.exists())
                assertTrue("[$frames] frame $n output must be non-empty", f.length() > 0L)
                val bytes = f.readBytes()
                assertEquals("[$frames] frame $n must start with SOI", 0xFF.toByte(), bytes[0])
                assertEquals("[$frames] frame $n must end with EOI", 0xD9.toByte(), bytes[bytes.size - 1])
            }
            // 不得留下任何 .partial
            assertTrue(
                "[$frames] no .partial may survive a successful export",
                dir.listFiles()?.none { it.name.endsWith(".partial") } ?: true
            )
        }
    }

    @Test
    fun reexport_isIdempotent_andNeverRewritesOutput() = runBlocking {
        val rollId = "qa02_idem_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        buildDevelopedRoll(rollId, 12)

        val first = repo.exportRoll(rollId)
        assertEquals(12, first.exportedCount)

        // 記下每一格的位元組與 mtime，第二次匯出不得改動它們。
        val dir = exportDir(rollId)
        val before = (1..12).associateWith { n ->
            val f = File(dir, ExportStatePolicy.exportFileName(rollId, n))
            Triple(f.readBytes().toList(), f.lastModified(), f.length())
        }

        val second = repo.exportRoll(rollId)
        assertEquals("second run must export nothing new", 0, second.exportedCount)
        assertEquals("second run must recognise all as already exported", 12, second.alreadyExportedCount)
        assertEquals(0, second.failedCount)

        for (n in 1..12) {
            val f = File(dir, ExportStatePolicy.exportFileName(rollId, n))
            val (bytes, mtime, len) = before[n]!!
            assertEquals("frame $n bytes must be untouched", bytes, f.readBytes().toList())
            assertEquals("frame $n length must be untouched", len, f.length())
            assertEquals("frame $n must not be rewritten", mtime, f.lastModified())
        }
    }

    // ------------------------------------------------------- 重啟恢復

    @Test
    fun restart_recoveryFindsEveryExportedFrameOnDisk() = runBlocking {
        val rollId = "qa02_restart_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        buildDevelopedRoll(rollId, 12)

        val exported = repo.exportRoll(rollId)
        assertEquals(12, exported.exportedCount)

        // 模擬 App 重啟：關掉 DB、重新開一個 repository 實例。
        // 恢復必須完全靠磁碟事實 + sidecar，不能靠前一輪的記憶體狀態。
        db.close()
        val f = dbFile!!
        val db2 = Room.databaseBuilder(context, FilmRollDatabase::class.java, f.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            val repo2 = FilmRollRepository(db2, context)
            val recovery = repo2.recoverRoll(rollId)

            assertEquals("all 12 frames must still be known developed", 12, recovery.totalDeveloped)
            assertEquals("nothing may be missing after a clean export", 0, recovery.stillMissing)
            assertTrue("recovery must report the roll complete", recovery.allComplete)
        } finally {
            db2.close()
        }
    }

    @Test
    fun recovery_reExportsFramesWhoseOutputWasLost() = runBlocking {
        val rollId = "qa02_lost_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        buildDevelopedRoll(rollId, 12)
        repo.exportRoll(rollId)

        // 使用者（或清理工具）刪掉第 3 格成品 —— 恢復必須把它補回來，
        // 而不是宣稱整卷已完成。
        val dir = exportDir(rollId)
        val lost = File(dir, ExportStatePolicy.exportFileName(rollId, 3))
        assertTrue("precondition: frame 3 must exist", lost.exists())
        assertTrue("precondition: frame 3 must be deletable", lost.delete())

        val recovery = repo.recoverRoll(rollId)
        assertEquals("exactly one frame must be missing", 1, recovery.stillMissing)
        assertFalse("the roll must not be reported complete", recovery.allComplete)

        // 再匯出一次就應該補回那一格，且不重寫其他格。
        val again = repo.exportRoll(rollId)
        assertEquals("only the lost frame is re-exported", 1, again.exportedCount)
        assertEquals("the other 11 are recognised", 11, again.alreadyExportedCount)
        assertEquals(0, again.failedCount)
        assertTrue("frame 3 must be back on disk", lost.exists() && lost.length() > 0L)
    }

    // ------------------------------------------------------- 原圖保全

    @Test
    fun export_neverTouchesOriginalCaptureBytes() = runBlocking {
        val rollId = "qa02_orig_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        buildDevelopedRoll(rollId, 12)

        // 匯出前記下每張原圖的位元組。
        val originals = repo.getPhotosByRoll(rollId).associate { p ->
            p.frameNumber!! to File(p.originalAssetUri!!).readBytes().toList()
        }
        assertEquals(12, originals.size)

        repo.exportRoll(rollId)
        repo.recoverRoll(rollId)

        for (p in repo.getPhotosByRoll(rollId)) {
            val f = File(p.originalAssetUri!!)
            assertTrue("frame ${p.frameNumber} original must still exist", f.exists())
            assertEquals(
                "frame ${p.frameNumber} original bytes must be byte-identical after export",
                originals[p.frameNumber!!],
                f.readBytes().toList()
            )
            // 匯出不得改寫 processedAssetUri 或 renderStatus。
            assertEquals("renderStatus must remain developed", "developed", p.renderStatus)
            assertNotNull("processedAssetUri must still point at the developed frame", p.processedAssetUri)
            assertFalse(
                "processedAssetUri must never be replaced by an export path",
                p.processedAssetUri!!.contains("/exports/")
            )
        }
    }

    @Test
    fun export_usesDevelopedFrameNotTheOriginalRaw() = runBlocking {
        val rollId = "qa02_src_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        buildDevelopedRoll(rollId, 12)

        val result = repo.exportRoll(rollId)
        assertEquals(12, result.exportedCount)

        // 每一格匯出的位元組必須等於「顯影成片」，而不是原圖。
        // 這是 F-01 / P0-01 的核心：把 DNG 當 JPEG 匯出會產生
        // 看起來是 JPEG、實際是 RAW 的錯誤檔案。
        val dir = exportDir(rollId)
        for (p in repo.getPhotosByRoll(rollId)) {
            val n = p.frameNumber!!
            val out = File(dir, ExportStatePolicy.exportFileName(rollId, n))
            val developedBytes = File(p.processedAssetUri!!).readBytes().toList()
            assertEquals(
                "frame $n must export the developed frame, not the original",
                developedBytes,
                out.readBytes().toList()
            )
            assertFalse(
                "frame $n must not export the original capture bytes",
                File(p.originalAssetUri!!).readBytes().toList() == out.readBytes().toList()
            )
        }
    }

    // ------------------------------------------------------- 誠實失敗

    @Test
    fun undevelopedFrame_isNotExportedAndIsReported() = runBlocking {
        val rollId = "qa02_undev_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        repo.createRoll(
            rollId = rollId, rollName = "QA02 partial", filmStock = "kodak_portra_400",
            iso = 400, filmFormat = "35mm", recipeId = null, capacity = 12
        )
        val recipe = FilmRecipe(recipeName = "QA02", filmFormatMm = 35.0f)
        for (n in 1..4) {
            val staged = stagedFile(rollId, n)
            assertTrue(useCase.captureWithoutDevelopment(staged, recipe, rollId = rollId).isSuccess)
        }
        // 只有第 1、2 格顯影完成；3、4 仍是 raw_only。
        repo.startDevelopment(rollId, "qa02_recipe")
        for (n in listOf(1, 2)) {
            repo.commitDevelopedFrame(rollId, n, developedFile(rollId, n).absolutePath, "developed")
        }

        val result = repo.exportRoll(rollId)
        assertEquals("only developed frames are eligible", 2, result.totalDeveloped)
        assertEquals("both must export", 2, result.exportedCount)
        assertEquals("undeveloped frames are not failures", 0, result.failedCount)
        assertTrue("no output may exist for undeveloped frame 3",
            !File(exportDir(rollId), ExportStatePolicy.exportFileName(rollId, 3)).exists())
    }

    @Test
    fun developedFast_isExportedToo() = runBlocking {
        val rollId = "qa02_fast_${System.nanoTime()}"
        cleanupDirs += exportDir(rollId)
        repo.createRoll(
            rollId = rollId, rollName = "QA02 fast", filmStock = "kodak_portra_400",
            iso = 400, filmFormat = "35mm", recipeId = null, capacity = 12
        )
        val recipe = FilmRecipe(recipeName = "QA02", filmFormatMm = 35.0f)
        for (n in 1..2) {
            val staged = stagedFile(rollId, n)
            assertTrue(useCase.captureWithoutDevelopment(staged, recipe, rollId = rollId).isSuccess)
        }
        repo.startDevelopment(rollId, "qa02_recipe")
        // developed_fast 是降級但仍可用的成片，必須能匯出。
        repo.commitDevelopedFrame(rollId, 1, developedFile(rollId, 1).absolutePath, "developed_fast")
        repo.commitDevelopedFrame(rollId, 2, developedFile(rollId, 2).absolutePath, "developed")

        val result = repo.exportRoll(rollId)
        assertEquals("developed_fast counts as terminal", 2, result.totalDeveloped)
        assertEquals("developed_fast must be exported", 2, result.exportedCount)
        assertEquals(0, result.failedCount)
    }
}
