package com.spektrashoot.app

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.library.OrphanAssetPolicy
import com.spektrashoot.app.library.PendingCapturePolicy
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, FilmRollDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = FilmRollRepository(db)
        useCase = FilmRollUseCase(context, repo)
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { runCatching { it.deleteRecursively() } }
        db.close()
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
}
