package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetSourcePolicy
import com.spektrashoot.app.library.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun rollFacts(rollId: String = "roll-1", capacity: Int = 36): ContactSheetSourcePolicy.RollFacts =
        ContactSheetSourcePolicy.RollFacts(
            rollId = rollId,
            rollName = "卷 $rollId",
            filmStock = "Kodak Portra 400",
            capacity = capacity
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
        // Fix A: expectedFrameNumber preserved as real frame numbers
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
        assertEquals(4, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
    }

    @Test
    fun `planPages single page with empty slots filled as null`() {
        val photos = listOf(photo(1), photo(2)) // 2 photos, 6 slots
        val layout = ContactSheetSourcePolicy.Layout(columns = 3, rows = 2) // 6 slots

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(1, pages.size)
        // Fix A: expectedFrameNumber is always sequential global position (1-based)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), pages[0].slots.map { it.expectedFrameNumber })
        // photo is null for slots where no photo exists at that frame number
        assertEquals(listOf(1, 2, null, null, null, null), pages[0].slots.map { it.photo?.frameNumber })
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
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.photo?.frameNumber })
        assertEquals(4, pages[0].filledCount)
        assertEquals(0, pages[0].missingCount)
        // Page 2: frames 5-8 (slot 4 has frame 7, slot 5 empty)
        assertEquals(1, pages[1].pageIndex)
        assertEquals(listOf(5, 6, 7, 8), pages[1].slots.map { it.expectedFrameNumber })
        assertEquals(listOf(5, 6, 7, null), pages[1].slots.map { it.photo?.frameNumber })
        assertEquals(3, pages[1].filledCount)
        assertEquals(1, pages[1].missingCount)
    }

    @Test
    fun `planPages empty photos still produces one page`() {
        val photos = emptyList<PhotoEntity>()
        val layout = ContactSheetSourcePolicy.Layout(columns = 6, rows = 6) // 36 slots

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        assertEquals(1, pages.size)
        // No photos: expectedFrameNumber is still sequential 1..36
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.take(4).map { it.expectedFrameNumber })
        assertEquals(listOf(null, null, null, null), pages[0].slots.take(4).map { it.photo?.frameNumber })
        assertEquals(0, pages[0].filledCount)
        assertEquals(36, pages[0].slots.size)
    }

    @Test
    fun `planPages preserves real frame numbers with gaps`() {
        // Fix A: photos [1, 3, 5] on 2×2 page → frame numbers must not disappear
        val photos = listOf(photo(1), photo(3), photo(5))
        val layout = ContactSheetSourcePolicy.Layout(columns = 2, rows = 2) // 4 slots per page

        val pages = ContactSheetSourcePolicy.planPages(photos, layout)

        // 3 photos ≤ 4 slots → 1 page
        assertEquals(1, pages.size)
        // expectedFrameNumber = sequential global position
        assertEquals(listOf(1, 2, 3, 4), pages[0].slots.map { it.expectedFrameNumber })
        // photo at slot 0 = frame 1, slot 1 = no photo (frame 2 missing), slot 2 = frame 3, slot 3 = no photo (frame 4 missing)
        assertEquals(listOf(1, null, 3, null), pages[0].slots.map { it.photo?.frameNumber })
        assertEquals(2, pages[0].filledCount)
        assertEquals(2, pages[0].missingCount)
    }

    @Test
    fun `planPages respects roll capacity - excludes out-of-range frame numbers`() {
        val photos = listOf(photo(1), photo(5), photo(37)) // 37 > 36 capacity
        val layout = ContactSheetSourcePolicy.Layout(columns = 6, rows = 6) // 36 slots

        val selected = ContactSheetSourcePolicy.selectPhotos(photos, capacity = 36)
        val pages = ContactSheetSourcePolicy.planPages(selected, layout)

        assertEquals(2, selected.size)
        assertEquals(1, pages.size)
        // take(2): slots 0,1 → expectedFrameNumber = 1,2 (sequential positions)
        assertEquals(listOf(1, 2), pages[0].slots.take(2).map { it.expectedFrameNumber })
        // photo at slot 0 = frame 1, slot 1 = no photo (frame 2 missing), photo(5) is at slot 4
        assertEquals(listOf(1, null), pages[0].slots.take(2).map { it.photo?.frameNumber })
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

    // ── Fix C: same-roll protection ──
    @Test
    fun `resolve rejects null explicitRollId`() {
        val source = ContactSheetSourcePolicy.resolve(
            explicitRollId = null,
            activeRollId = "roll-1",
            browsingRollId = "roll-2",
            facts = mapOf("roll-1" to rollFacts("roll-1")),
            photosByRoll = mapOf("roll-1" to listOf(photo(1)))
        )
        assertFalse(source.valid)
        assertNull(source.rollId)
        assertEquals("EXPLICIT_ROLL_ID_REQUIRED", source.reason)
    }

    @Test
    fun `resolve rejects roll not in facts`() {
        val source = ContactSheetSourcePolicy.resolve(
            explicitRollId = "roll-99",
            activeRollId = "roll-1",
            browsingRollId = "roll-2",
            facts = mapOf("roll-1" to rollFacts("roll-1")),
            photosByRoll = mapOf("roll-1" to listOf(photo(1)))
        )
        assertFalse(source.valid)
        assertEquals("roll-99", source.rollId)
        assertEquals("ROLL_NOT_FOUND", source.reason)
    }

    @Test
    fun `resolve returns photos only from explicit roll, ignores activeRollId`() {
        // Fix C: even if activeRollId points to a different roll, output comes from explicitRollId
        val facts = mapOf(
            "roll-A" to rollFacts("roll-A", capacity = 36),
            "roll-B" to rollFacts("roll-B", capacity = 36)
        )
        val photosByRoll = mapOf(
            "roll-A" to listOf(photo(1, "roll-A"), photo(2, "roll-A"), photo(3, "roll-A")),
            "roll-B" to listOf(photo(10, "roll-B"), photo(20, "roll-B"))
        )

        // Browsing roll B but explicitly requesting roll A
        val source = ContactSheetSourcePolicy.resolve(
            explicitRollId = "roll-A",
            activeRollId = "roll-B",   // UI says roll B is active — must be ignored
            browsingRollId = "roll-B", // UI says roll B is being browsed — must be ignored
            facts = facts,
            photosByRoll = photosByRoll
        )

        assertTrue(source.valid)
        assertEquals("roll-A", source.rollId)
        assertEquals(3, source.photos.size)
        assertTrue(source.photos.all { it.rollId == "roll-A" })
        assertFalse(source.photos.any { it.rollId == "roll-B" })
    }

    @Test
    fun `resolve filters out photos belonging to another roll`() {
        // Fix C: photos with a different rollId must be excluded even if they exist in photosByRoll
        val facts = mapOf("roll-A" to rollFacts("roll-A", capacity = 36))
        val photosByRoll = mapOf(
            "roll-A" to listOf(
                photo(1, "roll-A"),
                photo(2, "roll-B") // cross-roll contamination — must be filtered
            )
        )

        val source = ContactSheetSourcePolicy.resolve(
            explicitRollId = "roll-A",
            activeRollId = "roll-A",
            browsingRollId = "roll-A",
            facts = facts,
            photosByRoll = photosByRoll
        )

        assertTrue(source.valid)
        assertEquals(1, source.photos.size)
        assertEquals(1, source.photos[0].frameNumber)
    }

    @Test
    fun `resolve filters out-of-capacity frame numbers`() {
        val facts = mapOf("roll-A" to rollFacts("roll-A", capacity = 12)) // 120 film, 12 frames
        val photosByRoll = mapOf(
            "roll-A" to listOf(
                photo(1, "roll-A"),
                photo(12, "roll-A"),
                photo(13, "roll-A") // out of capacity — must be excluded
            )
        )

        val source = ContactSheetSourcePolicy.resolve(
            explicitRollId = "roll-A",
            activeRollId = "roll-A",
            browsingRollId = "roll-A",
            facts = facts,
            photosByRoll = photosByRoll
        )

        assertTrue(source.valid)
        assertEquals(2, source.photos.size)
        assertEquals(listOf(1, 12), source.photos.map { it.frameNumber })
    }

    @Test
    fun `metadata reports rollId and photoCount`() {
        val source = ContactSheetSourcePolicy.Source(
            valid = true,
            rollId = "roll-A",
            sheetName = "卷 A",
            filmLabel = "Kodak Portra 400",
            photos = listOf(photo(1), photo(2))
        )
        val meta = ContactSheetSourcePolicy.metadata(source)
        assertEquals("roll-A", meta["rollId"])
        assertEquals("卷 A", meta["sheetName"])
        assertEquals("Kodak Portra 400", meta["filmLabel"])
        assertEquals(2, meta["photoCount"])
    }
}
