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
    val failureReason: String? = null
) {
    /** 硬體實測確認手動值已生效。 */
    val isConfirmed: Boolean get() = applied && note == "manual=confirmed"

    /** 拍成了，但無法證實手動值生效（HAL 不回報）。 */
    val isInconclusive: Boolean get() = applied && note.startsWith("manual=inconclusive")
}
