package com.spektrashoot.app.library

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Film Roll entity — R8.1 core data model.
 *
 * A roll is a virtual roll of film: frames (photos) captured under a specific
 * film stock and recipe, persisted across app restarts and cache trims.
 */
@Entity(tableName = "film_rolls")
data class FilmRollEntity(
    @PrimaryKey val rollId: String,
    val rollName: String,
    val filmStock: String,
    val iso: Int,
    val filmFormat: String, // 35mm / half-frame / medium-format
    val recipeId: String?,
    val createdAt: Long,
    val frameCount: Int = 0,
    val coverImageUri: String? = null,
    val status: String = "active" // active / closed / archived
)

/**
 * Photo entity — references original and processed assets.
 */
@Entity(
    tableName = "photos",
    foreignKeys = [ForeignKey(
        entity = FilmRollEntity::class,
        parentColumns = ["rollId"],
        childColumns = ["rollId"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("rollId"), Index("captureTimestamp")]
)
data class PhotoEntity(
    @PrimaryKey val photoId: String,
    val rollId: String?,
    val frameNumber: Int,
    val originalAssetUri: String?,
    val processedAssetUri: String?,
    val recipeSnapshotJson: String?,
    val captureTimestamp: Long,
    val renderStatus: String = "pending",
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String = "image/jpeg",
    val fileSize: Long = 0,
    val sha256: String?
)

/**
 * RollFrame entity — ordered frame within a roll.
 */
@Entity(
    tableName = "roll_frames",
    primaryKeys = ["rollId", "frameNumber"],
    foreignKeys = [
        ForeignKey(
            entity = FilmRollEntity::class,
            parentColumns = ["rollId"],
            childColumns = ["rollId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PhotoEntity::class,
            parentColumns = ["photoId"],
            childColumns = ["photoId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    // Room 會對外鍵子表建索引；沒有索引時 SQLite 每次刪除父列都要全表掃描。
    indices = [
        Index("rollId"),
        Index("photoId")
    ]
)
data class RollFrameEntity(
    val rollId: String,
    val frameNumber: Int,
    val photoId: String?,
    val originalAssetReference: String?,
    val processedAssetReference: String?,
    val recipeSnapshotJson: String?,
    val captureTimestamp: Long,
    val renderStatus: String = "pending"
)

/**
 * Recipe snapshot stored per roll for historical reference.
 */
@Entity(tableName = "recipe_snapshots", primaryKeys = ["recipeId"])
data class RecipeSnapshotEntity(
    val recipeId: String,
    val rollId: String?,
    val recipeJson: String,
    val capturedAt: Long
)
