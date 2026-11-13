package com.spektrashoot.app.library

/**
 * B-04 / T-01 — 不可變 Capture Context（純 Kotlin，可 JVM 測）。
 *
 * 缺陷（B-04）：快門按下後 CameraX `onSuccess` 才建立 context；
 * `processCapturedFile` 又在 onSuccess 讀取 live `captureMode` / `activeRollId`。
 * 缺陷（T-01 / F-21-06）：Context 只有 `recipeSignature`，完整配方仍在
 * onSuccess 之後由 `val recipe = currentRecipe` 讀取 → 使用者在快門到回呼間
 * 換配方 / 改色調參數，DB 會寫到新配方。
 *
 * 修復：在 **shutter onClick 當下**把
 * (mode, rollId, photoId, recipeSignature, **recipeSnapshotJson**, cameraId,
 * lensId, capturedAtMs) 全部凍結成不可變 [Context]。
 * [recipeSnapshotJson] 是 `FilmRecipe.toJsonString()` 的**不可變 JSON 字串**
 * （不是淺層 copy()：後續 UI 改 live recipe / 曲線控制點不會改到 String）。
 * 同一份 context 一路傳進成功回呼、原圖持久化、Frame Commit 與 Recipe
 * Snapshot 寫入；onSuccess 之後不得再讀 live currentRecipe / captureMode /
 * activeRollId 決定該次曝光資料。
 */
object CaptureContextPolicy {

    enum class Mode { FILM_ROLL, SINGLE_SHOT }

    data class Context(
        val mode: Mode,
        val rollId: String?,
        val photoId: String,
        val recipeSignature: String,
        /** 完整配方的不可變 JSON 快照（FilmRecipe.toJsonString() 於快門當下產生）。 */
        val recipeSnapshotJson: String,
        val cameraId: String?,
        val lensId: String?,
        val capturedAtMs: Long
    ) {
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
        capturedAtMs: Long,
        /** 默认值仅供不关心配方内容的旧测试；production 必传完整 JSON。 */
        recipeSnapshotJson: String = ""
    ): Context = Context(
        mode, rollId, photoId, recipeSignature, recipeSnapshotJson,
        cameraId, lensId, capturedAtMs
    )

    fun targetRoll(context: Context): String? = context.rollId

    /** Frame Commit 前的閘門：只檢查凍結的原目標卷，不參考 live activeRollId。 */
    fun commitDecision(context: Context, rolls: Map<String, RollState>): Decision {
        if (!context.isFilmRoll || context.rollId == null) {
            return Decision(false, context.rollId ?: "", "NOT_FILM_ROLL_CONTEXT", true)
        }
        val roll = rolls[context.rollId]
            ?: return Decision(false, context.rollId, "TARGET_ROLL_NOT_FOUND", true)
        return if (FilmRollStatus.isActive(roll.status) && roll.remainingCount > 0) {
            Decision(allowed = true, rollId = context.rollId)
        } else {
            Decision(false, context.rollId, "TARGET_ROLL_FULL_OR_NOT_EXPOSABLE", true)
        }
    }
}
