package com.spektrashoot.app.library

import org.json.JSONException
import org.json.JSONObject

/**
 * R97-P0-03 — 匯出成品身份驗證。
 *
 * 缺陷背景：`ExportStatePolicy.isExportComplete(fileExists, fileLength)` 只問
 * 「檔案存在且非空」。但檔名是確定性的（`<rollId>_frame_<n>.jpg`），使用者
 * 完全可能把 `r1_frame_3.jpg` 換成別的圖、或上次寫到一半被中斷。只憑
 * 「存在且非空」就宣告「第 3 格已匯出」，使用者永遠拿不到真正的第 3 格 ——
 * 這是資料正確性問題。
 *
 * 驗證分層（避免每次查詢都重算全檔 SHA）：
 *  - L1 sidecar 可解析 + rollId / frameNumber 相符（便宜，純字串比對）
 *  - L2 sourceAssetUri 相符（來源身份；重新顯影後舊 sidecar 即失效）
 *  - L3 outputByteLength 相符（僅 v2 sidecar 有；v1 略過以保持相容）
 *  - L4 JPEG 魔數（只讀前 3 bytes）
 *
 * 全檔 SHA 只在正式驗收／Recovery 需要時才算，不放進每次查詢。
 */
enum class ExportIdentityVerdict {
    /** 身份、來源、長度、格式全部相符，可直接重用。 */
    VERIFIED,

    /** 成品檔案不存在或為 0 bytes。 */
    FILE_MISSING,

    /** 沒有 sidecar，無法證明身份。不確定 ≠ 已驗證。 */
    SIDECAR_MISSING,

    /** sidecar 存在但不是合法 JSON。 */
    SIDECAR_UNREADABLE,

    /** sidecar 記錄的 rollId 與預期不符 —— 這是別的卷的成片。 */
    ROLL_MISMATCH,

    /** sidecar 記錄的 frameNumber 與預期不符 —— 這是別的格。 */
    FRAME_MISMATCH,

    /** sidecar 記錄的來源與目前成片來源不符 —— 檔案已過期。 */
    SOURCE_MISMATCH,

    /** 實際位元組數與 sidecar 記錄不符 —— 檔案被換掉或寫入不完整。 */
    LENGTH_MISMATCH,

    /** 內容不是 JPEG（魔數不符）—— 可能是別種格式或被截斷。 */
    NOT_JPEG
}

object ExportIdentityPolicy {

    /** JPEG 檔案開頭固定為 FF D8 FF。 */
    private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    /**
     * 判斷這個 sidecar 記錄的成品是否可以當作「這一格已匯出」重用。
     *
     * @param expectedRollId     這一格所屬的卷。
     * @param expectedFrameNumber 這一格的格號。
     * @param expectedSourceUri  目前應使用的成片來源；null 表示呼叫端無法提供，
     *                           此時跳過來源比對（但不代表驗證通過其他層）。
     * @param sidecarJson        sidecar 檔內容；null 表示檔案不存在。
     * @param fileExists         成品檔是否存在。
     * @param fileLength         成品檔位元組數。
     * @param jpegMagicOk        成品檔開頭是否為 JPEG 魔數。
     */
    fun verify(
        expectedRollId: String,
        expectedFrameNumber: Int,
        expectedSourceUri: String?,
        sidecarJson: String?,
        fileExists: Boolean,
        fileLength: Long,
        jpegMagicOk: Boolean
    ): ExportIdentityVerdict {
        // L1a：沒有 sidecar 就沒有身份可言。
        if (sidecarJson.isNullOrBlank()) return ExportIdentityVerdict.SIDECAR_MISSING

        val json = try {
            JSONObject(sidecarJson)
        } catch (_: JSONException) {
            return ExportIdentityVerdict.SIDECAR_UNREADABLE
        }

        // L1b：卷與格號必須相符。
        if (json.optString("rollId") != expectedRollId) {
            return ExportIdentityVerdict.ROLL_MISMATCH
        }
        if (!json.has("frameNumber") || json.optInt("frameNumber", Int.MIN_VALUE) != expectedFrameNumber) {
            return ExportIdentityVerdict.FRAME_MISMATCH
        }

        // L2：來源身份。重新顯影後 processedAssetUri 會變，舊 sidecar 必須失效，
        // 否則使用者看到的是上一版成片。
        if (expectedSourceUri != null && json.optString("sourceAssetUri") != expectedSourceUri) {
            return ExportIdentityVerdict.SOURCE_MISMATCH
        }

        // 檔案本身。
        if (!fileExists || fileLength <= 0L) return ExportIdentityVerdict.FILE_MISSING

        // L3：長度。v1 sidecar 沒有這個欄位，略過（相容舊資料），
        // 但不能因為欄位不存在就判失敗。
        if (json.has("outputByteLength")) {
            val recorded = json.optLong("outputByteLength", -1L)
            if (recorded >= 0L && recorded != fileLength) {
                return ExportIdentityVerdict.LENGTH_MISMATCH
            }
        }

        // L4：格式。
        if (!jpegMagicOk) return ExportIdentityVerdict.NOT_JPEG

        return ExportIdentityVerdict.VERIFIED
    }

    /** 只有完全驗證通過的成品可以直接重用。 */
    fun isReusable(verdict: ExportIdentityVerdict): Boolean =
        verdict == ExportIdentityVerdict.VERIFIED

    /**
     * 身份不符時可否直接覆寫。
     *
     * 一律 false：不符的檔案可能是使用者自己放的同名檔。呼叫端必須改用
     * 新檔名或明確詢問，不得靜默覆寫使用者資料。
     */
    fun isOverwritable(verdict: ExportIdentityVerdict): Boolean = false

    /**
     * 讀檔頭 3 bytes 判斷是否為 JPEG。
     *
     * 只讀開頭，成本固定，可安全放進每次查詢路徑。
     */
    fun looksLikeJpeg(header: ByteArray): Boolean {
        if (header.size < JPEG_MAGIC.size) return false
        return JPEG_MAGIC.indices.all { header[it] == JPEG_MAGIC[it] }
    }
}
