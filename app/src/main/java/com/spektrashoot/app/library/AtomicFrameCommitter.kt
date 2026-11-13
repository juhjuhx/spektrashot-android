package com.spektrashoot.app.library

import kotlinx.coroutines.CancellationException

/**
 * R9.5-C1 / F-01 — 一次曝光的「交易原子性」提交演算法（純 Kotlin，無 Android 依賴）。
 *
 * 稽核（2026-11-06，SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT §5 T-01）指出的
 * 結構性缺陷：`reserveNextFrame` 的 read-modify-write 在 transaction 外、
 * `addPhotoToRoll` 的 4 個 DAO 寫入沒有 withTransaction、且 insert 用 REPLACE
 * → 併發快門會靜默覆寫幀列、exposedCount 與實際格數漂移、留下孤兒原檔。
 *
 * 本物件把「保留格號 → 寫 Photo → 寫 Frame → 重算計數 → 寫 Recipe 快照」
 * 全部收進 [FrameCommitSink.inTransaction] 的**單一交易**裡：
 *
 *  1. 格號在交易內由「既有 frameNumber 最大值 + 1」算出（交易序列化 ⇒ 不重複）。
 *  2. `insertPhoto` / `insertFrame` 在 PK 衝突時擲 [FrameConflictException]
 *     （production adapter 把 Room ABORT 的 SQLiteConstraintException 轉譯過來），
 *     **不再 REPLACE 覆寫**已有幀列 / Photo。
 *  3. `exposedCount` / `remainingCount` **由實際 roll_frames 列數重算**，
 *     不是 `+1` 累加 ⇒ 重送 / 回滾 / 併發下不會漂移。
 *  4. 任一寫入失敗 → 交易 rollback（all-or-nothing）⇒ 不留孤兒 Photo / Frame /
 *     半成品列，且原圖永久檔仍保留在磁碟（由 UseCase 的對帳流程處理）。
 *
 * 這個類別刻意是純 Kotlin + 一個窄介面 [FrameCommitSink]：
 *  - production：`RoomFrameCommitSink` 用 `RoomDatabase.withTransaction` + DAO；
 *  - JVM test：`FrameCommitAtomicityTest` 用 in-memory sink 建模序列化 + rollback，
 *    以 8 執行緒真實驗證「不重複幀號 / 計數一致 / 衝突 rollback」。
 *  邊界誠實說明：Room `withTransaction` 本身的序列化由 instrumented test
 *  （RUN_PENDING）與 code review 保證；JVM test 驗證的是交易內演算法本身。
 */
object AtomicFrameCommitter {

    suspend fun commit(sink: FrameCommitSink, request: FrameCommitRequest): FrameCommitResult =
        try {
            val frameNumber = sink.inTransaction {
                val roll = sink.readRoll(request.rollId)
                    ?: throw CommitGateException("SELECTED_ROLL_NOT_FOUND")
                if (!FilmRollStatus.canExpose(roll.status) || roll.remainingCount <= 0) {
                    throw CommitGateException("ROLL_FULL_OR_NOT_EXPOSABLE")
                }

                // 交易序列化 ⇒ 兩個協程不可能同讀到同一個最大值。
                val taken = sink.readFrameNumbers(request.rollId)
                val next = (taken.maxOrNull() ?: 0) + 1
                if (next > roll.capacity) {
                    throw CommitGateException("ROLL_FULL_OR_NOT_EXPOSABLE")
                }

                sink.insertPhoto(request.photo.copy(frameNumber = next))
                sink.insertFrame(request.frame.copy(frameNumber = next))
                sink.recalculateCounts(request.rollId)
                request.recipeSnapshot?.let { sink.insertRecipeSnapshot(it) }
                request.coverCandidate?.let { sink.updateRollCoverIfBlank(request.rollId, it) }
                next
            }
            FrameCommitResult.Committed(frameNumber)
        } catch (e: CancellationException) {
            // R9.5-C1-S2：結構化並發 —— 協程取消必須原樣向上傳播，
            // 不能被 catch-all 轉成 Rejected「正常返回」（舊缺陷）。
            throw e
        } catch (e: CommitGateException) {
            FrameCommitResult.Rejected(e.reason)
        } catch (e: FrameConflictException) {
            FrameCommitResult.Rejected("FRAME_CONFLICT: ${e.message}")
        } catch (e: Exception) {
            // 其餘未預期例外才變成「明確拒絕 + rollback」，絕不靜默吞掉。
            FrameCommitResult.Rejected("COMMIT_FAILED: ${e.message}")
        }
}

/** 正常閘門拒絕（卷不存在 / 已滿 / 不可拍攝）；擲出以觸發交易 rollback，不寫任何列。 */
private class CommitGateException(val reason: String) : Exception(reason)

/** PK 衝突（Room OnConflictStrategy.ABORT）；取代舊 REPLACE 的靜默覆寫。 */
class FrameConflictException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 提交結果：Committed 帶實際格號，Rejected 帶明確原因（供 UI / Log，不謊報成功）。 */
sealed class FrameCommitResult {
    data class Committed(val frameNumber: Int) : FrameCommitResult()
    data class Rejected(val reason: String) : FrameCommitResult()
}

/**
 * 一次提交的輸入。`photo` / `frame` 的 frameNumber 是佔位值（0），
 * 真正的格號由 [AtomicFrameCommitter] 在交易內計算後 `copy` 填入。
 */
data class FrameCommitRequest(
    val rollId: String,
    val photo: PhotoEntity,
    val frame: RollFrameEntity,
    val coverCandidate: String?,
    val recipeSnapshot: RecipeSnapshotEntity?
)

/**
 * 窄資料埠：把「交易邊界 + 讀卷 + 讀格號 + 4 個寫入」抽象化，
 * 讓 production（Room）與 JVM test（in-memory）共用同一套提交演算法。
 * `inTransaction` 的實作必須保證序列化，並在例外時 rollback 全部寫入。
 */
interface FrameCommitSink {
    suspend fun <R> inTransaction(block: suspend () -> R): R
    suspend fun readRoll(rollId: String): FilmRollEntity?
    suspend fun readFrameNumbers(rollId: String): List<Int>
    suspend fun insertPhoto(photo: PhotoEntity)
    suspend fun insertFrame(frame: RollFrameEntity)
    suspend fun recalculateCounts(rollId: String)
    suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity)
    suspend fun updateRollCoverIfBlank(rollId: String, uri: String)
}
