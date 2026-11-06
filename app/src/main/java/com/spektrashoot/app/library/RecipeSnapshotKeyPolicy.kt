package com.spektrashoot.app.library

/**
 * R9.5-C1-S2 — 配方快照鍵值政策（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：`RecipeSnapshotEntity` 舊版以 `primaryKeys = ["recipeId"]` 宣告，
 * 且寫入用 `OnConflictStrategy.REPLACE`。同一配方被 A / B 兩卷使用時，
 * 後寫的列會覆寫前一列的 rollId / capturedAt / recipeJson → 歷史快照失真。
 *
 * 選定方案（最小兼容且不會破壞 C1-S1 並發保證）：
 *  - **一格曝光一筆快照**，主鍵 [snapshotId] 由該次曝光的 `photoId` 推導。
 *    photoId 由單調序號 / UUID 保證全域唯一，即使同一毫秒、同一卷、同一配方
 *    的 8 個併發快門也不會碰撞 → ABORT 寫入不會誤拒合法曝光。
 *  - 跨卷 / 跨幀各自保留自己的 recipeJson，歷史不可被覆寫。
 *  - v2→v3 Migration 用 [legacySnapshotId] 為舊列（v2 PK 只有 recipeId，
 *    沒有 photoId）推導穩定唯一 id，既有資料全數保留。
 *
 * [snapshotId] 與 [legacySnapshotId] 刻意分離：production 走前者，
 * Migration 走後者，兩者命名空間不重疊（`snap_photo_` vs `snap_legacy_`）。
 */
object RecipeSnapshotKeyPolicy {

    /** Production：一格曝光一筆快照，以全域唯一 photoId 為鍵。 */
    fun snapshotId(photoId: String): String = "snap_photo_$photoId"

    /**
     * Migration only：v2 舊列沒有 photoId，改由 (recipeId, rollId, capturedAt)
     * 推導穩定 id。長度前綴避免分隔符碰撞，SQL 版本見
     * FilmRollDatabase.MIGRATION_2_3（兩者格式必須一致）。
     */
    fun legacySnapshotId(recipeId: String, rollId: String?, capturedAt: Long): String {
        val safeRoll = rollId ?: "unassigned"
        return "snap_legacy_${recipeId.length}_${recipeId}_" +
            "${safeRoll.length}_${safeRoll}_$capturedAt"
    }

    /** v2 舊列 → v3 新列（recipeJson 由 Migration 以舊表資料覆寫）。 */
    fun fromLegacy(
        recipeId: String,
        rollId: String?,
        capturedAt: Long,
        recipeJson: String = ""
    ): RecipeSnapshotEntity =
        RecipeSnapshotEntity(
            snapshotId = legacySnapshotId(recipeId, rollId, capturedAt),
            recipeId = recipeId,
            rollId = rollId,
            recipeJson = recipeJson,
            capturedAt = capturedAt
        )
}
