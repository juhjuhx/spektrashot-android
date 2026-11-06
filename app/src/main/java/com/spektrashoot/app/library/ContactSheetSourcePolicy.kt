package com.spektrashoot.app.library

/**
 * F-21-01 — Contact Sheet 來源卷一致性政策（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：`exportContactSheet()` 用 `activeRollId` 決定 rollId，卻用 `currentRoll`
 * （Detail 畫面瀏覽中的卷）決定卷名 / 片幅 → 拍 A、瀏覽 B 時輸出
 * 「B 名稱 + A 照片」。沒有 activeRollId 時連 B 都無法輸出。
 *
 * 修復：API 必須接收明確 [explicitRollId]；卷名、照片、Frame、輸出 Metadata
 * 全部由同一 rollId 從 Repository 讀取，**不依賴 activeRollId /
 * browsingRollId / currentRoll 任一可變 UI 狀態**。缺明確 rollId 或卷不存在
 * 一律拒絕，不靜默退回其他卷。
 */
object ContactSheetSourcePolicy {

    data class RollFacts(
        val rollId: String,
        val rollName: String,
        val filmStock: String,
        val capacity: Int
    )

    data class Source(
        val valid: Boolean,
        val rollId: String?,
        val sheetName: String?,
        val filmLabel: String?,
        val photos: List<PhotoEntity> = emptyList(),
        val reason: String? = null
    )

    fun resolve(
        explicitRollId: String?,
        activeRollId: String?,
        browsingRollId: String?,
        facts: Map<String, RollFacts>,
        photosByRoll: Map<String, List<PhotoEntity>>
    ): Source {
        val id = explicitRollId
            ?: return Source(false, null, null, null, reason = "EXPLICIT_ROLL_ID_REQUIRED")
        val roll = facts[id]
            ?: return Source(false, id, null, null, reason = "ROLL_NOT_FOUND")
        // activeRollId / browsingRollId 刻意完全不用：它們是可變 UI 狀態，
        // 不得影響輸出內容（F-21-01 核心）。
        val photos = (photosByRoll[id] ?: emptyList())
            .filter { it.rollId == id }              // 同卷保證
            .filter { it.frameNumber in 1..roll.capacity }
            .sortedBy { it.frameNumber }
        return Source(
            valid = true,
            rollId = id,
            sheetName = roll.rollName,
            filmLabel = roll.filmStock,
            photos = photos
        )
    }

    /** 輸出 Metadata 與 config 必須使用同一個 resolved roll。 */
    fun metadata(source: Source): Map<String, Any?> = mapOf(
        "rollId" to source.rollId,
        "sheetName" to source.sheetName,
        "filmLabel" to source.filmLabel,
        "photoCount" to source.photos.size
    )
}
