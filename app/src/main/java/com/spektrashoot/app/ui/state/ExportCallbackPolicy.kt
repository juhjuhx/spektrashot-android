package com.spektrashoot.app.ui.state

/**
 * R06-R99 / B02 rework — 匯出提交瞬間凍結的身份快照。
 *
 * 非同步回呼（原片、成片、成功、失敗）只有在「仍是 active 匯出」且 snapshot
 * 仍等於當前照片/來源/rendition/recipe digest 時，才可寫入 UI 狀態、logState、
 * onDone 或 persist。晚到回呼只能保留它自己的 MediaStore 產物。
 */
data class ExportSnapshot(
    val exportId: Long,
    val photoId: String,
    val sourceKey: String,
    val rendition: Rendition,
    val recipeDigest: String,
)

/**
 * R9.9-G0：曝光給 ioExecutor 的冷凍 active stamp。
 *
 * MediaStore 發布在背景執行緒執行；該處不得讀 Compose state（resultPhoto /
 * currentRecipe）。提交時在主執行緒凍結 exportId 與 state epoch，背景只讀
 * @Volatile 的原始值，狀態切換/配方漂移/取消都會遞增 epoch 或清掉 activeExportId。
 */
data class ExportActiveStamp(
    val exportId: Long,
    val stateEpoch: Long,
) {
    fun isStillActive(activeExportId: Long, currentStateEpoch: Long): Boolean =
        exportId != 0L && activeExportId == exportId && currentStateEpoch == stateEpoch
}

object ExportCallbackPolicy {

    fun stamp(exportId: Long, stateEpoch: Long): ExportActiveStamp =
        ExportActiveStamp(exportId = exportId, stateEpoch = stateEpoch)

    fun snapshotFor(
        exportId: Long,
        photoId: String,
        sourceKey: String,
        showOriginal: Boolean,
        currentRecipeDigest: String,
    ): ExportSnapshot = ExportSnapshot(
        exportId = exportId,
        photoId = photoId,
        sourceKey = sourceKey,
        rendition = if (showOriginal) Rendition.ORIGINAL else Rendition.RENDERED,
        recipeDigest = currentRecipeDigest,
    )

    /**
     * 真值表：snapshot 非空、exportId 仍為 active、photoId/sourceKey 相符、
     * rendition 與當前 showOriginal 相符、且 recipe digest 未漂移，才可寫入。
     */
    fun isStillActive(
        snapshot: ExportSnapshot?,
        activeExportId: Long,
        currentPhotoId: String?,
        currentSourceKey: String?,
        showOriginal: Boolean,
        currentRecipeDigest: String,
    ): Boolean {
        if (snapshot == null) return false
        if (activeExportId == 0L || snapshot.exportId != activeExportId) return false
        if (currentPhotoId == null || snapshot.photoId != currentPhotoId) return false
        if (currentSourceKey == null || snapshot.sourceKey != currentSourceKey) return false
        val expectedRendition = if (showOriginal) Rendition.ORIGINAL else Rendition.RENDERED
        if (snapshot.rendition != expectedRendition) return false
        if (snapshot.recipeDigest != currentRecipeDigest) return false
        return true
    }
}
