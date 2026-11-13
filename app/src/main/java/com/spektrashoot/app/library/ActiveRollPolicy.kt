package com.spektrashoot.app.library

/**
 * R9.5-C1-S2 / F-02 / F-04 — 拍攝卷擁有權的純政策（無 Android 依賴，可 JVM 測）。
 *
 * 稽核 F-02：`openRoll(rollId)` 是「讀取詳細資料」，卻無條件把 activeRollId
 * 改成正在看的卷；`FilmRollScreen.LaunchedEffect(rollId)` 每次進 Roll Detail
 * 就觸發 → 拍 A 卷時點進 B 卷看照片，返回相機後全部記到 B 卷。
 *
 * 稽核 F-04：`recordPhoto(photo)`（單張匯入／轉卷入口）不帶 rollId，
 * `ensureActiveRoll()` 用 `getActiveRolls().firstOrNull()`（ORDER BY createdAt
 * DESC）隱性選「最新建立的卷」，與快門路徑 honor activeRollId 的語意不一致。
 *
 * 本政策把兩個概念嚴格分離：
 *  - [Ownership.captureRollId]：唯一決定「快門／匯入寫入哪一卷」，
 *    只能由 [onSelectForCapture]（明確使用者動作）或 restore 改變；
 *  - [Ownership.viewingRollId]：單純瀏覽，[onViewRoll] 只改這個欄位。
 *
 * 並且：**沒有明確 rollId 時一律回 null（拒絕猜測）**，不允許
 * `firstOrNull()` 造成靜默錯卷。重啟還原也只接受 persist 的那一卷，
 * 且必須仍是「可曝光且未滿」，否則回 null 讓上層誠實降回 SingleShot。
 */
object ActiveRollPolicy {

    const val MODE_SINGLE = "single"
    const val MODE_ROLL = "roll"

    /** 判斷選卷所需的卷狀態（刻意與完整 Entity 解耦，便於 JVM 測）。 */
    data class RollState(val rollId: String, val status: String, val remainingCount: Int)

    data class Ownership(
        val captureRollId: String?,
        val viewingRollId: String?,
        val mode: String
    )

    /** 卷是否可被明確設為拍攝中卷：必須是 active 狀態且尚有剩餘格數。 */
    fun isSelectable(roll: RollState): Boolean =
        FilmRollStatus.isActive(roll.status) && roll.remainingCount > 0

    /**
     * 瀏覽卷（Roll Detail / Contact Sheet / Gallery）：純讀語意，
     * **只改 viewingRollId，絕不碰 captureRollId**。
     */
    fun onViewRoll(state: Ownership, rollId: String): Ownership =
        state.copy(viewingRollId = rollId)

    /**
     * 明確「設為拍攝中卷」：唯一允許改 captureRollId 的使用者動作。
     * 同時把 viewingRollId 帶到該卷，讓 UI 一致。
     */
    fun onSelectForCapture(state: Ownership, rollId: String): Ownership =
        state.copy(captureRollId = rollId, viewingRollId = rollId)

    /** 關閉卷畫面回到相機：只清瀏覽態，保留拍攝卷（F-02 修復關鍵）。 */
    fun onCloseRollScreens(state: Ownership): Ownership =
        state.copy(viewingRollId = null)

    /**
     * 解析「這次曝光／匯入要寫入哪一卷」。
     * - SingleShot 模式：null（與卷隔離，R9.1 P0-01）。
     * - 無明確 captureRollId：null（拒絕自動挑選另一卷）。
     * - 明確 id 但對應卷不存在 / 已滿 / 不可曝光：null（不靜默換卷）。
     */
    fun resolveCaptureRollId(state: Ownership, rolls: List<RollState>): String? {
        if (state.mode != MODE_ROLL) return null
        val id = state.captureRollId ?: return null
        val roll = rolls.firstOrNull { it.rollId == id } ?: return null
        return if (isSelectable(roll)) id else null
    }

    fun shouldJoinRollOnCapture(state: Ownership): Boolean = state.mode == MODE_ROLL

    /**
     * 跨卷匯入／單張轉卷：必須帶明確目標卷。
     * 沒有就回 null（不得退而加入 activeRollId，避免 F-04 語意不一致）。
     */
    fun resolveImportRollId(
        explicitRollId: String?,
        activeRollId: String?,
        rolls: List<RollState>
    ): String? {
        val id = explicitRollId ?: return null
        val roll = rolls.firstOrNull { it.rollId == id } ?: return null
        return if (isSelectable(roll)) id else null
    }

    /**
     * 重啟還原：只接受 persist 的那一卷，且該卷仍須可曝光。
     * 卷已滿 / 不存在 / 已封存 → 回 null（上層誠實降回 SingleShot），
     * **不自動挑選另一卷**（避免靜默錯卷）。
     */
    fun restoreCaptureRoll(persistedRollId: String?, rolls: List<RollState>): String? {
        val id = persistedRollId?.takeIf { it.isNotBlank() } ?: return null
        val roll = rolls.firstOrNull { it.rollId == id } ?: return null
        return if (isSelectable(roll)) id else null
    }
}
