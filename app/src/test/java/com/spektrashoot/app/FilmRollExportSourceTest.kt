package com.spektrashoot.app

import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.library.selectExportSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * R97-P0-01 — 匯出來源完整性（Export Source Integrity）。
 *
 * 真實缺陷：`selectExportSource` 對已顯影的格退回 `originalAssetUri`。
 * 當成片缺失但原圖還在時，匯出流程會把 **DNG/RAW 位元組寫成 `.jpg` 檔名**，
 * 使用者拿到一個名為 JPEG、實際是 RAW 的檔案。這不是「有東西總比沒有好」，
 * 而是產生錯誤資料：任何看檔名的工具都會誤解它。
 *
 * 正確契約：
 *  - 已顯影（`developed` / `developed_fast`）的格，**只**能用有效的
 *    Processed Asset。缺失就明確失敗，不得退回原圖。
 *  - Processed Asset 若明顯是 RAW 格式（.dng 等），拒絕 —— 那同樣是
 *    把 RAW 冒充 JPEG。
 *  - 原圖直接匯出若要做，必須是**另一個獨立操作**，不共用本路徑。
 *  - `content://` URI 沒有副檔名可判斷，接受但由呼叫端在執行期驗證魔數。
 */
class FilmRollExportSourceTest {

    private fun photo(
        processed: String? = null,
        original: String? = null,
        status: String = "developed"
    ) = PhotoEntity(
        photoId = "p1",
        rollId = "r1",
        frameNumber = 1,
        originalAssetUri = original,
        processedAssetUri = processed,
        recipeSnapshotJson = null,
        captureTimestamp = 1700000000000L,
        sha256 = null,
        renderStatus = status
    )

    // ------------------------------------------------ 正常路徑

    @Test
    fun developed_frame_with_processed_jpeg_uses_processed() {
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.jpg", original = "/sdcard/DCIM/original_1.dng")
        )
        assertEquals("/sdcard/DCIM/processed_1.jpg", source)
    }

    @Test
    fun developed_fast_frame_with_processed_jpeg_uses_processed() {
        // 降級輸出（developed_fast）仍是有效成片，必須可匯出。
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/fast_1.jpg", original = "/sdcard/DCIM/original_1.dng", status = "developed_fast")
        )
        assertEquals("/sdcard/DCIM/fast_1.jpg", source)
    }

    @Test
    fun content_uri_processed_asset_is_accepted() {
        // content:// 沒有副檔名可判斷格式，接受；格式由執行期魔數驗證負責。
        val source = selectExportSource(
            photo(processed = "content://media/external/images/media/1234", original = null)
        )
        assertEquals("content://media/external/images/media/1234", source)
    }

    // --------------------------- 關鍵缺陷：不得退回 RAW 原圖

    @Test
    fun developed_frame_with_only_dng_original_is_rejected() {
        // 這是 P0-01 的核心：舊實作回傳 .dng 路徑，導致 DNG 位元組被寫成 .jpg。
        val source = selectExportSource(
            photo(processed = null, original = "/sdcard/DCIM/original_1.dng")
        )
        assertNull("developed frame must not fall back to a RAW original", source)
    }

    @Test
    fun developed_frame_with_only_jpeg_original_is_rejected() {
        // 即使原圖剛好是 JPEG，也不是「已顯影成片」——語意不同，不得冒充。
        val source = selectExportSource(
            photo(processed = null, original = "/sdcard/DCIM/original_1.jpg")
        )
        assertNull("developed frame must not fall back to the original capture", source)
    }

    @Test
    fun developed_frame_with_neither_asset_is_rejected() {
        assertNull(selectExportSource(photo(processed = null, original = null)))
    }

    @Test
    fun empty_processed_uri_is_rejected_not_fallback() {
        val source = selectExportSource(
            photo(processed = "", original = "/sdcard/DCIM/original_1.dng")
        )
        assertNull("empty processed uri must fail, not fall back", source)
    }

    // ----------------------------- 格式冒充：RAW 掛 .jpg 也不行

    @Test
    fun processed_asset_with_raw_extension_is_rejected() {
        // 成片欄位若指向 .dng，代表上游寫錯了。匯出它等於製造假 JPEG。
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.dng", original = null)
        )
        assertNull("a RAW file in the processed slot must not be exported as JPEG", source)
    }

    @Test
    fun processed_asset_with_unknown_extension_is_rejected() {
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.heic", original = null)
        )
        assertNull("only JPEG-family processed assets are exportable as .jpg", source)
    }

    // ---------------------------------- 未顯影的格不可匯出

    @Test
    fun pending_frame_is_rejected_even_with_processed_asset() {
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.jpg", original = null, status = "pending")
        )
        assertNull("pending frame is not exportable", source)
    }

    @Test
    fun failed_frame_is_rejected() {
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.jpg", original = null, status = "failed")
        )
        assertNull("failed frame is not exportable", source)
    }

    @Test
    fun developing_frame_is_rejected() {
        val source = selectExportSource(
            photo(processed = "/sdcard/DCIM/processed_1.jpg", original = null, status = "developing")
        )
        assertNull("in-flight development must not be exported", source)
    }
}
