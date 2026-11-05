package com.spektrashoot.app

import com.spektrashoot.app.camera.CaptureQualityPolicy
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.camera.QualityMode
import org.junit.Assert.*
import org.junit.Test

/** R9.3 slice 2 — the UI mode list must not offer max-res on a binned sensor. */
class MaxResolutionQualityModeTest {

    private fun lens(ultra: Boolean, maxSizes: List<String>) = LensDescriptor(
        cameraId = "0",
        isLogicalCamera = false,
        lensFacing = android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
        supportedRawFormats = if (maxSizes.isNotEmpty()) listOf("RAW_SENSOR") else emptyList(),
        hardwareLevel = "LEVEL_3",
        supportsUltraHighRes = ultra,
        maximumResolutionRawSizes = maxSizes
    )

    @Test
    fun availableModesHideMaxResolutionWithoutCapability() {
        val modes = CaptureQualityPolicy().availableModes(lens(ultra = false, maxSizes = listOf("8160x6144")))
        assertFalse(modes.contains(QualityMode.MAX_RESOLUTION))
    }

    @Test
    fun availableModesHideMaxResolutionWithoutMaxResSizes() {
        val modes = CaptureQualityPolicy().availableModes(lens(ultra = true, maxSizes = emptyList()))
        assertFalse(modes.contains(QualityMode.MAX_RESOLUTION))
    }

    @Test
    fun availableModesExposeMaxResolutionWhenBothPresent() {
        val modes = CaptureQualityPolicy().availableModes(lens(ultra = true, maxSizes = listOf("8160x6144")))
        assertTrue(modes.contains(QualityMode.MAX_RESOLUTION))
    }

    @Test
    fun decideMaxResolutionRequiresDngAndMaxResPath() {
        val d = CaptureQualityPolicy().decide(
            lens(ultra = true, maxSizes = listOf("8160x6144")),
            QualityMode.MAX_RESOLUTION
        )
        assertEquals(QualityMode.MAX_RESOLUTION, d.mode)
        assertTrue(d.requiresDngPath)
        assertTrue(d.requiresMaxResolution)
        assertEquals("8160x6144", d.maxResRawSize)
    }

    @Test
    fun decideMaxResolutionOnUnsupportedLensDowngradesHonestlyToJpeg() {
        val d = CaptureQualityPolicy().decide(
            lens(ultra = false, maxSizes = emptyList()),
            QualityMode.MAX_RESOLUTION
        )
        assertFalse(d.requiresMaxResolution)
        assertFalse(d.requiresDngPath)
        assertNotNull("must state the downgrade reason", d.downgradeReason)
        assertEquals("jpeg(max)", d.outputFormatLabel)
    }
}
