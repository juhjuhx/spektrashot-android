package com.spektrashoot.app

import com.spektrashoot.app.library.AtomicFrameCommitter
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FrameCommitRequest
import com.spektrashoot.app.library.FrameCommitSink
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.library.RecipeSnapshotEntity
import com.spektrashoot.app.library.RollFrameEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * R9.5-C1-S2 — 結構化並發：AtomicFrameCommitter 不得吞掉 CancellationException。
 *
 * 缺陷：`commit()` 以 `catch (e: Exception)` 收尾，而 CancellationException
 * 是 Exception 的子類別 → 協程被取消時會被轉成 `FrameCommitResult.Rejected`
 * 並「正常返回」，破壞 structured concurrency（上層 Job 不會取消、
 * 交易 rollback 後的取消語意被偽裝成一次失敗的曝光）。
 *
 * 正確行為：CancellationException 必須原樣 rethrow，讓取消向上傳播。
 */
class FrameCommitCancellationTest {

    private class CancellingSink : FrameCommitSink {
        override suspend fun <R> inTransaction(block: suspend () -> R): R {
            throw CancellationException("job cancelled mid-commit")
        }
        override suspend fun readRoll(rollId: String): FilmRollEntity? = null
        override suspend fun readFrameNumbers(rollId: String): List<Int> = emptyList()
        override suspend fun insertPhoto(photo: PhotoEntity) = Unit
        override suspend fun insertFrame(frame: RollFrameEntity) = Unit
        override suspend fun recalculateCounts(rollId: String) = Unit
        override suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity) = Unit
        override suspend fun updateRollCoverIfBlank(rollId: String, uri: String) = Unit
    }

    private fun request() = FrameCommitRequest(
        rollId = "roll_A",
        photo = PhotoEntity(
            photoId = "p1", rollId = "roll_A", frameNumber = 0,
            originalAssetUri = "orig/p1.jpg", processedAssetUri = null,
            recipeSnapshotJson = null, captureTimestamp = 1L,
            renderStatus = "raw_only", sha256 = null
        ),
        frame = RollFrameEntity(
            rollId = "roll_A", frameNumber = 0, photoId = "p1",
            originalAssetReference = "orig/p1.jpg", processedAssetReference = null,
            recipeSnapshotJson = null, captureTimestamp = 1L, renderStatus = "raw_only"
        ),
        coverCandidate = "orig/p1.jpg",
        recipeSnapshot = null
    )

    @Test
    fun `cancellation during transaction propagates instead of becoming Rejected`() {
        try {
            runBlocking { AtomicFrameCommitter.commit(CancellingSink(), request()) }
            fail("CancellationException must NOT be swallowed into FrameCommitResult.Rejected")
        } catch (e: CancellationException) {
            assertTrue("must propagate the original cancellation", e.message?.contains("mid-commit") == true)
        }
    }

    @Test
    fun `a normal gate rejection is still a Rejected result (cancellation fix is narrow)`() {
        // 回歸保護：修 cancellation 不能把正常閘門拒絕也改成 throw。
        val sink = object : FrameCommitSink {
            override suspend fun <R> inTransaction(block: suspend () -> R): R = block()
            override suspend fun readRoll(rollId: String): FilmRollEntity? = null // 卷不存在 → gate
            override suspend fun readFrameNumbers(rollId: String): List<Int> = emptyList()
            override suspend fun insertPhoto(photo: PhotoEntity) = Unit
            override suspend fun insertFrame(frame: RollFrameEntity) = Unit
            override suspend fun recalculateCounts(rollId: String) = Unit
            override suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity) = Unit
            override suspend fun updateRollCoverIfBlank(rollId: String, uri: String) = Unit
        }
        val result = runBlocking { AtomicFrameCommitter.commit(sink, request()) }
        assertTrue("normal rejection must remain a Rejected value",
            result is com.spektrashoot.app.library.FrameCommitResult.Rejected)
    }

    @Test
    fun `film roll status constants still usable from pure JVM`() {
        assertTrue(FilmRollStatus.canExpose(FilmRollStatus.NEW))
    }
}
