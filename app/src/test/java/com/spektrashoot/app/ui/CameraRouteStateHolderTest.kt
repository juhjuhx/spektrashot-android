package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.CaptureContext
import com.spektrashoot.app.camera.CaptureRoute
import com.spektrashoot.app.camera.CaptureResultIdentity
import com.spektrashoot.app.camera.CaptureResultMatch
import com.spektrashoot.app.camera.ManualCaptureOutcome
import com.spektrashoot.app.camera.ManualCaptureReport
import com.spektrashoot.app.camera.ManualControlVerdicts
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.applyManualOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-A — CameraRouteStateHolder contract.
 *
 * Pure JVM verification of the functions the holder wires together:
 * CaptureResultIdentity matching (applicable vs non-applicable results) and
 * ManualControlTransitions.invalidate (lifecycle ON_STOP behaviour).
 * No Android framework required.
 */
class CameraRouteStateHolderTest {

    private val ctxApplicable = CaptureContext(
        captureId = 42L,
        requestGeneration = 1L,
        cameraId = "cam0",
        requestedIso = 400,
        requestedExposureTimeNs = 16_666_667,
        requestedFocusDiopters = null,
        plannedIso = 400,
        plannedExposureTimeNs = 16_666_667,
        plannedFocusDiopters = null,
        route = CaptureRoute.DNG
    )

    /** applicable result: MATCH → isApplicable true → state updated. */
    @Test
    fun applicableResultUpdatesManualState() {
        val match = CaptureResultIdentity.match(
            resultContext = ctxApplicable,
            latestContext = ctxApplicable,
            currentCameraId = "cam0"
        )
        assertEquals(CaptureResultMatch.MATCH, match)
        assertTrue(CaptureResultIdentity.isApplicable(match))
    }

    /** non-applicable: NO_PENDING_CAPTURE → not applicable → state untouched. */
    @Test
    fun nonApplicableResultLeavesStateUntouched() {
        val match = CaptureResultIdentity.match(
            resultContext = ctxApplicable,
            latestContext = null,
            currentCameraId = "cam0"
        )
        assertEquals(CaptureResultMatch.NO_PENDING_CAPTURE, match)
        assertFalse(CaptureResultIdentity.isApplicable(match))
    }

    /** non-applicable: WRONG_CAMERA → not applicable → state untouched. */
    @Test
    fun wrongCameraResultNotApplicable() {
        val match = CaptureResultIdentity.match(
            resultContext = ctxApplicable,
            latestContext = ctxApplicable,
            currentCameraId = "cam1"
        )
        assertEquals(CaptureResultMatch.WRONG_CAMERA, match)
        assertFalse(CaptureResultIdentity.isApplicable(match))
    }

    /** non-applicable: STALE capture id → not applicable → state untouched. */
    @Test
    fun staleCaptureNotApplicable() {
        val stale = ctxApplicable.copy(captureId = 7L)
        val match = CaptureResultIdentity.match(
            resultContext = stale,
            latestContext = ctxApplicable,
            currentCameraId = "cam0"
        )
        assertEquals(CaptureResultMatch.STALE, match)
        assertFalse(CaptureResultIdentity.isApplicable(match))
    }

    /** lifecycle ON_STOP invalidates manual state. */
    @Test
    fun lifecycleOnStopInvalidatesManualState() {
        val confirmed = ManualControlTransitions.initial()
            .copy(
                exposure = ManualControlTransitions.initial()
                    .exposure.copy(status = ControlStatus.CONFIRMED)
            )
        val invalidated = ManualControlTransitions.invalidate(confirmed)
        assertEquals(ControlStatus.IDLE, invalidated.exposure.status)
    }

    /** applyManualOutcome with confirmed exposure writes confirmed status. */
    @Test
    fun applyManualOutcomeConfirmedExposure() {
        val outcome = ManualCaptureOutcome(
            applied = true,
            note = "manual=confirmed",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ManualControlVerdicts.ControlVerdict.Confirmed("iso=400 exposure=16666667ns"),
                focus = ManualControlVerdicts.ControlVerdict.NotRequested
            )
        )
        val report = ManualCaptureReport(context = ctxApplicable, outcome = outcome)
        val next = applyManualOutcome(
            state = ManualControlTransitions.initial(),
            outcome = report.outcome,
            generation = 0L,
            wantsExposure = true,
            wantsFocus = false,
            plannedIso = 400,
            plannedExposureTimeNs = 16_666_667,
            plannedFocusDiopters = null
        )
        assertEquals(ControlStatus.CONFIRMED, next.exposure.status)
    }

    /** applyManualOutcome with inconclusive exposure writes INCONCLUSIVE not FAILED. */
    @Test
    fun applyManualOutcomeInconclusiveNotFailed() {
        val outcome = ManualCaptureOutcome(
            applied = true,
            note = "manual=inconclusive(HAL 不回報)",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ManualControlVerdicts.ControlVerdict.Inconclusive("no capture result"),
                focus = ManualControlVerdicts.ControlVerdict.NotRequested
            )
        )
        val next = applyManualOutcome(
            state = ManualControlTransitions.initial(),
            outcome = outcome,
            generation = 0L,
            wantsExposure = true,
            wantsFocus = false,
            plannedIso = null,
            plannedExposureTimeNs = null,
            plannedFocusDiopters = null
        )
        assertEquals(ControlStatus.INCONCLUSIVE, next.exposure.status)
    }
}
