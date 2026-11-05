package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.HighResCapabilityPolicy
import com.spektrashoot.app.diagnostics.SensorFacts
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.3 slice 1 — truth-table tests for the platform-neutral high-resolution /
 * computational capability model. Iron Law: this file is written BEFORE the
 * production class so the first run fails with "Unresolved reference".
 *
 * The whole point: never claim SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION, ultra-high
 * RAW sizes, or OEM extensions that the device did not actually advertise.
 */
class HighResCapabilityPolicyTest {

    private fun ultraHigh() = SensorFacts(
        cameraId = "0",
        capabilityInts = intArrayOf(HighResCapabilityPolicy.CAP_RAW, HighResCapabilityPolicy.CAP_ULTRA_HIGH_RESOLUTION_SENSOR),
        defaultRawSizes = listOf("4032x3024"),
        defaultJpegSizes = listOf("4032x3024", "1920x1080"),
        maximumResolutionRawSizes = listOf("8160x6144"),
        maximumResolutionJpegSizes = listOf("8160x6144"),
        binningFactor = "2x2",
        pixelArraySizeMaximumResolution = "8192x6144",
        hasMaximumResolutionStreamMap = true
    )

    @Test
    fun noUltraHighCapability_offersOnlyDefaultPixelMode() {
        val facts = ultraHigh().copy(
            capabilityInts = intArrayOf(HighResCapabilityPolicy.CAP_RAW),
            hasMaximumResolutionStreamMap = false,
            maximumResolutionRawSizes = emptyList(),
            maximumResolutionJpegSizes = emptyList()
        )
        val cap = HighResCapabilityPolicy.from(facts)
        assertFalse(cap.ultraHighResolutionSensor)
        assertEquals(listOf(HighResCapabilityPolicy.MODE_DEFAULT), cap.availablePixelModes)
        assertTrue(cap.maximumResolutionRawSizes.isEmpty())
        assertNotNull(cap.maxResolutionClaimReason)
        assertTrue(HighResCapabilityPolicy.validate(cap).isEmpty())
    }

    @Test
    fun ultraHighCapabilityButNoMaxResStreamMap_maximumResolutionIsNotOffered() {
        val facts = ultraHigh().copy(
            hasMaximumResolutionStreamMap = false,
            maximumResolutionRawSizes = emptyList(),
            maximumResolutionJpegSizes = emptyList()
        )
        val cap = HighResCapabilityPolicy.from(facts)
        assertTrue(cap.ultraHighResolutionSensor)
        assertFalse(cap.availablePixelModes.contains(HighResCapabilityPolicy.MODE_MAXIMUM_RESOLUTION))
        assertTrue("reason must explain missing stream map", cap.maxResolutionClaimReason!!.contains("STREAM_MAP"))
        assertTrue(HighResCapabilityPolicy.validate(cap).isEmpty())
    }

    @Test
    fun ultraHighCapabilityWithMapAndSizes_offersMaximumResolution() {
        val cap = HighResCapabilityPolicy.from(ultraHigh())
        assertTrue(cap.ultraHighResolutionSensor)
        assertTrue(cap.availablePixelModes.contains(HighResCapabilityPolicy.MODE_DEFAULT))
        assertTrue(cap.availablePixelModes.contains(HighResCapabilityPolicy.MODE_MAXIMUM_RESOLUTION))
        assertEquals(listOf("8160x6144"), cap.maximumResolutionRawSizes)
        assertEquals("2x2", cap.binningFactor)
        assertEquals("8192x6144", cap.pixelArraySizeMaximumResolution)
        assertNull(cap.maxResolutionClaimReason)
        assertTrue(HighResCapabilityPolicy.validate(cap).isEmpty())
    }

    @Test
    fun rawCapabilityWithoutRawSizes_isNotClaimedAsRaw() {
        val facts = ultraHigh().copy(capabilityInts = intArrayOf(HighResCapabilityPolicy.CAP_RAW), defaultRawSizes = emptyList())
        val cap = HighResCapabilityPolicy.from(facts)
        assertFalse("RAW cap but no sizes must not claim RAW", cap.supportsRawSensor)
    }

    @Test
    fun rawCapabilityWithSizes_isClaimedAsRaw() {
        val cap = HighResCapabilityPolicy.from(ultraHigh())
        assertTrue(cap.supportsRawSensor)
        assertEquals(listOf("4032x3024"), cap.defaultRawSizes)
    }

    @Test
    fun oemExtensionsAreHonestWhenNotQueried() {
        val cap = HighResCapabilityPolicy.from(ultraHigh())
        assertEquals("NOT_QUERIED", cap.oemExtensionStatus)
        assertTrue(cap.oemExtensionModes.isEmpty())
    }

    @Test
    fun oemExtensionModesArePreservedWhenQueried() {
        val facts = ultraHigh().copy(
            oemExtensionStatus = "QUERIED",
            oemExtensionModes = listOf("HDR", "NIGHT")
        )
        val cap = HighResCapabilityPolicy.from(facts)
        assertEquals("QUERIED", cap.oemExtensionStatus)
        assertEquals(listOf("HDR", "NIGHT"), cap.oemExtensionModes)
    }

    @Test
    fun validateFlagsForgedMaximumResolutionModeWithoutCapability() {
        val cap = HighResCapabilityPolicy.from(ultraHigh()).copy(
            ultraHighResolutionSensor = false,
            availablePixelModes = listOf(HighResCapabilityPolicy.MODE_DEFAULT, HighResCapabilityPolicy.MODE_MAXIMUM_RESOLUTION)
        )
        val v = HighResCapabilityPolicy.validate(cap)
        assertTrue(v.any { it.startsWith("MAX_RES_MODE_WITHOUT_ULTRA_HIGH") })
    }

    @Test
    fun validateFlagsMaxResSizesWithoutCapability() {
        val cap = HighResCapabilityPolicy.from(ultraHigh()).copy(
            ultraHighResolutionSensor = false,
            maximumResolutionRawSizes = listOf("8160x6144")
        )
        val v = HighResCapabilityPolicy.validate(cap)
        assertTrue(v.any { it.startsWith("MAX_RES_SIZES_WITHOUT_ULTRA_HIGH") })
    }

    @Test
    fun validateFlagsMaximumResolutionModeWithNoSizes() {
        val cap = HighResCapabilityPolicy.from(ultraHigh()).copy(
            availablePixelModes = listOf(HighResCapabilityPolicy.MODE_DEFAULT, HighResCapabilityPolicy.MODE_MAXIMUM_RESOLUTION),
            maximumResolutionRawSizes = emptyList(),
            maximumResolutionJpegSizes = emptyList()
        )
        val v = HighResCapabilityPolicy.validate(cap)
        assertTrue(v.any { it.startsWith("MAX_RES_MODE_WITHOUT_SIZES") })
    }

    @Test
    fun androidCapabilityConstantsMatchSdk36() {
        // CameraMetadata: ULTRA_HIGH_RESOLUTION_SENSOR=16, RAW=3
        assertEquals(16, HighResCapabilityPolicy.CAP_ULTRA_HIGH_RESOLUTION_SENSOR)
        assertEquals(3, HighResCapabilityPolicy.CAP_RAW)
        assertEquals("DEFAULT", HighResCapabilityPolicy.MODE_DEFAULT)
        assertEquals("MAXIMUM_RESOLUTION", HighResCapabilityPolicy.MODE_MAXIMUM_RESOLUTION)
    }

    @Test
    fun toJsonEmitsHonestFieldsAndIsStable() {
        val cap = HighResCapabilityPolicy.from(ultraHigh())
        val j = cap.toJson()
        assertEquals("0", j.getString("cameraId"))
        assertTrue(j.getBoolean("ultraHighResolutionSensor"))
        assertEquals("2x2", j.getString("binningFactor"))
        assertEquals("NOT_QUERIED", j.getString("oemExtensionStatus"))
        assertEquals("MAXIMUM_RESOLUTION", j.getJSONArray("availablePixelModes").getString(1))
    }

    @Test
    fun defaultSizeListsArePreservedVerbatim() {
        val cap = HighResCapabilityPolicy.from(ultraHigh())
        assertEquals(listOf("4032x3024", "1920x1080"), cap.defaultJpegSizes)
        assertEquals(listOf("4032x3024"), cap.defaultRawSizes)
    }
}
