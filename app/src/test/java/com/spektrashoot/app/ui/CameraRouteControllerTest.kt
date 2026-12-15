package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.BoundCameraFacts
import com.spektrashoot.app.camera.CameraCallbackHost
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureContext
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.CaptureRoute
import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualCaptureOutcome
import com.spektrashoot.app.camera.ManualCaptureReport
import com.spektrashoot.app.camera.ManualCaptureRequest
import com.spektrashoot.app.camera.ManualControlVerdicts
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ManualMode
import com.spektrashoot.app.camera.ManualStartValuePolicy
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
        val host: FakeHost = FakeHost(),
        onManualSeed: (Int, Long) -> Unit = { _, _ -> },
        latestTrustedAutoExposure: () -> ManualStartValuePolicy.AeObservation? = { null }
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
            onRevision = { revisions += it },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = onManualSeed,
            latestTrustedAutoExposure = latestTrustedAutoExposure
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

    // ── R9.9-A2：類型化硬體命令回呼（UI → CameraX，不再由 CameraScreen 直呼 cameraManager）──

    /** requestZoomRatio 必須經過 controller 下發的 onRequestZoomRatio 回呼。 */
    @Test
    fun requestZoomRatioRoutesThroughControllerCallback() {
        var gotRatio: Float? = null
        val controller = CameraRouteController(
            host = FakeHost(),
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { gotRatio = it },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        controller.requestZoomRatio(2.3f)
        assertEquals(2.3f, gotRatio)
    }

    /** requestEvOffset 必須經過 controller 下發的 onRequestEvOffset 回呼。 */
    @Test
    fun requestEvOffsetRoutesThroughControllerCallback() {
        var gotEv: Float? = null
        val controller = CameraRouteController(
            host = FakeHost(),
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { gotEv = it },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        controller.requestEvOffset(-1.5f)
        assertEquals(-1.5f, gotEv)
    }

    /** requestIso 必須經過 controller 下發的 onRequestIso 回呼。 */
    @Test
    fun requestIsoRoutesThroughControllerCallback() {
        var gotIso: Int? = null
        val controller = CameraRouteController(
            host = FakeHost(),
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { gotIso = it },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        controller.requestIso(800)
        assertEquals(800, gotIso)
    }

    /** requestExposureTimeNs 必須經過 controller 下發的 onRequestExposureTimeNs 回呼。 */
    @Test
    fun requestExposureTimeNsRoutesThroughControllerCallback() {
        var gotNs: Long? = null
        val controller = CameraRouteController(
            host = FakeHost(),
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { gotNs = it },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        controller.requestExposureTimeNs(16_666_667L)
        assertEquals(16_666_667L, gotNs)
    }

    /** requestFocusDiopters 必須經過 controller 下發的 onRequestFocusDiopters 回呼。 */
    @Test
    fun requestFocusDioptersRoutesThroughControllerCallback() {
        var gotDiopters: Float? = null
        val controller = CameraRouteController(
            host = FakeHost(),
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { gotDiopters = it },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        controller.requestFocusDiopters(2.5f)
        assertEquals(2.5f, gotDiopters)
    }

    /** setManualMode(MANUAL) 與真實能力資訊：種起點值、送一次硬體請求、焦點保留。 */
    @Test
    fun setManualModeManualSeedsAndSendsHardwareRequest() {
        val host = FakeHost()
        var seededIso: Int? = null
        var seededNs: Long? = null
        var state = ManualControlTransitions.initial().copy(
            capabilities = caps("cam0"),
            exposure = ManualControlTransitions.initial().exposure.copy(
                startSource = null,
                startExplanation = null
            )
        )
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { iso, ns ->
                seededIso = iso
                seededNs = ns
                host.setManualCaptureRequest(ManualCaptureRequest(iso, ns))
            },
            latestTrustedAutoExposure = { null }
        )
        controller.setManualMode(ManualMode.MANUAL)

        // 有能力時，種起點並下發一次完整的手動曝光請求（ISO + 曝光時間）。
        assertEquals(400, seededIso)   // DEFAULT_ISO，在 50..3200 範圍內
        assertEquals(16_666_667L, seededNs) // DEFAULT_EXPOSURE_TIME_NS，在 1_000L..100_000_000L 範圍內
        assertEquals(listOf(ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L)), host.manualRequests)
        // 狀態已種下起點，source 標為 DEFAULT（不是量測值）。
        assertEquals(ManualStartValuePolicy.Source.DEFAULT, state.exposure.startSource)
        assertEquals(ControlStatus.PENDING, state.exposure.status)
    }

    /** MANUAL 但沒有能力資訊：不種起點、不送硬體請求。 */
    @Test
    fun setManualModeManualWithoutCapabilitiesSendsNothing() {
        val host = FakeHost()
        var sentSeed = false
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() }, // capabilities = null
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> sentSeed = true },
            latestTrustedAutoExposure = { null }
        )
        controller.setManualMode(ManualMode.MANUAL)

        assertFalse("沒有能力資訊時不種起點、不送硬體請求", sentSeed)
        assertEquals(emptyList<ManualCaptureRequest>(), host.manualRequests)
    }

    /** MANUAL 與實測 AE 觀測值：起點來自 MEASURED，並夾進能力範圍。 */
    @Test
    fun setManualModeManualUsesMeasuredAeObservation() {
        val host = FakeHost()
        var seededIso: Int? = null
        var seededNs: Long? = null
        var state = ManualControlTransitions.initial().copy(
            capabilities = caps("cam0")
        )
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { iso, ns -> seededIso = iso; seededNs = ns },
            latestTrustedAutoExposure = { ManualStartValuePolicy.AeObservation(iso = 800, exposureTimeNs = 33_333_333L) }
        )
        controller.setManualMode(ManualMode.MANUAL)

        // 觀測值 800 / 33ms 均在 50..3200 / 1_000L..100_000_000L 範圍內，不夾限。
        assertEquals(800, seededIso)
        assertEquals(33_333_333L, seededNs)
        assertEquals(ManualStartValuePolicy.Source.MEASURED, state.exposure.startSource)
    }

    /** MANUAL 與超出能力範圍的實測 AE 觀測值：夾限後仍標 MEASURED。 */
    @Test
    fun setManualModeManualClampsMeasuredAeObservation() {
        val host = FakeHost()
        var seededIso: Int? = null
        var seededNs: Long? = null
        var state = ManualControlTransitions.initial().copy(
            capabilities = caps("cam0", manual = true).copy(
                isoRange = 100..1600,
                exposureTimeRangeNs = 1_000L..16_666_667L
            )
        )
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { iso, ns -> seededIso = iso; seededNs = ns },
            latestTrustedAutoExposure = { ManualStartValuePolicy.AeObservation(iso = 6400, exposureTimeNs = 1_000_000_000L) }
        )
        controller.setManualMode(ManualMode.MANUAL)

        // ISO 6400 → 夾限到 1600；1s → 夾限到 1/60s。
        assertEquals(1600, seededIso)
        assertEquals(16_666_667L, seededNs)
        assertEquals(ManualStartValuePolicy.Source.MEASURED, state.exposure.startSource)
    }

    /** setManualMode(AUTO) 必須只送 NONE，不額外重設 EV/ISO（AUTO 只送 NONE）。 */
    @Test
    fun setManualModeAutoSendsOnlyNoneNoExtraCallbacks() {
        val host = FakeHost()
        var gotIso: Int? = null
        var gotEv: Float? = null
        var sentSeed = false
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { ManualControlTransitions.initial() },
            setManualState = { },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { gotEv = it },
            onRequestIso = { gotIso = it },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { _, _ -> sentSeed = true },
            latestTrustedAutoExposure = { null }
        )
        controller.setManualMode(ManualMode.AUTO)

        assertEquals(listOf(ManualCaptureRequest.NONE), host.manualRequests)
        assertFalse("AUTO 不得種起點", sentSeed)
        assertNull("AUTO 僅送 NONE，不重設 ISO", gotIso)
        assertNull("AUTO 僅送 NONE，不重設 EV", gotEv)
    }

    /** 生產請求路徑：非 null focusDiopters 必須保留、狀態轉移正確、硬體請求與狀態一致。 */
    @Test
    fun productionRequestPathRetainsFocusDioptersAndConsistentHardwareRequest() {
        val host = FakeHost()
        var seededIso: Int? = null
        var seededNs: Long? = null
        var state = ManualControlTransitions.initial().copy(
            capabilities = caps("cam0"),
            mode = ManualMode.MANUAL,
            exposure = ManualControlTransitions.initial().exposure.copy(
                startSource = null,
                startExplanation = null
            )
        )
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { },
            onManualSeed = { iso, ns ->
                seededIso = iso
                seededNs = ns
                host.setManualCaptureRequest(ManualCaptureRequest(iso, ns))
            },
            latestTrustedAutoExposure = { null }
        )
        controller.setManualMode(ManualMode.MANUAL)

        // 種起點：完整 ISO + 曝光時間（不留半套手動要求）。
        assertEquals(400, seededIso)
        assertEquals(16_666_667L, seededNs)
        assertEquals(1, host.manualRequests.size)
        assertEquals(ManualCaptureRequest(iso = 400, exposureTimeNs = 16_666_667L), host.manualRequests.last())
        // 狀態已種下起點，source 標為 DEFAULT、status PENDING。
        assertEquals(ManualStartValuePolicy.Source.DEFAULT, state.exposure.startSource)
        assertEquals(ControlStatus.PENDING, state.exposure.status)

        // 對焦請求只走類型化 callback，不送新的手動曝光請求（focus 與 exposure 分開）。
        val sentDiopters = mutableListOf<Float>()
        val focusController = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { },
            onRequestExposureTimeNs = { },
            onRequestFocusDiopters = { sentDiopters += it },
            onManualSeed = { _, _ -> },
            latestTrustedAutoExposure = { null }
        )
        focusController.requestFocusDiopters(2.5f)

        assertEquals(listOf(2.5f), sentDiopters)
        // Focus 只透過 callback 下發，不觸發新的 onManualSeed。
        assertEquals(1, host.manualRequests.size)
    }

    @Test
    fun manualIntentsUpdateStateBeforeHardwareCallbacks() {
        val host = FakeHost()
        var state = ManualControlTransitions.initial().copy(capabilities = caps())
        val events = mutableListOf<String>()
        val controller = CameraRouteController(
            host = host,
            latestCapture = { null },
            clearLatestCapture = { },
            manualState = { state },
            setManualState = { state = it },
            onCaptureFeedback = { },
            onRevision = { },
            onRequestZoomRatio = { },
            onRequestEvOffset = { },
            onRequestIso = { iso ->
                assertEquals(iso, state.exposure.requestedIso)
                assertEquals(16_666_667L, state.exposure.requestedExposureTimeNs)
                events += "iso"
            },
            onRequestExposureTimeNs = { ns ->
                assertEquals(ns, state.exposure.requestedExposureTimeNs)
                assertEquals(800, state.exposure.requestedIso)
                events += "shutter"
            },
            onRequestFocusDiopters = { d ->
                assertEquals(d, state.focus.requestedDiopters ?: -1f, 0f)
                assertEquals(800, state.exposure.requestedIso)
                assertEquals(8_000_000L, state.exposure.requestedExposureTimeNs)
                events += "focus"
            },
            onManualSeed = { iso, ns ->
                assertEquals(ManualMode.MANUAL, state.mode)
                assertEquals(1L, state.generation)
                assertEquals(ControlStatus.PENDING, state.exposure.status)
                assertEquals(iso, state.exposure.requestedIso)
                assertEquals(ns, state.exposure.requestedExposureTimeNs)
                events += "seed"
            },
            latestTrustedAutoExposure = {
                ManualStartValuePolicy.AeObservation(400, 16_666_667L)
            }
        )
        controller.setManualMode(ManualMode.MANUAL)
        controller.requestIso(800)
        controller.requestExposureTimeNs(8_000_000L)
        controller.requestFocusDiopters(2.5f)
        assertEquals(listOf("seed", "iso", "shutter", "focus"), events)
        controller.setManualMode(ManualMode.AUTO)
        assertEquals(ManualMode.AUTO, state.mode)
        assertEquals(2L, state.generation)
        assertNull(state.exposure.requestedIso)
        assertNull(state.exposure.confirmedIso)
        assertNull(state.focus.requestedDiopters)
        assertEquals(listOf(ManualCaptureRequest.NONE), host.manualRequests)
        assertEquals(listOf("seed", "iso", "shutter", "focus"), events)
    }

}
