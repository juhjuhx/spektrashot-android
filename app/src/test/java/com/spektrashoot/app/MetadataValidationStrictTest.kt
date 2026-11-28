package com.spektrashoot.app

import com.spektrashoot.app.library.MetadataValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-P1-03 — Pending Metadata 的嚴格型別與合法性驗證。
 *
 * 缺陷：`isValidMetadataFile()` 只檢查「欄位存在且非 null」。
 * 但恢復流程會拿這些欄位做實際決策 —— `sizeBytes` 用來判斷原圖是否完整、
 * `photoId` 用來重新關聯到 Room、`originalPath` 用來找回檔案。
 * 型別錯誤或範圍錯誤的記錄會讓這些決策建立在垃圾資料上。
 *
 * 目前放行的具體例子（都應該被拒絕）：
 *  - `sizeBytes: -1`            → 負數，會讓「檔案夠大」的判斷永遠成立
 *  - `sizeBytes: "abc"`         → 字串，隱式轉換後變成 0 或拋錯
 *  - `sizeBytes: {}`            → 物件
 *  - `photoId: ""`              → 空字串，無法重新關聯
 *  - `photoId: 123`             → 數字，不是 ID
 *  - `originalPath: 42`         → 無法開啟的路徑
 *
 * 同時必須保持相容：舊版合法記錄（欄位齊全、型別正確）仍要通過。
 */
class MetadataValidationStrictTest {

    private fun validJson(
        kind: String = "\"PENDING_CAPTURE\"",
        photoId: String = "\"photo-1\"",
        sizeBytes: String = "2048",
        originalPath: String = "\"/data/p1.jpg\""
    ) = """{"kind":$kind,"photoId":$photoId,"sizeBytes":$sizeBytes,"originalPath":$originalPath}"""

    // ------------------------------------------- 合法記錄必須通過

    @Test
    fun wellFormedRecordIsValid() {
        assertTrue(
            "a complete, correctly typed record must remain valid",
            MetadataValidation.validate(validJson()).isValid
        )
    }

    @Test
    fun zeroSizeIsAllowed() {
        // 0 bytes 是合法值（極小檔案），只是不能是負數。
        assertTrue(MetadataValidation.validate(validJson(sizeBytes = "0")).isValid)
    }

    @Test
    fun largeRawPhotoSizeIsAllowed() {
        // 200MP RAW DNG 可達 200MB 量級；上限必須容納真實素材。
        assertTrue(MetadataValidation.validate(validJson(sizeBytes = "209715200")).isValid)
    }

    @Test
    fun multiGigabyteSizeIsRejected() {
        // 單張照片不會是 5GB。這種數量級代表寫入端把單位寫錯了。
        val r = MetadataValidation.validate(validJson(sizeBytes = "5368709120"))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_OUT_OF_RANGE, r.reason)
    }

    // ------------------------------------------- sizeBytes 型別與範圍

    @Test
    fun negativeSizeIsRejected() {
        val r = MetadataValidation.validate(validJson(sizeBytes = "-1"))
        assertTrue("a negative size cannot describe a real file", !r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_OUT_OF_RANGE, r.reason)
    }

    @Test
    fun stringSizeIsRejected() {
        val r = MetadataValidation.validate(validJson(sizeBytes = "\"abc\""))
        assertTrue("a string size must not pass via implicit conversion", !r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_NOT_A_NUMBER, r.reason)
    }

    @Test
    fun numericStringSizeIsRejected() {
        // "2048" 看起來像數字，但型別是字串 —— 不得靠隱式轉換通過。
        val r = MetadataValidation.validate(validJson(sizeBytes = "\"2048\""))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_NOT_A_NUMBER, r.reason)
    }

    @Test
    fun objectSizeIsRejected() {
        val r = MetadataValidation.validate(validJson(sizeBytes = "{\"v\":1}"))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_NOT_A_NUMBER, r.reason)
    }

    @Test
    fun absurdlyLargeSizeIsRejected() {
        val r = MetadataValidation.validate(validJson(sizeBytes = "99999999999999"))
        assertTrue("a size beyond any real photo must not be trusted", !r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_OUT_OF_RANGE, r.reason)
    }

    // ------------------------------------------- photoId 型別與非空

    @Test
    fun emptyPhotoIdIsRejected() {
        val r = MetadataValidation.validate(validJson(photoId = "\"\""))
        assertTrue("an empty photoId cannot be re-associated", !r.isValid)
        assertEquals(MetadataValidation.Reason.PHOTO_ID_EMPTY, r.reason)
    }

    @Test
    fun numericPhotoIdIsRejected() {
        val r = MetadataValidation.validate(validJson(photoId = "123"))
        assertTrue("a numeric photoId is not an ID", !r.isValid)
        assertEquals(MetadataValidation.Reason.PHOTO_ID_NOT_A_STRING, r.reason)
    }

    @Test
    fun whitespacePhotoIdIsRejected() {
        val r = MetadataValidation.validate(validJson(photoId = "\"   \""))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.PHOTO_ID_EMPTY, r.reason)
    }

    // ------------------------------------------- kind 必須是固定字串

    @Test
    fun wrongKindIsRejected() {
        val r = MetadataValidation.validate(validJson(kind = "\"SOMETHING_ELSE\""))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.KIND_MISMATCH, r.reason)
    }

    @Test
    fun numericKindIsRejected() {
        val r = MetadataValidation.validate(validJson(kind = "7"))
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.KIND_NOT_A_STRING, r.reason)
    }

    @Test
    fun missingKindIsRejected() {
        val r = MetadataValidation.validate("""{"photoId":"p","sizeBytes":1}""")
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.KIND_MISSING, r.reason)
    }

    // ------------------------------------------- 結構性錯誤

    @Test
    fun malformedJsonIsRejected() {
        val r = MetadataValidation.validate("""{"kind":"PENDING_CAPTURE","photoId":""")
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.NOT_JSON, r.reason)
    }

    @Test
    fun blankContentIsRejected() {
        val r = MetadataValidation.validate("   ")
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.EMPTY, r.reason)
    }

    @Test
    fun missingSizeIsRejected() {
        val r = MetadataValidation.validate("""{"kind":"PENDING_CAPTURE","photoId":"p"}""")
        assertTrue(!r.isValid)
        assertEquals(MetadataValidation.Reason.SIZE_MISSING, r.reason)
    }

    // ------------------------------------------- 舊版相容

    @Test
    fun legacyRecordWithoutOptionalFieldsStillValidates() {
        // 舊版 metadata 只有必要欄位；不得因為缺少選填欄位而被判無效，
        // 否則升級後所有既有恢復記錄都會失效。
        val legacy = """{"kind":"PENDING_CAPTURE","photoId":"legacy-1","sizeBytes":1024}"""
        assertTrue(MetadataValidation.validate(legacy).isValid)
    }
}
