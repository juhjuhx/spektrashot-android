package com.spektrashoot.app.model

import android.net.Uri
import java.io.File

/**
 * 拍攝或匯入的照片結果，包含原始檔與處理後檔。
 */
data class PhotoResult(
    val id: String,
    val originalUri: Uri?,
    val originalFile: File?,
    val processedUri: Uri?,
    val processedFile: File?,
    val filmPresetId: String,
    val timestampMs: Long
)
