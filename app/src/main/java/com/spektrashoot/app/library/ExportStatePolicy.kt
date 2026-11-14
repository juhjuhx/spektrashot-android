package com.spektrashoot.app.library

/**
 * R97-C03 — 匯出狀態政策（純 Kotlin，無 Android 依賴）。
 *
 * 歷史缺陷：exportRoll 曾把匯出結果寫回 `photos.renderStatus = "exported"`，
 * 並且用**匯出路徑覆寫 `processedAssetUri`**。兩個後果都很嚴重：
 *
 *  1. `renderStatus` 是「顯影狀態」，由 [DevelopmentStatusPolicy] 擁有。
 *     寫成 "exported" 後 `isTerminalDeveloped()` 回傳 false，於是
 *     BatchDevelopmentCoordinator 會把已顯影的格當成待處理而**重跑**，
 *     覆寫使用者的成片；recoverRoll 的 `renderStatus == "developed"` 過濾
 *     也再看不到這些格。
 *  2. `processedAssetUri` 是指向「顯影成片」的唯一指標。被匯出路徑覆寫後，
 *     原始成片位置永久遺失，等於資料損毀。
 *
 * 正確模型：匯出是**檔案層級**的操作，不是顯影狀態。匯出路徑是確定性的
 * （`<rollId>_frame_<n>.jpg`），所以「檔案是否存在且非空」就是匯出真相；
 * 資料庫不需要、也不應該記錄匯出狀態。
 */
object ExportStatePolicy {

    /** 匯出狀態：本次成功寫出成品。 */
    const val STATUS_EXPORTED = "exported"

    /** 匯出狀態：成品早已存在，本次未覆寫（原圖與既有成片皆不動）。 */
    const val STATUS_ALREADY_EXPORTED = "already_exported"

    /** 匯出狀態：來源缺失或寫入失敗，本次沒有產出。 */
    const val STATUS_FAILED = "failed"

    /**
     * 該格是否可匯出。
     *
     * 必須用 [DevelopmentStatusPolicy.isTerminalDeveloped]，讓降級輸出
     * （`developed_fast`）也算已完成；否則 FAST 成片永遠匯不出去。
     */
    fun isExportEligible(renderStatus: String?): Boolean =
        DevelopmentStatusPolicy.isTerminalDeveloped(renderStatus)

    /** 匯出成品的確定性檔名。 */
    fun exportFileName(rollId: String, frameNumber: Int): String =
        "${rollId}_frame_${frameNumber}.jpg"

    /** 匯出 sidecar 的確定性檔名。 */
    fun sidecarFileName(rollId: String, frameNumber: Int): String =
        "${rollId}_frame_${frameNumber}.json"

    /**
     * 匯出暫存檔的確定性檔名。
     *
     * R97-C04：process death 可能停在「已寫 .partial、尚未 rename」的中間狀態。
     * .partial 永遠不是成片，重跑時必須清掉，否則每次中斷都堆積垃圾。
     */
    fun partialFileName(rollId: String, frameNumber: Int): String =
        exportFileName(rollId, frameNumber) + ".partial"

    /**
     * 由磁碟事實判定匯出狀態。
     *
     * @param fileExists 最終檔是否存在。
     * @param fileLength 最終檔位元組數。
     * @param writtenByThisRun 本次呼叫是否真的寫出了檔案。
     */
    fun resolveStatus(
        fileExists: Boolean,
        fileLength: Long,
        writtenByThisRun: Boolean
    ): String = when {
        writtenByThisRun -> STATUS_EXPORTED
        fileExists && fileLength > 0L -> STATUS_ALREADY_EXPORTED
        else -> STATUS_FAILED
    }

    /**
     * 匯出是否已完成（整卷 recoverRoll 的判定）。
     *
     * 只看成品是否存在且非空 —— 不讀 renderStatus，因為匯出不是顯影狀態。
     */
    fun isExportComplete(fileExists: Boolean, fileLength: Long): Boolean =
        fileExists && fileLength > 0L
}
