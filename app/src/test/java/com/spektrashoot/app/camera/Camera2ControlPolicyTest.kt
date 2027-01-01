package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * C2 #107：Camera2 真實控制（ISO／快門／AE_MODE_OFF／EV 互斥／變焦與補光回讀）
 * 的純邏輯與原始碼契約測試。
 */
class Camera2ControlPolicyTest {

    private val capableCaps = ManualCameraCapabilities(
        cameraId = "0",
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = true,
        isoRange = 100..3200,
        exposureTimeRangeNs = 100_000L..1_000_000_000L,
        maxFrameDurationNs = 1_000_000_000L,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = setOf(ManualCapturePlanner.AF_MODE_OFF, ManualCapturePlanner.AF_MODE_CONTINUOUS_PICTURE),
        aeAvailableModes = setOf(ManualCapturePlanner.AE_MODE_OFF, ManualCapturePlanner.AE_MODE_ON)
    )

    private val unsupportedCaps = ManualCameraCapabilities.unsupported("1", "no manual sensor")

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/$name",
            "src/main/java/com/spektrashoot/app/camera/$name"
        )
        return File(candidates.first { File(it).isFile }).readText().replace("\r\n", "\n")
    }

    // ------------------------------------------------------------- Exposure

    @Test
    fun emptyRequestClearsAndHalfExposureRequestIsRejected() {
        assertEquals(
            Camera2ControlPolicy.ExposureCommand.Clear,
            Camera2ControlPolicy.decideExposure(capableCaps, ManualCaptureRequest.NONE)
        )
        // 只有對焦不影響曝光 → 仍是 Clear。
        assertEquals(
            Camera2ControlPolicy.ExposureCommand.Clear,
            Camera2ControlPolicy.decideExposure(capableCaps, ManualCaptureRequest(focusDiopters = 2f))
        )
        val halfIso = Camera2ControlPolicy.decideExposure(
            capableCaps, ManualCaptureRequest(iso = 400)
        )
        assertTrue(halfIso is Camera2ControlPolicy.ExposureCommand.Rejected)
        assertEquals(
            Camera2ControlPolicy.INCOMPLETE_EXPOSURE_REQUEST,
            (halfIso as Camera2ControlPolicy.ExposureCommand.Rejected).reason
        )
        val halfTime = Camera2ControlPolicy.decideExposure(
            capableCaps, ManualCaptureRequest(exposureTimeNs = 16_666_666L)
        )
        assertTrue(halfTime is Camera2ControlPolicy.ExposureCommand.Rejected)
    }

    @Test
    fun missingOrUnsupportedCapabilitiesAreUnsupportedNotApply() {
        val request = ManualCaptureRequest(iso = 800, exposureTimeNs = 16_666_666L)
        val noCaps = Camera2ControlPolicy.decideExposure(null, request)
        assertTrue(noCaps is Camera2ControlPolicy.ExposureCommand.Unsupported)
        assertEquals(
            Camera2ControlPolicy.NO_CAPABILITIES,
            (noCaps as Camera2ControlPolicy.ExposureCommand.Unsupported).reason
        )
        val unsupported = Camera2ControlPolicy.decideExposure(unsupportedCaps, request)
        assertTrue(unsupported is Camera2ControlPolicy.ExposureCommand.Unsupported)
        assertEquals(
            Camera2ControlPolicy.EXPOSURE_UNSUPPORTED,
            (unsupported as Camera2ControlPolicy.ExposureCommand.Unsupported).reason
        )
    }

    @Test
    fun capableRequestAppliesAeOffWithIsoExposureAndFrameDuration() {
        val command = Camera2ControlPolicy.decideExposure(
            capableCaps,
            ManualCaptureRequest(iso = 800, exposureTimeNs = 16_666_666L)
        )
        assertTrue(command is Camera2ControlPolicy.ExposureCommand.Apply)
        val apply = command as Camera2ControlPolicy.ExposureCommand.Apply
        assertEquals(800, apply.iso)
        assertEquals(16_666_666L, apply.exposureTimeNs)
        assertTrue(apply.frameDurationNs >= apply.exposureTimeNs)
    }

    @Test
    fun evIsBlockedOnlyWhenManualExposureAeOffIsActive() {
        assertNotNull(Camera2ControlPolicy.evBlockedReason(manualExposureActive = true))
        assertEquals(
            Camera2ControlPolicy.EV_BLOCKED_BY_AE_OFF,
            Camera2ControlPolicy.evBlockedReason(manualExposureActive = true)
        )
        assertNull(Camera2ControlPolicy.evBlockedReason(manualExposureActive = false))
    }

    @Test
    fun exposureReadbackConfirmsOnlyMatchingAeOffIsoAndExposure() {
        val pending = Camera2ControlPolicy.pendingExposure(800, 16_666_666L)
        assertEquals(ControlStatus.PENDING, pending.status)
        assertNull(pending.confirmedIso)
        assertNull(pending.confirmedExposureTimeNs)

        // 硬體回報合理範圍內（1% 容忍）→ CONFIRMED，confirmed 欄位才出現。
        val ok = Camera2ControlPolicy.applyExposureReadback(
            pending, observedAeMode = ManualCapturePlanner.AE_MODE_OFF,
            observedIso = 800, observedExposureTimeNs = 16_666_000L
        )
        assertEquals(ControlStatus.CONFIRMED, ok.state.status)
        assertEquals(800, ok.state.confirmedIso)
        assertEquals(16_666_000L, ok.state.confirmedExposureTimeNs)
        assertNull(ok.state.reason)
        assertEquals(0, ok.divergences)

        // AE 還是 ON → 不能算確認。
        val aeOn = Camera2ControlPolicy.applyExposureReadback(
            pending, observedAeMode = ManualCapturePlanner.AE_MODE_ON,
            observedIso = 800, observedExposureTimeNs = 16_666_666L
        )
        assertEquals(ControlStatus.PENDING, aeOn.state.status)
        assertEquals(ControlStatus.PENDING, aeOn.state.status)
        assertNull(aeOn.state.confirmedIso)

        // ISO 不符 → pending 並累積 divergence。
        val wrongIso = Camera2ControlPolicy.applyExposureReadback(
            pending, observedAeMode = ManualCapturePlanner.AE_MODE_OFF,
            observedIso = 400, observedExposureTimeNs = 16_666_666L
        )
        assertEquals(ControlStatus.PENDING, wrongIso.state.status)
        assertEquals(1, wrongIso.divergences)

        // 缺欄位 → 不假造確認。
        val missing = Camera2ControlPolicy.applyExposureReadback(
            pending, observedAeMode = null, observedIso = null, observedExposureTimeNs = null
        )
        assertEquals(ControlStatus.PENDING, missing.state.status)
        assertEquals(Camera2ControlPolicy.READBACK_MISSING, missing.state.reason)
    }

    @Test
    fun exposureReadbackDivergesToFailedOnlyAfterLimit() {
        val pending = Camera2ControlPolicy.pendingExposure(800, 16_666_666L)
        var state = pending
        var divergences = 0
        repeat(Camera2ControlPolicy.DIVERGENCE_LIMIT - 1) {
            val result = Camera2ControlPolicy.applyExposureReadback(
                state, ManualCapturePlanner.AE_MODE_OFF, 400, 16_666_666L, divergences
            )
            state = result.state
            divergences = result.divergences
            assertEquals(ControlStatus.PENDING, state.status)
        }
        val failed = Camera2ControlPolicy.applyExposureReadback(
            state, ManualCapturePlanner.AE_MODE_OFF, 400, 16_666_666L, divergences
        )
        assertEquals(ControlStatus.FAILED, failed.state.status)
        assertEquals(Camera2ControlPolicy.READBACK_DIVERGED, failed.state.reason)
        assertEquals(Camera2ControlPolicy.DIVERGENCE_LIMIT, failed.divergences)
    }

    @Test
    fun failedOrUnsupportedExposureDoesNotReviveFromLaterFrames() {
        val failed = Camera2ControlPolicy.failRequestedExposure(
            Camera2ControlPolicy.pendingExposure(800, 16_666_666L)
        )
        assertEquals(ControlStatus.FAILED, failed.status)
        val afterFail = Camera2ControlPolicy.applyExposureReadback(
            failed, ManualCapturePlanner.AE_MODE_OFF, 800, 16_666_666L
        )
        assertEquals(ControlStatus.FAILED, afterFail.state.status)

        val unsupported = Camera2ControlPolicy.unsupportedExposure(
            800, 16_666_666L, Camera2ControlPolicy.EXPOSURE_UNSUPPORTED
        )
        assertEquals(ControlStatus.UNSUPPORTED, unsupported.status)
        assertNull(unsupported.confirmedIso)
        val afterUnsupported = Camera2ControlPolicy.applyExposureReadback(
            unsupported, ManualCapturePlanner.AE_MODE_OFF, 800, 16_666_666L
        )
        assertEquals(ControlStatus.UNSUPPORTED, afterUnsupported.state.status)
    }

    // ----------------------------------------------------------------- Zoom

    @Test
    fun zoomConfirmationUsesOnlyValidHardwareReadback() {
        assertNull(Camera2ControlPolicy.confirmZoom(null, 1f, 10f))
        assertNull(Camera2ControlPolicy.confirmZoom(Float.NaN, 1f, 10f))
        assertNull(Camera2ControlPolicy.confirmZoom(Float.POSITIVE_INFINITY, 1f, 10f))
        assertNull(Camera2ControlPolicy.confirmZoom(-2f, 1f, 10f))
        // 退化範圍 → 不捏造確認值。
        assertNull(Camera2ControlPolicy.confirmZoom(2f, 5f, 1f))
        // 硬體回讀超出範圍時夾回硬體範圍，而不是要求值。
        assertEquals(10f, Camera2ControlPolicy.confirmZoom(12f, 1f, 10f)!!, 0.001f)
        assertEquals(2.5f, Camera2ControlPolicy.confirmZoom(2.5f, 1f, 10f)!!, 0.001f)
        assertTrue(Camera2ControlPolicy.zoomMatches(2.5f, 2.505f))
        assertFalse(Camera2ControlPolicy.zoomMatches(2.5f, 2.6f))
    }

    // ---------------------------------------------------------------- Torch

    @Test
    fun torchSeparatesRequestedFromConfirmedReadback() {
        val noFlash = Camera2ControlPolicy.torchReadback(
            hasFlash = false, requestedOn = true, confirmedOn = false
        )
        assertEquals(ControlStatus.UNSUPPORTED, noFlash.status)
        assertFalse(noFlash.requestedOn)

        val pending = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = false, inFlight = true
        )
        assertEquals(ControlStatus.PENDING, pending.status)
        assertTrue(pending.requestedOn)
        assertFalse(pending.confirmedOn)

        // requested 與 confirmed 不同 → 仍是 PENDING，不能提前宣稱 ON。
        val mismatch = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = false, inFlight = false
        )
        assertEquals(ControlStatus.PENDING, mismatch.status)

        val confirmed = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = true
        )
        assertEquals(ControlStatus.CONFIRMED, confirmed.status)
        assertTrue(confirmed.confirmedOn)

        val failed = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = false, confirmedOn = false, failed = true
        )
        assertEquals(ControlStatus.FAILED, failed.status)
        assertEquals(Camera2ControlPolicy.TORCH_FAILED, failed.reason)

        val off = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = false, confirmedOn = false
        )
        assertEquals(ControlStatus.IDLE, off.status)
    }

    // -------------------------------------------------------- Callback gate

    @Test
    fun staleCallbacksAreRejectedAcrossRapidSwitchCancelAndRebind() {
        // 同一 epoch / serial 才接受。
        assertTrue(Camera2ControlPolicy.acceptCallback(7, 7, 3, 3))
        // 快速切換：serial 已被新請求遞增，舊 listener 被丟棄。
        assertFalse(Camera2ControlPolicy.acceptCallback(7, 7, 3, 4))
        // 取消（Stop）：active serial 已遞增，在途結果不能寫入。
        assertFalse(Camera2ControlPolicy.acceptCallback(7, 7, 5, 6))
        // 重新綁定：epoch 已變，舊 session 的結果不能寫入。
        assertFalse(Camera2ControlPolicy.acceptCallback(7, 8, 9, 9))
    }

    @Test
    fun controlStatePolicySurfacesFailedStatusWithoutFakingUnsupported() {
        val zoomFailed = CameraControlStatePolicy.zoomState(
            requestedRatio = 2f, confirmedRatio = 1f, minRatio = 1f, maxRatio = 5f, failed = true
        )
        assertEquals(ControlStatus.FAILED, zoomFailed.status)
        // 即使要求與確認碰巧相同，failed 仍優先顯示 FAILED。
        val zoomFailedEqual = CameraControlStatePolicy.zoomState(
            requestedRatio = 1f, confirmedRatio = 1f, minRatio = 1f, maxRatio = 5f, failed = true
        )
        assertEquals(ControlStatus.FAILED, zoomFailedEqual.status)
        val evFailed = CameraControlStatePolicy.evState(
            requestedIndex = 2, confirmedIndex = 1, step = 0.5f,
            lowerIndex = -4, upperIndex = 4, supported = true, failed = true
        )
        assertEquals(ControlStatus.FAILED, evFailed.status)
    }

    // ------------------------------------------------------ Source contract

    @Test
    fun cameraManagerWiresCamera2CaptureRequestOptionsForManualExposure() {
        val cm = source("CameraManager.kt")
        assertTrue(
            "手動曝光必須走 Camera2CameraControl.setCaptureRequestOptions",
            cm.contains("Camera2CameraControl.from(cam.cameraControl)") &&
                cm.contains("camera2Control.setCaptureRequestOptions(options)")
        )
        assertTrue(
            "要送 CONTROL_AE_MODE_OFF + SENSOR_SENSITIVITY + SENSOR_EXPOSURE_TIME + SENSOR_FRAME_DURATION",
            cm.contains("CaptureRequest.CONTROL_AE_MODE") &&
                cm.contains("ManualCapturePlanner.AE_MODE_OFF") &&
                cm.contains("CaptureRequest.SENSOR_SENSITIVITY") &&
                cm.contains("CaptureRequest.SENSOR_EXPOSURE_TIME") &&
                cm.contains("CaptureRequest.SENSOR_FRAME_DURATION") &&
                cm.contains("apply.iso") &&
                cm.contains("apply.exposureTimeNs") &&
                cm.contains("apply.frameDurationNs")
        )
        assertTrue(
            "恢復自動時必須清回手動 request options",
            cm.contains("camera2Control.clearCaptureRequestOptions()")
        )
        assertTrue(
            "預覽 Builder 不應再自己塞曝光 Extender keys（由 Camera2CameraControl 單一路徑套用）",
            !cm.contains("previewPlan.iso?.let {")
        )
        assertTrue(
            "CameraManager 必須採用 Camera2ControlPolicy.decideExposure",
            cm.contains("Camera2ControlPolicy.decideExposure(manualCapabilities, manualCaptureRequest)")
        )
    }

    @Test
    fun cameraManagerRejectsEvWhileAeOffAndSeparatesRequestedConfirmed() {
        val cm = source("CameraManager.kt")
        val ev = cm.indexOf("fun setEvOffset(")
        val blocked = cm.indexOf("Camera2ControlPolicy.evBlockedReason(", ev)
        val applied = cm.indexOf("setExposureCompensationIndex(idx)", ev)
        assertTrue("EV 必須在送請求前檢查 AE off 互斥", ev >= 0 && blocked > ev && blocked < applied)

        assertTrue(
            "zoom/EV/torch 的 future 必須用 epoch+serial 閘門丟棄過期回呼",
            cm.contains("Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, zoomSerial)") &&
                cm.contains("Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, evSerial)") &&
                cm.contains("Camera2ControlPolicy.acceptCallback(epoch, bindEpoch, serial, torchSerial)")
        )
        assertTrue(
            "confirmed zoom 只從硬體回讀（confirmZoom）寫入",
            cm.contains("confirmedZoomRatio") &&
                cm.contains("Camera2ControlPolicy.confirmZoom(zs.zoomRatio, zoomMin, zoomMax)") &&
                !cm.contains("confirmedZoomRatio = requestedZoomRatio") &&
                !cm.contains("requestedZoomRatio = clamped\n        requestedZoomRatio = confirmedZoomRatio")
        )
        assertTrue(
            "torch 要求值與實際回讀分開",
            cm.contains("requestedTorchOn = target") &&
                cm.contains("confirmedTorchOn = ") &&
                cm.contains("camera?.cameraInfo?.torchState?.value ==") &&
                cm.contains("Camera2ControlPolicy.torchReadback(")
        )
        assertTrue(
            "isTorchOn 是實際回讀，不是 requestedTorchOn",
            !cm.substring(
                cm.indexOf("val isTorchOn"),
                cm.indexOf("@Volatile var requestedTorchOn")
            ).contains("requestedTorchOn")
        )
        assertTrue(
            "預覽 TotalCaptureResult 必須回讀 AE_MODE / ISO / 曝光時間",
            cm.contains("CaptureResult.CONTROL_AE_MODE") &&
                cm.contains("CaptureResult.SENSOR_SENSITIVITY") &&
                cm.contains("CaptureResult.SENSOR_EXPOSURE_TIME") &&
                cm.contains("updateManualExposureReadback(")
        )
        assertTrue(
            "停止時取消在途控制回呼（serial 遞增）",
            cm.contains("private fun cancelPendingControlRequests()") &&
                cm.contains("cancelPendingControlRequests()")
        )
    }
}
