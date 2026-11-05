package com.spektrashoot.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureAspectRatioTest {
    @Test
    fun captureRatiosUsePortraitPreviewButKeepLandscapeIds() {
        assertEquals(0.75f, CaptureAspectRatio.FOUR_THREE.previewAspectRatio(true), 0.0001f)
        assertEquals(4f / 3f, CaptureAspectRatio.FOUR_THREE.previewAspectRatio(false), 0.0001f)
        assertEquals(9f / 16f, CaptureAspectRatio.SIXTEEN_NINE.previewAspectRatio(true), 0.0001f)
        assertEquals(CaptureAspectRatio.FOUR_THREE, CaptureAspectRatio.fromId("unknown"))
    }

    @Test
    fun paperAspectIsIndependentFromPhysicalFilmFormat() {
        val squareCapture = PaperAspectRatio.CAPTURE.aspectRatioForSource(
            sourceWidth = 1200,
            sourceHeight = 1600,
            captureAspectRatioId = "1:1",
            filmFormat = "35mm"
        )
        assertEquals(1f, squareCapture!!, 0.0001f)

        val legacy645 = PaperAspectRatio.LEGACY_FILM.aspectRatioForSource(
            sourceWidth = 1200,
            sourceHeight = 1600,
            captureAspectRatioId = "4:3",
            filmFormat = "645"
        )
        assertEquals(0.8f, legacy645!!, 0.0001f)
        assertNull(
            PaperAspectRatio.ORIGINAL.aspectRatioForSource(
                1200, 1600, "4:3", "6x6"
            )
        )
    }

    @Test
    fun paperFitModesFallBackToFill() {
        assertEquals(PaperFitMode.FIT, PaperFitMode.fromId("fit"))
        assertEquals(PaperFitMode.FILL, PaperFitMode.fromId("unknown"))
    }
}
