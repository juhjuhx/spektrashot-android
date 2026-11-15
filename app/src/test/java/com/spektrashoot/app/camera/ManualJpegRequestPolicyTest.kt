package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 — JPEG 快門路徑的手動控制決策。
 *
 * 這組測試守的是一個具體的謊：R9.8-C3-03 之後，手動值只進得了 RAW 路徑；
 * 快門的預設路徑是 CameraX JPEG，那裡一個手動鍵都沒套，UI 卻顯示手動。
 */
class ManualJpegRequestPolicyTest {

    private fun caps(
        manualSensor: Boolean = true,
        aeOff: Boolean = true,
        afOff: Boolean = true
    ) = ManualCameraCapabilities(
        cameraId = "BACK_0",
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = manualSensor,
        isoRange = if (manualSensor) 100..1600 else null,
        exposureTimeRangeNs = if (manualSensor) 1_000L..300_000_000L else null,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = if (afOff) setOf(0, 4) else setOf(4),
        aeAvailableModes = if (aeOff) setOf(0, 1) else setOf(1),
        diagnostic = "test"
    )

    private fun planFor(
        iso: Int? = 400,
        exposureNs: Long? = 8_000_000L,
        focus: Float? = null,
        caps: ManualCameraCapabilities = caps()
    ) = ManualCapturePlanner.plan(
        caps,
        ManualCaptureRequest(iso = iso, exposureTimeNs = exposureNs, focusDiopters = focus)
    )

    // ── 沒有要求時不得多付 interop ────────────────────────────────────

    @Test
    fun nullPlanProducesNoOptions() {
        val options = ManualJpegRequestPolicy.options(null)
        assertTrue("沒有手動要求就不該套任何鍵", options.isEmpty)
        assertNull(options.aeMode)
        assertNull(options.sensitivity)
    }

    @Test
    fun nullPlanDoesNotRequireCamera2Interop() {
        val options = ManualJpegRequestPolicy.options(null)
        assertFalse(
            "沒有手動要求時必須維持原本的 CameraX 路徑，不該為了空的設定多一層 interop",
            ManualJpegRequestPolicy.requiresCamera2Interop(options)
        )
    }

    // ── 完整手動要求 ──────────────────────────────────────────────────

    @Test
    fun fullManualPlanCarriesEveryExposureKey() {
        val options = ManualJpegRequestPolicy.options(planFor())

        assertEquals(ManualCapturePlanner.AE_MODE_OFF, options.aeMode)
        assertEquals(400, options.sensitivity)
        assertEquals(8_000_000L, options.exposureTimeNs)
        assertEquals(
            "frame duration 不得短於曝光時間，否則 HAL 會拒絕整個請求",
            8_000_000L, options.frameDurationNs
        )
        assertTrue(
            "有手動鍵就必須走 Camera2 interop —— CameraX 沒有手動曝光 API",
            ManualJpegRequestPolicy.requiresCamera2Interop(options)
        )
    }

    @Test
    fun fullManualPlanWithFocusCarriesFocusKeys() {
        val options = ManualJpegRequestPolicy.options(planFor(focus = 5f))

        assertEquals(ManualCapturePlanner.AF_MODE_OFF, options.afMode)
        assertEquals(5f, options.focusDistanceDiopters!!, 0.0001f)
    }

    @Test
    fun manualExposureWithoutFocusDoesNotDisableAf() {
        val options = ManualJpegRequestPolicy.options(planFor(focus = null))

        assertNull(
            "沒要求對焦就不該把 AF 關掉 —— 關掉會讓畫面停在對焦前的模糊狀態",
            options.afMode
        )
        assertNull(options.focusDistanceDiopters)
    }

    @Test
    fun manualFocusWithoutExposureDoesNotDisableAe() {
        val options = ManualJpegRequestPolicy.options(planFor(iso = null, exposureNs = null, focus = 5f))

        assertNull("沒要求曝光就不該把 AE 關掉", options.aeMode)
        assertNull(options.sensitivity)
        assertEquals(ManualCapturePlanner.AF_MODE_OFF, options.afMode)
    }

    // ── 降級：半套要求 ────────────────────────────────────────────────

    @Test
    fun halfExposureRequestFallsBackToAutoAndSaysSo() {
        val plan = planFor(exposureNs = null)
        val options = ManualJpegRequestPolicy.options(plan)

        assertNull("只給 ISO 沒有快門時，AE 必須維持自動", options.aeMode)
        assertNull(options.sensitivity)
        assertTrue(
            "半套要求降級成自動時，使用者必須看得到原因，得到 ${options.note}",
            options.note.contains("HALF_EXPOSURE_REQUEST")
        )
        assertTrue(
            "這是使用者可以修正的問題，必須回報",
            ManualJpegRequestPolicy.shouldReportDowngrade(plan)
        )
    }

    @Test
    fun noCapabilitiesIsNotReportedAsAUserFixableProblem() {
        val plan = ManualCapturePlanner.plan(
            null, ManualCaptureRequest(iso = 400, exposureTimeNs = 8_000_000L, focusDiopters = null)
        )
        assertFalse(
            "沒有能力時能力列已經講過了，快門再講一次只是噪音",
            ManualJpegRequestPolicy.shouldReportDowngrade(plan)
        )
    }

    @Test
    fun unsupportedCameraStillProducesNoOptions() {
        val plan = planFor(caps = caps(manualSensor = false, aeOff = false, afOff = false))
        val options = ManualJpegRequestPolicy.options(plan)

        assertTrue("硬體不支援時不得套任何手動鍵", options.isEmpty)
        assertFalse(ManualJpegRequestPolicy.requiresCamera2Interop(options))
    }

    @Test
    fun fullyManualPlanIsNotReportedAsADowngrade() {
        val plan = planFor()
        assertFalse(
            "完全手動不是降級",
            ManualJpegRequestPolicy.shouldReportDowngrade(plan)
        )
    }

    // ── 邊界：有意義的零值不得被當成「沒設」 ──────────────────────────

    @Test
    fun zeroDioptreInfinityFocusIsCarriedNotDropped() {
        val options = ManualJpegRequestPolicy.options(planFor(iso = null, exposureNs = null, focus = 0f))

        assertEquals(
            "0 屈光度是無限遠，是合法要求，不能被當成「沒設對焦」",
            0f, options.focusDistanceDiopters!!, 0.0001f
        )
        assertEquals(ManualCapturePlanner.AF_MODE_OFF, options.afMode)
    }

    @Test
    fun frameDurationNeverShorterThanExposure() {
        val plan = planFor(exposureNs = 50_000_000L)
        val options = ManualJpegRequestPolicy.options(plan)

        assertTrue(
            "frameDuration ${options.frameDurationNs} 不得短於 exposure ${options.exposureTimeNs}",
            options.frameDurationNs!! >= options.exposureTimeNs!!
        )
    }
}
