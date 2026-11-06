package com.spektrashoot.app.library

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction

/**
 * R9.5-C1 / F-01 — [FrameCommitSink] 的 Room 實作（production adapter）。
 *
 * 把 [AtomicFrameCommitter] 的提交演算法接到真實的 Room schema：
 *  - [inTransaction] 用 `RoomDatabase.withTransaction { }`（SQLite BEGIN/COMMIT，
 *    寫交易序列化），例外時 Room 自動 rollback；
 *  - `insertPhoto` / `insertFrame` 走已改為 `OnConflictStrategy.ABORT` 的 DAO，
 *    PK 衝突擲 [SQLiteConstraintException] → 轉譯成 [FrameConflictException]，
 *    讓 [AtomicFrameCommitter] 回報明確拒絕而非靜默覆寫（舊 REPLACE 的缺陷）；
 *  - `recalculateCounts` 由實際 `roll_frames` 列數重算 exposedCount /
 *    remainingCount（見 [FilmRollDao.recalculateRollCounts]），取代會漂移的 +1。
 */
class RoomFrameCommitSink(
    private val database: FilmRollDatabase,
    private val dao: FilmRollDao
) : FrameCommitSink {

    override suspend fun <R> inTransaction(block: suspend () -> R): R =
        database.withTransaction { block() }

    override suspend fun readRoll(rollId: String): FilmRollEntity? = dao.getRoll(rollId)

    override suspend fun readFrameNumbers(rollId: String): List<Int> =
        dao.getFrameNumbersByRoll(rollId)

    override suspend fun insertPhoto(photo: PhotoEntity) {
        try {
            dao.insertPhoto(photo)
        } catch (e: SQLiteConstraintException) {
            throw FrameConflictException("PHOTO_ID_CONFLICT:${photo.photoId}", e)
        }
    }

    override suspend fun insertFrame(frame: RollFrameEntity) {
        try {
            dao.insertFrame(frame)
        } catch (e: SQLiteConstraintException) {
            throw FrameConflictException("FRAME_CONFLICT:${frame.rollId}#${frame.frameNumber}", e)
        }
    }

    override suspend fun recalculateCounts(rollId: String) {
        dao.recalculateRollCounts(rollId)
    }

    override suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity) {
        // 配方快照是「歷史參考」而非拍攝資料；同一 recipeId 重複不應讓整張
        // 曝光交易失敗，故用 ABORT-safe 的 upsert（保留既有行為）。
        dao.upsertRecipeSnapshot(snapshot)
    }

    override suspend fun updateRollCoverIfBlank(rollId: String, uri: String) {
        dao.setCoverIfBlank(rollId, uri)
    }
}
