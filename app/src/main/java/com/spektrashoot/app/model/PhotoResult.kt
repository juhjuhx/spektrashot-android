package com.spektrashoot.app.model

import android.net.Uri
import java.io.File

/**
 * 拍攝或匯入的照片結果，包含原始檔、成片檔與光譜配方。
 *
 * [sourceKey] 是穩定的來源識別（photoId + 檔案 identity），
 * RenderCoordinator 用它判斷「是不是同一張照片」，不可用 Bitmap.hashCode。
 */
data class PhotoResult(
    val id: String,
    val sourceKey: String = id,
    val originalUri: Uri? = null,
    val originalFile: File? = null,
    val processedUri: Uri? = null,
    val processedFile: File? = null,
    val filmPresetId: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val recipe: FilmRecipe? = null,
    val engineUsed: EngineType = EngineType.FAST,
    val renderMs: Long = 0L
) {
    companion object {
        /** 以檔案路徑 + 大小 + 修改時間建立穩定來源鍵。 */
        fun sourceKeyFor(photoId: String, file: File): String {
            val len = if (file.exists()) file.length() else 0L
            val modified = if (file.exists()) file.lastModified() else 0L
            return "$photoId:${file.absolutePath}:$len:$modified"
        }
    }
}
