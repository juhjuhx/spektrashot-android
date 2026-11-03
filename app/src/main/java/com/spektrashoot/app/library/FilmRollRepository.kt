package com.spektrashoot.app.library

import android.content.Context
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
 */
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
        coverImageUri: String? = null
    ) {
        val roll = FilmRollEntity(
            rollId = rollId,
            rollName = rollName,
            filmStock = filmStock,
            iso = iso,
            filmFormat = filmFormat,
            recipeId = recipeId,
            createdAt = System.currentTimeMillis(),
            frameCount = 0,
            coverImageUri = coverImageUri,
            status = "active"
        )
        dao.insertRoll(roll)
    }

    suspend fun getRoll(rollId: String): FilmRollEntity? = dao.getRoll(rollId)

    suspend fun getActiveRolls(): List<FilmRollEntity> = dao.getActiveRolls()

    suspend fun getAllRolls(): List<FilmRollEntity> = dao.getAllRolls()

    suspend fun renameRoll(rollId: String, newName: String) {
        dao.renameRoll(rollId, newName)
    }

    suspend fun closeRoll(rollId: String) {
        dao.closeRoll(rollId)
    }

    suspend fun updateRollCover(rollId: String, uri: String, frameCount: Int) {
        dao.updateRollStats(rollId, frameCount, uri)
    }

    // ---- Photos / Frames ----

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
        sha256: String? = null
    ) {
        val recipeJson = recipeSnapshot?.toJsonString()

        val photo = PhotoEntity(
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
            sha256 = sha256
        )
        dao.insertPhoto(photo)

        val frame = RollFrameEntity(
            rollId = rollId,
            frameNumber = frameNumber,
            photoId = photoId,
            originalAssetReference = originalAssetUri,
            processedAssetReference = processedAssetUri,
            recipeSnapshotJson = recipeJson,
            captureTimestamp = captureTimestamp,
            renderStatus = renderStatus
        )
        dao.insertFrame(frame)

        // Roll snapshot for historical reference
        recipeSnapshot?.let { recipe ->
            val snap = RecipeSnapshotEntity(
                recipeId = recipe.recipeId,
                rollId = rollId,
                recipeJson = recipe.toJsonString(),
                capturedAt = captureTimestamp
            )
            dao.insertRecipeSnapshot(snap)
        }
    }

    suspend fun getPhotosByRoll(rollId: String): List<PhotoEntity> = dao.getPhotosByRoll(rollId)

    suspend fun getFramesByRoll(rollId: String): List<RollFrameEntity> = dao.getFramesByRoll(rollId)

    suspend fun getUnassignedPhotos(): List<PhotoEntity> = dao.getUnassignedPhotos()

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
        onComplete: (() -> Unit)? = null
    ) {
        scope.launch {
            try {
                createRoll(rollId, rollName, filmStock, iso, filmFormat, recipeId, coverImageUri)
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

    /** 釋放 scope；由容器（ViewModel/Application）在結束時呼叫。 */
    fun close() {
        scope.cancel()
    }
}
