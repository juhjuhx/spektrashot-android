package com.spektrashoot.app

import com.spektrashoot.app.library.decodePageList
import com.spektrashoot.app.library.encodePageList
import com.spektrashoot.app.library.mergeByPageIndex
import com.spektrashoot.app.library.recalcOverallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PR #31 — ContactSheetRepository page JSON / merge unit tests.
 *
 * Covers:
 *  - encodePageList / decodePageList round-trip (nullable URI, Unicode, comma, quote, backslash)
 *  - Legacy comma-separated backward compatibility
 *  - Corrupted JSON → emptyList (no clobber, no crash)
 *  - mergeByPageIndex: existing success URI preserved, null pages refilled, pageIndex alignment
 *  - recalcOverallStatus: exported / partial / failed
 */
class ContactSheetPageJsonTest {

    // ── encodePageList / decodePageList ──

    @Test
    fun `encode decode nullable URI round trip`() {
        val uris = listOf("/a/page_1.jpg", null, "/a/page_3.jpg", null)
        val json = encodePageList(uris)
        assertEquals(uris, decodePageList(json))
    }

    @Test
    fun `encode decode unicode and special characters`() {
        val uris = listOf(
            "/a/ページ_1.jpg",                    // Japanese
            "/a/page_üñîçøðé.jpg",              // accented
            "/a/page,with,comma.jpg",           // comma inside value
            "/a/page\"with\"quotes.jpg",        // double quote
            "/a/page\\with\\backslash.jpg",     // backslash
            null                                 // nullable
        )
        val json = encodePageList(uris)
        assertEquals(uris, decodePageList(json))
    }

    @Test
    fun `encode decode empty list`() {
        assertEquals(emptyList<String?>(), decodePageList(encodePageList(emptyList<String?>())))
    }

    @Test
    fun `decode null or blank returns empty list`() {
        assertTrue(decodePageList(null).isEmpty())
        assertTrue(decodePageList("").isEmpty())
        assertTrue(decodePageList("   ").isEmpty())
    }

    @Test
    fun `decode legacy comma-separated format`() {
        // 逗號串接格式：非 JSON，向下相容
        val result = decodePageList("/a/page1.jpg,/a/page2.jpg,")
        assertEquals(listOf("/a/page1.jpg", "/a/page2.jpg", null), result)
    }

    @Test
    fun `decode corrupted JSON returns empty list`() {
        val corrupted = "[\"a\",\"b\""  // unclosed array
        assertTrue(decodePageList(corrupted).isEmpty())

        val garbage = "not json at all"
        assertTrue(decodePageList(garbage).isEmpty())

        val partial = "[\"a\",{}]"
        assertTrue(decodePageList(partial).isEmpty())
    }

    // ── mergeByPageIndex ──
    // Top-level internal functions in package com.spektrashoot.app.library.

    @Test
    fun `mergeByPageIndex preserves existing success URIs`() {
        val existing: List<String?> = listOf("/a/page1.jpg", null, "/a/page3.jpg", null)
        val incoming: List<String?> = listOf("/a/page1_new.jpg", "/a/page2.jpg", null, "/a/page4_new.jpg")
        val result = mergeByPageIndex<String?>(existing, incoming) { _ -> }

        // Index 0: existing success preserved
        assertEquals("/a/page1.jpg", result[0])
        // Index 1: existing null → incoming success
        assertEquals("/a/page2.jpg", result[1])
        // Index 2: existing success preserved, incoming null ignored
        assertEquals("/a/page3.jpg", result[2])
        // Index 3: existing null → incoming success
        assertEquals("/a/page4_new.jpg", result[3])
    }

    @Test
    fun `mergeByPageIndex fills missing pages when incoming longer`() {
        val existing: List<String?> = listOf("/a/page1.jpg")
        val incoming: List<String?> = listOf("/a/page1.jpg", "/a/page2.jpg", "/a/page3.jpg")
        val result = mergeByPageIndex<String?>(existing, incoming) { _ -> }

        assertEquals(3, result.size)
        assertEquals("/a/page1.jpg", result[0])
        assertEquals("/a/page2.jpg", result[1])
        assertEquals("/a/page3.jpg", result[2])
    }

    @Test
    fun `mergeByPageIndex trims when existing longer than incoming`() {
        val existing: List<String?> = listOf("/a/page1.jpg", "/a/page2.jpg", null)
        val incoming: List<String?> = listOf("/a/page1_new.jpg")
        val result = mergeByPageIndex<String?>(existing, incoming) { _ -> }

        assertEquals(3, result.size)
        assertEquals("/a/page1.jpg", result[0])  // existing success preserved
        assertEquals("/a/page2.jpg", result[1])  // existing success preserved
        assertNull(result[2])                     // existing null stays null
    }

    @Test
    fun `mergeByPageIndex onMerged callback receives merged list`() {
        var received: List<String?> = emptyList()
        val existing: List<String?> = listOf(null, "/a/page2.jpg")
        val incoming: List<String?> = listOf("/a/page1.jpg", null)
        val result = mergeByPageIndex<String?>(existing, incoming) { merged: List<String?> ->
            received = merged
        }
        assertEquals(result, received)
        assertEquals(listOf("/a/page1.jpg", "/a/page2.jpg"), result)
    }

    // ── recalcOverallStatus ──
    // Top-level internal function in package com.spektrashoot.app.library.

    @Test
    fun `recalcOverallStatus all exported returns exported`() {
        assertEquals("exported", recalcOverallStatus(
            listOf("exported", "exported", "exported"),
            listOf(null, null, null)
        ))
    }

    @Test
    fun `recalcOverallStatus any exported returns partial`() {
        assertEquals("partial", recalcOverallStatus(
            listOf("exported", "failed", "failed"),
            listOf(null, "ERR_1", "ERR_2")
        ))
    }

    @Test
    fun `recalcOverallStatus all failed returns failed`() {
        assertEquals("failed", recalcOverallStatus(
            listOf("failed", "failed"),
            listOf("ERR_1", "ERR_2")
        ))
    }

    @Test
    fun `recalcOverallStatus empty statuses returns failed`() {
        assertEquals("failed", recalcOverallStatus(emptyList(), emptyList()))
    }
}
