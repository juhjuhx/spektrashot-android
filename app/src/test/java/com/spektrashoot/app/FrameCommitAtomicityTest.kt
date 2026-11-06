package com.spektrashoot.app

import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.library.AtomicFrameCommitter
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FrameCommitRequest
import com.spektrashoot.app.library.FrameCommitResult
import com.spektrashoot.app.library.FrameCommitSink
import com.spektrashoot.app.library.FrameConflictException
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/**
 * R9.5-C1 / F-01 — 拍攝提交的交易原子性與並發回歸測試。
 *
 * 稽核（2026-11-06 SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT §5 T-01）指出：
 * `reserveNextFrame` 的 read-modify-write 在 transaction 之外，
 * `addPhotoToRoll` 的 4 個 DAO 寫入沒有 withTransaction，
 * 且 `insertPhoto` / `insertFrame` 用 REPLACE → 併發快門會靜默覆寫幀列、
 * exposedCount 與實際格數漂移、留下孤兒原檔。
 *
 * 這裡用真實的 [AtomicFrameCommitter]（production 的提交演算法）搭配一個
 * in-memory [FrameCommitSink]：
 *   - `inTransaction` 以 ReentrantLock 序列化（模擬 Room withTransaction 的保證），
 *     並在例外時 rollback 全部集合（模擬 SQLite transaction rollback）；
 *   - `insertPhoto` / `insertFrame` 在 PK 衝突時丟 [FrameConflictException]
 *     （模擬 OnConflictStrategy.ABORT）。
 * 測試使用真實的 Room entity data class（PhotoEntity / RollFrameEntity …），
 * 不是重寫一份假的業務邏輯。
 *
 * 這個邊界誠實說明：Room `withTransaction` 本身是否序列化，由 instrumented
 * test（RUN_PENDING / 無實機）與 code review 保證；本 JVM test 證明的是
 * 「在已序列化的交易裡，提交演算法不會產生重複幀號 / 計數漂移 / 半成品列」。
 */
class FrameCommitAtomicityTest {

    // ------------------------------------------------------------------
    // In-memory sink：精確建模 Room transaction 的序列化 + rollback。
    // ------------------------------------------------------------------
    private class InMemoryFrameCommitSink(
        rolls: List<FilmRollEntity>,
        private val failFrameInsert: Boolean = false
    ) : FrameCommitSink {

        private val lock = ReentrantLock()
        val rollMap = rolls.associateBy { it.rollId }.toMutableMap()
        val photos = mutableListOf<PhotoEntity>()
        val frames = mutableListOf<RollFrameEntity>()
        val snapshots = mutableListOf<RecipeSnapshotEntity>()

        override suspend fun <R> inTransaction(block: suspend () -> R): R {
            lock.lock()
            // 交易開始前快照，任何例外 → 全部還原（all-or-nothing）。
            val rollCopy = HashMap(rollMap)
            val photoCopy = ArrayList(photos)
            val frameCopy = ArrayList(frames)
            val snapCopy = ArrayList(snapshots)
            return try {
                block()
            } catch (e: Throwable) {
                rollMap.clear(); rollMap.putAll(rollCopy)
                photos.clear(); photos.addAll(photoCopy)
                frames.clear(); frames.addAll(frameCopy)
                snapshots.clear(); snapshots.addAll(snapCopy)
                throw e
            } finally {
                lock.unlock()
            }
        }

        override suspend fun readRoll(rollId: String): FilmRollEntity? = rollMap[rollId]

        override suspend fun readFrameNumbers(rollId: String): List<Int> =
            frames.filter { it.rollId == rollId }.map { it.frameNumber }

        override suspend fun insertPhoto(photo: PhotoEntity) {
            if (photos.any { it.photoId == photo.photoId }) {
                throw FrameConflictException("PHOTO_ID_CONFLICT:${photo.photoId}")
            }
            photos.add(photo)
        }

        override suspend fun insertFrame(frame: RollFrameEntity) {
            if (failFrameInsert) throw FrameConflictException("INJECTED_FRAME_CONFLICT")
            if (frames.any { it.rollId == frame.rollId && it.frameNumber == frame.frameNumber }) {
                throw FrameConflictException("FRAME_CONFLICT:${frame.rollId}#${frame.frameNumber}")
            }
            frames.add(frame)
        }

        override suspend fun recalculateCounts(rollId: String) {
            val roll = rollMap[rollId] ?: return
            val exposed = frames.count { it.rollId == rollId }
            rollMap[rollId] = roll.copy(
                exposedCount = exposed,
                remainingCount = maxOf(0, roll.capacity - exposed),
                status = if (roll.status == FilmRollStatus.NEW || roll.status == FilmRollStatus.LOADED) {
                    FilmRollStatus.EXPOSING
                } else roll.status
            )
        }

        override suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity) {
            snapshots.removeAll { it.recipeId == snapshot.recipeId }
            snapshots.add(snapshot)
        }

        override suspend fun updateRollCoverIfBlank(rollId: String, uri: String) {
            val roll = rollMap[rollId] ?: return
            if (roll.coverImageUri.isNullOrBlank()) {
                rollMap[rollId] = roll.copy(coverImageUri = uri)
            }
        }
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------
    private fun roll(id: String, capacity: Int, status: String = FilmRollStatus.NEW) = FilmRollEntity(
        rollId = id,
        rollName = "R9.5 C1 roll",
        filmStock = "kodak_portra_400",
        iso = 400,
        filmFormat = "35mm",
        recipeId = null,
        createdAt = 1L,
        capacity = capacity,
        exposedCount = 0,
        remainingCount = capacity,
        coverImageUri = null,
        status = status
    )

    private fun request(rollId: String, photoId: String, stampMs: Long): FrameCommitRequest {
        val original = "orig/$photoId.jpg"
        val photo = PhotoEntity(
            photoId = photoId,
            rollId = rollId,
            frameNumber = 0, // 由 AtomicFrameCommitter 在交易內填入
            originalAssetUri = original,
            processedAssetUri = null,
            recipeSnapshotJson = "{}",
            captureTimestamp = stampMs,
            renderStatus = "raw_only",
            mimeType = "image/jpeg",
            fileSize = 2048L,
            sha256 = null,
            cameraId = "0",
            lensId = "0"
        )
        val frame = RollFrameEntity(
            rollId = rollId,
            frameNumber = 0, // 由 AtomicFrameCommitter 在交易內填入
            photoId = photoId,
            originalAssetReference = original,
            processedAssetReference = null,
            recipeSnapshotJson = "{}",
            captureTimestamp = stampMs,
            renderStatus = "raw_only"
        )
        val snapshot = RecipeSnapshotEntity(
            snapshotId = com.spektrashoot.app.library.RecipeSnapshotKeyPolicy.snapshotId(
                photoId = photoId
            ),
            recipeId = "recipe_1",
            rollId = rollId,
            recipeJson = "{}",
            capturedAt = stampMs
        )
        return FrameCommitRequest(
            rollId = rollId,
            photo = photo,
            frame = frame,
            recipeSnapshot = snapshot,
            coverCandidate = original
        )
    }

    /** N 個執行緒同時對同一卷提交；全部共用同一個毫秒戳（重現 F-01 的同毫秒情境）。 */
    private fun runConcurrent(
        n: Int,
        sink: FrameCommitSink,
        rollId: String,
        stampMs: Long,
        photoIds: (Int) -> String
    ): List<FrameCommitResult> {
        val start = CountDownLatch(1)
        val done = CountDownLatch(n)
        val results = Collections.synchronizedList(mutableListOf<FrameCommitResult>())
        val threads = (0 until n).map { i ->
            Thread {
                start.await()
                try {
                    results.add(runBlocking { AtomicFrameCommitter.commit(sink, request(rollId, photoIds(i), stampMs)) })
                } finally {
                    done.countDown()
                }
            }.apply { start() }
        }
        start.countDown()
        assertTrue("all $n workers must finish", done.await(30, TimeUnit.SECONDS))
        threads.forEach { it.join(1_000) }
        return results.toList()
    }

    // ------------------------------------------------------------------
    // T-01 核心回歸：N=8 併發 → 8 個相異 frameNumber / 8 Photo / 8 Frame / count==8
    // ------------------------------------------------------------------
    @Test
    fun `eight concurrent same-millisecond captures produce distinct frames and consistent counts`() {
        val sink = InMemoryFrameCommitSink(listOf(roll("roll_A", capacity = 36)))
        val seq = AtomicLong(0)
        val results = runConcurrent(8, sink, "roll_A", 9_000L) {
            CaptureQueuePolicy.photoId("capture", 9_000L, seq.incrementAndGet())
        }

        val committed = results.filterIsInstance<FrameCommitResult.Committed>()
        assertEquals("all 8 concurrent captures must commit", 8, committed.size)
        assertEquals("frameNumbers must be 1..8 with no duplicates", (1..8).toSet(), committed.map { it.frameNumber }.toSet())
        assertEquals("exactly 8 PhotoEntity rows", 8, sink.photos.size)
        assertEquals("exactly 8 RollFrameEntity rows", 8, sink.frames.size)
        assertEquals("all photoIds must be distinct", 8, sink.photos.map { it.photoId }.toSet().size)
        assertEquals("every frame photoId must reference a real photo", sink.photos.map { it.photoId }.toSet(), sink.frames.map { it.photoId }.toSet())
        assertEquals("frameNumbers in frames must be 1..8", (1..8).toSet(), sink.frames.map { it.frameNumber }.toSet())

        val updated = sink.rollMap["roll_A"]!!
        assertEquals("exposedCount must equal the real frame count", 8, updated.exposedCount)
        assertEquals("remainingCount must be capacity - exposed", 28, updated.remainingCount)
        assertEquals("first exposure must move NEW -> EXPOSING", FilmRollStatus.EXPOSING, updated.status)
    }

    @Test
    fun `capacity gate holds under concurrency - no frame beyond capacity and no count drift`() {
        val sink = InMemoryFrameCommitSink(listOf(roll("roll_small", capacity = 3)))
        val seq = AtomicLong(0)
        val results = runConcurrent(8, sink, "roll_small", 9_000L) {
            CaptureQueuePolicy.photoId("capture", 9_000L, seq.incrementAndGet())
        }

        val committed = results.filterIsInstance<FrameCommitResult.Committed>()
        val rejected = results.filterIsInstance<FrameCommitResult.Rejected>()
        assertEquals("only 3 of 8 captures may fit", 3, committed.size)
        assertEquals("the other 5 must be explicitly rejected, never silently dropped", 5, rejected.size)
        assertEquals("frames must be exactly 1..3", (1..3).toSet(), sink.frames.map { it.frameNumber }.toSet())
        assertEquals(3, sink.frames.size)
        val updated = sink.rollMap["roll_small"]!!
        assertEquals("exposedCount must equal actual frames", 3, updated.exposedCount)
        assertEquals("remainingCount must be 0", 0, updated.remainingCount)
        assertTrue("no frame number may exceed capacity", sink.frames.all { it.frameNumber <= 3 })
    }

    @Test
    fun `duplicate photoId is rejected (ABORT) and never overwrites the existing frame`() {
        val sink = InMemoryFrameCommitSink(listOf(roll("roll_A", capacity = 36)))
        val first = runBlocking { AtomicFrameCommitter.commit(sink, request("roll_A", "capture_9000_1_id", 9_000L)) }
        assertTrue("first commit must succeed", first is FrameCommitResult.Committed)

        // 同一 photoId 再來一次（同毫秒重送 / retry）→ 必須 ABORT 拒絕，不能 REPLACE 覆寫。
        val second = runBlocking { AtomicFrameCommitter.commit(sink, request("roll_A", "capture_9000_1_id", 9_000L)) }
        assertTrue("duplicate photoId must be rejected", second is FrameCommitResult.Rejected)
        assertTrue("reason must name the conflict", (second as FrameCommitResult.Rejected).reason.contains("FRAME_CONFLICT"))

        assertEquals("original photo row must survive intact", 1, sink.photos.size)
        assertEquals("original frame row must survive intact", 1, sink.frames.size)
        assertEquals("first photo's URI must not be overwritten", "orig/capture_9000_1_id.jpg", sink.photos.first().originalAssetUri)
        assertEquals("exposedCount must not drift to 2", 1, sink.rollMap["roll_A"]!!.exposedCount)
    }

    @Test
    fun `a conflict mid-transaction rolls back every write - no orphan photo or count drift`() {
        // 模擬 DB 層 ABORT 在 insertFrame 觸發（更強的衝突保護）。
        val sink = InMemoryFrameCommitSink(listOf(roll("roll_A", capacity = 36)), failFrameInsert = true)
        val result = runBlocking { AtomicFrameCommitter.commit(sink, request("roll_A", "capture_1_id", 9_000L)) }

        assertTrue("conflict must be reported as rejection", result is FrameCommitResult.Rejected)
        assertEquals("photo insert must be rolled back", 0, sink.photos.size)
        assertEquals("frame insert must be rolled back", 0, sink.frames.size)
        assertEquals("recipe snapshot must be rolled back", 0, sink.snapshots.size)
        assertEquals("count must be unchanged after rollback", 0, sink.rollMap["roll_A"]!!.exposedCount)
        assertEquals("roll must still be NEW after a failed commit", FilmRollStatus.NEW, sink.rollMap["roll_A"]!!.status)
    }

    @Test
    fun `missing roll and non-exposable roll are rejected without touching storage`() {
        val sink = InMemoryFrameCommitSink(
            listOf(roll("roll_full", capacity = 36, status = FilmRollStatus.FULL))
        )
        val missing = runBlocking { AtomicFrameCommitter.commit(sink, request("no_such_roll", "p1", 1L)) }
        val full = runBlocking { AtomicFrameCommitter.commit(sink, request("roll_full", "p2", 1L)) }

        assertTrue("missing roll must be rejected", missing is FrameCommitResult.Rejected)
        assertEquals("SELECTED_ROLL_NOT_FOUND", (missing as FrameCommitResult.Rejected).reason)
        assertTrue("FULL roll must be rejected", full is FrameCommitResult.Rejected)
        assertEquals(0, sink.photos.size)
        assertEquals(0, sink.frames.size)
    }

    @Test
    fun `capture queue photoIds stay unique within the same millisecond`() {
        // 綁定 production 的 ID 來源：ViewModel 用單調序號產生 photoId。
        val seq = AtomicLong(0)
        val ids = (0 until 8).map { CaptureQueuePolicy.photoId("capture", 9_000L, seq.incrementAndGet()) }.toSet()
        assertEquals(8, ids.size)
        assertFalse("photoId must not fall back to a bare millisecond stamp", ids.any { it == "capture_9000" })
    }
}
