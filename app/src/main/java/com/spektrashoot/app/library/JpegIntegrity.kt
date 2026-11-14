package com.spektrashoot.app.library

/**
 * R97-P1-02 — JPEG 內容完整性。
 *
 * 缺陷背景：匯出成品的驗證只讀檔頭三個位元組（FF D8 FF）。這擋得住「這根本
 * 不是 JPEG」，卻擋不住**截斷**。寫入途中斷電、磁碟滿、process 被殺，都會留下
 * 一個開頭正確、內容殘缺的檔案。它通過魔數檢查，於是被計入「已匯出」，使用者
 * 開啟時看到灰畫面或半張圖 —— 而且因為系統認為它已完成，永遠不會重試。
 *
 * JPEG 的結束標記是 FF D9（EOI）。合法的 JPEG 必須同時具備 SOI（FF D8）與
 * EOI；缺 EOI 就是截斷。
 *
 * 為什麼不直接解碼：`BitmapFactory` 屬於 android.graphics，JVM 單元測試無法
 * 使用；而且對每次「這一格匯出了嗎」的查詢做全檔解碼太貴。結構檢查只讀檔頭
 * 與檔尾各數個位元組，成本固定，可以放進熱路徑。
 *
 * 這不是完整的 JPEG 解析器：它不做熵編碼解碼，也不驗證每個段長度。它的職責
 * 是「明確排除不可能的完整檔案」，而不是「證明圖片一定能顯示」。
 */
object JpegIntegrity {

    /** 驗證結果。每個值都對應一種呼叫端可以明確處理的情況。 */
    enum class Verdict {
        /** SOI 與 EOI 都在，結構上完整。 */
        VALID,
        /** 檔案太短，連 SOI 都不完整。 */
        TOO_SHORT,
        /** 開頭不是 JPEG。 */
        NOT_JPEG,
        /** 開頭是 JPEG 但缺少 EOI —— 寫入被中斷。 */
        TRUNCATED
    }

    /** SOI 之後至少要有 3 個位元組，才有機會容納任何段或 EOI。 */
    private const val MIN_SIZE = 3

    /**
     * 以完整內容驗證。
     *
     * 適合已知全部位元組的場合（測試、小檔案）。大檔請用
     * [validateHeaderAndTail] 只讀頭尾。
     */
    fun validate(bytes: ByteArray): Verdict {
        if (bytes.size < MIN_SIZE) return Verdict.TOO_SHORT
        if (!hasStartOfImage(bytes)) return Verdict.NOT_JPEG
        // EOI 必須在結尾（允許尾隨補位元組，見 hasEndOfImage 的尾段掃描）。
        return if (hasEndOfImage(bytes)) Verdict.VALID else Verdict.TRUNCATED
    }

    /**
     * 以檔頭與檔尾兩段緩衝驗證，不需要把整個檔案讀進記憶體。
     *
     * @param header 檔案開頭至少 3 bytes。
     * @param tail   檔案結尾一段（建議 4KB 以上，足以涵蓋尾隨補位元組）。
     */
    fun validateHeaderAndTail(header: ByteArray, tail: ByteArray, totalLength: Long): Verdict {
        if (totalLength < MIN_SIZE.toLong()) return Verdict.TOO_SHORT
        if (!hasStartOfImage(header)) return Verdict.NOT_JPEG
        return if (hasEndOfImage(tail)) Verdict.VALID else Verdict.TRUNCATED
    }

    /** 開頭是否為 JPEG SOI（FF D8 FF）。 */
    fun hasStartOfImage(header: ByteArray): Boolean {
        if (header.size < 3) return false
        return header[0] == 0xFF.toByte() &&
            header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
    }

    /**
     * 尾段緩衝中是否含 EOI（FF D9）。
     *
     * 不要求剛好落在最後兩個位元組：有些編碼器會在 EOI 之後補位元組，
     * 而尾段緩衝也可能從段中間開始。只要尾段裡出現 FF D9，就足以證明
     * 寫入走到了檔案結尾。
     */
    fun hasEndOfImage(tail: ByteArray): Boolean {
        if (tail.size < 2) return false
        for (i in 0 until tail.size - 1) {
            if (tail[i] == 0xFF.toByte() && tail[i + 1] == 0xD9.toByte()) return true
        }
        return false
    }

    /** 只有結構完整的成品可以直接重用。 */
    fun isReusable(verdict: Verdict): Boolean = verdict == Verdict.VALID
}
