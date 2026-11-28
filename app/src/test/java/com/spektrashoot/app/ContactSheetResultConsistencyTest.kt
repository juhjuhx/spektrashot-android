package com.spektrashoot.app

import com.spektrashoot.app.library.deriveExportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-P1-01 — Contact Sheet 最終結果一致性。
 *
 * 缺陷：重試分支把**合併後**的 pageUris / pageStatuses / pageErrors 寫進 Room，
 * 卻仍用**本輪**的 allSuccess / anySuccess 決定回傳的 success 與 reason。
 * 兩者來源不同，於是 UI 顯示的結果與 Room 實際儲存的狀態會分歧。
 *
 * 具體可重現的例子（頁數改變）：
 *   - 上一輪：第 1 頁 exported、第 2 頁 failed → Room 記 2 頁。
 *   - 本輪：頁數規劃成 1 頁，第 1 頁成功。
 *   - 合併後狀態 = [exported, failed] → overallStatus = "partial"。
 *   - 但本輪 allSuccess = true → 回傳 success = true、reason = null。
 *   使用者看到「全部成功」，Room 卻說「部分失敗」。
 *
 * 正確契約：success / reason / overallStatus / totalPages 全部由**同一份最終
 * 頁面狀態**推導，只有一個真相來源。
 */
class ContactSheetResultConsistencyTest {

    // ------------------------------------------------ 基本推導

    @Test
    fun allPagesExportedIsSuccess() {
        val r = deriveExportResult(
            pageUris = listOf("/a/p1.jpg", "/a/p2.jpg"),
            pageStatuses = listOf("exported", "exported"),
            pageErrors = listOf(null, null),
            totalPages = 2
        )
        assertTrue(r.success)
        assertNull(r.reason)
        assertEquals("exported", r.overallStatus)
        assertEquals(2, r.totalPages)
    }

    @Test
    fun mixedPagesArePartialFailure() {
        val r = deriveExportResult(
            pageUris = listOf("/a/p1.jpg", null),
            pageStatuses = listOf("exported", "failed"),
            pageErrors = listOf(null, "ENCODE_FAILED"),
            totalPages = 2
        )
        assertEquals("partial", r.overallStatus)
        assertTrue("partial must not be reported as success", !r.success)
        assertEquals("PARTIAL_FAILURE", r.reason)
    }

    @Test
    fun noPageExportedIsAllFailed() {
        val r = deriveExportResult(
            pageUris = listOf(null, null),
            pageStatuses = listOf("failed", "failed"),
            pageErrors = listOf("ENCODE_FAILED", "ENCODE_FAILED"),
            totalPages = 2
        )
        assertEquals("failed", r.overallStatus)
        assertTrue(!r.success)
        assertEquals("ALL_FAILED", r.reason)
    }

    @Test
    fun noPagesIsNotSuccess() {
        val r = deriveExportResult(
            pageUris = emptyList(),
            pageStatuses = emptyList(),
            pageErrors = emptyList(),
            totalPages = 0
        )
        assertEquals("empty", r.overallStatus)
        assertTrue("an empty sheet must never report success", !r.success)
        assertEquals("NO_PAGES", r.reason)
    }

    // ---------------------------- 關鍵：頁數改變後不得說「全部成功」

    @Test
    fun shrunkPageCountWithLeftoverFailureIsNotSuccess() {
        // 模擬：合併結果是 [exported, failed]，本輪只跑了 1 頁且成功。
        // 舊版會用本輪 allSuccess=true 回報成功，與 overallStatus="partial" 矛盾。
        val r = deriveExportResult(
            pageUris = listOf("/a/p1.jpg", null),
            pageStatuses = listOf("exported", "failed"),
            pageErrors = listOf(null, "ENCODE_FAILED"),
            totalPages = 1
        )
        assertEquals("partial", r.overallStatus)
        assertTrue("merged state has a failed page, so success must be false", !r.success)
        assertEquals("PARTIAL_FAILURE", r.reason)
    }

    @Test
    fun successAgreesWithOverallStatusInEveryCombination() {
        val cases = listOf(
            listOf("exported"),
            listOf("exported", "exported"),
            listOf("exported", "failed"),
            listOf("failed"),
            listOf("failed", "failed"),
            listOf("exported", "failed", "exported"),
            emptyList()
        )
        cases.forEach { statuses ->
            val uris = statuses.map { if (it == "exported") "/a/p.jpg" else null }
            val errors = statuses.map { if (it == "failed") "ENCODE_FAILED" else null }
            val r = deriveExportResult(uris, statuses, errors, statuses.size)
            assertEquals(
                "success must be derived from the same state as overallStatus for $statuses",
                r.overallStatus == "exported",
                r.success
            )
        }
    }

    @Test
    fun reasonIsNullExactlyWhenSuccess() {
        val cases = listOf(
            listOf("exported"),
            listOf("exported", "failed"),
            listOf("failed"),
            emptyList()
        )
        cases.forEach { statuses ->
            val uris = statuses.map { if (it == "exported") "/a/p.jpg" else null }
            val errors = statuses.map { if (it == "failed") "E" else null }
            val r = deriveExportResult(uris, statuses, errors, statuses.size)
            if (r.success) {
                assertNull("a successful export must carry no failure reason: $statuses", r.reason)
            } else {
                assertTrue("a failed export must explain why: $statuses", r.reason != null)
            }
        }
    }

    // --------------------------------------- 長度對齊必須被守住

    @Test
    fun mismatchedListLengthsAreNormalised() {
        // statuses 比 uris 長：不足的 uri 補 null，不得索引越界。
        val r = deriveExportResult(
            pageUris = listOf("/a/p1.jpg"),
            pageStatuses = listOf("exported", "failed"),
            pageErrors = listOf(null),
            totalPages = 2
        )
        assertEquals(2, r.pageStatuses.size)
        assertEquals(2, r.pageUris.size)
        assertEquals("partial", r.overallStatus)
        assertTrue(!r.success)
    }

    @Test
    fun nullUriOnExportedPageIsDowngradedToFailed() {
        // 「status=exported 但沒有檔案路徑」是矛盾狀態。UI 無法開啟它，
        // 所以不能算成功 —— 寧可回報失敗讓使用者重試。
        val r = deriveExportResult(
            pageUris = listOf(null),
            pageStatuses = listOf("exported"),
            pageErrors = listOf(null),
            totalPages = 1
        )
        assertTrue("an exported page without a URI is not usable", !r.success)
        assertEquals("failed", r.overallStatus)
        assertEquals("the contradictory status must be corrected to failed", "failed", r.pageStatuses[0])
        assertTrue("the corrected failure must carry a reason", r.pageErrors[0] != null)
    }
}
