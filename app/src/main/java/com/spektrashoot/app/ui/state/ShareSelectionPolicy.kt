package com.spektrashoot.app.ui.state

/**
 * R06-R99 / B02 rework — 分享來源的單一決策點。
 *
 * 純 Kotlin（只讀 SavedExportRef 欄位，不碰 Android API），可由 JVM 直接測。
 * 分享永遠只經 identity gate：符合當前照片/來源/rendition/recipe 的 immutable
 * SavedExportRef 才可優先分享；RENDERED 否則只能使用「同照片、同 sourceKey、
 * 同 recipe digest」的 preview，或回傳 None。RENDERED 永不 fallback 到原檔；
 * ORIGINAL 只分享原檔，永不使用 SavedExportRef / preview。
 */
sealed interface ShareSource {
    /** 分享與當前畫面身份完全相符的 durable MediaStore 匯出。 */
    data class SavedExport(val ref: SavedExportRef) : ShareSource
    /** 分享當前 previewBitmap（cache JPEG re-encode）。 */
    object PreviewBitmap : ShareSource
    /** 分享當前 resultPhoto 的 originalFile（僅 ORIGINAL）。 */
    object OriginalFile : ShareSource
    /** 沒有任何可分享來源。 */
    object None : ShareSource
}

/**
 * B02b rework — preview 的身分綁定（B3）。
 *
 * previewBitmap 只在 photoId、sourceKey、recipeDigest 三者都與當前畫面一致時
 * 才算「同代 preview」；任一欄位不符（例如 A→B 換圖、r1→r2 改配方、舊 preview
 * 尚未被新渲染覆蓋）都視為沒有可分享 preview。
 */
data class PreviewIdentity(
    val photoId: String,
    val sourceKey: String,
    val recipeDigest: String,
) {
    fun matches(
        photoId: String?,
        sourceKey: String?,
        recipeDigest: String,
    ): Boolean = photoId != null &&
        sourceKey != null &&
        this.photoId == photoId &&
        this.sourceKey == sourceKey &&
        this.recipeDigest == recipeDigest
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
     * B02b rework — 唯一分享來源 resolver。
     *
     * 規則依序（ORIGINAL 與 RENDERED 互斥，RENDERED 永不退回原檔）：
     * 1. showOriginal == true → hasOriginalFile ? OriginalFile : None；
     *    完全忽略 ref 與 preview（B1/B4）。
     * 2. RENDERED 且 ref != null && hasUri && isCurrentShareRef(ref, ..., showOriginal=false,
     *    currentRecipeDigest) → SavedExport(ref)。
     * 3. RENDERED 且 preview?.matches(photoId, sourceKey, currentRecipeDigest) == true
     *    → PreviewBitmap。
     * 4. 其餘一律 None。
     */
    fun resolveShareSource(
        ref: SavedExportRef?,
        hasUri: Boolean,
        photoId: String?,
        sourceKey: String?,
        showOriginal: Boolean,
        currentRecipeDigest: String,
        preview: PreviewIdentity?,
        hasOriginalFile: Boolean,
    ): ShareSource {
        if (showOriginal) {
            return if (hasOriginalFile) ShareSource.OriginalFile else ShareSource.None
        }
        if (ref != null && hasUri &&
            isCurrentShareRef(
                ref = ref,
                photoId = photoId,
                sourceKey = sourceKey,
                showOriginal = false,
                currentRecipeDigest = currentRecipeDigest,
            )
        ) {
            return ShareSource.SavedExport(ref)
        }
        if (preview?.matches(photoId, sourceKey, currentRecipeDigest) == true) {
            return ShareSource.PreviewBitmap
        }
        return ShareSource.None
    }

    /**
     * 舊 API 的薄 delegate；不保留第二套 when-chain 邏輯。production 直接呼叫
     * [resolveShareSource]（包含真正的 PreviewIdentity 比對）。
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
        val preview = if (hasPreview && photoId != null && sourceKey != null) {
            PreviewIdentity(photoId = photoId, sourceKey = sourceKey, recipeDigest = currentRecipeDigest)
        } else {
            null
        }
        return resolveShareSource(
            ref = ref,
            hasUri = hasUri,
            photoId = photoId,
            sourceKey = sourceKey,
            showOriginal = showOriginal,
            currentRecipeDigest = currentRecipeDigest,
            preview = preview,
            hasOriginalFile = hasOriginal,
        )
    }
}
