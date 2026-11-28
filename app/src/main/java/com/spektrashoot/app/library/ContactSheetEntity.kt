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
    // R9.5 / B-02：MIGRATION_1_2 建立 index_contact_sheets_rollId；
    // Entity 必須宣告同一個 index，否則 v1→v2→v3 升級後 Room 的
    // TableInfo 驗證會拋 "Migration didn't properly handle: contact_sheets"。
    // 這是一條真實的 production migration 缺陷（由實機 Emulator 測試抓到）。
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
    val status: String = "pending", // pending / exported / failed
    /** JSON array of per-page output URIs (one entry per page). Null when single-page (legacy). */
    val pageUris: String? = null,
    /** JSON array of per-page statuses (one entry per page: pending/exported/failed). Null when single-page (legacy). */
    val pageStatuses: String? = null,
    /** JSON array of per-page error messages (one entry per page). Null when all pages succeeded or legacy. */
    val pageErrors: String? = null,
    /** Total pages computed from frames / (columns×rows). Null when single-page (legacy). */
    val totalPages: Int? = null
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
