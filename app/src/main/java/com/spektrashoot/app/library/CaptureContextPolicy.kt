package com.spektrashoot.app.library

/**
 * F-21-02 — 不可變 Capture Context（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：快門路徑在 `rollScope.launch { }` 裡讀取可變 `activeRollId`；
 * 協程啟動後到 Durable Save / Frame Commit 之間使用者切卷，該張曝光會被
 * 寫到新卷（時間點不一致）。
 *
 * 修復：快門動作開始當下把 (rollId, photoId, recipeSignature, cameraId,
 * lensId) 凍結成不可變 [Context]；Capture / Durable Save / Frame Commit
 * 全部使用同一 context。提交前以 [commitDecision] 重新驗證**原目標卷**：
 * 已滿 / 不可寫 / 不存在 → 明確拒絕並保留原圖（可恢復、可重新關聯），
 * 絕不自動改寫到新卷。
 */
object CaptureContextPolicy {

    data class Context(
        val rollId: String,
        val photoId: String,
        val recipeSignature: String,
        val cameraId: String?,
        val lensId: String?
    )

    data class RollState(val rollId: String, val status: String, val remainingCount: Int)

    data class Decision(
        val allowed: Boolean,
        val rollId: String,
        val reason: String? = null,
        val preserveOriginal: Boolean = false
    )

    /** 在快門動作開始當下呼叫；回傳的 Context 之後不可再被任何 UI 狀態改變。 */
    fun freeze(
        rollId: String,
        photoId: String,
        recipeSignature: String,
        cameraId: String?,
        lensId: String?
    ): Context = Context(rollId, photoId, recipeSignature, cameraId, lensId)

    fun targetRoll(context: Context): String = context.rollId

    /**
     * Frame Commit 前的閘門：只檢查**凍結的原目標卷**。
     * 即使 live activeRollId 已變成別的卷，也完全不參考它。
     */
    fun commitDecision(context: Context, rolls: Map<String, RollState>): Decision {
        val roll = rolls[context.rollId]
            ?: return Decision(
                allowed = false, rollId = context.rollId,
                reason = "TARGET_ROLL_NOT_FOUND", preserveOriginal = true
            )
        val exposable = FilmRollStatus.isActive(roll.status) && roll.remainingCount > 0
        return if (exposable) {
            Decision(allowed = true, rollId = context.rollId)
        } else {
            Decision(
                allowed = false, rollId = context.rollId,
                reason = "TARGET_ROLL_FULL_OR_NOT_EXPOSABLE", preserveOriginal = true
            )
        }
    }
}
