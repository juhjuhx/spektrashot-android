package com.spektrashoot.app.library

import androidx.room.*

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

    @Query("SELECT * FROM film_rolls WHERE status = 'active' ORDER BY createdAt DESC")
    suspend fun getActiveRolls(): List<FilmRollEntity>

    @Query("SELECT * FROM film_rolls ORDER BY createdAt DESC")
    suspend fun getAllRolls(): List<FilmRollEntity>

    @Query("UPDATE film_rolls SET rollName = :newName WHERE rollId = :rollId")
    suspend fun renameRoll(rollId: String, newName: String)

    @Query("UPDATE film_rolls SET status = 'closed' WHERE rollId = :rollId")
    suspend fun closeRoll(rollId: String)

    @Query("UPDATE film_rolls SET frameCount = :count, coverImageUri = :uri WHERE rollId = :rollId")
    suspend fun updateRollStats(rollId: String, count: Int, uri: String?)

    // ---- Photo ----

    @Insert(onConflict = OnConflictStrategy.REPLACE)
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFrame(frame: RollFrameEntity)

    @Query("SELECT * FROM roll_frames WHERE rollId = :rollId ORDER BY frameNumber ASC")
    suspend fun getFramesByRoll(rollId: String): List<RollFrameEntity>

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

    @Query("SELECT * FROM recipe_snapshots WHERE rollId = :rollId")
    suspend fun getRecipeSnapshotsByRoll(rollId: String): List<RecipeSnapshotEntity>
}
