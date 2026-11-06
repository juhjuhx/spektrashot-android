package com.spektrashoot.app.library

/**
 * B-04 — 不可變 Capture Context（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：快門按下後，CameraX `onSuccess` 才建立 context；`processCapturedFile`
 * 又在 onSuccess 讀取 live `captureMode` / `activeRollId`。若使用者在快門到
 * onSuccess 之間切卷或切 SingleShot，該張曝光會被寫到錯卷 / 錯走流程。
 *
 * 修復：在 **shutter onClick 當下**（拍照請求發出前）把
 * (captureMode, rollId, photoId, recipeSignature, cameraId, lensId, timestampMs)
 * 全部凍結成不可變 [Context]，並把同一份 context 一路傳進成功回呼與儲存路徑。
 * onSuccess 之後不得再讀 activeRollId / captureMode 決定歸屬。
 *
 * 提交前以 [commitDecision] 只驗證**凍結的原目標卷**：已滿 / 不可寫 / 不存在 →
 * 明確拒絕並保留原圖（見 B-05 Pending Capture），不自動改投其他卷。
 */
object CaptureContextPolicy {

    enum class Mode { FILM_ROLL, SINGLE_SHOT }

    data class Context(
        val mode: Mode,
        val rollId: String?,
        val photoId: String,
        val recipeSignature: String,
        val cameraId: String?,
        val lensId: String?,
        val capturedAtMs: Long
    ) {
        /** 是否屬於底片卷曝光（決定 Frame Commit 與否），凍結後不再改變。 */
        val isFilmRoll: Boolean get() = mode == Mode.FILM_ROLL
    }

    data class RollState(val rollId: String, val status: String, val remainingCount: Int)

    data class Decision(
        val allowed: Boolean,
        val rollId: String,
        val reason: String? = null,
        val preserveOriginal: Boolean = false
    )

    /** 在 shutter onClick 當下呼叫；之後不可再被任何 UI 狀態改變。 */
    fun freeze(
        mode: Mode,
        rollId: String?,
        photoId: String,
        recipeSignature: String,
        cameraId: String?,
        lensId: String?,
        capturedAtMs: Long
    ): Context = Context(mode, rollId, photoId, recipeSignature, cameraId, lensId, capturedAtMs)

    fun targetRoll(context: Context): String? = context.rollId

    /**
     * Frame Commit 前的閘門：只檢查凍結的原目標卷，完全不參考 live activeRollId。
     * 非 FilmRoll context 一律拒絕 Frame Commit（不得錯走 SingleShot 流程）。
     */
    fun commitDecision(context: Context, rolls: Map<String, RollState>): Decision {
        if (!context.isFilmRoll || context.rollId == null) {
            return Decision(
                allowed = false, rollId = context.rollId ?: "",
                reason = "NOT_FILM_ROLL_CONTEXT", preserveOriginal = true
            )
        }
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
