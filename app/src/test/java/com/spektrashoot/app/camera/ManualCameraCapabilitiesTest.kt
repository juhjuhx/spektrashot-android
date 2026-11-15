package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-01 — 能力契約。
 *
 * 這裡釘住的不是「程式有沒有把欄位存起來」，而是三個會讓 UI 說謊的規則：
 *
 *  1. 不支援 MANUAL_SENSOR 的鏡頭不得帶任何 ISO / 曝光範圍。
 *  2. 「有 MANUAL_SENSOR」不等於「能手動曝光」——還需要 AE_MODE_OFF
 *     與兩個範圍都在。
 *  3. 固定對焦鏡頭（minFocusDistance = 0）不算能手動對焦。
 *
 * 這三條如果只寫在註解裡，下一個為了「讓 UI 有東西顯示」而補預設值的人
 * 就會把它們全部繞過去，而且不會有任何測試變紅。
 */
class ManualCameraCapabilitiesTest {

    private fun caps(
        cameraId: String = "0",
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..3200,
        exposureTimeRangeNs: LongRange? = 1_000L..100_000_000L,
        maxFrameDurationNs: Long? = 200_000_000L,
        minFocusDistanceDiopters: Float? = 10f,
        afModes: Set<Int> = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeModes: Set<Int> = setOf(ManualCameraCapabilities.AE_MODE_OFF),
        isLogical: Boolean = false,
        physicalIds: List<String> = emptyList()
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = isLogical,
        physicalCameraIds = physicalIds,
        supportsManualSensor = supportsManualSensor,
        isoRange = isoRange,
        exposureTimeRangeNs = exposureTimeRangeNs,
        maxFrameDurationNs = maxFrameDurationNs,
        minFocusDistanceDiopters = minFocusDistanceDiopters,
        afAvailableModes = afModes,
        aeAvailableModes = aeModes
    )

    // ------------------------------------------------ 不捏造範圍

    @Test
    fun unsupportedCameraCannotCarryAnIsoRange() {
        val thrown = runCatching {
            caps(supportsManualSensor = false, isoRange = 100..3200)
        }.exceptionOrNull()
        assertTrue(
            "不支援 MANUAL_SENSOR 卻帶 ISO 範圍，必須在建構時就失敗；得到 $thrown",
            thrown is IllegalArgumentException
        )
    }

    @Test
    fun unsupportedCameraCannotCarryAnExposureRange() {
        val thrown = runCatching {
            caps(supportsManualSensor = false, exposureTimeRangeNs = 1_000L..10_000L)
        }.exceptionOrNull()
        assertTrue(
            "不支援 MANUAL_SENSOR 卻帶曝光範圍，必須在建構時就失敗；得到 $thrown",
            thrown is IllegalArgumentException
        )
    }

    @Test
    fun unsupportedFactoryProducesNoRanges() {
        val c = ManualCameraCapabilities.unsupported("9", "NO_CAMERA_SERVICE")
        assertFalse(c.supportsManualSensor)
        assertNull(c.isoRange)
        assertNull(c.exposureTimeRangeNs)
        assertNull(c.maxFrameDurationNs)
        assertFalse(c.canControlExposure)
        assertFalse(c.canControlFocus)
    }

    @Test
    fun zeroOrNegativeIsoRangeIsRejected() {
        assertTrue(runCatching { caps(isoRange = 0..3200) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { caps(isoRange = 3200..100) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun negativeFocusDistanceIsRejected() {
        assertTrue(
            runCatching { caps(minFocusDistanceDiopters = -1f) }.exceptionOrNull()
                is IllegalArgumentException
        )
    }

    // ------------------------------------------------ 兩個條件的交集

    @Test
    fun manualSensorAloneDoesNotMeanExposureIsControllable() {
        // 有 MANUAL_SENSOR、有兩個範圍，但 HAL 不允許 AE_MODE_OFF。
        val c = caps(aeModes = setOf(1 /* AE_MODE_ON */))
        assertTrue("能力旗標應該為真", c.supportsManualSensor)
        assertFalse(
            "沒有 AE_MODE_OFF 就不能送 CONTROL_AE_MODE_OFF，手動曝光不可用",
            c.canControlExposure
        )
        assertEquals(
            ManualExposurePolicy.Availability.PARTIAL,
            ManualExposurePolicy.exposureAvailability(c)
        )
    }

    @Test
    fun manualSensorWithMissingIsoRangeIsOnlyPartial() {
        val c = caps(isoRange = null)
        assertFalse(c.canControlExposure)
        assertEquals(
            ManualExposurePolicy.Availability.PARTIAL,
            ManualExposurePolicy.exposureAvailability(c)
        )
    }

    @Test
    fun fullyCapableCameraCanControlExposure() {
        val c = caps()
        assertTrue(c.canControlExposure)
        assertEquals(
            ManualExposurePolicy.Availability.AVAILABLE,
            ManualExposurePolicy.exposureAvailability(c)
        )
    }

    @Test
    fun fixedFocusLensCannotBeManuallyFocused() {
        // minFocusDistance = 0 → 固定對焦，只能對無限遠。
        val c = caps(minFocusDistanceDiopters = 0f)
        assertFalse(
            "minFocusDistance=0 表示固定對焦，送 LENS_FOCUS_DISTANCE 沒有意義",
            c.canControlFocus
        )
        assertNull(c.nearestFocusDistanceM)
    }

    @Test
    fun missingFocusDistanceIsNotTreatedAsZero() {
        val c = caps(minFocusDistanceDiopters = null)
        assertFalse("未回報不等於 0", c.canControlFocus)
    }

    @Test
    fun afModeOffIsRequiredForManualFocus() {
        val c = caps(afModes = setOf(1 /* AF_MODE_AUTO */))
        assertFalse(c.canControlFocus)
        assertEquals(
            ManualExposurePolicy.Availability.UNSUPPORTED,
            ManualExposurePolicy.focusAvailability(c)
        )
    }

    @Test
    fun nearestFocusDistanceIsTheReciprocalOfDiopters() {
        val c = caps(minFocusDistanceDiopters = 10f)
        assertEquals(0.1f, c.nearestFocusDistanceM!!, 0.0001f)
    }

    // ------------------------------------------------ 診斷字串

    @Test
    fun diagnosticIsCarriedNotDerived() {
        val c = caps()
        assertEquals("", c.diagnostic)
        val withDiag = ManualCameraCapabilities.unsupported("3", "CAMERA_ID_LIST_FAILED")
        assertEquals("CAMERA_ID_LIST_FAILED", withDiag.diagnostic)
    }

    @Test
    fun physicalIdsAreKeptPerCameraId() {
        val c = caps(cameraId = "0", isLogical = true, physicalIds = listOf("2", "3", "4"))
        assertEquals("0", c.cameraId)
        assertTrue(c.isLogical)
        assertEquals(listOf("2", "3", "4"), c.physicalCameraIds)
    }
}
