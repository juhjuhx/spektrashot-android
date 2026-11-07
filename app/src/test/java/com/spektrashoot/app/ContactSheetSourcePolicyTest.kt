package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetSourcePolicy
import com.spektrashoot.app.library.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactSheetSourcePolicyTest {

    private fun photo(frame: Int, rollId: String = "roll-1", photoId: String = "p$frame"): PhotoEntity =
        com.spektrashoot.app.library.PhotoEntity(
            photoId = photoId,
            rollId = rollId,
            frameNumber = frame,
            originalAssetUri = "file:///original/$photoId",
            processedAssetUri = null,
            recipeSnapshotJson = null,
            captureTimestamp = 1000L + frame,
            renderStatus = "pending",
            sha256 = null
        )

    @Test
    fun `selectPhotos returns all photos without truncation`() {
        val photos = listOf(photo(1), photo(2), photo(3), photo(4), photo(5))

        val selected = ContactSheetSourcePolicy.selectPhotos(photos)

        assertEquals(5, selected.size)
        assertEquals(listOf(1, 2, 3, 4, 5), selected.map { it.frameNumber })
    }

    @Test
    fun `planPages single page when photos fit slots`() {
        val photos = listOf(photo(1), photo(2), photo(3), photo(4))
        val layout = ContactSheetSourcePolicy.Layout(columns = 2, rows = 2) // 4 slots

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(1, pages.size)
        assertEquals(listOf(1, 2, 3, 4), pages[0].frameNumbers.map { it })
        assertEquals(4, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
    }

    @Test
    fun `planPages single page with empty slots filled as null`() {
        val photos = listOf(photo(1), photo(2)) // 2 photos, 6 slots
        val layout = ContactSheetSourcePolicy.Layout(columns = 3, rows = 2) // 6 slots

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(1, pages.size)
        assertEquals(listOf(1, 2, null, null, null, null), pages[0].frameNumbers.map { it })
        assertEquals(2, pages[0].filledCount)
        assertEquals(4, pages[0].missingCount)
    }

    @Test
    fun `planPages multi-page when photos exceed slots`() {
        val photos = (1..7).map { photo(it) } // 7 photos
        val layout = ContactSheetSourcePolicy.Layout(columns = 2, rows = 2) // 4 slots per page

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(2, pages.size)
        // Page 1: frames 1-4
        assertEquals(0, pages[0].pageIndex)
        assertEquals(2, pages[0].pageCount)
        assertEquals(listOf(1, 2, 3, 4), pages[0].frameNumbers.map { it })
        assertEquals(4, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
        // Page 2: frames 5-7 + 1 empty slot
        assertEquals(1, pages[1].pageIndex)
        assertEquals(listOf(5, 6, 7, null), pages[1].frameNumbers.map { it })
        assertEquals(3, pages[1].filledCount)
        assertEquals(1, pages[1].missingCount)
    }

    @Test
    fun `planPages empty photos still produces one page`() {
        val photos = emptyList<PhotoEntity>()
        val layout = ContactSheetSourcePolicy.Layout(columns = 6, rows = 6) // 36 slots

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(1, pages.size)
        assertEquals(listOf(null, null, null, null), pages[0].frameNumbers.take(4).map { it }) // leading nulls
        assertEquals(0, pages[0].filledCount)
        assertEquals(36, pages[0].frameNumbers.size)
    }

    @Test
    fun `planPages respects roll capacity - excludes out-of-range frame numbers`() {
        val photos = listOf(photo(1), photo(5), photo(37)) // 37 > 36 capacity
        val layout = ContactSheetSourcePolicy.Layout(columns = 6, rows = 6) // 36 slots

        val selected = ContactSheetSourcePolicy.selectPhotos(photos, capacity = 36)
        val pages = ContactSheetSourcePolicy.planPages(selected, layout)

        assertEquals(2, selected.size)
        assertEquals(1, pages.size)
        assertEquals(listOf(1, 5), pages[0].frameNumbers.take(2).map { it })
    }

    @Test
    fun `coverage allPhotosPrinted true when photos fit`() {
        val photos = listOf(photo(1), photo(2), photo(3))
        val layout = ContactSheetSourcePolicy.Layout(columns = 4, rows = 4) // 16 slots

        val coverage = ContactSheetSourcePolicy.coverage(photos, layout)

        assertTrue(coverage.allPhotosPrinted)
        assertEquals(3, coverage.printedCount)
        assertEquals(3, coverage.photoCount)
        assertEquals(1, coverage.pageCount)
    }

    @Test
    fun `coverage allPhotosPrinted true across multiple pages`() {
        val photos = (1..40).map { photo(it) } // 40 photos > 36 slots
        val layout = ContactSheetSourcePolicy.Layout(columns = 6, rows = 6) // 36 slots per page

        val coverage = ContactSheetSourcePolicy.coverage(photos, layout)

        assertTrue(coverage.allPhotosPrinted)
        assertEquals(40, coverage.photoCount)
        assertEquals(40, coverage.printedCount)
        assertEquals(2, coverage.pageCount)
    }
}
