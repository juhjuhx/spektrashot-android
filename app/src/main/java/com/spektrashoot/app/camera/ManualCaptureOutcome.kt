package com.spektrashoot.app.camera

/**
 * R9.8-C3-04 — 一次帶手動要求的快門，事後誠實的結論。
 *
 * 這個型別存在的理由是把三件常被混為一談的事分開：
 *
 *  - **applied**：檔案有沒有真的寫出來。這是「這次快門成不成功」。
 *  - **note**：`DngCaptureSession` 從 `CaptureResult` 讀到的實測結論，
 *    形如 `manual=confirmed` / `manual=inconclusive(HAL 不回報)`
 *    / `manual=auto`。
 *  - **failureReason**：失敗時的原因。
 *
 * `applied == true` 但 `note == "manual=inconclusive(...)"` 是完全合法的
 * 組合 —— 照片拍成了，但我們無法證實硬體接受了手動值。UI 必須能表達
 * 這個狀態，否則只剩「成功」與「失敗」兩種謊話可說。
 */
data class ManualCaptureOutcome(
    val applied: Boolean,
    val note: String,
    val failureReason: String? = null,
    /**
     * R9.8-C3-02 (V13)：逐項結論。null 代表呼叫端沒有提供（舊路徑）。
     *
     * 有了它之後，UI 才知道「曝光成功、對焦失敗」——只靠 [note] 這個
     * 單一字串無法區分，而區分正是使用者要不要去調 ISO 的依據。
     */
    val perControl: ManualControlVerdicts.PerControl? = null
) {
    /** 硬體實測確認手動值已生效。 */
    val isConfirmed: Boolean get() = applied && note == "manual=confirmed"

    /** 拍成了，但無法證實手動值生效（HAL 不回報）。 */
    val isInconclusive: Boolean get() = applied && note.startsWith("manual=inconclusive")

    /** 曝光這一項的結論；沒有逐項資訊時回 null。 */
    val exposureVerdict: ManualControlVerdicts.ControlVerdict?
        get() = perControl?.exposure

    /** 對焦這一項的結論；沒有逐項資訊時回 null。 */
    val focusVerdict: ManualControlVerdicts.ControlVerdict?
        get() = perControl?.focus

    /** 曝光有沒有被證實。逐項資訊存在時以它為準。 */
    val isExposureConfirmed: Boolean
        get() = exposureVerdict?.isConfirmed ?: isConfirmed

    /** 對焦有沒有被證實。 */
    val isFocusConfirmed: Boolean
        get() = focusVerdict?.isConfirmed ?: false

    /** 有要求對焦但沒做到 —— 這是 MF-only 快門不得被誤報成曝光失敗的依據。 */
    val isFocusFailure: Boolean
        get() = focusVerdict?.isFailure ?: false

    /** 有要求曝光但沒做到。 */
    val isExposureFailure: Boolean
        get() = exposureVerdict?.isFailure ?: false
}
