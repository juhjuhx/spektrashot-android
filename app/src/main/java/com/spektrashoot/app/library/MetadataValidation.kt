package com.spektrashoot.app.library

import org.json.JSONObject

/**
 * R97-P1-03 — Pending Metadata 的嚴格型別與合法性驗證。
 *
 * 為什麼需要嚴格驗證：恢復流程拿這些欄位做**實際決策**。
 *  - `sizeBytes` 決定「原圖是否完整」；
 *  - `photoId` 決定「重新關聯到哪一筆 Photo」；
 *  - `originalPath` 決定「去哪裡找檔案」。
 *
 * 只要型別錯誤能靠隱式轉換混過去，這些決策就建立在垃圾資料上。例如
 * `sizeBytes: "abc"` 被 optLong 轉成 0，於是「檔案夠大」的檢查永遠失敗或
 * 永遠成立；`sizeBytes: -1` 讓任何長度都算「足夠」。`photoId: 123` 會變成
 * 字串 "123"，重新關聯時指向不存在的 Photo。
 *
 * 因此：型別必須明確，範圍必須合理，錯誤必須分類回報（而不是單一 false），
 * 讓呼叫端能記錄「為什麼這筆記錄不可信」。
 *
 * 相容性：舊版合法記錄（三個必要欄位齊全、型別正確）仍然通過；選填欄位
 * 缺失不影響判定，避免升級後既有恢復記錄全部失效。
 */
object MetadataValidation {

    /** 驗證失敗的具體原因，供日誌與恢復流程分類處理。 */
    enum class Reason {
        VALID,
        /** 內容為空或只有空白。 */
        EMPTY,
        /** 不是合法 JSON。 */
        NOT_JSON,
        /** 缺少 kind 欄位。 */
        KIND_MISSING,
        /** kind 不是字串。 */
        KIND_NOT_A_STRING,
        /** kind 不是 PENDING_CAPTURE。 */
        KIND_MISMATCH,
        /** 缺少 photoId 欄位。 */
        PHOTO_ID_MISSING,
        /** photoId 不是字串。 */
        PHOTO_ID_NOT_A_STRING,
        /** photoId 是空字串或只有空白。 */
        PHOTO_ID_EMPTY,
        /** 缺少 sizeBytes 欄位。 */
        SIZE_MISSING,
        /** sizeBytes 不是 JSON 數值。 */
        SIZE_NOT_A_NUMBER,
        /** sizeBytes 是負數或超出合理上限。 */
        SIZE_OUT_OF_RANGE
    }

    data class Result(val isValid: Boolean, val reason: Reason)

    /** 唯一合法的 kind 值。 */
    const val KIND_PENDING_CAPTURE = "PENDING_CAPTURE"

    /**
     * sizeBytes 的合理上限。
     *
     * 512 MB 足以容納 200MP RAW DNG（約 100–200MB），又能擋掉數量級錯誤
     * （例如把位元組數誤寫成位元數，或寫成 5GB 這種不可能的單張照片大小）。
     * 上限的目的不是限制使用者，而是讓「明顯不是真實檔案大小」的記錄
     * 無法參與恢復決策。
     */
    const val MAX_SIZE_BYTES = 512L * 1024L * 1024L

    private val VALID = Result(true, Reason.VALID)

    /**
     * 驗證一份 metadata 文字。
     *
     * @param text 檔案內容；null 或空白視為 EMPTY。
     */
    fun validate(text: String?): Result {
        if (text.isNullOrBlank()) return Result(false, Reason.EMPTY)

        val json = try {
            JSONObject(text)
        } catch (_: Throwable) {
            return Result(false, Reason.NOT_JSON)
        }

        // ---- kind ----
        if (!json.has("kind") || json.isNull("kind")) {
            return Result(false, Reason.KIND_MISSING)
        }
        val kind = json.opt("kind")
        if (kind !is String) {
            return Result(false, Reason.KIND_NOT_A_STRING)
        }
        if (kind != KIND_PENDING_CAPTURE) {
            return Result(false, Reason.KIND_MISMATCH)
        }

        // ---- photoId ----
        if (!json.has("photoId") || json.isNull("photoId")) {
            return Result(false, Reason.PHOTO_ID_MISSING)
        }
        val photoId = json.opt("photoId")
        if (photoId !is String) {
            return Result(false, Reason.PHOTO_ID_NOT_A_STRING)
        }
        if (photoId.isBlank()) {
            return Result(false, Reason.PHOTO_ID_EMPTY)
        }

        // ---- sizeBytes ----
        if (!json.has("sizeBytes") || json.isNull("sizeBytes")) {
            return Result(false, Reason.SIZE_MISSING)
        }
        val size = json.opt("sizeBytes")
        // 只接受真正的 JSON 數值。字串（含看起來像數字的 "2048"）一律拒絕：
        // 型別錯誤代表寫入端有 bug，不該靠寬鬆轉換掩蓋。
        if (size !is Number) {
            return Result(false, Reason.SIZE_NOT_A_NUMBER)
        }
        val bytes = size.toLong()
        if (bytes < 0L || bytes > MAX_SIZE_BYTES) {
            return Result(false, Reason.SIZE_OUT_OF_RANGE)
        }

        return VALID
    }
}
