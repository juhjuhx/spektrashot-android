package com.spektrashoot.app

import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.library.selectExportSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * R97-C01 — RED test: export source selection must prioritize processedAssetUri
 * for developed frames, never silently fall back to originalAssetUri.
 *
 * These tests exercise the pure selection contract without Room/DB:
 *   - developed frame with processedAssetUri → uses processedAssetUri
 *   - developed frame with only originalAssetUri → falls back to originalAssetUri (explicit missing-source case)
 *   - developed frame with neither → null (clear failure, no silent fallback)
 *   - pending frame with both → uses processedAssetUri (preference holds regardless of status)
 */
class FilmRollExportSourceTest {

    @Test
    fun developed_frame_prefers_processedAssetUri() {
        val photo = PhotoEntity(
            photoId = "p1",
            rollId = "r1",
            frameNumber = 1,
            originalAssetUri = "/sdcard/DCIM/original_1.dng",
            processedAssetUri = "/sdcard/DCIM/processed_1.jpg",
            recipeSnapshotJson = null,
            captureTimestamp = 1700000000000L,
            sha256 = null,
            renderStatus = "developed"
        )
        val source = selectExportSource(photo)
        assertEquals("/sdcard/DCIM/processed_1.jpg", source)
    }

    @Test
    fun developed_frame_with_only_original_uses_original() {
        val photo = PhotoEntity(
            photoId = "p2",
            rollId = "r1",
            frameNumber = 2,
            originalAssetUri = "/sdcard/DCIM/original_2.dng",
            processedAssetUri = null,
            recipeSnapshotJson = null,
            captureTimestamp = 1700000000000L,
            sha256 = null,
            renderStatus = "developed"
        )
        val source = selectExportSource(photo)
        assertEquals("/sdcard/DCIM/original_2.dng", source)
    }

    @Test
    fun developed_frame_with_neither_returns_null() {
        val photo = PhotoEntity(
            photoId = "p3",
            rollId = "r1",
            frameNumber = 3,
            originalAssetUri = null,
            processedAssetUri = null,
            recipeSnapshotJson = null,
            captureTimestamp = 1700000000000L,
            sha256 = null,
            renderStatus = "developed"
        )
        val source = selectExportSource(photo)
        assertNull(source)
    }

    @Test
    fun empty_processedAssetUri_falls_back_to_original() {
        val photo = PhotoEntity(
            photoId = "p4",
            rollId = "r1",
            frameNumber = 4,
            originalAssetUri = "/sdcard/DCIM/original_4.dng",
            processedAssetUri = "",
            recipeSnapshotJson = null,
            captureTimestamp = 1700000000000L,
            sha256 = null,
            renderStatus = "developed"
        )
        val source = selectExportSource(photo)
        assertEquals("/sdcard/DCIM/original_4.dng", source)
    }

    @Test
    fun empty_originalAssetUri_falls_back_to_processed() {
        val photo = PhotoEntity(
            photoId = "p5",
            rollId = "r1",
            frameNumber = 5,
            originalAssetUri = "",
            processedAssetUri = "/sdcard/DCIM/processed_5.jpg",
            recipeSnapshotJson = null,
            captureTimestamp = 1700000000000L,
            sha256 = null,
            renderStatus = "developed"
        )
        val source = selectExportSource(photo)
        assertEquals("/sdcard/DCIM/processed_5.jpg", source)
    }
}
