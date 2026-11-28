package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-01 — 手動曝光/對焦的夾限與拒絕。
 *
 * 這裡的重點是「夾限」與「拒絕」不能混為一談：
 *
 *  - 夾限 = 值物理上說得通，只是超出這台相機。使用者要「盡量高」，
 *    壓到上限是符合意圖的。
 *  - 拒絕 = 值本身不合法或能力不存在。夾到某個數字等於替使用者
 *    決定一個他沒要求的東西。
 *
 * 兩者混淆的後果是把「不支援」顯示成「已套用到邊界值」。
 */
class ManualExposurePolicyTest {

    private fun caps(
        cameraId: String = "0",
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..3200,
        exposureTimeRangeNs: LongRange? = 1_000L..100_000_000L,
        maxFrameDurationNs: Long? = 200_000_000L,
        minFocusDistanceDiopters: Float? = 10f,
        afModes: Set<Int> = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeModes: Set<Int> = setOf(ManualCameraCapabilities.AE_MODE_OFF)
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = supportsManualSensor,
        isoRange = isoRange,
        exposureTimeRangeNs = exposureTimeRangeNs,
        maxFrameDurationNs = maxFrameDurationNs,
        minFocusDistanceDiopters = minFocusDistanceDiopters,
        afAvailableModes = afModes,
        aeAvailableModes = aeModes
    )

    // ------------------------------------------------ 曝光：原值

    @Test
    fun inRangeValuesPassThroughExactly() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 400, 16_666_667L)
        assertTrue("應為 Exact，得到 $v", v is ManualExposurePolicy.Verdict.Exact)
        v as ManualExposurePolicy.Verdict.Exact
        assertEquals(400, v.iso)
        assertEquals(16_666_667L, v.exposureTimeNs)
    }

    @Test
    fun boundaryValuesAreExactNotClamped() {
        val low = ManualExposurePolicy.evaluateExposure(caps(), 100, 1_000L)
        assertTrue("下限應視為 Exact，得到 $low", low is ManualExposurePolicy.Verdict.Exact)

        val high = ManualExposurePolicy.evaluateExposure(caps(), 3200, 100_000_000L)
        assertTrue("上限應視為 Exact，得到 $high", high is ManualExposurePolicy.Verdict.Exact)
    }

    // ------------------------------------------------ 曝光：夾限

    @Test
    fun isoAboveRangeIsClampedNotRejected() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 6400, 16_666_667L)
        assertTrue("應為 Clamped，得到 $v", v is ManualExposurePolicy.Verdict.Clamped)
        v as ManualExposurePolicy.Verdict.Clamped
        assertEquals(3200, v.iso)
        assertEquals(16_666_667L, v.exposureTimeNs)
        assertTrue("isoClamped 應為真", v.isoClamped)
        assertEquals("曝光時間未超出範圍，不該標記為夾限", false, v.exposureClamped)
    }

    @Test
    fun isoBelowRangeIsClamped() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 50, 16_666_667L)
        v as ManualExposurePolicy.Verdict.Clamped
        assertEquals(100, v.iso)
        assertTrue(v.isoClamped)
    }

    @Test
    fun exposureAboveRangeIsClamped() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 400, 500_000_000L)
        v as ManualExposurePolicy.Verdict.Clamped
        assertEquals(100_000_000L, v.exposureTimeNs)
        assertTrue(v.exposureClamped)
        assertEquals(false, v.isoClamped)
    }

    @Test
    fun exposureIsCappedByMaxFrameDurationEvenWhenExposureRangeAllowsMore() {
        // HAL 回報曝光上限 100ms，但 maxFrameDuration 只有 50ms。
        // 直接送 100ms 會讓 request 被拒或無限等待。
        val c = caps(maxFrameDurationNs = 50_000_000L)
        val v = ManualExposurePolicy.evaluateExposure(c, 400, 100_000_000L)
        assertTrue("應為 Clamped，得到 $v", v is ManualExposurePolicy.Verdict.Clamped)
        v as ManualExposurePolicy.Verdict.Clamped
        assertEquals(50_000_000L, v.exposureTimeNs)
        assertTrue("被幀長上限夾住也算夾限", v.exposureClamped)
    }

    // ------------------------------------------------ 曝光：拒絕

    @Test
    fun unsupportedSensorIsRejectedWithReason() {
        val c = caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null)
        val v = ManualExposurePolicy.evaluateExposure(c, 400, 16_666_667L)
        assertTrue("應為 Rejected，得到 $v", v is ManualExposurePolicy.Verdict.Rejected)
        assertTrue((v as ManualExposurePolicy.Verdict.Rejected).reason.startsWith("MANUAL_SENSOR_UNSUPPORTED"))
    }

    @Test
    fun missingAeModeOffIsRejected() {
        val v = ManualExposurePolicy.evaluateExposure(caps(aeModes = setOf(1)), 400, 16_666_667L)
        v as ManualExposurePolicy.Verdict.Rejected
        assertTrue("reason 應說明 AE_MODE_OFF，得到 ${v.reason}", v.reason.startsWith("AE_MODE_OFF_UNSUPPORTED"))
    }

    @Test
    fun zeroIsoIsRejectedNotClamped() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 0, 16_666_667L)
        assertTrue("ISO=0 必須拒絕而非夾到下限，得到 $v", v is ManualExposurePolicy.Verdict.Rejected)
        assertTrue((v as ManualExposurePolicy.Verdict.Rejected).reason.startsWith("ISO_NOT_POSITIVE"))
    }

    @Test
    fun negativeExposureIsRejectedNotClamped() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 400, -1L)
        assertTrue("負曝光時間必須拒絕，得到 $v", v is ManualExposurePolicy.Verdict.Rejected)
        assertTrue((v as ManualExposurePolicy.Verdict.Rejected).reason.startsWith("EXPOSURE_NOT_POSITIVE"))
    }

    @Test
    fun noRequestAtAllIsRejected() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), null, null)
        assertTrue(v is ManualExposurePolicy.Verdict.Rejected)
        assertTrue((v as ManualExposurePolicy.Verdict.Rejected).reason.startsWith("NO_REQUEST"))
    }

    @Test
    fun onlyIsoRequestedUsesExposureLowerBound() {
        val v = ManualExposurePolicy.evaluateExposure(caps(), 400, null)
        assertTrue("只給 ISO 也應成立，得到 $v", v is ManualExposurePolicy.Verdict.Exact)
        assertEquals(1_000L, (v as ManualExposurePolicy.Verdict.Exact).exposureTimeNs)
    }

    // ------------------------------------------------ 對焦

    @Test
    fun focusInRangeIsExact() {
        val v = ManualExposurePolicy.evaluateFocus(caps(), 2.5f)
        assertTrue(v is ManualExposurePolicy.FocusVerdict.Exact)
        assertEquals(2.5f, (v as ManualExposurePolicy.FocusVerdict.Exact).diopters, 0.0001f)
    }

    @Test
    fun infinityFocusIsAllowed() {
        val v = ManualExposurePolicy.evaluateFocus(caps(), 0f)
        assertTrue("屈光度 0 = 無限遠，是合法值", v is ManualExposurePolicy.FocusVerdict.Exact)
    }

    @Test
    fun focusBeyondNearestIsClamped() {
        val v = ManualExposurePolicy.evaluateFocus(caps(minFocusDistanceDiopters = 10f), 20f)
        assertTrue(v is ManualExposurePolicy.FocusVerdict.Clamped)
        v as ManualExposurePolicy.FocusVerdict.Clamped
        assertEquals(10f, v.diopters, 0.0001f)
        assertTrue(v.wasBeyondNearest)
    }

    @Test
    fun negativeFocusIsRejectedNotClampedToInfinity() {
        val v = ManualExposurePolicy.evaluateFocus(caps(), -1f)
        assertTrue(
            "負屈光度必須拒絕；夾到 0 等於偷偷改成無限遠",
            v is ManualExposurePolicy.FocusVerdict.Rejected
        )
        assertTrue((v as ManualExposurePolicy.FocusVerdict.Rejected).reason.startsWith("FOCUS_NEGATIVE"))
    }

    @Test
    fun nanFocusIsRejected() {
        val v = ManualExposurePolicy.evaluateFocus(caps(), Float.NaN)
        assertTrue(v is ManualExposurePolicy.FocusVerdict.Rejected)
        assertTrue((v as ManualExposurePolicy.FocusVerdict.Rejected).reason.startsWith("FOCUS_NOT_A_NUMBER"))
    }

    @Test
    fun fixedFocusLensRejectsManualFocus() {
        val v = ManualExposurePolicy.evaluateFocus(caps(minFocusDistanceDiopters = 0f), 2f)
        v as ManualExposurePolicy.FocusVerdict.Rejected
        assertTrue("reason 應說明固定對焦，得到 ${v.reason}", v.reason.startsWith("FIXED_FOCUS_LENS"))
    }

    @Test
    fun missingFocusDistanceIsRejected() {
        val v = ManualExposurePolicy.evaluateFocus(caps(minFocusDistanceDiopters = null), 2f)
        v as ManualExposurePolicy.FocusVerdict.Rejected
        assertTrue(v.reason.startsWith("FOCUS_DISTANCE_MISSING"))
    }

    // ------------------------------------------------ 可用性對應

    @Test
    fun availabilityDistinguishesUnsupportedFromPartial() {
        assertEquals(
            ManualExposurePolicy.Availability.UNSUPPORTED,
            ManualExposurePolicy.exposureAvailability(
                caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null)
            )
        )
        assertEquals(
            ManualExposurePolicy.Availability.PARTIAL,
            ManualExposurePolicy.exposureAvailability(caps(isoRange = null))
        )
        assertEquals(
            ManualExposurePolicy.Availability.AVAILABLE,
            ManualExposurePolicy.exposureAvailability(caps())
        )
    }
}

// R9.8-C3-04：快門顯示格式。放在這裡而不是 UI 測試，是因為格式本身
// 是攝影領域知識，而且純 JVM 就能釘住，不必把 Compose 拉進單元測試。
class ManualShutterFormatTest {

    @Test
    fun commonShutterSpeedsReadAsPhotographicFractions() {
        assertEquals("1/60s", ManualExposurePolicy.formatShutter(16_666_667L))
        assertEquals("1/125s", ManualExposurePolicy.formatShutter(8_000_000L))
        assertEquals("1/1000s", ManualExposurePolicy.formatShutter(1_000_000L))
    }

    @Test
    fun oneSecondAndLongerUseSecondNotation() {
        assertEquals("1.0s", ManualExposurePolicy.formatShutter(1_000_000_000L))
        assertEquals("2.0s", ManualExposurePolicy.formatShutter(2_000_000_000L))
    }

    @Test
    fun nonPositiveReadsAsDashNotZero() {
        // 0 或負數不是合法的曝光時間；顯示 "1/0s" 會讓使用者以為相機壞了。
        assertEquals("—", ManualExposurePolicy.formatShutter(0L))
        assertEquals("—", ManualExposurePolicy.formatShutter(-1L))
    }

    @Test
    fun subMillisecondSpeedsStillProduceAFraction() {
        val label = ManualExposurePolicy.formatShutter(100_000L)
        assertTrue("應為分數格式，得到 $label", label.startsWith("1/"))
    }
}
