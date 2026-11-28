package com.spektrashoot.app.library

/**
 * R97-OCR-02 / F2：Contact Sheet 要放哪一張圖的判定點。
 *
 * R97-P0-01 修掉了匯出路徑的 fallback（已顯影照片缺 processed 資產時
 * 不再退回 RAW 原圖），但 Contact Sheet 組 frame 時仍是
 * `processedAssetUri ?: originalAssetUri`。
 *
 * 後果：未顯影的幀會以原圖出現在 Contact Sheet 上 —— 若原圖是 JPEG，
 * 使用者看到「完全沒有底片模擬」的畫面卻被排版成這卷的成片；若原圖是
 * DNG，解碼失敗變成空格，看起來像「這格沒拍到」。兩種都與事實不符。
 *
 * Contact Sheet 是整卷的成品目錄，只呈現真正的成片。這裡直接沿用
 * [ExportStatePolicy.exportSourceFor]，讓「什麼算成片」只有一份定義。
 */
object ContactSheetSourceSelection {

    /**
     * 這一幀在 Contact Sheet 上應該用哪個檔案。
     *
     * @return 可用的成片路徑；尚未顯影、缺成片或格式不符時回傳 null，
     *         呼叫端會把它畫成空格（缺片），而不是拿原圖頂替。
     */
    fun sourceUriFor(renderStatus: String?, processedAssetUri: String?): String? =
        ExportStatePolicy.exportSourceFor(renderStatus, processedAssetUri)
}
