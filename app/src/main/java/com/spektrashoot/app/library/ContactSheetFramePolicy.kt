package com.spektrashoot.app.library

/**
 * Maps persisted roll photos to numbered slots, preferring a rendered asset and
 * falling back to the durable original while a frame has not been developed.
 * The resolver materializes file/content URIs for the bitmap compositor.
 */
object ContactSheetFramePolicy {
    fun createFrames(
        photos: List<PhotoEntity>,
        slotCount: Int,
        resolvePath: (String?) -> String?
    ): List<ContactSheetFrame> {
        if (slotCount <= 0) return emptyList()
        val photosByFrame = photos
            .filter { it.frameNumber in 1..slotCount }
            .associateBy { it.frameNumber }

        return (1..slotCount).map { frameNumber ->
            val photo = photosByFrame[frameNumber]
            ContactSheetFrame(
                frameNumber = frameNumber,
                sourcePath = resolvePath(photo?.processedAssetUri)
                    ?: resolvePath(photo?.originalAssetUri),
                capturedAt = photo?.captureTimestamp ?: 0L
            )
        }
    }
}
