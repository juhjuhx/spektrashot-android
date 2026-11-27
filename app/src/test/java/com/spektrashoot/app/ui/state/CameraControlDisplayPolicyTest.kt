package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RG-R99 camera feature-state — honest zoom/EV control display.
 *
 * `CameraManager` already derives requested/confirmed/status via the tested
 * `CameraControlStatePolicy`, but `CameraScreen.CameraControlStrip` bound the
 * slider directly to the CONFIRMED ratio/index. The thumb therefore snapped
 * back to the old value on every drag until hardware confirmed, and no
 * PENDING indicator was shown — the user could not tell the request was
 * still in flight. This policy makes the exact display contract testable.
 */
class CameraControlDisplayPolicyTest {

    @Test
    fun pendingZoomTracksRequestedThumbButLabelsConfirmedValue() {
        val s = ZoomState(
            requestedRatio = 2.0f,
            confirmedRatio = 1.0f,
            minRatio = 1.0f,
            maxRatio = 3.0f,
            status = ControlStatus.PENDING
        )
        // Thumb follows what the user asked for; label reports only what the
        // hardware confirmed, with an honest in-flight suffix.
        assertEquals(2.0f, CameraControlDisplayPolicy.zoomSliderValue(s), 0.0001f)
        assertEquals("1.0x (套用中…)", CameraControlDisplayPolicy.zoomValueText(s))
    }

    @Test
    fun confirmedZoomHasNoPendingSuffix() {
        val s = ZoomState(
            requestedRatio = 2.0f,
            confirmedRatio = 2.0f,
            minRatio = 1.0f,
            maxRatio = 3.0f,
            status = ControlStatus.CONFIRMED
        )
        assertEquals("2.0x", CameraControlDisplayPolicy.zoomValueText(s))
    }

    @Test
    fun failedZoomShowsFailureSuffix() {
        val s = ZoomState(
            requestedRatio = 2.0f,
            confirmedRatio = 1.0f,
            minRatio = 1.0f,
            maxRatio = 3.0f,
            status = ControlStatus.FAILED
        )
        assertEquals("1.0x (失敗)", CameraControlDisplayPolicy.zoomValueText(s))
    }

    @Test
    fun unsupportedZoomIsNotUsable() {
        val s = ZoomState(status = ControlStatus.UNSUPPORTED)
        assertFalse(CameraControlDisplayPolicy.zoomUsable(s))
        assertEquals("變焦：裝置未提供範圍", CameraControlDisplayPolicy.zoomUnavailableText())
    }

    @Test
    fun pendingEvTracksRequestedThumbButLabelsConfirmedValue() {
        val step = 0.33333334f
        val s = EvState(
            requestedIndex = 3,
            confirmedIndex = 0,
            step = step,
            lowerIndex = -6,
            upperIndex = 6,
            status = ControlStatus.PENDING
        )
        // requested index 3 * step ≈ 1.0 EV
        assertEquals(1.0f, CameraControlDisplayPolicy.evSliderValue(s), 0.0001f)
        assertEquals(" 0.0 EV (套用中…)", CameraControlDisplayPolicy.evValueText(s))
    }

    @Test
    fun confirmedEvShowsConfirmedLabelWithoutSuffix() {
        val step = 0.33333334f
        val s = EvState(
            requestedIndex = 3,
            confirmedIndex = 3,
            step = step,
            lowerIndex = -6,
            upperIndex = 6,
            status = ControlStatus.CONFIRMED
        )
        assertEquals("+1.0 EV", CameraControlDisplayPolicy.evValueText(s))
        assertTrue(CameraControlDisplayPolicy.evUsable(s))
    }

    @Test
    fun unsupportedEvIsNotUsable() {
        val s = EvState(status = ControlStatus.UNSUPPORTED)
        assertFalse(CameraControlDisplayPolicy.evUsable(s))
        assertEquals("曝光補償：本鏡頭不支援（AE 自動）", CameraControlDisplayPolicy.evUnavailableText())
    }
}
