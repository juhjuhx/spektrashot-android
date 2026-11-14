package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetSourceSelection
import com.spektrashoot.app.library.ExportStatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * R97-OCR-02 / Finding F2 — Contact Sheet 仍然會退回原圖。
 *
 * R97-P0-01 修掉了「匯出成片」那條路徑的 fallback：已顯影照片若缺 processed
 * 資產，絕不退回 RAW 原圖。但 Contact Sheet 走的是另一段程式碼
 * （ContactSheetRepository 組 frame 時），那裡仍是
 * `processedAssetUri ?: originalAssetUri`。
 *
 * 後果：未顯影的幀會以原圖出現在 Contact Sheet 上。若原圖是 JPEG，
 * 使用者看到的是「完全沒有底片模擬」的畫面，卻被排版成這卷的成片；
 * 若原圖是 DNG，解碼失敗變成空格，看起來像「這格沒拍到」——
 * 兩種結果都與事實不符。
 *
 * Contact Sheet 是整卷的成品目錄，只能呈現真正的成片。
 */
class ContactSheetSourceSelectionTest {

    // ------------------------------------------------ 正常成片

    @Test
    fun developedJpegIsUsed() {
        assertEquals(
            "/photos/developed.jpg",
            ContactSheetSourceSelection.sourceUriFor("developed", "/photos/developed.jpg")
        )
    }

    @Test
    fun developedFastJpegIsUsed() {
        assertEquals(
            "/photos/fast.jpg",
            ContactSheetSourceSelection.sourceUriFor("developed_fast", "/photos/fast.jpg")
        )
    }

    // ------------------------------------------------ 不得退回原圖

    @Test
    fun undevelopedFrameDoesNotFallBackToOriginal() {
        // 未顯影：只有原圖，沒有成片。
        assertNull(
            "an undeveloped frame must not appear on the contact sheet via its original",
            ContactSheetSourceSelection.sourceUriFor("pending", null)
        )
    }

    @Test
    fun developedFrameWithoutProcessedAssetDoesNotFallBack() {
        assertNull(
            "a developed frame with no processed asset must not silently use the original",
            ContactSheetSourceSelection.sourceUriFor("developed", null)
        )
    }

    @Test
    fun blankProcessedAssetDoesNotFallBack() {
        assertNull(ContactSheetSourceSelection.sourceUriFor("developed", "   "))
    }

    @Test
    fun nullRenderStatusDoesNotFallBack() {
        assertNull(ContactSheetSourceSelection.sourceUriFor(null, null))
    }

    // ------------------------------------------------ 格式

    @Test
    fun nonJpegProcessedAssetIsRejected() {
        assertNull(
            "a DNG named as the processed asset must not be composited as a thumbnail",
            ContactSheetSourceSelection.sourceUriFor("developed", "/photos/frame1.dng")
        )
    }

    @Test
    fun contentUriIsAccepted() {
        assertEquals(
            "content://media/external/images/1234",
            ContactSheetSourceSelection.sourceUriFor("developed", "content://media/external/images/1234")
        )
    }

    // ------------------------------------------------ 與匯出權威一致

    @Test
    fun selectionAgreesWithExportAuthorityInEveryCombination() {
        val statuses = listOf(null, "pending", "developing", "developed", "developed_fast", "failed")
        val uris = listOf(null, "", "   ", "/p/a.jpg", "/p/a.jpeg", "/p/a.dng", "content://x/1")
        statuses.forEach { status ->
            uris.forEach { uri ->
                assertEquals(
                    "selection must match ExportStatePolicy for status=$status uri=$uri",
                    ExportStatePolicy.exportSourceFor(status, uri),
                    ContactSheetSourceSelection.sourceUriFor(status, uri)
                )
            }
        }
    }
}
