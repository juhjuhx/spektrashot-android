package com.spektrashoot.app.camera

/**
 * R9.8-C3-05 — JPEG 路徑的手動控制套用決策。
 *
 * ## 為什麼需要這個類別
 *
 * R9.8-C3-03 把 `ManualCapturePlanner.Plan` 接進了 `captureRawDng`，但快門的
 * **預設路徑是 CameraX 的 `ImageCapture.takePicture`**，只有
 * `qualityDecision?.requiresDngPath == true` 時才會走 RAW。也就是說：使用者
 * 切到手動、拉了 ISO 與快門、按快門，值一個都沒送進硬體，UI 卻顯示手動。
 *
 * 這正是 AGENTS.md 禁止的事：不能把沒做的事標成做了。
 *
 * ## 這個類別負責什麼
 *
 * 只負責「該套哪些鍵、值是多少」這個**決策**，用純 Kotlin 型別表達
 * （Int/Long/Float），不碰 `CaptureRequest.Key`。原因有兩個：
 *
 *  1. JVM 測試可以斷言決策本身，不需要真機或 Robolectric。
 *  2. 真正把決策轉成 Camera2 鍵的那一段留在 `CameraManager`，那裡的
 *     `Camera2Interop.Extender` 才有 Android 執行期。
 *
 * 決策與套用分開之後，「有沒有送進硬體」這件事才有單一權威。
 */
object ManualJpegRequestPolicy {

    /**
     * 一次 JPEG 快門要套用的手動設定。
     *
     * 欄位為 null 代表「不要設這個鍵」。刻意不用 `0` 當哨兵值 ——
     * `SENSOR_SENSITIVITY = 0` 是非法值，`LENS_FOCUS_DISTANCE = 0` 是無限遠，
     * 兩者都是有意義的輸入，不能被當成「沒設」。
     */
    data class RequestOptions(
        val aeMode: Int? = null,
        val sensitivity: Int? = null,
        val exposureTimeNs: Long? = null,
        val frameDurationNs: Long? = null,
        val afMode: Int? = null,
        val focusDistanceDiopters: Float? = null,
        val note: String = "manual=none"
    ) {
        /** 完全沒有手動要求時為 true，呼叫端可據此走原本的 CameraX 路徑。 */
        val isEmpty: Boolean
            get() = aeMode == null && sensitivity == null && exposureTimeNs == null &&
                frameDurationNs == null && afMode == null && focusDistanceDiopters == null
    }

    /**
     * 由 planner 的結論產生要套用的鍵。
     *
     * @param plan `ManualCapturePlanner.plan(...)` 的結果；null 代表這次快門
     *             沒有手動要求，回傳空的 [RequestOptions]。
     */
    fun options(
        plan: ManualCapturePlanner.Plan?,
        request: ManualCaptureRequest = ManualCaptureRequest.NONE
    ): RequestOptions {
        if (plan == null) return RequestOptions()

        val aeMode = if (plan.useManualExposure) ManualCapturePlanner.AE_MODE_OFF else null
        val sensitivity = if (plan.useManualExposure) plan.iso else null
        val exposureTime = if (plan.useManualExposure) plan.exposureTimeNs else null
        val frameDuration = if (plan.useManualExposure) plan.frameDurationNs else null
        val afMode = if (plan.useManualFocus) ManualCapturePlanner.AF_MODE_OFF else null
        val focus = if (plan.useManualFocus) plan.focusDiopters else null

        // note 描述的是「要求 vs 做到」，不是「曝光與對焦是否都手動」。
        //
        // 我原本用 plan.isFullyManual 判斷，結果使用者只要求曝光、而曝光
        // 完全套用時，會回報 manual=partial —— 那是說謊，只是方向相反：
        // 把全部達成講成部分達成。正確的問題是「有沒有任何一項要求落空」。
        val requestedExposure = request.iso != null || request.exposureTimeNs != null
        val requestedFocus = request.focusDiopters != null
        val exposureHonoured = !requestedExposure || plan.useManualExposure
        val focusHonoured = !requestedFocus || plan.useManualFocus
        val everythingHonoured = exposureHonoured && focusHonoured

        val applied = buildList {
            if (plan.useManualExposure) add("exposure")
            if (plan.useManualFocus) add("focus")
        }.joinToString("+").ifEmpty { "none" }

        val anyManualApplied = plan.useManualExposure || plan.useManualFocus
        val note = when {
            !everythingHonoured -> "manual=partial(${plan.downgradeReason ?: "PARTIAL"})"
            anyManualApplied -> "manual=applied($applied)"
            else -> "manual=none"
        }

        return RequestOptions(
            aeMode = aeMode,
            sensitivity = sensitivity,
            exposureTimeNs = exposureTime,
            frameDurationNs = frameDuration,
            afMode = afMode,
            focusDistanceDiopters = focus,
            note = note
        )
    }

    /**
     * 這次快門是否必須改走 Camera2 interop。
     *
     * CameraX 的 `ImageCapture` 沒有暴露手動曝光的 API，所以只要有任何一個
     * 手動鍵要套，就必須用 `Camera2Interop.Extender` 附加到
     * `ImageCapture.Builder` 或 `CaptureRequestOptions`；完全沒有要求時維持
     * 原本路徑，避免為了「沒有手動要求」而多付一層 interop 的風險。
     */
    fun requiresCamera2Interop(options: RequestOptions): Boolean = !options.isEmpty

    /**
     * 手動要求被 planner 降級成自動時，是否應該告訴使用者。
     *
     * 降級有兩種：一種是能力不足（本來就該顯示 UNSUPPORTED），另一種是
     * 這次的要求不完整（例如只給了 ISO 沒給快門）。後者使用者是可以修正的，
     * 所以必須講出來；前者已經在能力列上講過了，重複只會變噪音。
     */
    fun shouldReportDowngrade(plan: ManualCapturePlanner.Plan?): Boolean {
        if (plan == null) return false
        if (plan.isFullyManual) return false
        val reason = plan.downgradeReason ?: return false
        // 用 startsWith 而不是等號：planner 的 reason 是
        // "NO_CAPABILITIES: 尚未取得相機能力，改為自動曝光" 這種帶說明的字串，
        // 精確比對會永遠不成立，把「不可修正」誤判成「可修正」。
        return !reason.startsWith("NO_CAPABILITIES")
    }
}
