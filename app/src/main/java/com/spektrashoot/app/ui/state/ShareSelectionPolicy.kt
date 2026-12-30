package com.spektrashoot.app.ui.state

/**
 * R06-R99 / B02 rework — 分享來源的單一決策點。
 *
 * 純 Kotlin（只讀 SavedExportRef 欄位，不碰 Android API），可由 JVM 直接測。
 * 分享永遠只經 identity gate：符合當前照片/來源/rendition/recipe 的 immutable
 * SavedExportRef 才可優先分享；否則退回當前 preview bitmap 或原檔流程。
 * 舊的 `lastSavedMediaUri` 不再是無條件 fallback，身份不符的舊匯出不得被分享。
 */
sealed interface ShareSource {
    /** 分享與當前畫面身份完全相符的 durable MediaStore 匯出。 */
    data class SavedExport(val ref: SavedExportRef) : ShareSource
    /** 分享當前 previewBitmap（cache JPEG re-encode）。 */
    object PreviewBitmap : ShareSource
    /** 分享當前 resultPhoto 的 processedFile / originalFile。 */
    object OriginalFile : ShareSource
    /** 沒有任何可分享來源。 */
    object None : ShareSource
}

object ShareSelectionPolicy {

    /** 單一身份判定：photoId + sourceKey + rendition/showOriginal + recipe digest（RENDERED）。 */
    fun isCurrentShareRef(
        ref: SavedExportRef?,
        photoId: String?,
        sourceKey: String?,
        showOriginal: Boolean,
        currentRecipeDigest: String,
    ): Boolean = ref?.matchesCurrent(
        photoId = photoId,
        sourceKey = sourceKey,
        showOriginal = showOriginal,
        currentRecipeDigest = currentRecipeDigest,
    ) == true

    /**
     * @param ref 已保存的匯出身份（可為 null）
     * @param hasUri 該 ref 是否有可分享的 durable URI（Android Uri 只在呼叫端判空）
     * @param hasPreview 當前是否有 previewBitmap
     * @param hasOriginal 當前是否有 processedFile / originalFile
     */
    fun selectShareSource(
        ref: SavedExportRef?,
        hasUri: Boolean,
        photoId: String?,
        sourceKey: String?,
        showOriginal: Boolean,
        currentRecipeDigest: String,
        hasPreview: Boolean,
        hasOriginal: Boolean,
    ): ShareSource {
        if (ref != null && hasUri &&
            isCurrentShareRef(ref, photoId, sourceKey, showOriginal, currentRecipeDigest)
        ) {
            return ShareSource.SavedExport(ref)
        }
        return when {
            showOriginal -> {
                // ORIGINAL：hasPreview 不得混進，只能走原檔或 None。
                if (hasOriginal) ShareSource.OriginalFile else ShareSource.None
            }
            hasPreview -> ShareSource.PreviewBitmap
            hasOriginal -> ShareSource.OriginalFile
            else -> ShareSource.None
        }
    }
}
