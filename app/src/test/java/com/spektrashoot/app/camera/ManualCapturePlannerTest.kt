package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-03 — 手動擷取計畫。
 *
 * 這個測試釘住的是「送出去的 request 到底長什麼樣」，因為那才是相機
 * 真正會做的事。狀態機顯示得再漂亮，request 沒送對就是沒做。
 *
 * 最重要的一條：只給 ISO 或只給曝光時間時，**兩者都必須退回自動**。
 * Camera2 在 AE_MODE_OFF 之下要求 SENSOR_SENSITIVITY 與
 * SENSOR_EXPOSURE_TIME 同時在場；只送一個會讓 request 被判不合法，
 * 而錯誤訊息通常只說 "invalid request"，使用者完全看不出原因。
 */
class ManualCapturePlannerTest {

    private fun caps(
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..3200,
        exposureTimeRangeNs: LongRange? = 1_000L..100_000_000L,
        maxFrameDurationNs: Long? = 200_000_000L,
        minFocusDistanceDiopters: Float? = 10f,
        afModes: Set<Int> = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeModes: Set<Int> = setOf(ManualCameraCapabilities.AE_MODE_OFF)
    ) = ManualCameraCapabilities(
        cameraId = "0",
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

    // ------------------------------------------------ 全自動

    @Test
    fun emptyRequestPlansPureAuto() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest.NONE)
        assertFalse(p.useManualExposure)
        assertFalse(p.useManualFocus)
        assertNull(p.iso)
        assertNull(p.exposureTimeNs)
        assertNull("全自動不是降級，不該有原因", p.downgradeReason)
    }

    // ------------------------------------------------ 手動曝光

    @Test
    fun isoAndExposurePlanManualExposure() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        assertTrue(p.useManualExposure)
        assertEquals(400, p.iso)
        assertEquals(16_666_667L, p.exposureTimeNs)
        assertNull("沒有降級", p.downgradeReason)
    }

    @Test
    fun halfExposureRequestFallsBackToAutoEntirely() {
        val onlyIso = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400))
        assertFalse(
            "只給 ISO 不能開啟 AE_MODE_OFF —— Camera2 會判 request 不合法",
            onlyIso.useManualExposure
        )
        assertNull(onlyIso.iso)
        assertTrue(
            "要說明為什麼退回，得到 ${onlyIso.downgradeReason}",
            onlyIso.downgradeReason!!.startsWith("HALF_EXPOSURE_REQUEST")
        )

        val onlyExposure = ManualCapturePlanner.plan(
            caps(), ManualCaptureRequest(exposureTimeNs = 16_666_667L)
        )
        assertFalse(onlyExposure.useManualExposure)
        assertTrue(onlyExposure.downgradeReason!!.startsWith("HALF_EXPOSURE_REQUEST"))
    }

    @Test
    fun frameDurationIsAtLeastTheExposureTime() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 33_333_333L))
        assertTrue("幀長必須 >= 曝光時間", p.frameDurationNs!! >= p.exposureTimeNs!!)
        assertEquals(33_333_333L, p.frameDurationNs)
    }

    @Test
    fun longerRequestedFrameDurationIsKept() {
        val p = ManualCapturePlanner.plan(
            caps(),
            ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L),
            requestedFrameDurationNs = 100_000_000L
        )
        assertEquals("使用者要的長幀不該被縮短", 100_000_000L, p.frameDurationNs)
    }

    @Test
    fun shorterRequestedFrameDurationIsRaisedToExposureTime() {
        val p = ManualCapturePlanner.plan(
            caps(),
            ManualCaptureRequest(iso = 400, exposureTimeNs = 50_000_000L),
            requestedFrameDurationNs = 10_000_000L
        )
        assertEquals(
            "幀長不能短於曝光時間，否則 request 不合法",
            50_000_000L,
            p.frameDurationNs
        )
    }

    @Test
    fun clampedExposureStillPlansManualWithReason() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 6400, exposureTimeNs = 16_666_667L))
        assertTrue("夾限後仍應手動", p.useManualExposure)
        assertEquals(3200, p.iso)
        assertTrue(p.downgradeReason!!.startsWith("EXPOSURE_CLAMPED"))
    }

    @Test
    fun rejectedExposureFallsBackToAuto() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 0, exposureTimeNs = 16_666_667L))
        assertFalse("ISO=0 不該送出去", p.useManualExposure)
        assertTrue(p.downgradeReason!!.startsWith("EXPOSURE_DOWNGRADED"))
    }

    @Test
    fun unsupportedCameraFallsBackToAutoWithReason() {
        val c = caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null)
        val p = ManualCapturePlanner.plan(c, ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        assertFalse(p.useManualExposure)
        assertTrue(p.downgradeReason!!.startsWith("EXPOSURE_DOWNGRADED"))
    }

    @Test
    fun nullCapabilitiesFallsBackToAutoNotCrash() {
        val p = ManualCapturePlanner.plan(null, ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        assertFalse(p.useManualExposure)
        assertTrue(
            "拍得到一張自動照片，比因為狀態過期而整張失敗好",
            p.downgradeReason!!.startsWith("NO_CAPABILITIES")
        )
    }

    // ------------------------------------------------ 手動對焦

    @Test
    fun focusAlonePlansManualFocus() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(focusDiopters = 2.5f))
        assertFalse("沒有曝光要求", p.useManualExposure)
        assertTrue(p.useManualFocus)
        assertEquals(2.5f, p.focusDiopters!!, 0.0001f)
    }

    @Test
    fun manualExposureAndManualFocusCombine() {
        val p = ManualCapturePlanner.plan(
            caps(),
            ManualCaptureRequest(iso = 800, exposureTimeNs = 33_333_333L, focusDiopters = 1.5f)
        )
        assertTrue(p.useManualExposure)
        assertTrue(p.useManualFocus)
        assertTrue("兩者都成立才算全手動", p.isFullyManual)
    }

    @Test
    fun manualExposureWithAutoFocusIsLegal() {
        val p = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 800, exposureTimeNs = 33_333_333L))
        assertTrue(p.useManualExposure)
        assertFalse("沒有要求對焦就不該關閉 AF", p.useManualFocus)
        assertFalse(p.isFullyManual)
    }

    @Test
    fun fixedFocusLensDowngradesFocusButKeepsExposure() {
        val c = caps(minFocusDistanceDiopters = 0f)
        val p = ManualCapturePlanner.plan(
            c,
            ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L, focusDiopters = 2f)
        )
        assertTrue("曝光仍可手動", p.useManualExposure)
        assertFalse("固定對焦鏡頭無法手動對焦", p.useManualFocus)
        assertTrue(p.downgradeReason!!.startsWith("FOCUS_DOWNGRADED"))
    }

    @Test
    fun focusClampedIsStillManual() {
        val p = ManualCapturePlanner.plan(caps(minFocusDistanceDiopters = 10f), ManualCaptureRequest(focusDiopters = 20f))
        assertTrue(p.useManualFocus)
        assertEquals(10f, p.focusDiopters!!, 0.0001f)
        assertTrue(p.downgradeReason!!.startsWith("FOCUS_CLAMPED"))
    }

    // ------------------------------------------------ 驗證器

    @Test
    fun confirmedWhenHardwareReportsRequestedValues() {
        val plan = ManualCapturePlanner.plan(
            caps(),
            ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L, focusDiopters = 2f)
        )
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_OFF,
                iso = 400,
                exposureTimeNs = 16_666_667L,
                afMode = ManualCapturePlanner.AF_MODE_OFF,
                focusDiopters = 2f
            )
        )
        assertTrue("應為 Confirmed，得到 $v", v is ManualCaptureResultVerifier.Verdict.Confirmed)
    }

    @Test
    fun divergedWhenAeModeStayedOn() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_ON,
                iso = 400,
                exposureTimeNs = 16_666_667L,
                afMode = null,
                focusDiopters = null
            )
        )
        assertTrue("AE 沒關掉就是沒照做，得到 $v", v is ManualCaptureResultVerifier.Verdict.Diverged)
        assertTrue((v as ManualCaptureResultVerifier.Verdict.Diverged).details.startsWith("AE_MODE_NOT_OFF"))
    }

    @Test
    fun divergedWhenIsoDiffers() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_OFF,
                iso = 800,
                exposureTimeNs = 16_666_667L,
                afMode = null,
                focusDiopters = null
            )
        )
        assertTrue(v is ManualCaptureResultVerifier.Verdict.Diverged)
        assertTrue((v as ManualCaptureResultVerifier.Verdict.Diverged).details.startsWith("ISO_DIVERGED"))
    }

    @Test
    fun exposureWithinOnePercentIsAccepted() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 10_000_000L))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_OFF,
                iso = 400,
                exposureTimeNs = 10_050_000L, // +0.5%
                afMode = null,
                focusDiopters = null
            )
        )
        assertTrue(
            "HAL 會把曝光對齊到自己的時鐘刻度，1% 內不算沒照做；得到 $v",
            v is ManualCaptureResultVerifier.Verdict.Confirmed
        )
    }

    @Test
    fun exposureBeyondToleranceDiverges() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 10_000_000L))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_OFF,
                iso = 400,
                exposureTimeNs = 12_000_000L, // +20%
                afMode = null,
                focusDiopters = null
            )
        )
        assertTrue(v is ManualCaptureResultVerifier.Verdict.Diverged)
        assertTrue((v as ManualCaptureResultVerifier.Verdict.Diverged).details.startsWith("EXPOSURE_DIVERGED"))
    }

    @Test
    fun missingFieldsAreInconclusiveNotConfirmed() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = null, iso = null, exposureTimeNs = null, afMode = null, focusDiopters = null
            )
        )
        assertTrue(
            "讀不到就不能說已確認，得到 $v",
            v is ManualCaptureResultVerifier.Verdict.Inconclusive
        )
    }

    @Test
    fun autoPlanIsInconclusiveNotConfirmed() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest.NONE)
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = ManualCapturePlanner.AE_MODE_ON, iso = 100, exposureTimeNs = 1_000_000L,
                afMode = ManualCapturePlanner.AF_MODE_CONTINUOUS_PICTURE, focusDiopters = 1f
            )
        )
        assertTrue(
            "沒有手動要求時沒有東西可確認，不該回報 CONFIRMED",
            v is ManualCaptureResultVerifier.Verdict.Inconclusive
        )
    }

    @Test
    fun focusDivergedWhenAfModeStayedOn() {
        val plan = ManualCapturePlanner.plan(caps(), ManualCaptureRequest(focusDiopters = 2f))
        val v = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = null, iso = null, exposureTimeNs = null,
                afMode = ManualCapturePlanner.AF_MODE_CONTINUOUS_PICTURE,
                focusDiopters = 2f
            )
        )
        assertTrue(v is ManualCaptureResultVerifier.Verdict.Diverged)
        assertTrue((v as ManualCaptureResultVerifier.Verdict.Diverged).details.startsWith("AF_MODE_NOT_OFF"))
    }
}
