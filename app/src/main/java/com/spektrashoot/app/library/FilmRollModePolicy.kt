package com.spektrashoot.app.library

/**
 * R9.1 / P0-01 — 拍攝模式與底片卷恢復的純政策（無 Android 依賴，可 JVM 測）。
 *
 * 實機回報的缺陷：`switchCaptureMode()` 零 UI 呼叫者、`captureMode` 每次
 * 重開 App 重置 SingleShot、`createRoll` 容量寫死 36、SingleShot 錯把照片
 * 加入作用中底片卷。這些決策集中在此，ViewModel 只需讀政策 + 存 SharedPreferences。
 *
 * 誠實原則：重啟時若紀錄的卷已不存在／已完成／已滿，一律降回 SingleShot
 * 並給出原因，不假裝仍在底片卷模式；135/120 容量來自 [FilmRollPresetCatalogue]。
 */
object FilmRollModePolicy {

    const val PREF_CAPTURE_MODE = "capture_mode"
    const val PREF_ACTIVE_ROLL_ID = "active_roll_id"

    const val MODE_SINGLE = "single"
    const val MODE_ROLL = "roll"

    /** 重啟恢復結果。fellBackToSingle + reason 供 UI/Log 顯示誠實原因。 */
    data class Restore(
        val mode: String,
        val activeRollId: String?,
        val fellBackToSingle: Boolean,
        val reason: String? = null
    )

    /**
     * 從 SharedPreferences 讀出的原始字串還原模式。
     * [activeRollExists] 由呼叫端以 Room 裡「狀態可拍攝且剩餘 > 0」的卷判斷。
     */
    fun restore(
        rawMode: String?,
        rawRollId: String?,
        activeRollExists: Boolean
    ): Restore = when (rawMode) {
        MODE_ROLL -> when {
            rawRollId.isNullOrBlank() ->
                Restore(MODE_SINGLE, null, true, "MISSING_ACTIVE_ROLL_ID")
            !activeRollExists ->
                Restore(MODE_SINGLE, rawRollId, true, "ACTIVE_ROLL_NOT_EXPOSABLE")
            else -> Restore(MODE_ROLL, rawRollId, false)
        }
        MODE_SINGLE, null -> Restore(MODE_SINGLE, null, false)
        else -> Restore(MODE_SINGLE, null, false, "UNKNOWN_MODE:$rawMode")
    }

    /** 135 36 格與 120 6×6 12 格為第一層可選；其餘 7 個預設仍保留給進階使用。 */
    fun selectablePresets(): List<FilmRollPreset> = FilmRollPresetCatalogue.all

    /** 未知 id 一律退回標準 135 36，不靜默建立容量不符的卷。 */
    fun resolvePreset(id: String?): FilmRollPreset =
        if (id.isNullOrBlank()) FilmRollPresetCatalogue.defaultFor("35mm")
        else FilmRollPresetCatalogue.byId(id) ?: FilmRollPresetCatalogue.defaultFor("35mm")

    /** 只有底片卷模式的快門才把照片寫入 Frame；SingleShot 必須與卷隔離。 */
    fun shouldJoinRollOnCapture(mode: String): Boolean = mode == MODE_ROLL

    /** 卷「可繼續拍攝」：狀態為 active 且尚有剩餘格數；null 狀態視為不可。 */
    fun canResume(status: String?, remaining: Int): Boolean =
        status != null && remaining > 0 && FilmRollStatus.isActive(status)

    /** 相機頁的卷資訊列文字；無卷時回 null（UI 就不顯示卷資訊）。 */
    fun rollBanner(name: String?, capacity: Int, exposed: Int, remaining: Int): String? =
        if (name.isNullOrBlank()) null else "$name · $exposed/$capacity 格 · 剩餘 $remaining"
}
