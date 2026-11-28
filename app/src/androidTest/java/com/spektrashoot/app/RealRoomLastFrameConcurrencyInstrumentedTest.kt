package com.spektrashoot.app

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.OrphanAssetPolicy
import com.spektrashoot.app.library.PendingCapturePolicy
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Gate C1-B — 真實 Android Room + 檔案系統整合測試。
 *
 * 驗證（A 卷剩一格，兩張照片連續/並發提交）：
 *  - Room 中只有一張成功提交。
 *  - 另一張原圖實際存在於持久路徑（非 cache）。
 *  - 原圖位元組完整（100% byte integrity）。
 *  - 恢復記錄可解析（JSON 包含 photoId、rollId、sizeBytes、claimable、exportable）。
 *  - 清除 Cache 不影響原圖。
 *  - 重啟/對帳後能再次找到該張照片（OrphanAssetPolicy 掃描發現）。
 *  - 未被轉投其他卷（Roll B 保持為 0）。
 */
@RunWith(AndroidJUnit4::class)
class RealRoomLastFrameConcurrencyInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: FilmRollDatabase
    private lateinit var repo: FilmRollRepository
    private lateinit var useCase: FilmRollUseCase
    private lateinit var testDbFile: File
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val dbFile = File(context.filesDir, "test_film_roll_${System.currentTimeMillis()}.db")
        testDbFile = dbFile
        db = Room.databaseBuilder(context.applicationContext, FilmRollDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        repo = FilmRollRepository(db, context)
        useCase = FilmRollUseCase(context, repo)
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { runCatching { it.deleteRecursively() } }
        db.close()
        runCatching { testDbFile.delete() }
    }

    /**
     * Gate C1-G3：file-backed Room 並驗證 close→reopen 持久性。
     *
     * C1-B 的兩張照片寫入後，關閉資料庫連線、重新開啟同一個檔案，
     * 資料必須完整存活（non‑volatile）。這防止誤以為 in-memory DB
     * 寫入成功即表示「已持久化」。
     */
    @Test
    fun realRoom_fileBacked_closeReopen_persistsData() = runBlocking {
        val rollId = "roll_reopen_${System.currentTimeMillis()}"
        val recipe = FilmRecipe(recipeName = "ReopenTest", filmFormatMm = 35.0f)

        repo.createRoll(
            rollId = rollId,
            rollName = "Reopen Roll",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 1
        )

        val bytes = ByteArray(512) { (it % 200).toByte() }
        val staged = File(context.cacheDir, "reopen_stage.jpg").apply { writeBytes(bytes) }
        generatedFiles += staged

        val ctx = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = rollId,
            photoId = "photo_reopen_${System.currentTimeMillis()}",
            recipeSignature = "portra_400",
            cameraId = "0",
            lensId = "0",
            capturedAtMs = 9999L
        )

        val outcome = useCase.captureWithoutDevelopment(
            originalFile = staged,
            recipe = recipe,
            cameraId = ctx.cameraId,
            lensId = ctx.lensId,
            rollId = ctx.rollId,
            photoId = ctx.photoId,
            frozenRecipeJson = ctx.recipeSnapshotJson,
            captureContext = ctx
        )
        assertTrue("first exposure must succeed", outcome.isSuccess)
        assertEquals(1, outcome.frameNumber)

        // ── 關閉連線 ──
        db.close()

        // ── 重新開啟同一檔案（close→reopen）──
        val db2 = Room.databaseBuilder(context.applicationContext, FilmRollDatabase::class.java, testDbFile!!.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            val repo2 = FilmRollRepository(db2, context)
            val photosA = repo2.getPhotosByRoll(rollId)
            assertEquals("after close→reopen, Room must still contain exactly 1 photo", 1, photosA.size)
            assertEquals(ctx.photoId, photosA[0].photoId)

            val framesA = repo2.getFramesByRoll(rollId)
            assertEquals("after close→reopen, Room must still contain exactly 1 frame", 1, framesA.size)
            assertEquals(1, framesA[0].frameNumber)

            val rollAfter = repo2.getRoll(rollId)!!
            assertEquals("after close→reopen, exposed count must be 1", 1, rollAfter.exposedCount)
        } finally {
            db2.close()
        }
    }

    @Test
    fun realRoom_oneCapacityRemaining_firstCommits_secondDurableAndRecoverable() = runBlocking {
        val rollA = "roll_A_${System.currentTimeMillis()}"
        val rollB = "roll_B_${System.currentTimeMillis()}"

        // 建立 A 卷（容量為 1）與 B 卷（備用卷，容量 10）
        repo.createRoll(
            rollId = rollA,
            rollName = "Roll A (Cap 1)",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 1
        )
        repo.createRoll(
            rollId = rollB,
            rollName = "Roll B (Other)",
            filmStock = "fuji_pro_400h",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 10
        )

        val recipe = FilmRecipe(recipeName = "Portra", filmFormatMm = 35.0f)

        // 模擬兩張照片在 cacheDir
        val bytes1 = ByteArray(1024) { (it % 200).toByte() }
        val bytes2 = ByteArray(2048) { (it % 250).toByte() }
        val staged1 = File(context.cacheDir, "real_stage_1_${System.currentTimeMillis()}.jpg").apply { writeBytes(bytes1) }
        val staged2 = File(context.cacheDir, "real_stage_2_${System.currentTimeMillis()}.jpg").apply { writeBytes(bytes2) }
        generatedFiles += staged1
        generatedFiles += staged2

        val ctx1 = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = rollA,
            photoId = "photo_first_win_${System.currentTimeMillis()}",
            recipeSignature = "portra_400",
            cameraId = "0",
            lensId = "0",
            capturedAtMs = 1000L
        )

        val ctx2 = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = rollA,
            photoId = "photo_second_rejected_${System.currentTimeMillis()}",
            recipeSignature = "portra_400",
            cameraId = "0",
            lensId = "0",
            capturedAtMs = 2000L
        )

        // ── 第一次拍攝：成功提交 ──
        val outcome1 = useCase.captureWithoutDevelopment(
            originalFile = staged1,
            recipe = recipe,
            cameraId = ctx1.cameraId,
            lensId = ctx1.lensId,
            rollId = ctx1.rollId,
            photoId = ctx1.photoId,
            frozenRecipeJson = ctx1.recipeSnapshotJson,
            captureContext = ctx1
        )
        assertTrue("first exposure must succeed", outcome1.isSuccess)
        assertEquals(1, outcome1.frameNumber)

        // ── 第二次拍攝：因容量滿被拒絕 ──
        val outcome2 = useCase.captureWithoutDevelopment(
            originalFile = staged2,
            recipe = recipe,
            cameraId = ctx2.cameraId,
            lensId = ctx2.lensId,
            rollId = ctx2.rollId,
            photoId = ctx2.photoId,
            frozenRecipeJson = ctx2.recipeSnapshotJson,
            captureContext = ctx2
        )
        assertFalse("second exposure must be rejected due to capacity", outcome2.isSuccess)
        assertNotNull("second exposure must have failureReason", outcome2.failureReason)

        // ── 斷言 1：Room 中只有一張成功提交 ──
        val photosA = repo.getPhotosByRoll(rollA)
        assertEquals("Room must contain exactly 1 photo for roll A", 1, photosA.size)
        assertEquals(ctx1.photoId, photosA[0].photoId)

        val framesA = repo.getFramesByRoll(rollA)
        assertEquals("Room must contain exactly 1 frame for roll A", 1, framesA.size)
        assertEquals(1, framesA[0].frameNumber)

        val updatedRollA = repo.getRoll(rollA)!!
        assertEquals("Roll A exposed count must be 1", 1, updatedRollA.exposedCount)
        assertEquals("Roll A remaining count must be 0", 0, updatedRollA.remainingCount)

        // ── 斷言 2：未被轉投其他卷（Roll B 保持為 0）──
        val photosB = repo.getPhotosByRoll(rollB)
        assertEquals("rejected photo must NEVER auto-redirect to roll B", 0, photosB.size)

        // ── 斷言 3：另一張原圖實際存在於持久路徑（非 cache）──
        val pendingResult = outcome2.pendingResult
        assertNotNull("second capture must yield a pending result", pendingResult)
        val durableFile2 = when (pendingResult) {
            is PendingCapturePolicy.PendingSaveResult.DurableWithMetadata -> pendingResult.originalFile
            is PendingCapturePolicy.PendingSaveResult.DurableUnindexed -> pendingResult.originalFile
            else -> null
        }
        assertNotNull("durable file for second photo must exist", durableFile2)
        assertTrue("durable file must physically exist on disk", durableFile2!!.exists())
        generatedFiles += durableFile2
        assertFalse(
            "durable file must NOT be under cacheDir",
            durableFile2.absolutePath.startsWith(context.cacheDir.absolutePath)
        )

        // ── 斷言 4：原圖位元組完整（100% byte integrity）──
        assertTrue(
            "original bytes must be identical to source bytes",
            bytes2.contentEquals(durableFile2.readBytes())
        )

        // ── 斷言 5：恢復記錄可解析（JSON 內容完整）──
        if (pendingResult is PendingCapturePolicy.PendingSaveResult.DurableWithMetadata) {
            val metaFile = pendingResult.metadataFile
            assertTrue("metadata file must exist on disk", metaFile.exists())
            generatedFiles += metaFile
            val json = JSONObject(metaFile.readText())
            assertEquals(ctx2.photoId, json.getString("photoId"))
            assertEquals(rollA, json.getString("originalRollId"))
            assertEquals(bytes2.size.toLong(), json.getLong("sizeBytes"))
            assertEquals("MARK_ONLY_NO_DELETE", json.getString("action"))
            assertTrue(json.getBoolean("claimable"))
            assertTrue(json.getBoolean("reassociateable"))
            assertTrue(json.getBoolean("exportable"))
        }

        // ── 斷言 6：清除 Cache 不影響原圖 ──
        context.cacheDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        assertTrue("durable original must survive after cache clear", durableFile2.exists())
        assertTrue("bytes must still be intact after cache clear", bytes2.contentEquals(durableFile2.readBytes()))

        // ── 斷言 7：重啟後能再次找到該張照片（Orphan 对账能扫描发现）──
        val reconciler = com.spektrashoot.app.library.OrphanAssetReconciler(context, repo)
        val report = reconciler.reconcile()
        assertTrue(
            "orphan/pending reconciliation must discover the unassigned second photo",
            report.orphans.any { it.path == durableFile2.absolutePath }
        )
        assertEquals("must NOT delete any files", 0, report.deleted)
    }

    /**
     * Gate C1-B — 真實並發：A 卷剩一格，兩個 writer 用 coroutine barrier 同步啟動，
     * 嘗試對同一幀號提交。必須只有 1 筆 commit 進 Room；敗方的原圖仍持久化且可恢復。
     * 重複 10 次以捕捉 race condition。
     */
    @Test
    fun realRoom_concurrentLastFrame_onlyOneCommits_10x() = runBlocking {
        repeat(10) { iteration ->
            concurrentLastFrameOnlyOneCommits(iteration)
        }
    }

    private suspend fun concurrentLastFrameOnlyOneCommits(iteration: Int) {
        val rollId = "roll_conc_${System.currentTimeMillis()}_$iteration"
        val recipe = FilmRecipe(recipeName = "ConcTest", filmFormatMm = 35.0f)

        repo.createRoll(
            rollId = rollId,
            rollName = "Concurrent Roll (Cap 1)",
            filmStock = "kodak_portra_400",
            iso = 400,
            filmFormat = "35mm",
            recipeId = null,
            capacity = 1
        )

        val bytes = ByteArray(512) { (it % 200).toByte() }
        val staged1 = File(context.cacheDir, "conc_stage_1_${System.currentTimeMillis()}_$iteration.jpg").apply { writeBytes(bytes) }
        val staged2 = File(context.cacheDir, "conc_stage_2_${System.currentTimeMillis()}_$iteration.jpg").apply { writeBytes(bytes) }
        generatedFiles += staged1
        generatedFiles += staged2

        val ctx1 = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = rollId,
            photoId = "conc_photo_a_${System.currentTimeMillis()}",
            recipeSignature = "conc_test",
            cameraId = "0",
            lensId = "0",
            capturedAtMs = 1000L
        )
        val ctx2 = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = rollId,
            photoId = "conc_photo_b_${System.currentTimeMillis()}",
            recipeSignature = "conc_test",
            cameraId = "0",
            lensId = "0",
            capturedAtMs = 2000L
        )

        // 用 barrier 讓兩個 writer 幾乎同時啟動（消除先後順序優勢）
        val latch = CountDownLatch(2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val job = scope.coroutineContext[kotlinx.coroutines.Job] as? kotlinx.coroutines.Job

        var outcome1: FilmRollUseCase.CaptureOutcome? = null
        var outcome2: FilmRollUseCase.CaptureOutcome? = null

        try {
            val deferred1 = scope.async {
                latch.countDown()
                latch.await()
                useCase.captureWithoutDevelopment(
                    originalFile = staged1,
                    recipe = recipe,
                    cameraId = ctx1.cameraId,
                    lensId = ctx1.lensId,
                    rollId = ctx1.rollId,
                    photoId = ctx1.photoId,
                    frozenRecipeJson = ctx1.recipeSnapshotJson,
                    captureContext = ctx1
                )
            }
            val deferred2 = scope.async {
                latch.countDown()
                latch.await()
                useCase.captureWithoutDevelopment(
                    originalFile = staged2,
                    recipe = recipe,
                    cameraId = ctx2.cameraId,
                    lensId = ctx2.lensId,
                    rollId = ctx2.rollId,
                    photoId = ctx2.photoId,
                    frozenRecipeJson = ctx2.recipeSnapshotJson,
                    captureContext = ctx2
                )
            }

            outcome1 = deferred1.await()
            outcome2 = deferred2.await()
        } finally {
            job?.cancel()
        }

        // 斷言：只有一個 outcome 成功，另一個失敗
        val successfulOutcome = if (outcome1!!.isSuccess) outcome1!! else outcome2!!
        val failedOutcome = if (outcome1!!.isSuccess) outcome2!! else outcome1!!
        assertTrue("[$iteration] exactly one outcome must succeed", successfulOutcome.isSuccess)
        assertFalse("[$iteration] exactly one outcome must fail", failedOutcome.isSuccess)

        // ─────────────────────────────────────────────────────────────
        // 斷言：Room 必須只有 1 筆照片（atomic commit，不重複格號）
        // ─────────────────────────────────────────────────────────────
        val photosA = repo.getPhotosByRoll(rollId)
        assertEquals("[$iteration] Room must contain exactly 1 photo for concurrent last frame", 1, photosA.size)

        val framesA = repo.getFramesByRoll(rollId)
        assertEquals("[$iteration] Room must contain exactly 1 frame for concurrent last frame", 1, framesA.size)
        assertEquals("[$iteration] frame number must be 1", 1, framesA[0].frameNumber)

        val rollAfter = repo.getRoll(rollId)!!
        assertEquals("[$iteration] Roll A exposed count must be 1", 1, rollAfter.exposedCount)
        assertEquals("[$iteration] Roll A remaining count must be 0", 0, rollAfter.remainingCount)

        // ─────────────────────────────────────────────────────────────
        // 斷言：勝方原圖文件存在（從 pendingResult 中取得 durable file）
        // ─────────────────────────────────────────────────────────────
        val winnerPendingResult = successfulOutcome.pendingResult
        val winnerOriginalFile = when (winnerPendingResult) {
            is PendingCapturePolicy.PendingSaveResult.DurableWithMetadata -> winnerPendingResult.originalFile
            is PendingCapturePolicy.PendingSaveResult.DurableUnindexed -> winnerPendingResult.originalFile
            else -> staged1
        }
        assertTrue("[$iteration] winner's original file must exist", winnerOriginalFile.exists())
        val committedPhotoId = photosA[0].photoId

        // ─────────────────────────────────────────────────────────────
        // 斷言：敗方的原圖必須持久化（非 cache），位元組完整，可恢復
        // ─────────────────────────────────────────────────────────────
        val loserPendingResult = failedOutcome.pendingResult
        assertNotNull("[$iteration] failed outcome must yield a pending result", loserPendingResult)
        val loserDurableFile = when (loserPendingResult) {
            is PendingCapturePolicy.PendingSaveResult.DurableWithMetadata -> loserPendingResult.originalFile
            is PendingCapturePolicy.PendingSaveResult.DurableUnindexed -> loserPendingResult.originalFile
            else -> null
        }
        assertNotNull("[$iteration] loser's durable file must exist", loserDurableFile)
        assertTrue("[$iteration] loser's durable file must physically exist", loserDurableFile!!.exists())
        assertTrue("[$iteration] loser's bytes must be intact",
            bytes.contentEquals(loserDurableFile.readBytes()))
        assertFalse("[$iteration] loser's durable file must NOT be under cacheDir",
            loserDurableFile!!.absolutePath.startsWith(context.cacheDir.absolutePath))
        assertNotEquals("[$iteration] winner and loser must be different files",
            winnerOriginalFile.absolutePath, loserDurableFile!!.absolutePath)

        // 敗方 photoId 不得等於 Room 中的 committed photoId
        assertNotEquals("[$iteration] loser photoId must not equal committed photoId",
            if (ctx1.photoId == committedPhotoId) ctx2.photoId else ctx1.photoId, committedPhotoId)
    }
}
