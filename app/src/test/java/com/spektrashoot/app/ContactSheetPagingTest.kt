package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetSourcePolicy
import com.spektrashoot.app.library.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-03 / PR #31 — Contact Sheet 多頁分頁 RED→GREEN 測試。
 *
 * 舊實作：pageCount = ceil(照片數 / 格數)，導致 [1,3,5]@2×2 只產 1 頁，frame 5 被截斷。
 * 新實作：pageCount 由最高有效 frameNumber 決定，缺格不遺失，cross-page 缺格仍正確分頁。
 */
class ContactSheetPagingTest {

    private fun photo(rollId: String, frame: Int) = PhotoEntity(
        photoId = "p_$rollId" + "$frame",
        rollId = rollId,
        frameNumber = frame,
        originalAssetUri = "orig/$rollId/$frame.jpg",
        processedAssetUri = null,
        recipeSnapshotJson = null,
        captureTimestamp = frame.toLong(),
        renderStatus = "raw_only",
        sha256 = null
    )

    private val layout2x2 = ContactSheetSourcePolicy.Layout(2, 2) // 每頁 4 格

    @Test
    fun `planPages_1_3_5_at_2x2_two_pages_frame_5_on_page_2`() {
        val photos = listOf(photo("A", 1), photo("A", 3), photo("A", 5))
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        assertEquals(2, pages.size)

        // Page 1: frames 1-4
        assertEquals(0, pages[0].pageIndex)
        assertEquals(2, pages[0].pageCount)
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
        assertEquals(1, pages[0].slots[0].photo?.frameNumber)
        assertNull(pages[0].slots[1].photo) // frame 2 missing
        assertEquals(3, pages[0].slots[2].photo?.frameNumber)
        assertNull(pages[0].slots[3].photo) // frame 4 missing

        // Page 2: frames 5-8
        assertEquals(1, pages[1].pageIndex)
        assertEquals(listOf(5, 6, 7, 8), pages[1].slots.map { it.expectedFrameNumber })
        assertEquals(5, pages[1].slots[0].photo?.frameNumber)
        assertNull(pages[1].slots[1].photo) // frame 6 missing
        assertNull(pages[1].slots[2].photo) // frame 7 missing
        assertNull(pages[1].slots[3].photo) // frame 8 missing
    }

    @Test
    fun `planPages_1_4_8_at_2x2_mid_and_cross_gap_no_photo_lost`() {
        val photos = listOf(photo("A", 1), photo("A", 4), photo("A", 8))
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        assertEquals(2, pages.size) // maxFrame=8 -> ceil(8/4)=2 pages

        // Page 1: frames 1-4
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
        assertEquals(1, pages[0].slots[0].photo?.frameNumber)
        assertNull(pages[0].slots[1].photo) // frame 2 missing
        assertNull(pages[0].slots[2].photo) // frame 3 missing
        assertEquals(4, pages[0].slots[3].photo?.frameNumber)

        // Page 2: frames 5-8
        assertEquals(listOf(5, 6, 7, 8), pages[1].slots.map { it.expectedFrameNumber })
        assertNull(pages[1].slots[0].photo) // frame 5 missing
        assertNull(pages[1].slots[1].photo) // frame 6 missing
        assertNull(pages[1].slots[2].photo) // frame 7 missing
        assertEquals(8, pages[1].slots[3].photo?.frameNumber)

        val coverage = ContactSheetSourcePolicy.coverage(photos, layout2x2)
        assertEquals(3, coverage.photoCount)
        assertEquals(2, coverage.pageCount)
        assertEquals(8, coverage.totalSlots)
        assertEquals(3, coverage.printedCount)
        assertEquals(8, coverage.highestEffectiveFrameNumber)
        assertTrue(coverage.allPhotosPrinted)
    }

    @Test
    fun `planPages_12_frames_at_2x6_single_page`() {
        val photos = (1..12).map { photo("A", it) }
        val pages = ContactSheetSourcePolicy.planPages(photos, ContactSheetSourcePolicy.Layout(2, 6))

        assertEquals(1, pages.size)
        assertEquals(12, pages[0].slots.size)
        assertEquals(12, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
        assertEquals(12, ContactSheetSourcePolicy.coverage(photos, ContactSheetSourcePolicy.Layout(2, 6)).printedCount)
    }

    @Test
    fun `planPages_36_frames_at_6x6_single_page`() {
        val photos = (1..36).map { photo("A", it) }
        val pages = ContactSheetSourcePolicy.planPages(photos, ContactSheetSourcePolicy.Layout(6, 6))

        assertEquals(1, pages.size)
        assertEquals(36, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
    }

    @Test
    fun `planPages_72_frames_at_6x12_single_page`() {
        val photos = (1..72).map { photo("A", it) }
        val pages = ContactSheetSourcePolicy.planPages(photos, ContactSheetSourcePolicy.Layout(6, 12))

        assertEquals(1, pages.size)
        assertEquals(72, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
    }

    @Test
    fun `planPages_72_frames_at_2x2_18_pages`() {
        val photos = (1..72).map { photo("A", it) }
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        assertEquals(18, pages.size) // ceil(72 / 4) = 18
        assertEquals(18, pages.last().pageIndex + 1)
        assertEquals(72, pages.sumOf { it.filledCount })
        val coverage = ContactSheetSourcePolicy.coverage(photos, layout2x2)
        assertEquals(72, coverage.totalSlots)
        assertEquals(72, coverage.printedCount)
        assertTrue(coverage.allPhotosPrinted)
    }

    @Test
    fun `planPages_last_page_single_photo_at_2x2`() {
        val photos = listOf(photo("A", 1), photo("A", 2), photo("A", 3), photo("A", 4), photo("A", 5))
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        assertEquals(2, pages.size) // ceil(5/4)=2
        assertEquals(4, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
        assertEquals(1, pages[1].filledCount)
        assertEquals(3, pages[1].missingCount)
        assertEquals(5, pages[1].slots[0].photo?.frameNumber)
        assertNull(pages[1].slots[1].photo)
        assertNull(pages[1].slots[2].photo)
        assertNull(pages[1].slots[3].photo)
    }

    @Test
    fun `planPages_empty_roll_single_empty_page`() {
        val pages = ContactSheetSourcePolicy.planPages(emptyList(), layout2x2)

        assertEquals(1, pages.size)
        assertEquals(4, pages[0].slots.size)
        assertEquals(0, pages[0].filledCount)
        assertEquals(4, pages[0].missingCount)
        val coverage = ContactSheetSourcePolicy.coverage(emptyList(), layout2x2)
        assertEquals(0, coverage.photoCount)
        assertEquals(1, coverage.pageCount)
        assertTrue(coverage.allPhotosPrinted)
    }

    @Test
    fun `planPages_duplicate_frame_numbers_do_not_collapse_slots`() {
        val photos = listOf(photo("A", 1), photo("A", 1), photo("A", 1))
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        // associateBy keeps last photo per frame; pageCount from maxFrame=1 -> 1 page
        assertEquals(1, pages.size)
        assertEquals(1, pages[0].filledCount)
        // printedCount reflects unique frames actually output
        val coverage = ContactSheetSourcePolicy.coverage(photos, layout2x2)
        assertEquals(3, coverage.photoCount)
        assertEquals(1, coverage.printedCount)
        assertFalse(coverage.allPhotosPrinted)
    }

    @Test
    fun `planPages_invalid_frame_0_gap_protection`() {
        val photos = listOf(photo("A", 0), photo("A", 1))
        val pages = ContactSheetSourcePolicy.planPages(photos, layout2x2)

        assertEquals(1, pages.size)
        // frame 0 -> expectedFrameNumber 1 slot; frame 1 -> expectedFrameNumber 2 slot
        // maxFrame = max(0,1) = 1 -> pageCount = ceil(1/4) = 1
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
    }

    @Test
    fun `coverage_highest_effective_frame_number_tracks_max_frame`() {
        val photos = listOf(photo("A", 1), photo("A", 10))
        val coverage = ContactSheetSourcePolicy.coverage(photos, layout2x2)

        assertEquals(2, coverage.photoCount)
        assertEquals(10, coverage.highestEffectiveFrameNumber)
        assertEquals(3, coverage.pageCount) // ceil(10/4)=3
    }
}
