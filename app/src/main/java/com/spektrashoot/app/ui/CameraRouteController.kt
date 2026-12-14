package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.CameraCallbackHost
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.CaptureResultIdentity
import com.spektrashoot.app.camera.ManualCaptureReport
import com.spektrashoot.app.camera.ManualCaptureRequest
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ManualMode
import com.spektrashoot.app.ui.state.applyManualOutcome

/**
 * R9.9-A / B01–B03 — 路線層相機狀態與事件的唯一所有者。
 *
 * ## 為什麼需要這一層
 *
 * 重構前，[CameraScreen] 直接讀 `cameraManager.catalog` / `activeLens` /
 * `qualityDecision` / `focusStatus` 這些 **非 observable 的 plain var**，靠一個
 * 自己註冊的 `onStateChanged` 回呼把 `cameraRevision` 加一來逼 Compose 重組。
 * 把那段 DisposableEffect 搬進 [CameraRouteStateHolder] 之後，`cameraRevision`
 * 只存在於 holder 內部，[CameraScreen] 卻還在讀同一批 plain var ——
 * 訂閱關係斷了，鏡頭切換 / 品質模式 / 對焦狀態的變化不會再更新畫面。
 *
 * 這個類別是那個缺口的正確修法：**revision 由這裡產生，也由這裡交出去**。
 * 消費端（[CameraScreen]）拿到的是「會變的 revision」，而不是「說好會變但其實
 * 沒人通知」的欄位。沒有新增事件總線、沒有相容層、沒有第二套回呼。
 *
 * ## 可測試性
 *
 * 所有成員都是純 Kotlin：只依賴 [CameraCallbackHost] 這個窄介面與純函式狀態機。
 * 因此「註冊／還原」「revision 傳遞」「生命週期」「過期結果丟棄」都能在 JVM
 * 測試裡釘住，不需要 Android framework，也不需要真機。
 *
 * ## 不變式
 *
 * 1. [install] 一定先記下「先前那個」回呼，[restore] 還原成它而不是 null ——
 *    否則會把別的訂閱者一起拆掉。
 * 2. 手動結果只有 [CaptureResultIdentity] 判為 `MATCH` 才套用；其餘一律丟棄，
 *    但仍會清掉對應的待處理快門（那次快門已經結束，不會再有結果）。
 * 3. 沒有能力（probe 回 null）不是「不支援」，是「不知道」→ `invalidate`。
 */
class CameraRouteController(
    private val host: CameraCallbackHost,
    private val latestCapture: () -> com.spektrashoot.app.camera.CaptureContext?,
    private val clearLatestCapture: (Long) -> Unit,
    private val manualState: () -> ManualControlState,
    private val setManualState: (ManualControlState) -> Unit,
    private val onCaptureFeedback: (CaptureQueuePolicy.Feedback) -> Unit,
    private val onRevision: (Int) -> Unit
) {

    /** 相機修訂號。每次 [CameraState] 變更 +1；消費端以此為重組依據。 */
    var revision: Int = 0
        private set

    private var installed = false

    /**
     * 探測輪次。每次送出探測 +1；回呼只在「送出的那一輪仍是目前這一輪」時才
     * 套用結果。
     *
     * 探測是異步的：`probeManualCapabilities` 可能在畫面已經離開組合之後才把
     * 結果丟回來。沒有這個守衛時，晚回來的結果會寫進一個已經沒有人看、也不該
     * 再被改的狀態；連續兩次探測時，較舊那一次的結果還會蓋掉較新的。
     */
    private var probeRound = 0

    /**
     * 目前是否處於 STOP（畫面不在前景）。
     *
     * STOP 期間送出的探測沒有意義：CameraX 在 STOP 才真正拆 session，回來的是
     * 一個已經不存在的 owner 的能力。更糟的是結果回來時 [probe] 會呼叫
     * `setManualCaptureRequest(NONE)`，那可能讓已停止的 owner 重新綁定。
     *
     * 因此 STOP 期間**不發起**探測，也讓飛行中的那一輪作廢；START 再開新的一輪。
     */
    private var stopped = false

    private var previousStateChanged: ((CameraState) -> Unit)? = null
    private var previousFeedback: ((CaptureQueuePolicy.Feedback) -> Unit)? = null
    private var previousManualReport: ((ManualCaptureReport) -> Unit)? = null
    @Suppress("DEPRECATION")
    private var previousManualResult: ((com.spektrashoot.app.camera.ManualCaptureOutcome) -> Unit)? = null

    /**
     * 安裝回呼，並保留先前值供 [restore] 還原。
     *
     * 重複呼叫是安全的：第二次不會把「自己剛剛裝上去的那個」記成 previous，
     * 否則 restore 之後回呼會殘留。
     */
    fun install() {
        if (installed) return
        previousStateChanged = host.onStateChanged
        previousFeedback = host.onCaptureFeedbackChanged
        previousManualReport = host.onManualCaptureReport
        @Suppress("DEPRECATION")
        previousManualResult = host.onManualCaptureResult

        host.onStateChanged = { _: CameraState -> bumpRevision() }
        host.onCaptureFeedbackChanged = { feedback -> onCaptureFeedback(feedback) }
        host.onManualCaptureReport = { report -> handleManualReport(report) }
        installed = true
    }

    /** 還原成安裝前的回呼。未安裝時是 no-op。 */
    fun restore() {
        if (!installed) return
        host.onStateChanged = previousStateChanged
        host.onCaptureFeedbackChanged = previousFeedback
        host.onManualCaptureReport = previousManualReport
        @Suppress("DEPRECATION")
        host.onManualCaptureResult = previousManualResult
        previousStateChanged = null
        previousFeedback = null
        previousManualReport = null
        previousManualResult = null
        installed = false
        // 已經還原就不再是這條路線的所有者：任何還在飛行中的探測結果都作廢。
        probeRound += 1
    }

    /** 是否已安裝（測試與診斷用；不參與任何決策）。 */
    fun isInstalled(): Boolean = installed

    /**
     * 相機狀態變更 → revision +1。
     *
     * 這是 B01 的核心：消費端不需要知道 `catalog` 是 plain var，只要讀 revision，
     * 而 revision 保證在每次 `logState()` / 綁定完成 / 品質模式變更時變動。
     */
    fun bumpRevision() {
        revision += 1
        onRevision(revision)
    }

    /**
     * 手動快門結果。
     *
     * 身分相符才寫入 confirmed 欄位；不符時只記 log 並丟棄。
     * 無論相符與否，只要這是「目前等待中的那一次」，就把它清掉。
     */
    fun handleManualReport(report: ManualCaptureReport) {
        val ctx = report.context
        val currentCamera = host.resultCameraId()
        val verdict = CaptureResultIdentity.match(
            resultContext = ctx,
            latestContext = latestCapture(),
            currentCameraId = currentCamera
        )
        if (CaptureResultIdentity.isApplicable(verdict)) {
            val outcome = report.outcome
            setManualState(
                applyManualOutcome(
                    state = manualState(),
                    outcome = outcome,
                    generation = ctx.requestGeneration,
                    wantsExposure = ctx.wantsManualExposure,
                    wantsFocus = ctx.wantsManualFocus,
                    plannedIso = ctx.plannedIso,
                    plannedExposureTimeNs = ctx.plannedExposureTimeNs,
                    plannedFocusDiopters = ctx.plannedFocusDiopters
                )
            )
        }
        if (latestCapture()?.captureId == ctx.captureId) {
            clearLatestCapture(ctx.captureId)
        }
    }

    /**
     * 進入背景：讓手動世代失效。
     *
     * 用 ON_STOP 而不是 ON_PAUSE —— CameraX 在 STOP 才真正拆 session，
     * ON_PAUSE 後回來的畫面常常還是同一個 session，提前作廢只會讓使用者
     * 每次下拉通知列就丟掉確認值。
     */
    fun onLifecycleStop() {
        stopped = true
        // 讓飛行中的探測作廢：STOP 之後回來的結果不屬於任何還有效的 owner。
        probeRound += 1
        setManualState(ManualControlTransitions.invalidate(manualState()))
    }

    /**
     * 回到前景：重新探測能力。
     *
     * 背景期間鏡頭可能被別的 App 佔走，所以不能沿用舊確認值。
     * 探測失敗（caps == null）代表「不知道」，不是「不支援」→ invalidate。
     */
    fun onLifecycleStart() {
        stopped = false
        probe()
    }

    /**
     * 鏡頭／綁定變更後重新探測手動能力。
     *
     * 由消費端以 revision 為 key 觸發（`LaunchedEffect(revision)`）。
     * STOP 期間的 revision 變動不發起探測 —— 那時 probe 回來的結果只會寫進
     * 一個已經不該被改的狀態；START 會自己補一次。
     */
    fun onCameraChanged() = probe()

    private fun probe() {
        // STOP 期間不發起探測：回來的能力屬於一個已經拆掉的 session。
        if (stopped) return
        val round = ++probeRound
        host.probeManualCapabilities { caps ->
            // 只有目前這一輪的回應算數：晚回來的舊結果，以及還原之後才回來的
            // 結果，一律丟棄，否則會改寫已離開的畫面或蓋掉較新的探測。
            if (round != probeRound) return@probeManualCapabilities
            setManualState(
                if (caps == null) {
                    ManualControlTransitions.invalidate(manualState())
                } else {
                    ManualControlTransitions.bindCapabilities(manualState(), caps)
                }
            )
            if (caps != null && !caps.canControlExposure && manualState().mode == ManualMode.AUTO) {
                // 確定沒有能力時才清掉要求，避免帶著不可能實現的值去按快門。
                // 只在 AUTO 模式下送 NONE：MANUAL 模式的按鈕會自己禁用，不需清請求。
                host.setManualCaptureRequest(ManualCaptureRequest.NONE)
            }
        }
    }
}
