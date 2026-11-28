package com.spektrashoot.app.library

/**
 * R9.5-C1-S2 / B-03 — 配方快照鍵值政策（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：`RecipeSnapshotEntity` 舊版以 `primaryKeys = ["recipeId"]` 宣告，
 * 且寫入用 `OnConflictStrategy.REPLACE` → 同一配方跨卷／跨幀使用時歷史被覆寫。
 *
 * 選定方案：一格曝光一筆快照，主鍵 [snapshotId] 由全域唯一 photoId 推導
 * （[snapshotId]）；v2→v3 Migration 用 [legacySnapshotId] 為舊列推導穩定 id。
 * 兩個命名空間 `snap_photo_` / `snap_legacy_` 不重疊。
 *
 * **B-03 Unicode 修正**：舊版 [legacySnapshotId] 用 Kotlin `String.length`
 * （UTF-16 code units）產生長度前綴，但 MIGRATION_2_3 的 SQL 用
 * `LENGTH()`（Unicode code points）。對含 emoji / surrogate pair 的 ID
 * （例：`卷B📷` → SQL 3、Kotlin 4）兩者不一致 → 升級後 DB 的
 * snapshotId 與 Kotlin 預期不同，後續查詢／比對錯位。
 *
 * 修復：統一為「Unicode code point 數」這個 SQLite `LENGTH(TEXT)` 的定義。
 * Kotlin 以 [sqliteLength]（= [String.codePointCount]）計算；SQL 維持
 * `LENGTH(...)`。對所有合法 ID（ASCII / 繁中 / 日文 / emoji / 混合 / null
 * rollId）兩者逐字一致。命名空間前綴 `snap_legacy_` 不變；只有含 non-BMP
 * 字元的 ID 其長度數字會從「錯誤的 UTF-16 值」變成「正確的 code point 值」，
 * 這正是被修正的缺陷本身（v3 未發布、無已部署資料需回溯相容）。
 *
 * 合法 ID 約束：不含 U+0000（SQLite `LENGTH` 會在第一個 NUL 截斷）。
 * [isLegalId] 供上層拒絕非法 ID，避免跨語言定義再次分歧。
 */
object RecipeSnapshotKeyPolicy {

    /** Production：一格曝光一筆快照，以全域唯一 photoId 為鍵。 */
    fun snapshotId(photoId: String): String = "snap_photo_$photoId"

    /**
     * 與 SQLite `LENGTH(TEXT)` 完全相同的長度定義：Unicode code point 數。
     * （Kotlin `.length` 是 UTF-16 code unit 數，對 emoji 會多算。）
     */
    fun sqliteLength(s: String): Int = s.codePointCount(0, s.length)

    /** SQLite LENGTH(TEXT) 遇 U+0000 會截斷；合法 ID 不得含 NUL。 */
    fun isLegalId(s: String?): Boolean = s == null || !s.contains('\u0000')

    /**
     * Migration only：v2 舊列沒有 photoId，由 (recipeId, rollId, capturedAt)
     * 推導穩定 id。長度前綴用 [sqliteLength]，與 SQL `LENGTH()` 一致。
     * SQL 版本見 FilmRollDatabase.MIGRATION_2_3。
     */
    fun legacySnapshotId(recipeId: String, rollId: String?, capturedAt: Long): String {
        require(isLegalId(recipeId) && isLegalId(rollId)) {
            "IDs must not contain U+0000 (SQLite LENGTH truncation)"
        }
        val safeRoll = rollId ?: "unassigned"
        return "snap_legacy_${sqliteLength(recipeId)}_${recipeId}_" +
            "${sqliteLength(safeRoll)}_${safeRoll}_$capturedAt"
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
