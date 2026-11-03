package com.spektrashoot.app.library

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Contact Sheet repository — R8.2.
 *
 * Generates contact sheets from film rolls using cached thumbnails.
 * Does not re-run the full SpektraLab spectral render — uses already-rendered
 * processed assets or thumbnail-scale previews.
 */
class ContactSheetRepository(private val context: Context, private val database: FilmRollDatabase) {

    private val dao = database.filmRollDao()

    /**
     * Create a contact sheet record for a roll.
     */
    suspend fun createSheet(config: ContactSheetConfig): String {
        val sheet = ContactSheetEntity(
            sheetId = config.sheetId,
            rollId = config.rollId,
            sheetName = config.sheetName,
            columns = config.columns,
            rows = config.rows,
            thumbnailSizePx = config.thumbnailSizePx,
            outputUri = null,
            createdAt = System.currentTimeMillis(),
            status = "pending"
        )
        dao.insertContactSheet(sheet)
        return config.sheetId
    }

    /**
     * Get photos for a contact sheet, limited to columns × rows.
     */
    suspend fun getSheetPhotos(rollId: String, limit: Int): List<PhotoEntity> {
        val photos = dao.getPhotosByRoll(rollId)
        return photos.take(limit)
    }

    /**
     * Export contact sheet as JPEG/PNG.
     *
     * Implementation composites thumbnails into a grid image with labels.
     * Does not invoke native spectral render.
     */
    suspend fun exportContactSheet(
        sheetId: String,
        rollId: String,
        config: ContactSheetConfig,
        onProgress: (Int) -> Unit = {}
    ): String? {
        val photos = getSheetPhotos(rollId, config.columns * config.rows)
        // Stub: actual implementation loads thumbnails, composites grid, writes JPEG
        onProgress(100)
        return null // returns output URI when implemented
    }

    // ---- Main-thread safe wrappers ----

    fun createSheetMainSafe(config: ContactSheetConfig, onComplete: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            val id = createSheet(config)
            withContext(Dispatchers.Main) { onComplete(id) }
        }
    }

    fun getSheetPhotosMainSafe(rollId: String, limit: Int, onResult: (List<PhotoEntity>) -> Unit) {
        withContext(Dispatchers.IO) {
            val photos = getSheetPhotos(rollId, limit)
            withContext(Dispatchers.Main) { onResult(photos) }
        }
    }
}
