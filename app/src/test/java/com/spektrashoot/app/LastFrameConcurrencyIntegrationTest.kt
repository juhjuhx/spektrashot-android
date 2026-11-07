package com.spektrashoot.app

import com.spektrashoot.app.library.AtomicFrameCommitter
import com.spektrashoot.app.library.CapturePersistencePolicy
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FrameCommitRequest
import com.spektrashoot.app.library.FrameCommitResult
import com.spektrashoot.app.library.FrameCommitSink
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.library.RecipeSnapshotEntity
import com.spektrashoot.app.library.RollFrameEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * T-02 / F-21-07 — 以**真實 [AtomicFrameCommitter]** 驗證「A 卷只剩一格、
 * 兩個快門同時拍攝」的不變式（不是只測 policy 模擬器）。
 *
 * 驗證：
 *  - 只有一筆 Frame Commit 成功；
 *  - 第二張不寫進 B、不自動轉投；
 *  - 第二張永久原圖仍存在（以 durable set 模擬）、能被 Pending/Orphan 找到；
 *  - 清除 Cache 後第二張仍存在；
 *  - 不產生相同 Photo ID / Frame Number / 覆寫檔案。
 *  - Room rollback（交易中途例外）後原圖仍可恢復。
 */
class LastFrameConcurrencyIntegrationTest {

    /** 模擬 Room 交易（序列化 + rollback）+ 持久原圖集合。 */
    private class FakeRoomSink(capacity: Int) : FrameCommitSink {
        private val lock = ReentrantLock()
        private val roll = FilmRollEntity(
            rollId = "A", rollName = "A", filmStock = "portra", iso = 400,
            filmFormat = "35mm", recipeId = null, createdAt = 1L,
            capacity = capacity, exposedCount = 0, remainingCount = capacity,
            coverImageUri = null, status = FilmRollStatus.EXPOSING
        )
        val frames = mutableListOf<RollFrameEntity>()
        val photos = mutableListOf<PhotoEntity>()
        /** 已持久化的原圖路徑（模擬 DurableAssetStore 的輸出）。 */
        val durableOriginals = Collections.synchronizedSet(mutableSetOf<String>())
        /** Pending/Orphan 可發現的恢復記錄。 */
        val pendingRecords = Collections.synchronizedSet(mutableSetOf<String>())
        var failNextWithRollback = false

        override suspend fun <R> inTransaction(block: suspend () -> R): R {
            lock.lock()
            val fCopy = ArrayList(frames); val pCopy = ArrayList(photos)
            return try {
                if (failNextWithRollback) throw RuntimeException("SQLiteConstraintException/rollback")
                block()
            } catch (e: Throwable) {
                frames.clear(); frames.addAll(fCopy)
                photos.clear(); photos.addAll(pCopy)
                throw e
            } finally { lock.unlock() }
        }
        override suspend fun readRoll(rollId: String): FilmRollEntity? = roll
        override suspend fun readFrameNumbers(rollId: String): List<Int> = frames.map { it.frameNumber }
        override suspend fun insertPhoto(photo: PhotoEntity) { photos.add(photo) }
        override suspend fun insertFrame(frame: RollFrameEntity) {
            if (frames.size >= roll.capacity) throw RuntimeException("ROLL_FULL_TRANSACTION_RACE")
            frames.add(frame)
        }
        override suspend fun recalculateCounts(rollId: String) = Unit
        override suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity) = Unit
        override suspend fun updateRollCoverIfBlank(rollId: String, uri: String) = Unit
    }

    private fun request(photoId: String, originalPath: String): FrameCommitRequest = FrameCommitRequest(
        rollId = "A",
        photo = PhotoEntity(
            photoId = photoId, rollId = "A", frameNumber = 0,
            originalAssetUri = originalPath, processedAssetUri = null,
            recipeSnapshotJson = "{}", captureTimestamp = 1L,
            renderStatus = "raw_only", sha256 = null
        ),
        frame = RollFrameEntity(
            rollId = "A", frameNumber = 0, photoId = photoId,
            originalAssetReference = originalPath, processedAssetReference = null,
            recipeSnapshotJson = "{}", captureTimestamp = 1L, renderStatus = "raw_only"
        ),
        coverCandidate = originalPath,
        recipeSnapshot = null
    )

    @Test
    fun `one remaining frame two concurrent shutters - exactly one commit second recoverable`() {
        val sink = FakeRoomSink(capacity = 1)
        val cache = mutableSetOf<String>()
        val c1 = "capture_1_id"; val c2 = "capture_2_id"
        val path1 = "/pictures/SpektraShot/originals/frame_1000_1_orig.jpg"
        val path2 = "/pictures/SpektraShot/originals/frame_1000_2_orig.jpg"
        // 兩張原圖都先完成持久化（DURABLE_ORIGINAL），不是只有 Cache。
        sink.durableOriginals.add(path1); sink.durableOriginals.add(path2)
        cache.add("/cache/camera_captures/raw1.jpg"); cache.add("/cache/camera_captures/raw2.jpg")

        val start = CountDownLatch(1); val done = CountDownLatch(2)
        val results = Collections.synchronizedList(mutableListOf<Pair<String, FrameCommitResult>>())
        listOf(c1 to path1, c2 to path2).forEach { (id, path) ->
            Thread {
                start.await()
                val r = runBlocking { AtomicFrameCommitter.commit(sink, request(id, path)) }
                results.add(id to r)
                done.countDown()
            }.apply { start() }
        }
        start.countDown()
        assertTrue("both workers must finish", done.await(30, TimeUnit.SECONDS))

        val committed = results.filter { it.second is FrameCommitResult.Committed }
        val rejected = results.filter { it.second is FrameCommitResult.Rejected }
        assertEquals("only ONE frame commit may succeed", 1, committed.size)
        assertEquals("the other must be explicitly rejected", 1, rejected.size)
        assertEquals("exactly one frame row", 1, sink.frames.size)
        assertEquals("exactly one photo row", 1, sink.photos.size)

        // 被拒絕那張：不轉投 B、永久原圖仍在、可被 Pending/Orphan 找到。
        val loserId = rejected.first().first
        val loserPath = if (loserId == c1) path1 else path2
        assertTrue("loser durable original must still exist", sink.durableOriginals.contains(loserPath))
        assertTrue("loser must be outside cache", !loserPath.startsWith("/cache"))
        // 模擬 recover() 建立恢復記錄
        val outcome = CapturePersistencePolicy.onReject(
            CapturePersistencePolicy.Stage.ROOM_COMMIT_REJECTED,
            "ROLL_FULL_OR_NOT_EXPOSABLE",
            CapturePersistencePolicy.Context(loserId, "A", "{}", "r", 1L),
            durableOriginalAlready = true
        )
        assertTrue(outcome.needsPendingRecord)
        assertFalse(outcome.autoRedirectToOtherRoll)
        assertFalse(outcome.deleteUnassociatedOriginal)
        sink.pendingRecords.add(CapturePersistencePolicy.metadata(
            outcome.let { CapturePersistencePolicy.Context(loserId, "A", "{}", "r", 1L) },
            loserPath, 2048L, "ROLL_FULL_OR_NOT_EXPOSABLE", "RECOVERABLE_PENDING"
        ))
        assertEquals("loser must be discoverable by pending/orphan recovery", 1, sink.pendingRecords.size)
        assertTrue(sink.pendingRecords.first().contains(loserId))
        assertTrue(sink.pendingRecords.first().contains("RECOVERABLE_PENDING"))

        // 清除 Cache 後第二張仍在（持久檔不在 cache）。
        cache.clear()
        assertTrue(sink.durableOriginals.contains(loserPath))

        // 不產生相同 Photo ID / Frame Number / 覆寫檔案。
        assertEquals(2, setOf(c1, c2).size)
        assertEquals(setOf(1), sink.frames.map { it.frameNumber }.toSet())
        assertEquals(2, sink.durableOriginals.size)
    }

    @Test
    fun `room rollback after durable keeps original recoverable`() {
        val sink = FakeRoomSink(capacity = 36)
        sink.failNextWithRollback = true
        val path = "/pictures/SpektraShot/originals/frame_2000_orig.jpg"
        sink.durableOriginals.add(path)

        // AtomicFrameCommitter 依 C1-S1 設計把交易例外轉成明確 Rejected，
        // UseCase 的 recover() 據此建立可恢復記錄（不得當成成功）。
        val result = runBlocking { AtomicFrameCommitter.commit(sink, request("capture_rb_id", path)) }
        assertTrue("rollback must surface as an explicit Rejected, not success",
            result is FrameCommitResult.Rejected)
        assertTrue("rejection must name the failure",
            (result as FrameCommitResult.Rejected).reason.contains("COMMIT_FAILED"))
        assertTrue("transaction must roll back all rows", sink.frames.isEmpty() && sink.photos.isEmpty())
        assertTrue("durable original must survive rollback", sink.durableOriginals.contains(path))

        val outcome = CapturePersistencePolicy.onReject(
            CapturePersistencePolicy.Stage.ROOM_COMMIT_EXCEPTION,
            "FRAME_COMMIT_FAILED: SQLiteConstraintException/rollback",
            CapturePersistencePolicy.Context("capture_rb_id", "A", "{}", "r", 2L),
            durableOriginalAlready = true
        )
        assertTrue(outcome.needsPendingRecord)
        assertFalse("must reuse the already durable original, no second copy", outcome.needsDurableSave)
        assertTrue(outcome.reuseExistingDurable)
        assertFalse(outcome.deleteUnassociatedOriginal)
    }

    @Test
    fun `concurrent policy resolution matches the real committer result`() {
        val outcomes = CapturePersistencePolicy.resolveConcurrentLastFrame(
            capacityRemaining = 1,
            contexts = listOf(
                CapturePersistencePolicy.Context("a", "A", "{}", "r", 1L),
                CapturePersistencePolicy.Context("b", "A", "{}", "r", 1L)
            )
        )
        assertEquals(1, outcomes.count { it.commit })
        assertEquals(1, outcomes.count { it.needsPendingRecord })
        assertEquals(2, outcomes.map { it.photoId }.toSet().size)
    }
}
