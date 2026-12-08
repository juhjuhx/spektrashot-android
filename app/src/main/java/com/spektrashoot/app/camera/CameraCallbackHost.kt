package com.spektrashoot.app.camera

/**
 * R9.9-A / B02 — 相機回呼槽的窄介面。
 *
 * [CameraManager] 的四個回呼是 `var` 欄位（可為 null），但 [CameraManager] 本身
 * 需要 Android `Context`，所以「註冊 / 還原回呼」這段邏輯無法在純 JVM 測試裡
 * 驗證。這個介面只暴露路線層真正會用到的那幾格，讓 [com.spektrashoot.app.ui.CameraRouteBinding]
 * 可以用一個假物件釘住：
 *
 *  - 進入畫面時安裝回呼、離開時還原成「先前那個」而不是 null（否則會把別的
 *    訂閱者一併拆掉）；
 *  - 相機狀態變更 → revision +1 → 通知 UI；
 *  - 手動結果只有身分相符時才套用。
 *
 * 刻意只有 7 個成員：不是通用事件總線，也不是第二套相機抽象。
 * 真正的相機邏輯仍然全部留在 [CameraManager]。
 */
interface CameraCallbackHost {

    var onStateChanged: ((CameraState) -> Unit)?

    var onCaptureFeedbackChanged: ((CaptureQueuePolicy.Feedback) -> Unit)?

    var onManualCaptureReport: ((ManualCaptureReport) -> Unit)?

    @Deprecated("Use onManualCaptureReport; this one cannot prove which capture a result belongs to")
    var onManualCaptureResult: ((ManualCaptureOutcome) -> Unit)?

    /** 目前綁定的鏡頭事實；用來判斷手動結果是否屬於現在這台相機。 */
    val boundCameraFacts: BoundCameraFacts

    fun probeManualCapabilities(onResult: (ManualCameraCapabilities?) -> Unit)

    fun setManualCaptureRequest(request: ManualCaptureRequest)

    /**
     * 手動結果比對用的「現在是哪台相機」。
     *
     * 綁定 ID 讀不回來時退回要求 ID；兩者都沒有就給空字串 —— 空字串會讓
     * [CaptureResultIdentity] 判成不符，寧可丟棄也不要錯認。
     */
    fun resultCameraId(): String =
        boundCameraFacts.boundCameraId ?: boundCameraFacts.requestedCameraId ?: ""
}
