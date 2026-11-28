package com.spektrashoot.app.camera

/**
 * R9.8-C3-05 — RAW/DNG 快門失敗後，對外該說什麼、該留下什麼。
 *
 * ## 為什麼要抽出來
 *
 * 這段判斷原本長在 `CameraManager.captureRawDng` 裡（第 1204–1253 行），
 * 混在 handler post、preview rebind、logState 之間。那是 Android 執行期
 * 程式碼，JVM 測試碰不到，於是「失敗時該不該刪檔」「失敗時該不該宣稱
 * 手動值已套用」這些**會影響使用者判斷**的規則從來沒被測過。
 *
 * 抽成純函式後，這三條規則可以各自斷言：
 *
 *  1. 失敗不得留下半成品檔。相簿裡多一張 0 byte 或截斷的 DNG，使用者
 *     會以為拍成功了，直到回家打開才發現打不開。
 *  2. 失敗不得宣稱手動值已套用。`applied=false` 是唯一的誠實答案。
 *  3. 失敗必須帶可顯示的原因，不能只回一個空字串。
 *
 * ## 為什麼不直接把 `DngCaptureOutcome` 傳進來
 *
 * `DngCaptureOutcome.Success` 帶 `File`，而 `File` 需要真的碰檔案系統。
 * 這裡只收「已經量測完的事實」：檔案在不在、大小多少、probe 結論、
 * 手動結論字串。判斷本身不需要 I/O，所以測試不需要建暫存檔。
 */
object ManualCaptureResultPolicy {

    /**
     * 一次 RAW 快門的原始事實。全部由呼叫端量測後填入，這裡不做 I/O。
     */
    data class Facts(
        /** 引擎是否回報成功（`DngCaptureOutcome.Success`）。 */
        val engineReportedSuccess: Boolean,
        /** 產物檔是否存在。失敗路徑可能根本沒建檔。 */
        val fileExists: Boolean,
        /** 產物檔大小；檔案不存在時應為 0。 */
        val fileLengthBytes: Long,
        /** `DngCaptureSession` 從 CaptureResult 讀到的手動結論。 */
        val manualControlNote: String,
        /** 引擎回報的失敗原因；成功時為 null。 */
        val engineFailureReason: String? = null,
        /** `RawInputModule.probe` 的結論；未執行時為 null。 */
        val rawProbeVerdict: RawProbeVerdict? = null,
        /** R9.8-C3-02：逐項結論；沒有手動要求時為 null。 */
        val perControl: ManualControlVerdicts.PerControl? = null
    )

    /** `RawInputModule.ProbeResult` 的純 Kotlin 投影。 */
    enum class RawProbeVerdict {
        VALID_DNG,
        NOT_DNG,
        UNREADABLE
    }

    /**
     * 對外的結論。
     *
     * @param deliverFile 是否把檔案交給呼叫端（false 時呼叫端必須刪檔）
     * @param deleteOutput 是否刪除產物檔
     * @param manualOutcome 要回報給 UI 的手動結論
     * @param errorMessage 失敗時要顯示的原因；成功時為 null
     * @param userMessage 成功時要顯示的訊息
     */
    data class Verdict(
        val deliverFile: Boolean,
        val deleteOutput: Boolean,
        val manualOutcome: ManualCaptureOutcome,
        val errorMessage: String? = null,
        val userMessage: String? = null
    )

    /** 失敗時對使用者的固定說明後綴，提醒這條路徑尚未在真機驗證。 */
    const val DEVICE_PENDING_SUFFIX = "DEVICE_PENDING"

    /**
     * 判斷這次快門的結論。
     *
     * 注意「probe 說不是 DNG」與「引擎說失敗」是**不同**的事：前者是
     * 解析器對 DNG IFD 的裝置端差異，檔案的位元組仍是 RAW_SENSOR 產物，
     * 依 `CameraManager` 既有註解仍應交付；後者代表檔案根本沒寫成。
     * 把兩者混為一談會讓一張能開的 DNG 被當成失敗丟掉。
     */
    fun decide(facts: Facts): Verdict {
        // ── 失敗：引擎沒成功，或檔案不存在／長度為 0 ──
        val failed = !facts.engineReportedSuccess ||
            !facts.fileExists ||
            facts.fileLengthBytes <= 0L

        if (failed) {
            val reason = facts.engineFailureReason?.takeIf { it.isNotBlank() }
                ?: when {
                    !facts.fileExists -> "OUTPUT_FILE_MISSING"
                    facts.fileLengthBytes <= 0L -> "OUTPUT_FILE_EMPTY"
                    else -> "UNKNOWN_FAILURE"
                }
            return Verdict(
                deliverFile = false,
                // 只有真的存在才需要刪；對不存在的檔案呼叫 delete() 會回 false，
                // 但呼叫端若把 false 當成「刪除失敗」就會誤報第二個錯誤。
                deleteOutput = facts.fileExists,
                manualOutcome = ManualCaptureOutcome(
                    applied = false,
                    note = facts.manualControlNote,
                    failureReason = "RAW_CAPTURE_FAILED: $reason / $DEVICE_PENDING_SUFFIX",
                    perControl = facts.perControl
                ),
                errorMessage = "RAW_CAPTURE_FAILED: $reason / $DEVICE_PENDING_SUFFIX"
            )
        }

        // ── 成功：交付檔案，但 probe 結論只記錄不否決 ──
        val probeNote = when (facts.rawProbeVerdict) {
            RawProbeVerdict.VALID_DNG -> "probe=valid"
            RawProbeVerdict.NOT_DNG -> "probe=not-dng(仍交付 RAW_SENSOR 產物)"
            RawProbeVerdict.UNREADABLE -> "probe=unreadable(仍交付 RAW_SENSOR 產物)"
            null -> "probe=skipped"
        }

        return Verdict(
            deliverFile = true,
            deleteOutput = false,
            manualOutcome = ManualCaptureOutcome(
                applied = true,
                note = facts.manualControlNote,
                failureReason = null,
                perControl = facts.perControl
            ),
            userMessage = "RAW_SENSOR → DNG 成功 ($probeNote)"
        )
    }
}
