package com.spektrashoot.app.library

/**
 * R8.2 / M1 — Batch Development 狀態真相表（純 Kotlin，無 Android 依賴）。
 *
 * 抽出來的目的是讓「單格結果」與「整卷結果」的判定可以在 JVM 單元測試驗證，
 * 而不是散落在 CoroutineWorker 的分支裡、只能靠實機觀察。
 *
 * 歷史教訓（R8-F16）：早期版本即使整卷都走 FAST 回退，仍把每格標成
 * `"developed"`、整卷標成 `DEVELOPED`，沒有持久化任何「其實不是 SPECTRAL_FULL」
 * 的證據。这等於對使用者宣稱了並未達到的輸出品質。
 */
object DevelopmentStatusPolicy {

    /** 單格 renderStatus：完整光譜輸出成功。 */
    const val FRAME_DEVELOPED = "developed"

    /**
     * 單格 renderStatus：輸出成功但實際引擎/層級降級（要求 SPECTRAL，
     * 實際拿到 FAST 或非 SPECTRAL_FULL）。仍是可用的成片，但**不是**完整光譜輸出。
     * 持久化這個差異，重新載入整卷時才不會說謊。
     */
    const val FRAME_DEVELOPED_FAST = "developed_fast"

    const val FRAME_DEVELOPING = "developing"
    const val FRAME_FAILED = "failed"
    const val FRAME_PENDING = "pending"

    /**
     * 是否為「已完成、重跑時不應再處理」的單格狀態。
     *
     * 關鍵：Process-death 恢復時必須把 FRAME_DEVELOPED_FAST 也算已完成，
     * 否則會把已產出的 FAST 成片當成 pending 重跑，覆蓋使用者的檔案。
     */
    fun isTerminalDeveloped(renderStatus: String?): Boolean =
        renderStatus == FRAME_DEVELOPED || renderStatus == FRAME_DEVELOPED_FAST

    /**
     * 由「要求的引擎」與「實際結果」決定單格 renderStatus。
     *
     * @param success       該格是否成功產出可解碼的成片。
     * @param spectralRequested 配方是否要求 SPECTRAL。
     * @param actuallySpectralFull 實際是否為 SPECTRAL + SPECTRAL_FULL。
     */
    fun frameRenderStatus(
        success: Boolean,
        spectralRequested: Boolean,
        actuallySpectralFull: Boolean
    ): String = when {
        !success -> FRAME_FAILED
        spectralRequested && !actuallySpectralFull -> FRAME_DEVELOPED_FAST
        else -> FRAME_DEVELOPED
    }

    /**
     * 整卷狀態判定（不捏造成功）。
     *
     * @param totalFrames       整卷總格數。
     * @param alreadyDone       進入本次 worker 前已完成的格數。
     * @param newlySucceeded    本次新成功的格數。
     * @param newlyFailed       本次新失敗的格數。
     * @param anyFastFallback   本次是否至少一格降級為 FAST。
     */
    fun rollStatus(
        totalFrames: Int,
        alreadyDone: Int,
        newlySucceeded: Int,
        newlyFailed: Int,
        anyFastFallback: Boolean
    ): String {
        val succeededTotal = alreadyDone + newlySucceeded
        return when {
            // 全數完成且沒有任何降級 → 真正的完整顯影
            newlyFailed == 0 && succeededTotal >= totalFrames && !anyFastFallback ->
                FilmRollStatus.DEVELOPED
            // 全數完成但有降級 → 可用，但不宣稱完整光譜品質
            newlyFailed == 0 && succeededTotal >= totalFrames && anyFastFallback ->
                FilmRollStatus.DEVELOPED
            // 部分成功（含部分失敗 / 部分待處理）
            succeededTotal > 0 -> FilmRollStatus.PARTIALLY_DEVELOPED
            // 一格都沒成功
            else -> FilmRollStatus.ERROR
        }
    }

    /** WorkManager 輸出/progress 的 state 字串（UI 據此顯示）。 */
    fun finalWorkState(rollStatus: String): String = when (rollStatus) {
        FilmRollStatus.DEVELOPED -> "completed"
        FilmRollStatus.PARTIALLY_DEVELOPED -> "partially_completed"
        else -> "failed"
    }

    /** 該 rollStatus 是否應以 Result.success 結束（PARTIALLY 也算成功結束，讓進度能收斂）。 */
    fun isSuccessOutcome(rollStatus: String): Boolean =
        rollStatus != FilmRollStatus.ERROR
}
