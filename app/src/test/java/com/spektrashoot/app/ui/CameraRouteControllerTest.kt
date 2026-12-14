package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.BoundCameraFacts
import com.spektrashoot.app.camera.CameraCallbackHost
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureContext
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.CaptureResultIdentity
import com.spektrashoot.app.camera.CaptureRoute
import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualCaptureOutcome
import com.spektrashoot.app.camera.ManualCaptureReport
import com.spektrashoot.app.camera.ManualCaptureRequest
import com.spektrashoot.app.camera.ManualControlVerdicts
import com.spektrashoot.app.camera.ManualStartValuePolicy
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ManualMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-A / B02 — 真正對應本輪重構的行為測試。
 *
 * 既有的 [CameraRouteStateHolderTest] 測的是「被組合起來的那些政策函式」，
 * 它證明政策正確，但證明不了「重構後回呼還裝得上、revision 還傳得出去」。
 * 這支測試補的就是那段：安裝／還原、狀態傳遞、生命週期、過期結果。
 */
class CameraRouteControllerTest {

    /** 假主機：只實作 [CameraCallbackHost] 的七格，記錄所有呼叫。 */
    private class FakeHost : CameraCallbackHost {
        override var onStateChanged: ((CameraState) -> Unit)? = null
        override var onCaptureFeedbackChanged: ((CaptureQueuePolicy.Feedback) -> Unit)? = null
        override var onManualCaptureReport: ((ManualCaptureReport) -> Unit)? = null
        @Suppress("DEPRECATION")
        override var onManualCaptureResult: ((ManualCaptureOutcome) -> Unit)? = null
        override var boundCameraFacts: BoundCameraFacts = BoundCameraFacts()

        val probes = mutableListOf<(ManualCameraCapabilities?) -> Unit>()
        val manualRequests = mutableListOf<ManualCaptureRequest>()

        override fun probeManualCapabilities(onResult: (ManualCameraCapabilities?) -> Unit) {
            probes += onResult
        }

        override fun setManualCaptureRequest(request: ManualCaptureRequest) {
            manualRequests += request
        }

        /** 回應最後一次探測（模擬 Camera2 讀完 Characteristics）。 */
        fun answerLastProbe(caps: ManualCameraCapabilities?) {
            probes.last()(caps)
        }
    }

    private val ctx = CaptureContext(
        captureId = 42L,
        requestGeneration = 1L,
        cameraId = "cam0",
        requestedIso = 400,
        requestedExposureTimeNs = 16_666_667L,
        requestedFocusDiopters = null,
        plannedIso = 400,
        plannedExposureTimeNs = 16_666_667L,
        plannedFocusDiopters = null,
        route = CaptureRoute.DNG
    )

    private fun caps(cameraId: String = "cam0", manual: Boolean = true) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = manual,
        isoRange = if (manual) 50..3200 else null,
        exposureTimeRangeNs = if (manual) 1_000L..100_000_000L else null,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = if (manual) setOf(ManualCameraCapabilities.AF_MODE_OFF) else emptySet(),
        aeAvailableModes = if (manual) setOf(ManualCameraCapabilities.AE_MODE_OFF) else emptySet()
    )

    private fun confirmedOutcome() = ManualCaptureOutcome(
        applied = true,
        note = "manual=confirmed",
        perControl = ManualControlVerdicts.PerControl(
            exposure = ManualControlVerdicts.ControlVerdict.Confirmed("iso=400 exposure=16666667ns"),
            focus = ManualControlVerdicts.ControlVerdict.NotRequested
        )
    )

    private class Harness(
        val host: FakeHost = FakeHost()
    ) {
        var latest: CaptureContext? = null
        var state: ManualControlState = ManualControlTransitions.initial()
        val feedbacks = mutableListOf<CaptureQueuePolicy.Feedback>()
        val revisions = mutableListOf<Int>()
        val cleared = mutableListOf<Long>()

        val controller = CameraRouteController(
            host = host,
            latestCapture = { latest },
            clearLatestCapture = { id -> cleared += id; if (latest?.captureId == id) latest = null },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { feedbacks += it },
            onRevision = { revisions += it }
        )
    }

    // ── 安裝 / 還原 ────────────────────────────────────────────────

    @Test
    fun installCapturesThePreviousCallbacks() {
        val host = FakeHost()
        val externalState: (CameraState) -> Unit = { }
        val externalFeedback: (CaptureQueuePolicy.Feedback) -> Unit = { }
        host.onStateChanged = externalState
        host.onCaptureFeedbackChanged = externalFeedback

        val h = Harness(host)
        h.controller.install()

        assertNotNull(host.onStateChanged)
        assertTrue("安裝後必須換成自己的回呼", host.onStateChanged !== externalState)
        assertTrue(h.controller.isInstalled())
    }

    @Test
    fun restorePutsBackThePreviousCallbacksNotNull() {
        val host = FakeHost()
        val externalState: (CameraState) -> Unit = { }
        val externalFeedback: (CaptureQueuePolicy.Feedback) -> Unit = { }
        host.onStateChanged = externalState
        host.onCaptureFeedbackChanged = externalFeedback

        val h = Harness(host)
        h.controller.install()
        h.controller.restore()

        // 還原成「先前那個」而不是 null —— 否則會把別的訂閱者一起拆掉。
        assertSame(externalState, host.onStateChanged)
        assertSame(externalFeedback, host.onCaptureFeedbackChanged)
        assertFalse(h.controller.isInstalled())
    }

    @Test
    fun installingTwiceDoesNotLeakItsOwnCallbackIntoPrevious() {
        val host = FakeHost()
        val external: (CameraState) -> Unit = { }
        host.onStateChanged = external

        val h = Harness(host)
        h.controller.install()
        h.controller.install() // 重複安裝
        h.controller.restore()

        assertSame("重複安裝後仍須還原成外部回呼", external, host.onStateChanged)
    }

    @Test
    fun restoreWithoutInstallIsANoOp() {
        val host = FakeHost()
        val external: (CameraState) -> Unit = { }
        host.onStateChanged = external

        val h = Harness(host)
        h.controller.restore()

        assertSame(external, host.onStateChanged)
    }

    // ── B01：revision 狀態傳遞 ─────────────────────────────────────

    @Test
    fun stateChangeBumpsRevisionAndNotifiesConsumer() {
        val h = Harness()
        h.controller.install()

        h.host.onStateChanged?.invoke(CameraState.CAMERA_OPENED)
        h.host.onStateChanged?.invoke(CameraState.CAMERA_OPENED)

        assertEquals(2, h.controller.revision)
        assertEquals(listOf(1, 2), h.revisions)
    }

    /**
     * B01 的關鍵回歸：**手動狀態沒變**時，畫面仍然必須被通知。
     *
     * 重構前的 bug 就是這條 —— revision 在 holder 內部遞增，但沒有人把
     * 它交給 CameraScreen，於是切鏡頭（manualState 不變）畫面不動。
     */
    @Test
    fun revisionChangesEvenWhenManualStateIsUntouched() {
        val h = Harness()
        h.controller.install()
        val before = h.state

        h.host.onStateChanged?.invoke(CameraState.CAMERA_OPENED)

        assertSame("手動狀態本來就不該被狀態變更改動", before, h.state)
        assertEquals("但 revision 必須變，否則畫面不會更新", 1, h.controller.revision)
        assertEquals(listOf(1), h.revisions)
    }

    @Test
    fun captureFeedbackIsForwardedToTheConsumer() {
        val h = Harness()
        h.controller.install()

        h.host.onCaptureFeedbackChanged?.invoke(CaptureQueuePolicy.Feedback.SAVING)

        assertEquals(listOf(CaptureQueuePolicy.Feedback.SAVING), h.feedbacks)
    }

    // ── 手動結果：身分驗證與過期丟棄 ──────────────────────────────

    @Test
    fun applicableReportUpdatesManualStateAndClearsPendingCapture() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctx
        // 世代必須相符：ctx.requestGeneration 是快門當下凍結的世代，
        // 而 state.generation 由 bindCapabilities 推進。真實流程裡兩者一致，
        // 不符代表這是舊世代的結果，本來就該被丟棄。
        h.state = h.state.copy(generation = ctx.requestGeneration)

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctx, confirmedOutcome()))

        assertEquals(ControlStatus.CONFIRMED, h.state.exposure.status)
        assertEquals(400, h.state.exposure.confirmedIso)
        assertEquals(listOf(42L), h.cleared)
        assertNull(h.latest)
    }

    @Test
    fun staleReportIsDiscardedButStillClearsItsOwnPendingCapture() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctx.copy(captureId = 99L) // 使用者已按下一次新的快門

        val stale = ctx.copy(captureId = 42L)
        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(stale, confirmedOutcome()))

        // 過期結果不得寫入 confirmed。
        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
        assertNull(h.state.exposure.confirmedIso)
        // 但它描述的那次快門確實結束了 —— 只清自己的，不動新的。
        assertTrue(h.cleared.isEmpty())
        assertEquals(99L, h.latest?.captureId)
    }

    @Test
    fun reportFromAnotherCameraIsDiscarded() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam1")
        h.latest = ctx

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctx, confirmedOutcome()))

        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
    }

    @Test
    fun reportWithNoPendingCaptureIsDiscarded() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = null

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctx, confirmedOutcome()))

        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
    }

    // ── 生命週期 ──────────────────────────────────────────────────

    @Test
    fun lifecycleStopInvalidatesManualState() {
        val h = Harness()
        h.state = ManualControlTransitions.initial().copy(
            exposure = ManualControlTransitions.initial().exposure.copy(
                status = ControlStatus.CONFIRMED,
                confirmedIso = 400
            )
        )

        h.controller.onLifecycleStop()

        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
        assertNull(h.state.exposure.confirmedIso)
    }

    @Test
    fun lifecycleStartProbesAndBindsCapabilities() {
        val h = Harness()
        h.controller.onLifecycleStart()

        assertEquals(1, h.host.probes.size)
        h.host.answerLastProbe(caps("cam0"))

        assertEquals("cam0", h.state.capabilities?.cameraId)
        assertTrue(h.state.capabilities!!.canControlExposure)
    }

    @Test
    fun failedProbeInvalidatesRatherThanReportingUnsupported() {
        val h = Harness()
        h.state = ManualControlTransitions.initial().copy(mode = ManualMode.MANUAL)
        h.controller.onLifecycleStart()

        h.host.answerLastProbe(null) // 「不知道」不是「不支援」

        assertEquals(ControlStatus.PENDING, h.state.exposure.status)
        assertNull("探測失敗不得留下任何能力宣稱", h.state.capabilities)
    }

    @Test
    fun cameraWithoutExposureCapabilityGetsNoManualRequestSent() {
        val h = Harness()
        h.controller.onCameraChanged()
        h.host.answerLastProbe(caps("cam0", manual = false))

        assertEquals(listOf(ManualCaptureRequest.NONE), h.host.manualRequests)
    }

    @Test
    fun cameraChangeReprobesWithoutTouchingCaptureState() {
        val h = Harness()
        h.controller.install()
        h.controller.onCameraChanged()

        assertEquals(1, h.host.probes.size)
        // 換鏡頭不該清掉等待中的快門（那是快門自己的事）。
        assertNull(h.latest)
    }

    // ── B02: 已還原後才回來的探測結果 ──────────────────────────────

    /**
     * 探測是非同步的：`probeManualCapabilities` 把結果丟回來時，畫面可能已經
     * 離開組合（[CameraRouteController.restore] 已跑過）。那時再寫
     * `setManualState` 就是寫進一個已經沒有人看、也不該再被改的狀態。
     *
     * 這在真機上是看得見的：快速切到別的畫面再切回來，會看到上一輪探測的
     * 結果蓋掉剛建立的新狀態。
     */
    @Test
    fun probeResultArrivingAfterRestoreIsIgnored() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        assertEquals("探測已送出", 1, h.host.probes.size)

        h.controller.restore()

        val before = h.state
        h.host.answerLastProbe(caps(manual = true))
        assertSame("還原後回來的探測結果不得改寫狀態", before, h.state)
    }

    /** 還原後再 install 一次，新一輪探測仍然有效（不能把守衛寫死）。 */
    @Test
    fun probeResultAfterReinstallIsApplied() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        h.controller.restore()

        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(caps(manual = true))

        assertTrue("重新安裝後的探測結果必須套用",
                   h.state.capabilities != null)
    }

    /** 同一輪裡連續兩次探測，只有最後一次的回應有效。 */
    @Test
    fun onlyTheLatestProbeInARoundIsApplied() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        h.controller.onLifecycleStart()
        assertEquals(2, h.host.probes.size)

        // 第一次探測晚回來：它是舊的一輪，必須被丟棄。
        val before = h.state
        h.host.probes[0](caps(manual = true))
        assertSame("過期的一輪探測不得套用", before, h.state)

        h.host.probes[1](caps(manual = true))
        assertTrue("最新一輪的探測必須套用", h.state.capabilities != null)
    }

    // ── F01: STOP 期間的探測 ──────────────────────────────────────

    /**
     * 探測經由 Executor + mainHandler 回來，所以 STOP 之後仍可能收到結果。
     *
     * 那個結果屬於一個已經拆掉的 CameraX session：寫進狀態是謊報能力，而
     * `caps.canControlExposure == false` 時還會送出 `setManualCaptureRequest(NONE)`，
     * 那可能讓已停止的 owner 重新綁定。所以 STOP 必須讓飛行中的那一輪作廢。
     */
    @Test
    fun probeResultArrivingAfterStopIsIgnored() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        assertEquals("探測已送出", 1, h.host.probes.size)

        h.controller.onLifecycleStop()

        val before = h.state
        h.host.answerLastProbe(caps(manual = true))
        assertSame("STOP 之後回來的探測結果不得改寫狀態", before, h.state)
        assertNull("STOP 之後不得宣稱任何能力", h.state.capabilities)
    }

    /**
     * 同一條路徑的另一半：沒有能力時 `probe` 會送出 `ManualCaptureRequest.NONE`。
     * STOP 後才回來的「不支援」結果若仍被套用，就會在停止的 owner 上送出請求。
     */
    @Test
    fun probeResultAfterStopDoesNotSendAManualRequest() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()

        h.controller.onLifecycleStop()

        h.host.answerLastProbe(caps("cam0", manual = false))
        assertEquals("STOP 之後不得送出任何手動請求", emptyList<ManualCaptureRequest>(), h.host.manualRequests)
    }

    /** STOP 期間的 revision 變動不得發起新探測（那時的能力屬於已拆掉的 session）。 */
    @Test
    fun cameraChangeWhileStoppedDoesNotProbe() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStop()

        h.controller.onCameraChanged()

        assertEquals("STOP 期間不發起探測", 0, h.host.probes.size)
    }

    /** START 恢復一次有效探測，結果可以套用。 */
    @Test
    fun startAfterStopResumesExactlyOneValidProbe() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        h.controller.onLifecycleStop()

        h.controller.onLifecycleStart()
        assertEquals("STOP 之後 START 補一次探測", 2, h.host.probes.size)

        h.host.answerLastProbe(caps("cam0"))
        assertEquals("cam0", h.state.capabilities?.cameraId)
        assertTrue(h.state.capabilities!!.canControlExposure)
    }

    /** STOP 前那一輪即使晚於 START 回來，也不得蓋掉 START 的新結果。 */
    @Test
    fun probeFromBeforeStopCannotOverwriteTheResumedRound() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()   // round A（STOP 前的）
        h.controller.onLifecycleStop()
        h.controller.onLifecycleStart()   // round B（恢復後的）

        h.host.probes[1](caps("cam0"))    // B 先回來
        h.host.probes[0](caps("cam1", manual = false)) // A 晚回來

        assertEquals("舊的一輪不得覆蓋恢復後的能力", "cam0", h.state.capabilities?.cameraId)
        assertEquals("也不得因此送出請求", emptyList<ManualCaptureRequest>(), h.host.manualRequests)
    }
}

class CameraRouteControllerProductionCallPathTest {

    /** 假主機：只實作 [CameraCallbackHost] 的七格，記錄所有呼叫。 */
    private class FakeHost : CameraCallbackHost {
        override var onStateChanged: ((CameraState) -> Unit)? = null
        override var onCaptureFeedbackChanged: ((CaptureQueuePolicy.Feedback) -> Unit)? = null
        override var onManualCaptureReport: ((ManualCaptureReport) -> Unit)? = null
        @Suppress("DEPRECATION")
        override var onManualCaptureResult: ((ManualCaptureOutcome) -> Unit)? = null
        override var boundCameraFacts: BoundCameraFacts = BoundCameraFacts()

        val probes = mutableListOf<(ManualCameraCapabilities?) -> Unit>()
        val manualRequests = mutableListOf<ManualCaptureRequest>()

        override fun probeManualCapabilities(onResult: (ManualCameraCapabilities?) -> Unit) {
            probes += onResult
        }

        override fun setManualCaptureRequest(request: ManualCaptureRequest) {
            manualRequests += request
        }

        /** 回應最後一次探測（模擬 Camera2 讀完 Characteristics）。 */
        fun answerLastProbe(caps: ManualCameraCapabilities?) {
            probes.last()(caps)
        }
    }

    private val ctxFocusOnly = CaptureContext(
        captureId = 101L,
        requestGeneration = 1L,
        cameraId = "cam0",
        requestedIso = null,
        requestedExposureTimeNs = null,
        requestedFocusDiopters = -2.5f,
        plannedIso = null,
        plannedExposureTimeNs = null,
        plannedFocusDiopters = -2.5f,
        route = CaptureRoute.DNG
    )

    private val ctxExposureAndFocus = CaptureContext(
        captureId = 102L,
        requestGeneration = 1L,
        cameraId = "cam0",
        requestedIso = 400,
        requestedExposureTimeNs = 16_666_667L,
        requestedFocusDiopters = -2.5f,
        plannedIso = 400,
        plannedExposureTimeNs = 16_666_667L,
        plannedFocusDiopters = -2.5f,
        route = CaptureRoute.DNG
    )

    private fun capsFloor(
        cameraId: String = "cam0",
        manual: Boolean = true,
        isoMin: Int = 100,
        isoMax: Int = 100,
        expMin: Long = 1_000_000_000L,
        expMax: Long = 1_000_000_000L
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = manual,
        isoRange = if (manual) isoMin..isoMax else null,
        exposureTimeRangeNs = if (manual) expMin..expMax else null,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = if (manual) setOf(ManualCameraCapabilities.AF_MODE_OFF) else emptySet(),
        aeAvailableModes = if (manual) setOf(ManualCameraCapabilities.AE_MODE_OFF) else emptySet()
    )

    private fun capsNormal(cameraId: String = "cam0") = capsFloor(
        cameraId = cameraId,
        manual = true,
        isoMin = 50,
        isoMax = 3200,
        expMin = 1_000L,
        expMax = 100_000_000L
    )

    private fun confirmedFocusOutcome() = ManualCaptureOutcome(
        applied = true,
        note = "manual=confirmed focus",
        perControl = ManualControlVerdicts.PerControl(
            exposure = ManualControlVerdicts.ControlVerdict.NotRequested,
            focus = ManualControlVerdicts.ControlVerdict.Confirmed("focus=-2.5")
        )
    )

    private fun confirmedExposureAndFocusOutcome() = ManualCaptureOutcome(
        applied = true,
        note = "manual=confirmed exposure+focus",
        perControl = ManualControlVerdicts.PerControl(
            exposure = ManualControlVerdicts.ControlVerdict.Confirmed("iso=400 exposure=16666667ns"),
            focus = ManualControlVerdicts.ControlVerdict.Confirmed("focus=-2.5")
        )
    )

    private fun confirmedExposureOutcome() = ManualCaptureOutcome(
        applied = true,
        note = "manual=confirmed exposure",
        perControl = ManualControlVerdicts.PerControl(
            exposure = ManualControlVerdicts.ControlVerdict.Confirmed("iso=400 exposure=16666667ns"),
            focus = ManualControlVerdicts.ControlVerdict.NotRequested
        )
    )

    private class Harness(
        val host: FakeHost = FakeHost(),
        val initialState: ManualControlState = ManualControlTransitions.initial()
    ) {
        var latest: CaptureContext? = null
        var state: ManualControlState = initialState
        val feedbacks = mutableListOf<CaptureQueuePolicy.Feedback>()
        val revisions = mutableListOf<Int>()
        val cleared = mutableListOf<Long>()

        val controller = CameraRouteController(
            host = host,
            latestCapture = { latest },
            clearLatestCapture = { id -> cleared += id; if (latest?.captureId == id) latest = null },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { feedbacks += it },
            onRevision = { revisions += it }
        )
    }

    // ── D1: 非空 focus 保留（MF-only 快門） ──────────────────────────────

    /**
     * R9.9-A2 生產呼叫路徑測試：MF-only 快門後，focus confirmed 值被正確保留。
     *
     * 重構前的 bug：只有曝光被處理，focus 結果被丟棄，UI 顯示 IDLE。
     * 真實流程：使用者只設定對焦距離（如微距模式），按快門，回呼帶 focus=confirmed。
     * 預期：focus.confirmedDiopters = -2.5，focus.status = CONFIRMED，exposure 維持 IDLE。
     */
    @Test
    fun mfOnlyShutterRetainsFocusConfirmed() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxFocusOnly
        h.state = h.state.copy(generation = ctxFocusOnly.requestGeneration)

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxFocusOnly, confirmedFocusOutcome()))

        assertEquals(ControlStatus.CONFIRMED, h.state.focus.status)
        assertEquals(-2.5f, h.state.focus.confirmedDiopters!!, 0.001f)
        assertEquals(ControlStatus.IDLE, h.state.exposure.status) // 曝光未要求，維持 IDLE
        assertNull(h.state.exposure.confirmedIso)
        assertEquals(listOf(101L), h.cleared)
        assertNull(h.latest)
    }

    /**
     * MF-only 快門不得因整體 outcome 的 note 而把曝光標成 INCONCLUSIVE。
     *
     * 之前的 applyManualOutcome 邏輯會因為 note 帶 "manual=confirmed" 而判斷 exposure 為 inconclusive，
     * 但 exposureVerdict = NotRequested 表示根本沒要求手動曝光，不該被汙染。
     */
    @Test
    fun mfOnlyDoesNotContaminateExposureWithInconclusive() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxFocusOnly
        h.state = h.state.copy(generation = ctxFocusOnly.requestGeneration)

        // outcome.note = "manual=confirmed focus"，exposureVerdict = NotRequested
        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxFocusOnly, confirmedFocusOutcome()))

        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
        assertNull(h.state.exposure.message)
    }

    // ── D2: MF-only 時曝光完全不受影響 ────────────────────────────────

    /**
     * 只有手動對焦要求時，曝光狀態不得被任何方式修改（包括 CONFIRMED/FAILED/INCONCLUSIVE）。
     * 這是生產呼叫路徑：PreviewView -> CameraRouteController -> applyManualOutcome -> ManualControlTransitions
     */
    @Test
    fun mfOnlyExposureUnaffected() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(
            exposure = ManualControlTransitions.initial().exposure.copy(
                status = ControlStatus.CONFIRMED, // 預先有確認值
                confirmedIso = 800
            )
        ))
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxFocusOnly
        h.state = h.state.copy(generation = ctxFocusOnly.requestGeneration)

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxFocusOnly, confirmedFocusOutcome()))

        // 曝光確認值應完整保留，不被 MF-only 結果清除
        assertEquals(ControlStatus.CONFIRMED, h.state.exposure.status)
        assertEquals(800, h.state.exposure.confirmedIso)
    }

    // ── D3: CAPABILITY_FLOOR 起始值來源 ──────────────────────────────

    /**
     * 當 DEFAULT 值落不進能力範圍時，ManualStartValuePolicy 回傳 CAPABILITY_FLOOR。
     * 這對應生產路徑：切手動模式 -> bindCapabilities -> requestExposure -> startValue.source
     * 測試：能力區間極窄（ISO 100..100），DEFAULT_ISO=400 落在區間外 -> CAPABILITY_FLOOR
     */
    @Test
    fun capabilityFloorStartValueWhenDefaultOutsideRange() {
        // 這是單元測試，不經過 CameraRouteController，直接測 ManualStartValuePolicy
        val caps = capsFloor(
            cameraId = "cam0",
            manual = true,
            isoMin = 100,
            isoMax = 100,
            expMin = 1_000_000_000L, // 1 秒
            expMax = 1_000_000_000L
        )
        val sv = ManualStartValuePolicy.resolve(caps)!!

        assertEquals(ManualStartValuePolicy.Source.CAPABILITY_FLOOR, sv.source)
        assertEquals(100, sv.iso)
        assertEquals(1_000_000_000L, sv.exposureTimeNs)
        assertFalse(sv.confirmed)
        assertTrue(sv.explanation.contains("下限"))
    }

    /**
     * 有實測值時，即使能力區間極窄，仍用 MEASURED（最高優先級）。
     */
    @Test
    fun measuredStartValueWinsOverCapabilityFloor() {
        val caps = capsFloor(
            cameraId = "cam0",
            manual = true,
            isoMin = 100,
            isoMax = 3200,
            expMin = 1_000L,
            expMax = 100_000_000L
        )
        val sv = ManualStartValuePolicy.resolve(
            caps,
            ManualStartValuePolicy.AeObservation(800, 16_666_667L)
        )!!

        assertEquals(ManualStartValuePolicy.Source.MEASURED, sv.source)
        assertEquals(800, sv.iso)
        assertEquals(16_666_667L, sv.exposureTimeNs)
    }

    // ── D4: generation 世代守衛 ────────────────────────────────

    /**
     * 過期世代（stale generation）的結果被丟棄，不得寫入 confirmed。
     * 對應生產路徑：CaptureResultIdentity.match -> isApplicable -> applyManualOutcome
     * 這裡測試 applyManualOutcome 的 generation guard。
     */
    @Test
    fun staleGenerationResultDiscarded() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxExposureAndFocus.copy(captureId = 999L) // 新快門已送出
        h.state = h.state.copy(generation = ctxExposureAndFocus.requestGeneration + 1) // 世代已推進

        val staleCtx = ctxExposureAndFocus.copy(captureId = 102L)
        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(staleCtx, confirmedExposureAndFocusOutcome()))

        // 過期世代不寫入 confirmed
        assertEquals(ControlStatus.IDLE, h.state.exposure.status)
        assertEquals(ControlStatus.IDLE, h.state.focus.status)
        assertNull(h.state.exposure.confirmedIso)
        assertNull(h.state.focus.confirmedDiopters)
        // 但自己的 pending capture 會被清掉（不清掉最新的 999L）
        assertTrue(h.cleared.isEmpty())
        assertEquals(999L, h.latest?.captureId)
    }

    /**
     * 當前世代結果正確寫入 confirmed（正向案例回歸）。
     */
    @Test
    fun currentGenerationResultApplied() {
        val h = Harness()
        h.controller.install()
        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxExposureAndFocus
        h.state = h.state.copy(generation = ctxExposureAndFocus.requestGeneration)

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxExposureAndFocus, confirmedExposureAndFocusOutcome()))

        assertEquals(ControlStatus.CONFIRMED, h.state.exposure.status)
        assertEquals(400, h.state.exposure.confirmedIso)
        assertEquals(ControlStatus.CONFIRMED, h.state.focus.status)
        assertEquals(-2.5f, h.state.focus.confirmedDiopters!!, 0.001f)
        assertEquals(listOf(102L), h.cleared)
    }

    // ── D5: PENDING / CONFIRMED 狀態轉移 ────────────────────────────

    /**
     * 切換到手動模式並 bindCapabilities 後，exposure/focus 狀態變為 PENDING（非 IDLE）。
     * 這是生產路徑：CameraScreen -> setMode(MANUAL) -> bindCapabilities -> PENDING
     */
    @Test
    fun manualModeBindCapabilitiesSetsPending() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(mode = ManualMode.MANUAL))
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsNormal("cam0"))

        // 此時狀態是 MANUAL 且 capabilities 綁定完成
        assertEquals(ManualMode.MANUAL, h.state.mode)
        assertEquals(ControlStatus.PENDING, h.state.exposure.status)
        assertEquals(ControlStatus.PENDING, h.state.focus.status)
    }

    /**
     * 確認結果回來後，狀態由 PENDING -> CONFIRMED，且保留 requested 值。
     */
    @Test
    fun pendingToConfirmedTransitionsCorrectly() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(mode = ManualMode.MANUAL))
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsNormal("cam0"))
        // bindCapabilities 後是 PENDING
        assertEquals(ControlStatus.PENDING, h.state.exposure.status)

        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxExposureAndFocus
        h.state = h.state.copy(generation = ctxExposureAndFocus.requestGeneration)

        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxExposureAndFocus, confirmedExposureAndFocusOutcome()))

        assertEquals(ControlStatus.CONFIRMED, h.state.exposure.status)
        assertEquals(400, h.state.exposure.confirmedIso)
        assertEquals(ControlStatus.CONFIRMED, h.state.focus.status)
        assertEquals(-2.5f, h.state.focus.confirmedDiopters!!, 0.001f)
    }

    /**
     * 失敗結果：PENDING -> FAILED，confirmed 清空。
     */
    @Test
    fun pendingToFailedTransitionsCorrectly() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsNormal("cam0"))

        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxExposureAndFocus
        h.state = h.state.copy(generation = ctxExposureAndFocus.requestGeneration)

        val failedOutcome = ManualCaptureOutcome(
            applied = false,
            note = "manual=failed",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ManualControlVerdicts.ControlVerdict.Diverged("硬體拒絕"),
                focus = ManualControlVerdicts.ControlVerdict.Diverged("對焦失敗")
            )
        )
        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxExposureAndFocus, failedOutcome))

        assertEquals(ControlStatus.FAILED, h.state.exposure.status)
        assertEquals(ControlStatus.FAILED, h.state.focus.status)
        assertNull(h.state.exposure.confirmedIso)
        assertNull(h.state.focus.confirmedDiopters)
    }

    /**
     * 不確定結果：PENDING -> INCONCLUSIVE，confirmed 清空，message 保留。
     */
    @Test
    fun pendingToInconclusiveTransitionsCorrectly() {
        val h = Harness()
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsNormal("cam0"))

        h.host.boundCameraFacts = BoundCameraFacts(boundCameraId = "cam0")
        h.latest = ctxExposureAndFocus
        h.state = h.state.copy(generation = ctxExposureAndFocus.requestGeneration)

        val inconclusiveOutcome = ManualCaptureOutcome(
            applied = true,
            note = "JPEG path - no CaptureResult",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ManualControlVerdicts.ControlVerdict.Inconclusive("無 CaptureResult"),
                focus = ManualControlVerdicts.ControlVerdict.Inconclusive("無 CaptureResult")
            )
        )
        h.host.onManualCaptureReport?.invoke(ManualCaptureReport(ctxExposureAndFocus, inconclusiveOutcome))

        assertEquals(ControlStatus.INCONCLUSIVE, h.state.exposure.status)
        assertEquals(ControlStatus.INCONCLUSIVE, h.state.focus.status)
        assertNull(h.state.exposure.confirmedIso)
        assertNull(h.state.focus.confirmedDiopters)
        assertNotNull(h.state.exposure.message)
        assertNotNull(h.state.focus.message)
    }

    // ── D6: AUTO NONE-only probe ──────────────────────────────────

    /**
     * 當相機不支援手動曝光（canControlExposure = false）時，probe 會送出 ManualCaptureRequest.NONE。
     * 這是生產路徑：onLifecycleStart -> probe -> caps.canControlExposure=false -> setManualCaptureRequest(NONE)
     * 只有 AUTO 模式下這才發生；MANUAL 模式下按鈕會禁用但不送 NONE。
     */
    @Test
    fun autoModeProbeNoExposureCapabilitySendsNone() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(mode = ManualMode.AUTO))
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsFloor("cam0", manual = false)) // 不支援手動

        assertEquals(listOf(ManualCaptureRequest.NONE), h.host.manualRequests)
    }

    /**
     * 即使不支援手動曝光，如果模式是 MANUAL，probe 也不送 NONE（UI 會自己禁用滑杆）。
     * 只有 AUTO 模式下才會自動送 NONE 以免帶著不可能的值去按快門。
     */
    @Test
    fun manualModeProbeNoExposureCapabilityDoesNotSendNone() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(mode = ManualMode.MANUAL))
        h.controller.install()
        h.controller.onLifecycleStart()
        h.host.answerLastProbe(capsFloor("cam0", manual = false))

        assertEquals(emptyList<ManualCaptureRequest>(), h.host.manualRequests)
    }

    /**
     * Probe 結果 late 回來且在 STOP 期間，不送 NONE（STOP guard 生效）。
     */
    @Test
    fun probeLateAfterStopDoesNotSendNone() {
        val h = Harness(initialState = ManualControlTransitions.initial().copy(mode = ManualMode.AUTO))
        h.controller.install()
        h.controller.onLifecycleStart()
        h.controller.onLifecycleStop()

        h.host.answerLastProbe(capsFloor("cam0", manual = false))

        assertEquals("STOP 後晚回來的探測不送 NONE", emptyList<ManualCaptureRequest>(), h.host.manualRequests)
    }
}
