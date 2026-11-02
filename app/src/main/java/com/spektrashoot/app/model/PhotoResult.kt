package com.spektrashoot.app.model

import android.net.Uri
import java.io.File

/**
 * 拍攝或匯入的照片結果，包含原始檔、成片檔與光譜配方。
 */
data class PhotoResult(
    val id: String,
    val originalUri: Uri? = null,
    val originalFile: File? = null,
    val processedUri: Uri? = null,
    val processedFile: File? = null,
    val filmPresetId: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val recipe: FilmRecipe? = null,
    val engineUsed: EngineType = EngineType.FAST,
    val renderMs: Long = 0L
)
