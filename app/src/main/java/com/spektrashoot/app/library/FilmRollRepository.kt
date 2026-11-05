package com.spektrashoot.app.library

import android.content.Context
import androidx.room.withTransaction
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Film Roll repository — R8.1 core.
 *
 * Provides create/select/rename/close/continue film rolls and associates
 * photos/frames with the selected roll. All DB access is off the main thread.
 *
 * Capacity enforcement & atomic frame reservation live here so that the
 * "same frame number never gets written twice" guarantee is enforced at the
 * data layer, not just in the UI.
 */
data class FilmRollFrameCommit(val frameNumber: Int, val remainingCount: Int)

class FilmRollRepository(private val database: FilmRollDatabase) {

    private val dao = database.filmRollDao()

    // ---- Rolls ----

    suspend fun createRoll(
        rollId: String,
        rollName: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        coverImageUri: String? = null,
        capacity: Int = 36,
        presetId: String? = null,
        cameraId: String? = null,
        lensId: String? = null
    ) {
        val roll = FilmRollEntity(
            rollId = rollId,
            rollName = rollName,
            filmStock = filmStock,
            iso = iso,
            filmFormat = filmFormat,
            recipeId = recipeId,
            createdAt = System.currentTimeMillis(),
            capacity = capacity,
            exposedCount = 0,
            remainingCount = capacity,
            coverImageUri = coverImageUri,
            status = FilmRollStatus.NEW,
            loadedAt = null,
            finishedAt = null,
            developedAt = null,
            developmentRecipeId = null,
            cameraId = cameraId,
            lensId = lensId
        )
        dao.insertRoll(roll)
    }

    suspend fun getRoll(rollId: String): FilmRollEntity? = dao.getRoll(rollId)

    suspend fun getActiveRolls(): List<FilmRollEntity> = dao.getActiveRolls()

    suspend fun getAllRolls(): List<FilmRollEntity> = dao.getAllRolls()

    /** 只取得可拍攝（非完成/封存）的卷。 */
    suspend fun getExposableRolls(): List<FilmRollEntity> =
        dao.getAllRolls().filter { FilmRollStatus.isActive(it.status) }

    suspend fun renameRoll(rollId: String, newName: String) {
        dao.renameRoll(rollId, newName)
    }

    suspend fun closeRoll(rollId: String) {
        dao.closeRoll(rollId)
    }

    suspend fun updateRollCover(rollId: String, uri: String, frameCount: Int) {
        dao.updateRollCover(rollId, uri)
    }

    /** 設定卷的狀態（狀態機轉換）。 */
    suspend fun updateRollStatus(rollId: String, status: String) {
        dao.updateRollStatus(rollId, status)
    }

    /** 標記卷為載入中（NEW → LOADED）。 */
    suspend fun loadRoll(rollId: String, cameraId: String? = null, lensId: String? = null) {
        val now = System.currentTimeMillis()
        dao.updateRollLoaded(rollId, FilmRollStatus.LOADED, now, cameraId, lensId)
    }

    /** 標記卷為拍攝中（LOADED → EXPOSING）。首次曝光時呼叫。 */
    suspend fun startExposing(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.EXPOSING)
    }

    /** 標記卷為已完成（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。 */
    suspend fun finishRoll(rollId: String, early: Boolean = false) {
        val now = System.currentTimeMillis()
        val status = if (early) FilmRollStatus.FINISHED_EARLY else FilmRollStatus.FULL
        dao.finishRoll(rollId, status, now)
    }

    /** 將卷移入顯影中（AWAITING_DEVELOPMENT → DEVELOPING）。 */
    suspend fun startDevelopment(rollId: String, recipeId: String) {
        val now = System.currentTimeMillis()
        dao.startDevelopment(rollId, FilmRollStatus.DEVELOPING, recipeId, now)
    }

    /** 顯影完成（DEVELOPING → DEVELOPED）。 */
    suspend fun completeDevelopment(rollId: String) {
        val now = System.currentTimeMillis()
        dao.completeDevelopment(rollId, FilmRollStatus.DEVELOPED, now)
    }

    /** 封存卷（DEVELOPED → ARCHIVED）。 */
    suspend fun archiveRoll(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.ARCHIVED)
    }

    suspend fun updateRollStats(
        rollId: String,
        frameCount: Int,
        coverImageUri: String?
    ) {
        // 相容舊呼叫：frameCount 由 reserveNextFrame 原子維護，這裡只更新封面。
        dao.updateRollCover(rollId, coverImageUri)
    }

    // ---- Capacity enforcement ----

    /**
     * 檢查該卷是否還有可用格數。回傳 (可用, 剩餘格數)。
     */
    suspend fun canExpose(rollId: String): Pair<Boolean, Int> {
        val roll = dao.getRoll(rollId) ?: return Pair(false, 0)
        if (!FilmRollStatus.canExpose(roll.status)) return Pair(false, roll.remainingCount)
        return Pair(roll.remainingCount > 0, roll.remainingCount)
    }

    /**
     * 原子預約下一個格號。
     *
     * 回傳 Pair(frameNumber, remainingAfter)。若卷已滿或狀態不可拍攝，回傳 null。
     * 此方法在資料庫層級讀取最大 frameNumber + 1，確保不重複編號。
     * 呼叫端應在預約後立即寫入 Photo + Frame；若寫入失敗，不扣除格數
     *（呼叫端負責回滾，見 FilmRollUseCase.recordPhoto）。
     */
    suspend fun reserveNextFrame(rollId: String): Pair<Int, Int>? {
        val roll = dao.getRoll(rollId) ?: return null
        if (!FilmRollStatus.canExpose(roll.status)) return null
        if (roll.remainingCount <= 0) return null

        val existing = dao.getFramesByRoll(roll.rollId)
        val nextFrame = existing.maxOfOrNull { it.frameNumber }?.plus(1) ?: 1

        if (nextFrame > roll.capacity) return null

        val remainingAfter = roll.capacity - nextFrame
        return Pair(nextFrame, remainingAfter)
    }

    /** 確認指定 frameNumber 是否已被佔用。 */
    suspend fun isFrameTaken(rollId: String, frameNumber: Int): Boolean {
        val frames = dao.getFramesByRoll(rollId)
        return frames.any { it.frameNumber == frameNumber }
    }

    // ---- Photos / Frames ----

    /**
     * Atomically choose the next frame and commit Photo, RollFrame, recipe snapshot,
     * exposed count and roll status. A null result means the roll is missing, full,
     * or no longer exposable. Storage must be durable before this transaction begins.
     */
    suspend fun commitNextPhotoToRoll(
        rollId: String,
        photoId: String,
        originalAssetUri: String?,
        processedAssetUri: String?,
        recipeSnapshot: FilmRecipe?,
        captureTimestamp: Long,
        renderStatus: String = "raw_only",
        width: Int = 0,
        height: Int = 0,
        mimeType: String = "image/jpeg",
        fileSize: Long = 0L,
        sha256: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        focalLengthMm: Float? = null,
        equivalentFocalLengthMm: Float? = null,
        iso: Int? = null,
        shutterSpeed: String? = null
    ): FilmRollFrameCommit? = database.withTransaction {
        val roll = dao.getRoll(rollId) ?: return@withTransaction null
        if (!FilmRollStatus.canExpose(roll.status) || roll.remainingCount <= 0) {
            return@withTransaction null
        }
        if (originalAssetUri.isNullOrBlank()) return@withTransaction null

        val nextFrame = (dao.getFramesByRoll(rollId).maxOfOrNull { it.frameNumber } ?: 0) + 1
        if (nextFrame > roll.capacity) return@withTransaction null

        insertPhotoFrame(
            rollId = rollId,
            photoId = photoId,
            frameNumber = nextFrame,
            originalAssetUri = originalAssetUri,
            processedAssetUri = processedAssetUri,
            recipeSnapshot = recipeSnapshot,
            captureTimestamp = captureTimestamp,
            renderStatus = renderStatus,
            width = width,
            height = height,
            mimeType = mimeType,
            fileSize = fileSize,
            sha256 = sha256,
            cameraId = cameraId,
            lensId = lensId,
            focalLengthMm = focalLengthMm,
            equivalentFocalLengthMm = equivalentFocalLengthMm,
            iso = iso,
            shutterSpeed = shutterSpeed
        )
        FilmRollFrameCommit(
            frameNumber = nextFrame,
            remainingCount = (roll.remainingCount - 1).coerceAtLeast(0)
        )
    }

    /**
     * Compatibility path for callers that already have a frame number. It now
     * revalidates allocation and commits every related Room row in one transaction.
     */
    suspend fun addPhotoToRoll(
        rollId: String,
        photoId: String,
        frameNumber: Int,
        originalAssetUri: String?,
        processedAssetUri: String?,
        recipeSnapshot: FilmRecipe?,
        captureTimestamp: Long,
        renderStatus: String = "pending",
        width: Int = 0,
        height: Int = 0,
        mimeType: String = "image/jpeg",
        fileSize: Long = 0,
        sha256: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        focalLengthMm: Float? = null,
        equivalentFocalLengthMm: Float? = null,
        iso: Int? = null,
        shutterSpeed: String? = null
    ) {
        database.withTransaction {
            val roll = dao.getRoll(rollId) ?: error("底片卷不存在")
            check(FilmRollStatus.canExpose(roll.status) && roll.remainingCount > 0) {
                "底片卷已滿或不可拍攝"
            }
            val nextFrame = (dao.getFramesByRoll(rollId).maxOfOrNull { it.frameNumber } ?: 0) + 1
            check(frameNumber == nextFrame && frameNumber <= roll.capacity) {
                "底片格已被其他拍攝佔用，請重新預約"
            }
            check(!originalAssetUri.isNullOrBlank()) { "缺少已持久保存的原圖 URI" }
            insertPhotoFrame(
                rollId = rollId,
                photoId = photoId,
                frameNumber = frameNumber,
                originalAssetUri = originalAssetUri,
                processedAssetUri = processedAssetUri,
                recipeSnapshot = recipeSnapshot,
                captureTimestamp = captureTimestamp,
                renderStatus = renderStatus,
                width = width,
                height = height,
                mimeType = mimeType,
                fileSize = fileSize,
                sha256 = sha256,
                cameraId = cameraId,
                lensId = lensId,
                focalLengthMm = focalLengthMm,
                equivalentFocalLengthMm = equivalentFocalLengthMm,
                iso = iso,
                shutterSpeed = shutterSpeed
            )
        }
    }

    private suspend fun insertPhotoFrame(
        rollId: String,
        photoId: String,
        frameNumber: Int,
        originalAssetUri: String,
        processedAssetUri: String?,
        recipeSnapshot: FilmRecipe?,
        captureTimestamp: Long,
        renderStatus: String,
        width: Int,
        height: Int,
        mimeType: String,
        fileSize: Long,
        sha256: String?,
        cameraId: String?,
        lensId: String?,
        focalLengthMm: Float?,
        equivalentFocalLengthMm: Float?,
        iso: Int?,
        shutterSpeed: String?
    ) {
        check(dao.getPhoto(photoId) == null) { "照片 ID 已存在" }
        check(dao.getFramesByRoll(rollId).none { it.frameNumber == frameNumber }) { "底片格已被佔用" }
        val recipeJson = recipeSnapshot?.toJsonString()
        dao.insertPhoto(
            PhotoEntity(
                photoId = photoId,
                rollId = rollId,
                frameNumber = frameNumber,
                originalAssetUri = originalAssetUri,
                processedAssetUri = processedAssetUri,
                recipeSnapshotJson = recipeJson,
                captureTimestamp = captureTimestamp,
                renderStatus = renderStatus,
                width = width,
                height = height,
                mimeType = mimeType,
                fileSize = fileSize,
                sha256 = sha256,
                cameraId = cameraId,
                lensId = lensId,
                focalLengthMm = focalLengthMm,
                equivalentFocalLengthMm = equivalentFocalLengthMm,
                iso = iso,
                shutterSpeed = shutterSpeed
            )
        )
        dao.insertFrame(
            RollFrameEntity(
                rollId = rollId,
                frameNumber = frameNumber,
                photoId = photoId,
                originalAssetReference = originalAssetUri,
                processedAssetReference = processedAssetUri,
                recipeSnapshotJson = recipeJson,
                captureTimestamp = captureTimestamp,
                renderStatus = renderStatus
            )
        )
        dao.incrementExposedCount(rollId, captureTimestamp)
        recipeSnapshot?.let { recipe ->
            dao.insertRecipeSnapshot(
                RecipeSnapshotEntity(
                    recipeId = recipe.recipeId,
                    rollId = rollId,
                    recipeJson = recipe.toJsonString(),
                    capturedAt = captureTimestamp
                )
            )
        }
    }

    suspend fun getPhotoById(photoId: String): PhotoEntity? = dao.getPhoto(photoId)

    suspend fun getPhotosByRoll(rollId: String): List<PhotoEntity> = dao.getPhotosByRoll(rollId)

    suspend fun getFramesByRoll(rollId: String): List<RollFrameEntity> = dao.getFramesByRoll(rollId)

    suspend fun getUnassignedPhotos(): List<PhotoEntity> = dao.getUnassignedPhotos()

    /** 原子保存暗房成片與 Recipe Snapshot，不更動原始檔路徑。 */
    suspend fun updateEditedFrame(
        photoId: String,
        processedUri: String,
        recipe: FilmRecipe,
        fileSize: Long,
        renderStatus: String = "developed"
    ): Boolean {
        val recipeJson = recipe.toJsonString()
        return database.withTransaction {
            val photo = dao.getPhoto(photoId) ?: return@withTransaction false
            val rollId = photo.rollId ?: return@withTransaction false
            val photoRows = dao.updatePhotoEdit(
                photoId = photoId,
                processedUri = processedUri,
                recipeSnapshotJson = recipeJson,
                renderStatus = renderStatus,
                fileSize = fileSize
            )
            val frameRows = dao.updateFrameEdit(
                photoId = photoId,
                processedUri = processedUri,
                recipeSnapshotJson = recipeJson,
                renderStatus = renderStatus
            )
            check(photoRows == 1 && frameRows == 1) { "Photo / RollFrame 更新不完整" }
            dao.insertRecipeSnapshot(
                RecipeSnapshotEntity(
                    recipeId = recipe.recipeId,
                    rollId = rollId,
                    recipeJson = recipeJson,
                    capturedAt = System.currentTimeMillis()
                )
            )
            true
        }
    }

    /** 批次顯影：更新單格 renderStatus（"developing" / "developed" / "failed" / "developed_fast"）。 */
    suspend fun updateFrameRenderStatus(rollId: String, frameNumber: Int, status: String) {
        dao.updateFrameRenderStatus(rollId, frameNumber, status)
        // 同步 roll_frames 端，避免 photo/frame 兩張表的 renderStatus 不一致
        dao.updateFrameRowRenderStatus(rollId, frameNumber, status)
    }

    /**
     * M1-B：原子提交單格顯影結果（photos + roll_frames 在同個 Room transaction）。
     *
     * 舊版在 worker 裡用三個獨立的 suspend DAO 呼叫（updateFrameRenderStatus /
     * insertPhoto / insertFrame），process death 落在中間就會留下「狀態 developed
     * 但 processedAssetUri 為 null」的孤兒列；而且每格都重新 getFramesByRoll 是
     * O(n²) 讀取。這裡改成兩句精準 UPDATE 包在 withTransaction 裡，無需重新查詢。
     */
    suspend fun commitDevelopedFrame(
        rollId: String,
        frameNumber: Int,
        processedUri: String,
        renderStatus: String
    ) {
        database.withTransaction {
            dao.updatePhotoDevelopment(rollId, frameNumber, processedUri, renderStatus)
            dao.updateFrameDevelopment(rollId, frameNumber, processedUri, renderStatus)
        }
    }

    /** 批次顯影全數失敗：標記卷為 ERROR。 */
    suspend fun finishRollWithError(rollId: String) {
        dao.finishRollWithError(rollId)
    }

    /** 將卷移入 AWAITING_DEVELOPMENT（收卷後、顯影前）。 */
    suspend fun markAwaitingDevelopment(rollId: String) {
        dao.updateRollStatus(rollId, FilmRollStatus.AWAITING_DEVELOPMENT)
    }

    // ---- Main-thread safe wrappers ----
    //
    // 這些是給 UI 直接呼叫的。`withContext` 是 suspend 函式，不能出現在
    // 普通函式裡（那會編不過，而且就算編得過也根本不會等它完成的結果）。
    // 這裡改用掛在 repo 自己 scope 上的 launch：呼叫端立刻返回，
    // 結果透過回呼在 Main 上交付，符合 Android UI 的既有風格。

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun createRollMainSafe(
        rollId: String,
        rollName: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        coverImageUri: String? = null,
        capacity: Int = 36,
        presetId: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        onComplete: (() -> Unit)? = null
    ) {
        scope.launch {
            try {
                createRoll(
                    rollId, rollName, filmStock, iso, filmFormat, recipeId,
                    coverImageUri, capacity, presetId, cameraId, lensId
                )
            } finally {
                if (onComplete != null) withContext(Dispatchers.Main) { onComplete() }
            }
        }
    }

    fun getActiveRollsMainSafe(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = getActiveRolls()
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    fun getExposableRollsMainSafe(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = getExposableRolls()
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    /** 釋放 scope；由容器（ViewModel/Application）在結束時呼叫。 */
    fun close() {
        scope.cancel()
    }
}
