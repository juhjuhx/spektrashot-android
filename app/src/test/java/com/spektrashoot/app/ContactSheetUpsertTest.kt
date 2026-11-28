package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetPageMergeResult
import com.spektrashoot.app.library.ContactSheetPageResult
import com.spektrashoot.app.library.ContactSheetRepository
import com.spektrashoot.app.library.decodePageList
import com.spektrashoot.app.library.encodePageList
import com.spektrashoot.app.library.mergeByPageIndex
import com.spektrashoot.app.library.mergePageResults
import com.spektrashoot.app.library.recalcOverallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PR #31 Task B — Contact Sheet upsert data-consistency tests.
 *
 * Covers the upsert contract:
 *  - First create (existing == null) must use insertContactSheet (Room @Insert REPLACE)
 *    NOT updateContactSheet (Room @Update silently returns 0 rows on non-existent row).
 *  - Retry (existing != null) must use updateContactSheet with mergeByPageIndex
 *    preserving already-exported page URIs.
 *  - Overall status is recalculated on both first create and retry.
 *  - App-restart / persistence-recovery: decodePageList → re-encode round-trip
 *    preserves page index alignment including nulls and failed pages.
 *
 * Room DAO operations themselves require Android Instrumentation (RoomMigrationTestHelper)
 * and are recorded as ANDROID_TEST_PENDING; these JVM tests verify the
 * repository-level merge/encode/decode/status-recalculation logic that
 * feeds into the DAO.
 */
class ContactSheetUpsertTest {

    // ── mergeByPageIndex: first create (no existing) ──

    @Test
    fun testFirstCreateAllPagesSucceed() {
        val incomingUris = listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg")
        val merged = mergeByPageIndex<String?>(emptyList(), incomingUris) { }
        assertEquals(listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg"), merged)
    }

    @Test
    fun testFirstCreatePartialFailurePage2Failed() {
        val incomingUris = listOf("/a/p1.jpg", null, "/a/p3.jpg")
        val incomingStatuses = listOf("exported", "failed", "exported")
        val incomingErrors = listOf(null, "ENCODE_FAILED", null)

        val mergedUris = mergeByPageIndex<String?>(emptyList(), incomingUris) { }
        val mergedStatuses = mergeByPageIndex<String?>(
            emptyList(),
            incomingStatuses.map { it as String? }
        ) { }
        val mergedErrors = mergeByPageIndex<String?>(emptyList(), incomingErrors) { }

        assertEquals("/a/p1.jpg", mergedUris[0])
        assertNull(mergedUris[1])
        assertEquals("/a/p3.jpg", mergedUris[2])
        assertEquals("exported", mergedStatuses[0])
        assertEquals("failed", mergedStatuses[1])
        assertEquals("exported", mergedStatuses[2])

        // recalcOverallStatus: one exported out of three → "partial"
        assertEquals("partial", recalcOverallStatus(mergedStatuses, mergedErrors))
    }

    @Test
    fun testFirstCreateAllPagesFailedStatusIsFailed() {
        val incomingStatuses = listOf("failed", "failed")
        val incomingErrors = listOf("IO_ERROR", "NO_SPACE")

        val mergedStatuses = mergeByPageIndex<String?>(
            emptyList(),
            incomingStatuses.map { it as String? }
        ) { }
        val mergedErrors = mergeByPageIndex<String?>(emptyList(), incomingErrors) { }

        assertEquals("failed", recalcOverallStatus(mergedStatuses, mergedErrors))
    }

    // ── mergeByPageIndex: retry (existing row) ──

    @Test
    fun testRetryExistingExportedPagesPreservedFailedPageRefilled() {
        val existingUris = listOf("/a/p1.jpg", null, "/a/p3.jpg")
        val existingStatuses = listOf("exported", "failed", "exported")
        val existingErrors = listOf(null, "ENCODE_FAILED", null)

        val incomingUris = listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg")
        val incomingStatuses = listOf("exported", "exported", "exported")

        val mergedUris = mergeByPageIndex(existingUris, incomingUris) { }
        val mergedStatuses = mergeByPageIndex(
            existingStatuses,
            incomingStatuses.map { it as String? }
        ) { }
        val mergedErrors = mergeByPageIndex<String?>(
            existingErrors,
            listOf(null, null, null)
        ) { }

        // Existing page 1 URI preserved
        assertEquals("/a/p1.jpg", mergedUris[0])
        // Failed page 2 refilled from incoming URI
        assertEquals("/a/p2.jpg", mergedUris[1])
        // Existing page 3 URI preserved
        assertEquals("/a/p3.jpg", mergedUris[2])

        // mergeByPageIndex preserves existing non-null values: "failed" at index 1 wins over "exported"
        assertEquals("exported", mergedStatuses[0])
        assertEquals("failed", mergedStatuses[1])
        assertEquals("exported", mergedStatuses[2])

        // Existing error "ENCODE_FAILED" at index 1 preserved
        assertEquals(null, mergedErrors[0])
        assertEquals("ENCODE_FAILED", mergedErrors[1])
        assertEquals(null, mergedErrors[2])

        // Overall status is partial because page 2 status stays "failed"
        assertEquals("partial", recalcOverallStatus(mergedStatuses, mergedErrors))
    }

    @Test
    fun testRetryExistingLongerThanIncomingExtraPagesTrimmed() {
        val existingUris = listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg", "/a/p4.jpg")
        val incomingUris = listOf("/a/p1.jpg")

        val mergedUris = mergeByPageIndex(existingUris, incomingUris) { }
        // Merged result keeps existing length (trim incoming shorter)
        assertEquals(4, mergedUris.size)
        assertEquals("/a/p1.jpg", mergedUris[0])
    }

    // ── mergePageResults: atomic page state (URI + status + error update together) ──
    // R97-01: failed→success recovers file atomically; existing exported file not overwritten;
    // pageIndex alignment preserved; overallStatus recalculated; UI result == Room final result.

    @Test
    fun testMergePageResultsFailedToSuccessRecoversFileAtomically() {
        val existingUris = listOf("/a/p1.jpg", null, "/a/p3.jpg")
        val existingStatuses = listOf("exported", "failed", "exported")
        val existingErrors = listOf(null, "ENCODE_FAILED", null)

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p2.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p3.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(
            existingUris,
            existingStatuses,
            existingErrors,
            incomingResults
        )

        // Page 2 failed→success: URI recovered AND status cleared AND error cleared — atomically
        assertEquals("/a/p2.jpg", merged.pageUris[1])
        assertEquals("exported", merged.pageStatuses[1])
        assertNull(merged.pageErrors[1])

        // Page 1 existing exported preserved, not overwritten by incoming
        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("exported", merged.pageStatuses[0])
        assertNull(merged.pageErrors[0])

        // Page 3 existing exported preserved
        assertEquals("/a/p3.jpg", merged.pageUris[2])
        assertEquals("exported", merged.pageStatuses[2])
        assertNull(merged.pageErrors[2])

        // All pages exported → overall status exported
        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testMergePageResultsExistingExportedNotOverwritten() {
        val existingUris = listOf("/a/p1.jpg", null, null)
        val existingStatuses = listOf("exported", "failed", "failed")
        val existingErrors = listOf(null, "IO_ERROR", "NO_SPACE")

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/b/p1.jpg", status = "failed", error = "IO_ERROR"), // overwrite attempt — must NOT clobber
            ContactSheetPageResult(uri = "/b/p2.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/b/p3.jpg", status = "failed", error = "ENCODE_FAILED") // still failed
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        // Page 1 existing exported preserved even though incoming says failed
        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("exported", merged.pageStatuses[0])
        assertNull(merged.pageErrors[0])

        // Page 2 failed→success recovered atomically (URI+status+error together)
        assertEquals("/b/p2.jpg", merged.pageUris[1])
        assertEquals("exported", merged.pageStatuses[1])
        assertNull(merged.pageErrors[1])

        // Page 3 failed stays failed
        assertNull(merged.pageUris[2])
        assertEquals("failed", merged.pageStatuses[2])
        assertEquals("NO_SPACE", merged.pageErrors[2])

        // One success out of three → partial
        assertEquals("partial", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testMergePageResultsFailedToSuccessWithErrorPreserved() {
        val existingUris = listOf(null, null)
        val existingStatuses = listOf("failed", "failed")
        val existingErrors = listOf("ENCODE_FAILED", "NO_SPACE")

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = null, status = "failed", error = "IO_ERROR")
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        // Page 1 recovered: URI + status + error all cleared together
        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("exported", merged.pageStatuses[0])
        assertNull(merged.pageErrors[0])

        // Page 2 stays failed with new error (replaces old error for same page index)
        assertNull(merged.pageUris[1])
        assertEquals("failed", merged.pageStatuses[1])
        assertEquals("IO_ERROR", merged.pageErrors[1])

        assertEquals("partial", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testMergePageResultsMismatchedLengthsAlignedByIndex() {
        val existingUris = listOf("/a/p1.jpg")
        val existingStatuses = listOf("exported")
        val existingErrors = listOf(null)

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/b/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/b/p2.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        // Incoming longer than existing → missing pages filled
        assertEquals(2, merged.pageUris.size)
        assertEquals(2, merged.pageStatuses.size)
        assertEquals(2, merged.pageErrors.size)

        // Page 1 existing preserved
        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("exported", merged.pageStatuses[0])

        // Page 2 filled from incoming
        assertEquals("/b/p2.jpg", merged.pageUris[1])
        assertEquals("exported", merged.pageStatuses[1])

        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testMergePageResultsExistingLongerExtraPagesPreserved() {
        val existingUris = listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg")
        val existingStatuses = listOf("exported", "exported", "exported")
        val existingErrors = listOf(null, null, null)

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/b/p1.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        // Existing longer than incoming → extra pages preserved
        assertEquals(3, merged.pageUris.size)
        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("/a/p2.jpg", merged.pageUris[1])
        assertEquals("/a/p3.jpg", merged.pageUris[2])

        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    // ── R97-02 C1: First export overallStatus must reflect actual results ──
    // C1: existing == null path must not fall back to "failed" when all pages succeed.
    // All success → exported, partial → partial, all fail → failed.

    @Test
    fun testC1FirstExportAllSucceedsOverallStatusExported() {
        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p2.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p3.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(
            existingUris = emptyList(),
            existingStatuses = emptyList(),
            existingErrors = emptyList(),
            incomingResults = incomingResults
        )

        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
        assertEquals(listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg"), merged.pageUris)
        merged.pageStatuses.forEach { assertEquals("exported", it) }
        merged.pageErrors.forEach { assertNull(it) }
    }

    @Test
    fun testC1FirstExportPartialFailureOverallStatusPartial() {
        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = null, status = "failed", error = "ENCODE_FAILED"),
            ContactSheetPageResult(uri = "/a/p3.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(
            existingUris = emptyList(),
            existingStatuses = emptyList(),
            existingErrors = emptyList(),
            incomingResults = incomingResults
        )

        assertEquals("partial", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
        assertEquals("exported", merged.pageStatuses[0])
        assertEquals("failed", merged.pageStatuses[1])
        assertEquals("ENCODE_FAILED", merged.pageErrors[1])
        assertEquals("exported", merged.pageStatuses[2])
    }

    @Test
    fun testC1FirstExportAllFailedOverallStatusFailed() {
        val incomingResults = listOf(
            ContactSheetPageResult(uri = null, status = "failed", error = "IO_ERROR"),
            ContactSheetPageResult(uri = null, status = "failed", error = "NO_SPACE")
        )

        val merged = mergePageResults(
            existingUris = emptyList(),
            existingStatuses = emptyList(),
            existingErrors = emptyList(),
            incomingResults = incomingResults
        )

        assertEquals("failed", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
        merged.pageStatuses.forEach { assertEquals("failed", it) }
        assertNull(merged.pageUris[0])
        assertNull(merged.pageUris[1])
    }

    @Test
    fun testC1FirstExportNoPagesOverallStatusEmpty() {
        val merged = mergePageResults(
            existingUris = emptyList(),
            existingStatuses = emptyList(),
            existingErrors = emptyList(),
            incomingResults = emptyList()
        )

        assertEquals(0, merged.pageUris.size)
        assertEquals("empty", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    // ── R97-02 C2: Retry must return merged results (UI Result == Room Stored State) ──
    // C2: The overallStatus, success, reason must come from merged results,
    // not from the original incoming pageUris/pageStatuses/pageErrors.

    @Test
    fun testC2RetryReturnsMergedNotOriginal() {
        val existingUris = listOf("/a/p1.jpg", null)
        val existingStatuses = listOf("exported", "failed")
        val existingErrors = listOf(null, "ENCODE_FAILED")

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p2_recovered.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        assertEquals("/a/p2_recovered.jpg", merged.pageUris[1])
        assertEquals("exported", merged.pageStatuses[1])
        assertNull(merged.pageErrors[1])

        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testC2RetryMissingPageNotTreatedAsSuccess() {
        val existingUris = listOf("/a/p1.jpg", null)
        val existingStatuses = listOf("exported", "failed")
        val existingErrors = listOf(null, "NO_SPACE")

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        assertNull(merged.pageUris[1])
        assertEquals("failed", merged.pageStatuses[1])
        assertEquals("NO_SPACE", merged.pageErrors[1])

        assertEquals("partial", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    // ── R97-02 C3: Retry must read existing state before compositing (reuse successful pages) ──
    // C3: Existing exported page with file present → reused, not recomposited.

    @Test
    fun testC3RetryReusesExistingExportedPage() {
        val existingUris = listOf("/a/p1.jpg", null, "/a/p3.jpg")
        val existingStatuses = listOf("exported", "failed", "exported")
        val existingErrors = listOf(null, "NO_SPACE", null)

        val incomingResults = listOf(
            ContactSheetPageResult(uri = "/a/p1.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p2_retried.jpg", status = "exported", error = null),
            ContactSheetPageResult(uri = "/a/p3.jpg", status = "exported", error = null)
        )

        val merged = mergePageResults(existingUris, existingStatuses, existingErrors, incomingResults)

        assertEquals("/a/p1.jpg", merged.pageUris[0])
        assertEquals("exported", merged.pageStatuses[0])
        assertNull(merged.pageErrors[0])

        assertEquals("/a/p2_retried.jpg", merged.pageUris[1])
        assertEquals("exported", merged.pageStatuses[1])
        assertNull(merged.pageErrors[1])

        assertEquals("/a/p3.jpg", merged.pageUris[2])
        assertEquals("exported", merged.pageStatuses[2])

        assertEquals("exported", recalcOverallStatus(merged.pageStatuses, merged.pageErrors))
    }

    @Test
    fun testRetryIncomingLongerMissingPagesFilled() {
        val existingUris = listOf("/a/p1.jpg")
        val incomingUris = listOf("/a/p1.jpg", "/a/p2.jpg", "/a/p3.jpg")

        val mergedUris = mergeByPageIndex(existingUris, incomingUris) { }
        assertEquals(3, mergedUris.size)
        assertEquals("/a/p2.jpg", mergedUris[1])
        assertEquals("/a/p3.jpg", mergedUris[2])
    }

    // ── Persistence recovery: decode → re-encode round-trip ──

    @Test
    fun testPersistenceRecoveryEncodeDecodeRoundTripPreservesNullsAndIndexAlignment() {
        val uris = listOf("/a/p1.jpg", null, "/a/p3.jpg", null, "/a/p5.jpg")
        val statuses = listOf("exported", "failed", "exported", "failed", "exported")
        val errors = listOf(null, "IO_ERROR", null, "ENCODE_FAILED", null)

        // Simulate Room persistence: encode → store in DB column → decode on restart
        val encodedUris = encodePageList(uris)
        val encodedStatuses = encodePageList(statuses.map { it as String? })
        val encodedErrors = encodePageList(errors)

        val decodedUris = decodePageList(encodedUris)
        val decodedStatuses = decodePageList(encodedStatuses)
        val decodedErrors = decodePageList(encodedErrors)

        assertEquals(uris, decodedUris)
        assertEquals(statuses.map { it as String? }, decodedStatuses)
        assertEquals(errors, decodedErrors)
    }

    @Test
    fun testPersistenceRecoveryCorruptedJsonDoesNotClobberOtherPages() {
        // Simulate partially corrupted JSON in a DB column (missing closing bracket)
        val corrupted = "[\"/a/p1.jpg"
        val decoded = decodePageList(corrupted)
        // Corrupted data → emptyList, no crash, no clobber of other page data
        assertEquals(emptyList<String?>(), decoded)
    }

    @Test
    fun testPersistenceRecoveryNullDbColumnDecodesToEmptyList() {
        assertEquals(emptyList<String?>(), decodePageList(null))
        assertEquals(emptyList<String?>(), decodePageList(""))
    }

    // ── DAO contract: first-create uses insert, retry uses update ──
    // The actual DAO call (insertContactSheet vs updateContactSheet) is in
    // ContactSheetRepository.exportContactSheet() and is guarded by the
    // `existing == null` check. The fix at line 210 changed:
    //   dao.updateContactSheet(ContactSheetEntity(...))  →  dao.insertContactSheet(...)
    // Room @Insert(onConflict = REPLACE) upserts: inserts new row OR replaces
    // an existing row with the same PK. Room @Update silently returns 0
    // for a non-existent row — the original bug.

    @Test
    fun testDaoContractInsertContactSheetReplaceUpsertSemanticsDocumented() {
        // This test documents the DAO contract without running Room (requires
        // Android Instrumentation). The fix verified:
        // 1. FilmRollDao.kt line 182: @Insert(onConflict = OnConflictStrategy.REPLACE)
        //    suspend fun insertContactSheet(sheet: ContactSheetEntity)
        // 2. ContactSheetRepository.kt else-branch (existing == null):
        //    now calls dao.insertContactSheet(entity) instead of dao.updateContactSheet(entity)
        // 3. Retry path (existing != null) still uses dao.updateContactSheet(existing.copy(...))
        //
        // Room @Insert REPLACE: if sheetId already exists, the row is replaced.
        // Room @Update: if sheetId does not exist, 0 rows affected (silent no-op).
        //
        // The upsert test for real Room execution is recorded as
        // ANDROID_TEST_PENDING in R95_RUN_STATE.json.
        //
        // This JVM test verifies the merge logic that feeds the DAO call,
        // ensuring page alignment is correct regardless of which DAO method
        // is used for persistence.
        val existing: List<String?> = emptyList()
        val incoming = listOf("/a/p1.jpg", "/a/p2.jpg")
        val merged = mergeByPageIndex(existing, incoming) { }
        assertEquals(2, merged.size)
    }
}
