package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactSheetFramePolicyTest {

    @Test
    fun `uses real processed or original assets in frame order and leaves gaps empty`() {
        val photos = listOf(
            photo(
                frameNumber = 2,
                originalUri = "original://frame-2",
                processedUri = "processed://missing",
                capturedAt = 200L
            ),
            photo(
                frameNumber = 1,
                originalUri = "original://frame-1",
                processedUri = "processed://frame-1",
                capturedAt = 100L
            )
        )
        val availablePaths = mapOf(
            "processed://frame-1" to "/roll/processed-1.jpg",
            "original://frame-1" to "/roll/original-1.jpg",
            "original://frame-2" to "/roll/original-2.jpg"
        )

        val frames = ContactSheetFramePolicy.createFrames(
            photos = photos,
            slotCount = 3,
            resolvePath = { uri -> uri?.let(availablePaths::get) }
        )

        assertEquals(3, frames.size)
        assertEquals(1, frames[0].frameNumber)
        assertEquals("/roll/processed-1.jpg", frames[0].sourcePath)
        assertEquals(100L, frames[0].capturedAt)
        assertEquals(2, frames[1].frameNumber)
        assertEquals("/roll/original-2.jpg", frames[1].sourcePath)
        assertEquals(200L, frames[1].capturedAt)
        assertEquals(3, frames[2].frameNumber)
        assertEquals(null, frames[2].sourcePath)
        assertEquals(0L, frames[2].capturedAt)
    }

    @Test
    fun `empty capacity produces no slots`() {
        assertEquals(emptyList<ContactSheetFrame>(), ContactSheetFramePolicy.createFrames(emptyList(), 0) { it })
    }

    private fun photo(
        frameNumber: Int,
        originalUri: String,
        processedUri: String?,
        capturedAt: Long
    ) = PhotoEntity(
        photoId = "photo-$frameNumber",
        rollId = "roll-1",
        frameNumber = frameNumber,
        originalAssetUri = originalUri,
        processedAssetUri = processedUri,
        recipeSnapshotJson = null,
        captureTimestamp = capturedAt,
        sha256 = null
    )
}
