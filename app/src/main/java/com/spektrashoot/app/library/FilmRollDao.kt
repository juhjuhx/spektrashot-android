package com.spektrashoot.app.library

import androidx.room.*

/**
 * Film Roll DAO — R8.1 core data access.
 *
 * 底片卷狀態機（見 FilmRollStatus）：
 *   NEW / LOADED / EXPOSING / FULL / FINISHED_EARLY /
 *   AWAITING_DEVELOPMENT / DEVELOPING / DEVELOPED / ARCHIVED / ERROR
 *
 * 舊的 'active' / 'closed' 字串已棄用，全部改用上述常數。
 */
@Dao
interface FilmRollDao {

    // ---- FilmRoll ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRoll(roll: FilmRollEntity)

    @Update
    suspend fun updateRoll(roll: FilmRollEntity)

    @Delete
    suspend fun deleteRoll(roll: FilmRollEntity)

    @Query("SELECT * FROM film_rolls WHERE rollId = :rollId")
    suspend fun getRoll(rollId: String): FilmRollEntity?

    /** 可拍攝的卷：NEW / LOADED / EXPOSING。 */
    @Query(
        "SELECT * FROM film_rolls " +
        "WHERE status IN ('NEW', 'LOADED', 'EXPOSING') " +
        "ORDER BY createdAt DESC"
    )
    suspend fun getActiveRolls(): List<FilmRollEntity>

    @Query("SELECT * FROM film_rolls ORDER BY createdAt DESC")
    suspend fun getAllRolls(): List<FilmRollEntity>

    @Query("UPDATE film_rolls SET rollName = :newName WHERE rollId = :rollId")
    suspend fun renameRoll(rollId: String, newName: String)

    /** 舊 closeRoll 保留（相容），現代碼應使用 updateRollStatus 設定 ARCHIVED。 */
    @Query("UPDATE film_rolls SET status = 'ARCHIVED' WHERE rollId = :rollId")
    suspend fun closeRoll(rollId: String)

    /**
     * 設定封面圖。frameCount 由 [incrementExposedCount] / reserveNextFrame 原子維護，
     * 舊的 frameCount 欄位已不存在（Entity 使用 exposedCount / remainingCount），
     * 因此這裡不再寫入任何計數欄位，避免 Room 驗證 SQL 時找不到欄位。
     */
    @Query("UPDATE film_rolls SET coverImageUri = :uri WHERE rollId = :rollId")
    suspend fun updateRollCover(rollId: String, uri: String?)

    /** 設定卷的狀態（狀態機轉換）。 */
    @Query("UPDATE film_rolls SET status = :status WHERE rollId = :rollId")
    suspend fun updateRollStatus(rollId: String, status: String)

    /** 標記卷為載入中（NEW → LOADED）。 */
    @Query(
        "UPDATE film_rolls " +
        "SET status = :status, loadedAt = :loadedAt, " +
        "cameraId = COALESCE(:cameraId, cameraId), " +
        "lensId = COALESCE(:lensId, lensId) " +
        "WHERE rollId = :rollId"
    )
    suspend fun updateRollLoaded(
        rollId: String,
        status: String,
        loadedAt: Long,
        cameraId: String?,
        lensId: String?
    )

    /** 標記卷為已完成（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。 */
    @Query(
        "UPDATE film_rolls " +
        "SET status = :status, finishedAt = :finishedAt " +
        "WHERE rollId = :rollId"
    )
    suspend fun finishRoll(rollId: String, status: String, finishedAt: Long)

    /** 將卷移入顯影中（AWAITING_DEVELOPMENT → DEVELOPING）。 */
    @Query(
        "UPDATE film_rolls " +
        "SET status = :status, developmentRecipeId = :recipeId, developedAt = :developedAt " +
        "WHERE rollId = :rollId"
    )
    suspend fun startDevelopment(
        rollId: String,
        status: String,
        recipeId: String,
        developedAt: Long
    )

    /** 顯影完成（DEVELOPING → DEVELOPED）。 */
    @Query(
        "UPDATE film_rolls SET status = :status, developedAt = :developedAt WHERE rollId = :rollId"
    )
    suspend fun completeDevelopment(rollId: String, status: String, developedAt: Long)

    /** 原子增加 exposedCount 並減少 remainingCount；首次曝光時若為 NEW/LOADED 則設為 EXPOSING。 */
    @Query(
        "UPDATE film_rolls " +
        "SET exposedCount = exposedCount + 1, " +
        "    remainingCount = MAX(0, remainingCount - 1), " +
        "    status = CASE " +
        "        WHEN status = 'NEW' THEN 'EXPOSING' " +
        "        WHEN status = 'LOADED' THEN 'EXPOSING' " +
        "        ELSE status " +
        "    END " +
        "WHERE rollId = :rollId"
    )
    suspend fun incrementExposedCount(rollId: String)

    // ---- Photo ----

    /**
     * R9.5-C1 / F-01：ABORT 而非 REPLACE。
     * 舊 REPLACE 會在 photoId 衝突（同毫秒）時靜默覆寫既有 PhotoEntity，
     * 讓第一張照片失去幀關聯。現在改為 PK 衝突即失敗 → 交易 rollback →
     * 明確 Rejected，原圖永久檔保留可重試。
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPhoto(photo: PhotoEntity)

    @Query("SELECT * FROM photos WHERE rollId = :rollId ORDER BY frameNumber ASC")
    suspend fun getPhotosByRoll(rollId: String): List<PhotoEntity>

    @Query("SELECT * FROM photos WHERE photoId = :photoId")
    suspend fun getPhoto(photoId: String): PhotoEntity?

    @Query("SELECT * FROM photos WHERE rollId IS NULL ORDER BY captureTimestamp DESC")
    suspend fun getUnassignedPhotos(): List<PhotoEntity>

    @Delete
    suspend fun deletePhoto(photo: PhotoEntity)

    // ---- RollFrame ----

    /**
     * R9.5-C1 / F-01：ABORT 而非 REPLACE。
     * `roll_frames` 已有複合主鍵 (rollId, frameNumber) 可提供唯一性，
     * 但舊 REPLACE 主動放棄它，讓併發快門互相覆寫幀列。
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFrame(frame: RollFrameEntity)

    @Query("SELECT * FROM roll_frames WHERE rollId = :rollId ORDER BY frameNumber ASC")
    suspend fun getFramesByRoll(rollId: String): List<RollFrameEntity>

    /** R9.5-C1：只讀格號（供交易內計算 next frameNumber，避免載入整列）。 */
    @Query("SELECT frameNumber FROM roll_frames WHERE rollId = :rollId")
    suspend fun getFrameNumbersByRoll(rollId: String): List<Int>

    /**
     * R9.5-C1 / F-01：由實際 roll_frames 列數重算計數，取代會漂移的 `+1`。
     * 兩次併發、重送或 rollback 後都不會讓 exposedCount 與真實格數不一致。
     * 首次曝光（NEW/LOADED）仍轉為 EXPOSING，保留既有狀態機意圖。
     */
    @Query(
        "UPDATE film_rolls SET " +
            "  exposedCount = (SELECT COUNT(*) FROM roll_frames WHERE rollId = :rollId), " +
            "  remainingCount = MAX(0, capacity - (SELECT COUNT(*) FROM roll_frames WHERE rollId = :rollId)), " +
            "  status = CASE WHEN status IN ('NEW','LOADED') THEN 'EXPOSING' ELSE status END " +
            "WHERE rollId = :rollId"
    )
    suspend fun recalculateRollCounts(rollId: String)

    /** R9.5-C1：第一格自動當封面，且只在空白時寫入（交易內，不覆寫既有封面）。 */
    @Query("UPDATE film_rolls SET coverImageUri = :uri WHERE rollId = :rollId AND (coverImageUri IS NULL OR coverImageUri = '')")
    suspend fun setCoverIfBlank(rollId: String, uri: String)

    @Delete
    suspend fun deleteFrame(frame: RollFrameEntity)

    // ---- ContactSheet ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContactSheet(sheet: ContactSheetEntity)

    @Query("SELECT * FROM contact_sheets WHERE sheetId = :sheetId")
    suspend fun getContactSheet(sheetId: String): ContactSheetEntity?

    @Query("SELECT * FROM contact_sheets WHERE rollId = :rollId ORDER BY createdAt DESC")
    suspend fun getContactSheetsByRoll(rollId: String): List<ContactSheetEntity>

    @Update
    suspend fun updateContactSheet(sheet: ContactSheetEntity)

    @Delete
    suspend fun deleteContactSheet(sheet: ContactSheetEntity)

    // ---- RecipeSnapshot ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecipeSnapshot(snapshot: RecipeSnapshotEntity)

    /**
     * R9.5-C1：交易內的配方快照 upsert。與 [insertRecipeSnapshot] 相同語意，
     * 明確命名讓 RoomFrameCommitSink 表達「歷史參考重複不阻斷整張曝光交易」。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRecipeSnapshot(snapshot: RecipeSnapshotEntity)

    @Query("SELECT * FROM recipe_snapshots WHERE rollId = :rollId")
    suspend fun getRecipeSnapshotsByRoll(rollId: String): List<RecipeSnapshotEntity>

    /** 更新單格 renderStatus（photos 端，批次顯影進度追蹤）。 */
    @Query(
        "UPDATE photos SET renderStatus = :status WHERE rollId = :rollId AND frameNumber = :frameNumber"
    )
    suspend fun updateFrameRenderStatus(rollId: String, frameNumber: Int, status: String)

    /** 更新 roll_frames 端單格 renderStatus（與 photos 端保持一致）。 */
    @Query(
        "UPDATE roll_frames SET renderStatus = :status WHERE rollId = :rollId AND frameNumber = :frameNumber"
    )
    suspend fun updateFrameRowRenderStatus(rollId: String, frameNumber: Int, status: String)

    /**
     * M1-B：單格「已顯影」原子提交。
     * 一次 SQL UPDATE 同時寫入 photos.processedAssetUri / renderStatus 與
     * roll_frames.processedAssetReference / renderStatus；由 Repository 以
     * `db.withTransaction { }` 包住 photos + roll_frames 兩句，避免
     * process death 後出現「狀態已 developed 但成片路徑遺失」的半成品列。
     */
    @Query(
        "UPDATE photos SET renderStatus = :status, processedAssetUri = :processedUri " +
            "WHERE rollId = :rollId AND frameNumber = :frameNumber"
    )
    suspend fun updatePhotoDevelopment(
        rollId: String, frameNumber: Int, processedUri: String, status: String
    )

    /**
     * B-2 #107：單張成片（rollId IS NULL）按 photoId 回寫。
     * 只動 processedAssetUri / renderStatus，原圖欄位與其他列永不改動；
     * 回傳受影響列數，讓呼叫端確認真的有寫到目標列。
     */
    @Query(
        "UPDATE photos SET renderStatus = :status, processedAssetUri = :processedUri " +
            "WHERE photoId = :photoId AND rollId IS NULL AND frameNumber = 0"
    )
    suspend fun updateSinglePhotoDevelopment(
        photoId: String, processedUri: String, status: String
    ): Int

    @Query(
        "UPDATE roll_frames SET renderStatus = :status, processedAssetReference = :processedUri " +
            "WHERE rollId = :rollId AND frameNumber = :frameNumber"
    )
    suspend fun updateFrameDevelopment(
        rollId: String, frameNumber: Int, processedUri: String, status: String
    )

    /** 批次顯影全數失敗時，標記卷為 ERROR。 */
    @Query("UPDATE film_rolls SET status = 'ERROR' WHERE rollId = :rollId")
    suspend fun finishRollWithError(rollId: String)
}
