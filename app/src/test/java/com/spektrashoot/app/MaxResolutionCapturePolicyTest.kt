package com.spektrashoot.app

import com.spektrashoot.app.camera.MaxResolutionCapturePolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.3 slice 2 — truth table for an HONEST SENSOR_PIXEL_MODE capture request.
 * The device must advertise ULTRA_HIGH_RESOLUTION_SENSOR AND expose a
 * maximum-resolution RAW stream; the returned CaptureResult must confirm the
 * requested pixel mode, otherwise the capture is NOT claimed as max-res.
 */
class MaxResolutionCapturePolicyTest {

    @Test
    fun defaultModeNeverRequestsMaximumResolution() {
        val p = MaxResolutionCapturePolicy.request(pixelMode = MaxResolutionCapturePolicy.MODE_DEFAULT)
        assertFalse(p.useMaximumResolution)
        assertNull(p.captureRequestValue)
        assertEquals("DEFAULT", p.label)
    }

    @Test
    fun maximumModeWithoutCapabilityIsRefusedWithHonestReason() {
        val p = MaxResolutionCapturePolicy.request(
            pixelMode = MaxResolutionCapturePolicy.MODE_MAXIMUM_RESOLUTION,
            capabilityDeclared = false
        )
        assertFalse(p.useMaximumResolution)
        assertNull(p.captureRequestValue)
        assertTrue(p.reason!!.contains("ULTRA_HIGH"))
    }

    @Test
    fun maximumModeWithoutMaxResRawSizesIsRefused() {
        val p = MaxResolutionCapturePolicy.request(
            pixelMode = MaxResolutionCapturePolicy.MODE_MAXIMUM_RESOLUTION,
            capabilityDeclared = true,
            maxResRawSizes = emptyList()
        )
        assertFalse(p.useMaximumResolution)
        assertTrue(p.reason!!.contains("MAX_RES_RAW_SIZE"))
    }

    @Test
    fun maximumModeWithCapabilityAndSizesIsAccepted() {
        val p = MaxResolutionCapturePolicy.request(
            pixelMode = MaxResolutionCapturePolicy.MODE_MAXIMUM_RESOLUTION,
            capabilityDeclared = true,
            maxResRawSizes = listOf("8160x6144")
        )
        assertTrue(p.useMaximumResolution)
        assertEquals(MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION, p.captureRequestValue)
        assertNull(p.reason)
        assertEquals("MAXIMUM_RESOLUTION", p.label)
    }

    @Test
    fun captureResultMustConfirmTheRequestedPixelMode() {
        // Requested MAXIMUM_RESOLUTION but HAL returned DEFAULT -> not verified.
        val v = MaxResolutionCapturePolicy.verifyCaptureResult(
            requestedMax = true,
            resultPixelMode = MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_DEFAULT
        )
        assertFalse(v.verified)
        assertTrue(v.reason!!.contains("PIXEL_MODE_MISMATCH"))
    }

    @Test
    fun captureResultWithNoPixelModeKeyIsNotVerified() {
        val v = MaxResolutionCapturePolicy.verifyCaptureResult(requestedMax = true, resultPixelMode = null)
        assertFalse(v.verified)
        assertTrue(v.reason!!.contains("PIXEL_MODE_ABSENT"))
    }

    @Test
    fun captureResultConfirmingMaximumModeIsVerified() {
        val v = MaxResolutionCapturePolicy.verifyCaptureResult(
            requestedMax = true,
            resultPixelMode = MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
        )
        assertTrue(v.verified)
        assertNull(v.reason)
    }

    @Test
    fun defaultCaptureDoesNotNeedPixelModeVerification() {
        val v = MaxResolutionCapturePolicy.verifyCaptureResult(requestedMax = false, resultPixelMode = null)
        assertTrue(v.verified)
        assertNull(v.reason)
    }

    @Test
    fun sdkConstantsMatchCameraMetadata() {
        assertEquals(0, MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_DEFAULT)
        assertEquals(1, MaxResolutionCapturePolicy.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
    }

    @Test
    fun maxResRawSizeIsChosenByPixelCountNotListOrder() {
        val size = MaxResolutionCapturePolicy.largestMaxResRawSize(listOf("4032x3024", "8160x6144", "1920x1080"))
        assertEquals("8160x6144", size)
    }

    @Test
    fun unknownSizeStringsAreIgnored() {
        assertNull(MaxResolutionCapturePolicy.largestMaxResRawSize(listOf("bogus", "", null)))
        assertEquals("4000x3000", MaxResolutionCapturePolicy.largestMaxResRawSize(listOf("bogus", "4000x3000")))
    }
}
