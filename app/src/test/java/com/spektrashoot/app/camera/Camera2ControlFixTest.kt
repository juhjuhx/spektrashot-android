package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.filmbody.ExposureControlPolicy
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.ManualExposureSyncPolicy
import com.spektrashoot.app.ui.state.ManualExposureUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * C2 審查修正回歸：穩態回讀、長快門 still 回讀、同值重試、clear/apply 失敗、
 * torch 狀態呈現、以及 ViewModel 同步 reason。
 */
class Camera2ControlFixTest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/$name",
            "src/main/java/com/spektrashoot/app/camera/$name",
            "app/src/main/java/com/spektrashoot/app/ui/$name",
            "app/src/main/java/com/spektrashoot/app/ui/state/$name",
            "app/src/main/java/com/spektrashoot/app/ui/filmbody/$name",
            "src/main/java/com/spektrashoot/app/ui/$name",
            "src/main/java/com/spektrashoot/app/ui/state/$name",
            "src/main/java/com/spektrashoot/app/ui/filmbody/$name"
        )
        return File(candidates.first { File(it).isFile }).readText()
    }

    @Test
    fun steadyStateFramesStillEvaluateAndReachFailedAfterLimit() {
        assertTrue(
            Camera2ControlPolicy.shouldEvaluateManualReadback(
                manualExposureActive = true,
                previewAppliesExposure = true,
                isStillCapture = false
            )
        )
        // 長快門：預覽維持自動，不能拿預覽 AE 值累積分歧；still capture 才評估。
        assertFalse(
            Camera2ControlPolicy.shouldEvaluateManualReadback(
                manualExposureActive = true,
                previewAppliesExposure = false,
                isStillCapture = false
            )
        )
        assertTrue(
            Camera2ControlPolicy.shouldEvaluateManualReadback(
                manualExposureActive = true,
                previewAppliesExposure = false,
                isStillCapture = true
            )
        )
        var state = Camera2ControlPolicy.pendingExposure(iso = 400, exposureTimeNs = 10_000_000L)
        var divergences = 0
        repeat(Camera2ControlPolicy.DIVERGENCE_LIMIT) {
            val result = Camera2ControlPolicy.applyExposureReadback(
                current = state,
                observedAeMode = ManualCapturePlanner.AE_MODE_ON,
                observedIso = 100,
                observedExposureTimeNs = 30_000_000L,
                divergences = divergences
            )
            state = result.state
            divergences = result.divergences
        }
        assertEquals(ControlStatus.FAILED, state.status)
        assertEquals(Camera2ControlPolicy.READBACK_DIVERGED, state.reason)
    }

    @Test
    fun longExposureStillReadbackConfirmsWhilePendingReasonIsPreserved() {
        val pending = Camera2ControlPolicy.pendingExposure(
            iso = 400,
            exposureTimeNs = 100_000_000L,
            reason = Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED
        )
        assertEquals(ControlStatus.PENDING, pending.status)
        assertEquals(Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED, pending.reason)

        val result = Camera2ControlPolicy.applyExposureReadback(
            current = pending,
            observedAeMode = ManualCapturePlanner.AE_MODE_OFF,
            observedIso = 400,
            observedExposureTimeNs = 100_000_000L,
            divergences = 0
        )
        assertEquals(ControlStatus.CONFIRMED, result.state.status)
        assertEquals(400, result.state.confirmedIso)
        assertEquals(100_000_000L, result.state.confirmedExposureTimeNs)
        assertNull(result.state.reason)
    }

    @Test
    fun sameValueRerequestResetsFailedAndResends() {
        var state = Camera2ControlPolicy.pendingExposure(iso = 400, exposureTimeNs = 10_000_000L)
        state = Camera2ControlPolicy.failedExposure(
            requestedIso = 400,
            requestedExposureTimeNs = 10_000_000L,
            confirmedIso = 400,
            confirmedExposureTimeNs = 10_000_000L,
            reason = Camera2ControlPolicy.REQUEST_FAILED
        )
        // 同值重按是一個新請求：必須回到 PENDING 才能重新被回讀確認。
        val rerequested = Camera2ControlPolicy.pendingExposure(
            iso = 400,
            exposureTimeNs = 10_000_000L
        )
        val confirmed = Camera2ControlPolicy.applyExposureReadback(
            current = rerequested,
            observedAeMode = ManualCapturePlanner.AE_MODE_OFF,
            observedIso = 400,
            observedExposureTimeNs = 10_000_000L,
            divergences = 0
        )
        assertEquals(ControlStatus.CONFIRMED, confirmed.state.status)

        val cm = source("CameraManager.kt")
        val refreshStart = cm.indexOf("private fun refreshManualExposureState(")
        val refreshEnd = cm.indexOf("private fun updateManualExposureReadback(", refreshStart)
        val refresh = cm.substring(refreshStart, refreshEnd)
        assertFalse("同值分支不可再跳過重送", refresh.contains("val same = manualExposureActive"))
        assertTrue(
            "Apply 分支每次都要遞增 serial 並重置 divergences",
            refresh.contains("manualExposureSerial++") &&
                refresh.contains("manualExposureDivergences = 0") &&
                refresh.contains("Camera2ControlPolicy.pendingExposure(")
        )
        assertFalse(
            "同值分支不可再改寫既有狀態（長快門不得把 FAILED 蓋回 PENDING）",
            refresh.contains("manualExposureReadback.copy(")
        )
    }

    @Test
    fun clearFailureStaysFailedKeepsEvBlockedAndRetriesOnNextAuto() {
        val failed = Camera2ControlPolicy.clearFailedExposure(
            Camera2ControlPolicy.ExposureReadback()
        )
        assertEquals(ControlStatus.FAILED, failed.status)
        assertEquals(Camera2ControlPolicy.CLEAR_FAILED, failed.reason)
        assertNotNull(Camera2ControlPolicy.evBlockedReason(manualExposureActive = true))

        val cm = source("CameraManager.kt")
        val clear = cm.indexOf("camera2Control.clearCaptureRequestOptions()")
        assertTrue(clear > 0)
        val clearRegion = cm.substring(clear, minOf(cm.length, clear + 1800))
        assertTrue("clear 失敗要留 FAILED(CLEAR_FAILED)", clearRegion.contains("clearFailedExposure("))
        assertTrue("clear 失敗保留 applied=true 以便下次重試", clearRegion.contains("camera2ManualOptionsApplied = true"))
        assertTrue("clear 失敗保留 EV 互斥旗標", clearRegion.contains("manualExposureAeOffActive = true"))

        val setFuture = cm.indexOf("camera2Control.setCaptureRequestOptions(options)")
        val applyFailure = cm.substring(
            cm.indexOf("if (runCatching { future.get() }.isFailure)", setFuture),
            clear
        )
        assertTrue("apply 失敗不可把可能已套用的旗標清成 false", !applyFailure.contains("camera2ManualOptionsApplied = false"))
        assertTrue("apply 失敗保留保守 applied=true", applyFailure.contains("camera2ManualOptionsApplied = true"))

        assertTrue(
            "EV 互斥檢查要包含 clear 失敗殘留的 aeOffActive",
            cm.substring(cm.indexOf("fun setEvOffset("), cm.indexOf("setExposureCompensationIndex(idx)"))
                .contains("manualExposureAeOffActive")
        )
        assertTrue(
            "currentEvUiState 也要把手動殘留視為不可用",
            cm.substring(cm.indexOf("fun currentEvUiState()"), cm.indexOf("fun getExposureCompensationRange()"))
                .contains("manualExposureAeOffActive")
        )
        assertTrue(
            "resetForLensChange 要清 lastReadback 快取",
            cm.substring(cm.indexOf("private fun resetForLensChange()"), cm.indexOf("private val executor"))
                .contains("lastReadbackAeMode = null")
        )
        val bindStart = cm.indexOf("private fun bindPreviewAndCapture(")
        assertTrue(
            "重綁開始也要清 lastReadback 快取",
            cm.substring(bindStart, cm.indexOf("provider.unbindAll()", bindStart))
                .contains("lastReadbackExposureNs = null")
        )
    }

    @Test
    fun torchHardwareReadbackClearsFailureAndUiShowsRequestedState() {
        val cm = source("CameraManager.kt")
        val observer = cm.indexOf("torchState?.observe(lifecycleOwner)")
        assertTrue(observer > 0)
        val observerRegion = cm.substring(observer, minOf(cm.length, observer + 900))
        assertTrue(
            "硬體回讀要清掉先前 future 失敗，不能 sticky FAILED",
            observerRegion.contains("torchFailed = false") &&
                observerRegion.contains("requestedTorchOn = confirmedTorchOn")
        )

        val pending = ExposureControlPolicy.torchLine(
            hasFlash = true,
            torchOn = false,
            requestedOn = true,
            status = ControlStatus.PENDING
        )
        assertTrue(pending.contains("請求中") && pending.contains("要求開"))
        val failed = ExposureControlPolicy.torchLine(
            hasFlash = true,
            torchOn = false,
            status = ControlStatus.FAILED,
            reason = Camera2ControlPolicy.TORCH_FAILED
        )
        assertTrue(failed.contains("未套用") && failed.contains("TORCH_FAILED"))
        val unsupported = ExposureControlPolicy.torchLine(
            hasFlash = true,
            torchOn = false,
            status = ControlStatus.UNSUPPORTED,
            reason = "TORCH_UNSUPPORTED"
        )
        assertTrue(unsupported.contains("未支援"))
        assertEquals(
            "補光：已開啟（持續光源）",
            ExposureControlPolicy.torchLine(true, true)
        )

        val vm = source("SpektraShotViewModel.kt")
        val ui = source("CameraUiState.kt")
        val screen = source("FilmBodyCameraScreen.kt")
        assertTrue(vm.contains("torchRequested = cameraManager.torchReadback.requestedOn"))
        assertTrue(vm.contains("torchStatus = cameraManager.torchStatus"))
        assertTrue(ui.contains("val torchRequested: Boolean = false"))
        assertTrue(screen.contains("status = ui.finder.torchStatus"))
    }

    @Test
    fun manualExposureSyncSurfacesPendingReasonWithoutOverwritingConfirmed() {
        val requested = ManualExposureUi(
            requestedIso = 400,
            requestedExposureTimeNs = 100_000_000L,
            status = ControlStatus.PENDING
        )
        val pending = Camera2ControlPolicy.pendingExposure(
            iso = 400,
            exposureTimeNs = 100_000_000L,
            reason = Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED
        )
        val syncedPending = ManualExposureSyncPolicy.sync(requested, pending)
        assertEquals(ControlStatus.PENDING, syncedPending.status)
        assertEquals(Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED, syncedPending.message)

        val confirmedUi = requested.copy(
            confirmedIso = 400,
            confirmedExposureTimeNs = 100_000_000L,
            status = ControlStatus.CONFIRMED,
            message = null
        )
        val afterCaptureConfirm = ManualExposureSyncPolicy.sync(confirmedUi, pending)
        assertEquals(ControlStatus.CONFIRMED, afterCaptureConfirm.status)
        assertEquals(400, afterCaptureConfirm.confirmedIso)

        val failed = Camera2ControlPolicy.failedExposure(
            requestedIso = 400,
            requestedExposureTimeNs = 100_000_000L,
            confirmedIso = null,
            confirmedExposureTimeNs = null,
            reason = Camera2ControlPolicy.READBACK_DIVERGED
        )
        val syncedFailed = ManualExposureSyncPolicy.sync(requested, failed)
        assertEquals(ControlStatus.FAILED, syncedFailed.status)
        assertEquals(Camera2ControlPolicy.READBACK_DIVERGED, syncedFailed.message)

        val mismatch = pending.copy(requestedIso = 800)
        assertEquals(requested, ManualExposureSyncPolicy.sync(requested, mismatch))

        val vm = source("SpektraShotViewModel.kt")
        assertTrue(vm.contains("ManualExposureSyncPolicy.sync("))
        assertFalse("ViewModel 不可再自行吞掉 PENDING reason", vm.contains("exposureReadback.status == com.spektrashoot.app.ui.state.ControlStatus.PENDING"))
    }
}
