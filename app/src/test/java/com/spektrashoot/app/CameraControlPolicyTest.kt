package com.spektrashoot.app

import com.spektrashoot.app.camera.CameraControlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.1 / P1 — 相機控制的「誠實狀態」政策（純 Kotlin，可 JVM 測）。
 *
 * 對應 OSS：A1 FocusMetering.kt（AF 能力探測 + Future 結果 SUCCESS/FAILURE）、
 * A2 ZoomStateManager.kt（真實 min/max + setZoomRatio 連續）、
 * B1 CameraXExposureController.kt（EV range/step 由相機回報）。
 *
 * 不變式：不支援的功能一律誠實標記，不捏造倍率 / 不捏造 EV step /
 * 不把「查詢失敗」當成「硬體不支援」。
 */
class CameraControlPolicyTest {

    // ---------------- AF ----------------
    @Test
    fun af_unsupportedIsHonest_evenWhenResultLooksSuccessful() {
        assertEquals(
            CameraControlPolicy.FocusStatus.UNSUPPORTED,
            CameraControlPolicy.focusStatus(supported = false, running = false, focusSuccessful = true, cancelled = false)
        )
    }

    @Test
    fun af_runningTakesPrecedenceOverAnyStaleResult() {
        assertEquals(
            CameraControlPolicy.FocusStatus.RUNNING,
            CameraControlPolicy.focusStatus(supported = true, running = true, focusSuccessful = null, cancelled = false)
        )
    }

    @Test
    fun af_resultSuccessAndFailureAreDistinct() {
        assertEquals(
            CameraControlPolicy.FocusStatus.SUCCESS,
            CameraControlPolicy.focusStatus(true, false, true, false)
        )
        assertEquals(
            CameraControlPolicy.FocusStatus.FAILURE,
            CameraControlPolicy.focusStatus(true, false, false, false)
        )
    }

    @Test
    fun af_cancelledIsNotReportedAsFailure() {
        assertEquals(
            CameraControlPolicy.FocusStatus.CANCELLED,
            CameraControlPolicy.focusStatus(true, false, null, true)
        )
    }

    @Test
    fun af_noResultYet_isIdle_notSuccess() {
        assertEquals(
            CameraControlPolicy.FocusStatus.IDLE,
            CameraControlPolicy.focusStatus(true, false, null, false)
        )
    }

    @Test
    fun af_labelsAreNeverEmpty() {
        CameraControlPolicy.FocusStatus.values().forEach {
            assertTrue(CameraControlPolicy.focusLabel(it).isNotBlank())
        }
    }

    // ---------------- Zoom ----------------
    @Test
    fun zoom_clampsToRealMinAndMax_neverExceedsDeviceRange() {
        assertEquals(1.0f, CameraControlPolicy.clampZoom(0.2f, 1.0f, 8.0f), 1e-4f)
        assertEquals(8.0f, CameraControlPolicy.clampZoom(99f, 1.0f, 8.0f), 1e-4f)
        assertEquals(2.5f, CameraControlPolicy.clampZoom(2.5f, 1.0f, 8.0f), 1e-4f)
    }

    @Test
    fun zoom_minBelowUnity_isSupportedAsReported() {
        // 部分裝置 minZoomRatio=0.5（超廣角）；不得硬編 1.0。
        assertEquals(0.5f, CameraControlPolicy.clampZoom(0.2f, 0.5f, 8.0f), 1e-4f)
    }

    @Test
    fun zoom_invalidOrInvertedRange_fallsBackToUnity_notCrash() {
        assertEquals(1.0f, CameraControlPolicy.clampZoom(3f, 0f, 0f), 1e-4f)
        assertEquals(1.0f, CameraControlPolicy.clampZoom(3f, 4f, 2f), 1e-4f)
        assertEquals(1.0f, CameraControlPolicy.clampZoom(Float.NaN, 1f, 8f), 1e-4f)
    }

    @Test
    fun zoom_pinchScaleAppliesThenClamps() {
        assertEquals(2.0f, CameraControlPolicy.pinchZoom(1.0f, 2.0f, 1.0f, 4.0f), 1e-4f)
        assertEquals(4.0f, CameraControlPolicy.pinchZoom(2.0f, 9.0f, 1.0f, 4.0f), 1e-4f)
    }

    @Test
    fun zoom_invalidPinchScale_isIgnored() {
        assertEquals(2.0f, CameraControlPolicy.pinchZoom(2.0f, 0f, 1.0f, 4.0f), 1e-4f)
        assertEquals(2.0f, CameraControlPolicy.pinchZoom(2.0f, Float.NaN, 1.0f, 4.0f), 1e-4f)
    }

    @Test
    fun zoom_labelIsHonestAboutRatio() {
        assertEquals("1.0x", CameraControlPolicy.zoomLabel(1.0f))
        assertEquals("2.5x", CameraControlPolicy.zoomLabel(2.5f))
    }

    // ---------------- EV ----------------
    private fun ev(lower: Int = -12, upper: Int = 12, num: Int = 1, den: Int = 3, supported: Boolean = true) =
        CameraControlPolicy.EvState(lower, upper, CameraControlPolicy.normalizeStep(num, den), supported)

    @Test
    fun ev_stepNormalizationIsSafe() {
        assertEquals(1f / 3f, CameraControlPolicy.normalizeStep(1, 3), 1e-5f)
        assertEquals(0f, CameraControlPolicy.normalizeStep(0, 3), 1e-5f)
        assertEquals(0f, CameraControlPolicy.normalizeStep(1, 0), 1e-5f) // guard divide-by-zero
    }

    @Test
    fun ev_unsupportedOrZeroStep_isNotUsable() {
        assertFalse(CameraControlPolicy.isEvUsable(ev(supported = false)))
        assertFalse(CameraControlPolicy.isEvUsable(ev(num = 0, den = 3)))
        assertFalse(CameraControlPolicy.isEvUsable(ev(lower = 2, upper = 2)))
        assertTrue(CameraControlPolicy.isEvUsable(ev()))
    }

    @Test
    fun ev_offsetToIndex_isClampedToRealRange() {
        val s = ev()
        assertEquals(12, CameraControlPolicy.offsetToEvIndex(99f, s.step, s.lower, s.upper))
        assertEquals(-12, CameraControlPolicy.offsetToEvIndex(-99f, s.step, s.lower, s.upper))
    }

    @Test
    fun ev_indexToOffset_roundTripsThroughCameraStep() {
        val s = ev(num = 1, den = 2) // 0.5 EV step
        val idx = CameraControlPolicy.offsetToEvIndex(1.5f, s.step, s.lower, s.upper)
        assertEquals(3, idx)
        assertEquals(1.5f, CameraControlPolicy.evIndexToOffset(idx, s.step), 1e-5f)
    }

    @Test
    fun ev_labelShowsRealOffset() {
        assertEquals("+1.5 EV", CameraControlPolicy.evLabel(3, 0.5f))
        assertEquals("-1.0 EV", CameraControlPolicy.evLabel(-2, 0.5f))
        assertEquals(" 0.0 EV", CameraControlPolicy.evLabel(0, 0.5f))
    }
}
