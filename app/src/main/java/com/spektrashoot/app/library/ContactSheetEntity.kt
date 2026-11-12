package com.spektrashoot.app.library

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Contact Sheet entity — R8.2.
 *
 * A contact sheet is a printed summary of a film roll: thumbnails arranged
 * in a grid with frame numbers, film name, roll name, and date.
 */
@Entity(
    tableName = "contact_sheets",
    indices = [Index("rollId")]
)
data class ContactSheetEntity(
    @PrimaryKey val sheetId: String,
    val rollId: String,
    val sheetName: String,
    val columns: Int,
    val rows: Int,
    val thumbnailSizePx: Int,
    val outputUri: String? = null,
    val createdAt: Long,
    val status: String = "pending" // pending / exported / failed
)

/**
 * ContactSheet configuration for export.
 */
data class ContactSheetConfig(
    val sheetId: String = java.util.UUID.randomUUID().toString(),
    val rollId: String,
    val sheetName: String,
    val columns: Int = 4,
    val rows: Int = 6,
    val thumbnailSizePx: Int = 200,
    val includeFrameNumber: Boolean = true,
    val includeFilmName: Boolean = true,
    val includeRollName: Boolean = true,
    val includeDate: Boolean = true
)
