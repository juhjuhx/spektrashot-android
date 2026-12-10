package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.camera.ManualStartValuePolicy
import com.spektrashoot.app.camera.PreviewManualPolicy

/**
 * R9.8-C3-02 — 手動曝光/對焦的狀態機。
 *
 * 形狀刻意沿用既有的 [ZoomState] / [EvState]：`requested` 是使用者要的，
 * `confirmed` 是硬體回報的。UI 只能相信 `confirmed`。這個專案已經因為
 * 「把 requested 當成 confirmed 顯示」出過一次事（R97-07），
 * 手動控制沒有理由再犯。
 *
 * ## 為什麼需要 generation
 *
 * 手動控制是非同步的：送出 request → Camera2 排隊 → CaptureResult 回來。
 * 這段時間裡使用者可以切鏡頭、App 可以進背景、preview 可以重綁。
 * 沒有 generation 的話，**上一個相機的 CaptureResult 會被當成現在這台
 * 相機的確認值**，UI 顯示「已確認 ISO 3200」，而實際上前鏡根本沒有手動
 * 能力。使用者看到的是一個從沒發生過的狀態。
 *
 * 所以：每次鏡頭切換 / session 重綁 / 前景切換都 `invalidate()`，
 * generation +1，confirmed 全部清空；任何帶著舊 generation 的結果一律丟棄。
 * 丟棄而不是套用，是因為它描述的是已經不存在的鏡頭。
 */
enum class ManualMode {
    /** 由相機自動決定曝光與對焦；手動值不送出。 */
    AUTO,

    /** 使用者的手動值優先；無法套用時回到 AUTO 並顯示原因。 */
    MANUAL
}

/** 手動曝光的 UI 狀態。 */
data class ManualExposureUi(
    val requestedIso: Int? = null,
    val confirmedIso: Int? = null,
    val requestedExposureTimeNs: Long? = null,
    val confirmedExposureTimeNs: Long? = null,
    val status: ControlStatus = ControlStatus.IDLE,
    /** 夾限或拒絕的原因；顯示給使用者，不要吞掉。 */
    val message: String? = null,
    /**
     * 起點是怎麼來的。只在「使用者還沒動過滑桿」時有意義。
     *
     * R9.8-C3-04 要求不得把預設值當成硬體量測。只把 source 寫進 log 不算
     * 交代 —— 使用者在畫面上看到的仍然只是一個「ISO 400」，分不出那是
     * 相機量出來的還是我們挑的。這個欄位讓 UI 能說出來。
     */
    val startSource: ManualStartValuePolicy.Source? = null,
    /** 起點的說明文字，隨 [startSource] 一起顯示。 */
    val startExplanation: String? = null
) {
    /** 是否真的被硬體確認過。UI 只能拿這個值顯示「已套用」。 */
    val isConfirmed: Boolean
        get() = status == ControlStatus.CONFIRMED && confirmedIso != null && confirmedExposureTimeNs != null
}

/** 手動對焦的 UI 狀態。 */
data class ManualFocusUi(
    val requestedDiopters: Float? = null,
    val confirmedDiopters: Float? = null,
    val status: ControlStatus = ControlStatus.IDLE,
    val message: String? = null
) {
    val isConfirmed: Boolean
        get() = status == ControlStatus.CONFIRMED && confirmedDiopters != null

    /** 最近的對焦距離（公尺）；屈光度 0 = 無限遠，回 null。 */
    val confirmedFocusDistanceM: Float?
        get() = confirmedDiopters?.takeIf { it > 0f }?.let { 1f / it }
}

/**
 * 手動控制整體狀態。
 *
 * @property generation 目前的控制世代。任何非同步結果都必須帶著它回來，
 *   世代不符的結果一律丟棄。
 */
data class ManualControlState(
    val generation: Long = 0L,
    val mode: ManualMode = ManualMode.AUTO,
    val capabilities: ManualCameraCapabilities? = null,
    val exposure: ManualExposureUi = ManualExposureUi(),
    val focus: ManualFocusUi = ManualFocusUi(),
    /**
     * R9.9-A / B03 — 預覽實際會套用什麼。
     *
     * `CameraManager.previewManualPlan` 是 plain var（`@Volatile` 但不可觀察），
     * `CameraScreen` 過去在組合期直接讀它，於是手動設定改變後這塊說明不會
     * 更新，除非剛好有別的 revision 變化順帶重畫。
     *
     * 它屬於這裡而不是相機層的公開狀態：它回答的是「這個面板上的數字會怎樣
     * 呈現在畫面上」，與 [exposure] / [focus] 是同一個語境。相機層仍保有
     * 真值，這個欄位是投影。
     */
    val previewPlan: PreviewManualPolicy.Plan = PreviewManualPolicy.plan(null)
) {
    val exposureAvailability: ManualExposurePolicy.Availability
        get() = capabilities?.let { ManualExposurePolicy.exposureAvailability(it) }
            ?: ManualExposurePolicy.Availability.UNSUPPORTED

    val focusAvailability: ManualExposurePolicy.Availability
        get() = capabilities?.let { ManualExposurePolicy.focusAvailability(it) }
            ?: ManualExposurePolicy.Availability.UNSUPPORTED

    /** 兩個控制都完全不可用時，UI 連 Manual 切換都不該顯示。 */
    val hasAnyManualControl: Boolean
        get() = exposureAvailability == ManualExposurePolicy.Availability.AVAILABLE ||
            focusAvailability == ManualExposurePolicy.Availability.AVAILABLE
}

/**
 * 狀態轉移。全部是純函式，不碰 Android、不碰時間、不碰執行緒，
 * 所以每一次轉移都能在 JVM 測試裡釘住。
 */
object ManualControlTransitions {

    /** 剛開始、還沒有任何能力資訊。 */
    fun initial(): ManualControlState = ManualControlState()

    /**
     * 綁定一個相機的能力。世代 +1，所有 confirmed 清空。
     *
     * 這裡一定要 bump generation，即使 cameraId 看起來一樣 ——
     * 重新綁定就是新的 session，舊的 CaptureResult 不能拿來當新的確認。
     */
    fun bindCapabilities(
        state: ManualControlState,
        capabilities: ManualCameraCapabilities
    ): ManualControlState {
        // R9.8-C3-04d：同一台相機重綁 vs 換鏡頭，處置不同。
        //
        //  - 同一台（拍完照 preview 重綁）：上一次的結論仍然成立，留著。
        //  - 換一台（使用者切鏡頭）：舊相機的確認對新相機毫無意義，歸零。
        //
        // 第一版把兩種情況一起處理成「一律保留」，結果
        // `switchingLensInvalidatesConfirmationFromTheOldLens` 立刻紅了 ——
        // 既有的測試抓到我把修正做得太寬。
        val sameCamera = state.capabilities?.cameraId == capabilities.cameraId
        return bindCapabilitiesInternal(state, capabilities, preserveVerdict = sameCamera)
    }

    private fun bindCapabilitiesInternal(
        state: ManualControlState,
        capabilities: ManualCameraCapabilities,
        preserveVerdict: Boolean
    ): ManualControlState = state.copy(
        generation = state.generation + 1,
        capabilities = capabilities,
        exposure = ManualExposureUi(
            requestedIso = state.exposure.requestedIso,
            requestedExposureTimeNs = state.exposure.requestedExposureTimeNs,
            // R9.8-C3-04d：重新綁定不代表上一次的結論失效。拍照後 preview
            // 會重綁（手動鍵變更 → bindPreviewAndCapture），若這裡一律打回
            // PENDING，面板上「已確認／無法證實」會在每次拍完後退回
            // 「套用中…」—— 實際跑 App 時看到的就是這個。確認值仍然清空
            // （那是舊 session 的證據），但狀態本身要留住。
            status = if (state.mode != ManualMode.MANUAL) {
                ControlStatus.IDLE
            } else if (!preserveVerdict && !capabilities.canControlExposure) {
                ControlStatus.UNSUPPORTED
            } else if (!preserveVerdict) {
                ControlStatus.PENDING
            } else {
                when (state.exposure.status) {
                    ControlStatus.CONFIRMED,
                    ControlStatus.INCONCLUSIVE,
                    ControlStatus.FAILED,
                    ControlStatus.UNSUPPORTED -> state.exposure.status
                    ControlStatus.IDLE, ControlStatus.PENDING -> ControlStatus.PENDING
                }
            },
            // R9.8-C3-04b：能力探測是非同步的，通常在種下起點之後才回來。
            // 這裡若把 provenance 清掉，面板上那行「起點是量出來的還是
            // 我們挑的」就永遠不會出現 —— 實際跑 App 時就是這樣發現的。
            // 重新綁定改變的是「這台相機能做什麼」，不是「這些數字哪來的」。
            startSource = state.exposure.startSource,
            startExplanation = state.exposure.startExplanation
        ),
        focus = ManualFocusUi(
            requestedDiopters = state.focus.requestedDiopters,
            status = if (state.mode != ManualMode.MANUAL) {
                ControlStatus.IDLE
            } else if (!preserveVerdict && !capabilities.canControlFocus) {
                ControlStatus.UNSUPPORTED
            } else if (!preserveVerdict) {
                ControlStatus.PENDING
            } else {
                when (state.focus.status) {
                    ControlStatus.CONFIRMED,
                    ControlStatus.INCONCLUSIVE,
                    ControlStatus.FAILED,
                    ControlStatus.UNSUPPORTED -> state.focus.status
                    ControlStatus.IDLE, ControlStatus.PENDING -> ControlStatus.PENDING
                }
            }
        )
    )

    /**
     * 切換 AUTO / MANUAL。
     *
     * 切回 AUTO 時清掉 requested 與 confirmed：留著會讓下一次切回 MANUAL
     * 時突然套用一個使用者早就忘記的值。
     */
    fun setMode(state: ManualControlState, mode: ManualMode): ManualControlState = when (mode) {
        ManualMode.AUTO -> state.copy(
            generation = state.generation + 1,
            mode = ManualMode.AUTO,
            exposure = ManualExposureUi(),
            focus = ManualFocusUi()
        )
        ManualMode.MANUAL -> state.copy(
            generation = state.generation + 1,
            mode = ManualMode.MANUAL,
            exposure = ManualExposureUi(status = ControlStatus.PENDING),
            focus = ManualFocusUi(status = ControlStatus.PENDING)
        )
    }

    /**
     * 使用者要求一組 ISO / 曝光時間。
     *
     * 判定交給 [ManualExposurePolicy]，這裡只負責把判定結果翻成狀態：
     *  - Exact / Clamped → PENDING（等 CaptureResult 回來才算數）
     *  - Rejected → REJECTED 原因寫進 message，requested 保留讓使用者看到自己填了什麼
     */
    /**
     * 種下手動模式的起點，並保留它是怎麼來的。
     *
     * 與 [requestExposure] 的差別只有一件事：這裡把 `source` 與
     * `explanation` 帶進狀態，讓 UI 能說「這是相機量出來的」還是「這是我們
     * 挑的預設值」。使用者一旦自己動了滑桿就改用 [requestExposure]，那個
     * 時候起點已經不重要了，provenance 自然被清掉。
     */
    fun seedExposure(
        state: ManualControlState,
        start: ManualStartValuePolicy.StartValue
    ): ManualControlState {
        val caps = state.capabilities ?: return state
        return when (val verdict = ManualExposurePolicy.evaluateExposure(
            caps, start.iso, start.exposureTimeNs
        )) {
            is ManualExposurePolicy.Verdict.Exact -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = verdict.iso,
                    requestedExposureTimeNs = verdict.exposureTimeNs,
                    status = ControlStatus.PENDING,
                    startSource = start.source,
                    startExplanation = start.explanation
                )
            )
            is ManualExposurePolicy.Verdict.Clamped -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = verdict.iso,
                    requestedExposureTimeNs = verdict.exposureTimeNs,
                    status = ControlStatus.PENDING,
                    message = clampedMessage(verdict),
                    startSource = start.source,
                    startExplanation = start.explanation
                )
            )
            is ManualExposurePolicy.Verdict.Rejected -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = start.iso,
                    requestedExposureTimeNs = start.exposureTimeNs,
                    status = ControlStatus.FAILED,
                    message = verdict.reason
                )
            )
        }
    }

    fun requestExposure(
        state: ManualControlState,
        iso: Int?,
        exposureTimeNs: Long?
    ): ManualControlState {
        val caps = state.capabilities ?: return state.copy(
            exposure = ManualExposureUi(
                requestedIso = iso,
                requestedExposureTimeNs = exposureTimeNs,
                status = ControlStatus.UNSUPPORTED,
                message = "NO_CAPABILITIES: 尚未取得相機能力"
            )
        )
        return when (val verdict = ManualExposurePolicy.evaluateExposure(caps, iso, exposureTimeNs)) {
            is ManualExposurePolicy.Verdict.Exact -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = verdict.iso,
                    requestedExposureTimeNs = verdict.exposureTimeNs,
                    status = ControlStatus.PENDING
                )
            )
            is ManualExposurePolicy.Verdict.Clamped -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = verdict.iso,
                    requestedExposureTimeNs = verdict.exposureTimeNs,
                    status = ControlStatus.PENDING,
                    message = clampedMessage(verdict)
                )
            )
            is ManualExposurePolicy.Verdict.Rejected -> state.copy(
                exposure = ManualExposureUi(
                    requestedIso = iso,
                    requestedExposureTimeNs = exposureTimeNs,
                    status = if (verdict.reason.startsWith("MANUAL_SENSOR_UNSUPPORTED") ||
                        verdict.reason.startsWith("AE_MODE_OFF_UNSUPPORTED") ||
                        verdict.reason.startsWith("ISO_RANGE_MISSING") ||
                        verdict.reason.startsWith("EXPOSURE_RANGE_MISSING")
                    ) ControlStatus.UNSUPPORTED else ControlStatus.FAILED,
                    message = verdict.reason
                )
            )
        }
    }

    /** 使用者要求一個對焦屈光度。 */
    fun requestFocus(state: ManualControlState, diopters: Float): ManualControlState {
        val caps = state.capabilities ?: return state.copy(
            focus = ManualFocusUi(
                requestedDiopters = diopters,
                status = ControlStatus.UNSUPPORTED,
                message = "NO_CAPABILITIES: 尚未取得相機能力"
            )
        )
        return when (val verdict = ManualExposurePolicy.evaluateFocus(caps, diopters)) {
            is ManualExposurePolicy.FocusVerdict.Exact -> state.copy(
                focus = ManualFocusUi(
                    requestedDiopters = verdict.diopters,
                    status = ControlStatus.PENDING
                )
            )
            is ManualExposurePolicy.FocusVerdict.Clamped -> state.copy(
                focus = ManualFocusUi(
                    requestedDiopters = verdict.diopters,
                    status = ControlStatus.PENDING,
                    message = "FOCUS_CLAMPED: 已夾限到最近對焦距離"
                )
            )
            is ManualExposurePolicy.FocusVerdict.Rejected -> state.copy(
                focus = ManualFocusUi(
                    requestedDiopters = diopters,
                    status = if (verdict.reason.startsWith("AF_MODE_OFF_UNSUPPORTED") ||
                        verdict.reason.startsWith("FOCUS_DISTANCE_MISSING") ||
                        verdict.reason.startsWith("FIXED_FOCUS_LENS")
                    ) ControlStatus.UNSUPPORTED else ControlStatus.FAILED,
                    message = verdict.reason
                )
            )
        }
    }

    /**
     * CaptureResult 回來。
     *
     * @param generation 這個結果是在哪個世代送出的
     * @return 世代相符才套用；不符則原樣回傳（結果被丟棄）
     */
    fun onExposureConfirmed(
        state: ManualControlState,
        generation: Long,
        iso: Int,
        exposureTimeNs: Long
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            exposure = state.exposure.copy(
                confirmedIso = iso,
                confirmedExposureTimeNs = exposureTimeNs,
                status = ControlStatus.CONFIRMED,
                message = null
            )
        )
    }

    /** 對焦的 CaptureResult。世代不符同樣丟棄。 */
    fun onFocusConfirmed(
        state: ManualControlState,
        generation: Long,
        diopters: Float
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            focus = state.focus.copy(
                confirmedDiopters = diopters,
                status = ControlStatus.CONFIRMED,
                message = null
            )
        )
    }

    /** Camera2 送 request 失敗。 */
    /**
     * R9.8-C3-04d — 拍成了，但無法證實硬體接受了這個值。
     *
     * 與 [onExposureFailed] 的差別是使用者的下一步：FAILED 要去改設定，
     * INCONCLUSIVE 不需要改 —— 相機就是沒回報，改了也不會讓它開始回報。
     * 兩者都清掉 confirmed（沒有證據就不能說確認），但只有 FAILED 是錯的。
     *
     * 世代不符一樣丟棄：那是上一台相機／上一次請求的結果。
     */
    fun onExposureInconclusive(
        state: ManualControlState,
        generation: Long,
        reason: String
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            exposure = state.exposure.copy(
                confirmedIso = null,
                confirmedExposureTimeNs = null,
                status = ControlStatus.INCONCLUSIVE,
                message = reason
            )
        )
    }

    /** 對焦的 INCONCLUSIVE，語意同 [onExposureInconclusive]。 */
    fun onFocusInconclusive(
        state: ManualControlState,
        generation: Long,
        reason: String
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            focus = state.focus.copy(
                confirmedDiopters = null,
                status = ControlStatus.INCONCLUSIVE,
                message = reason
            )
        )
    }

    fun onExposureFailed(
        state: ManualControlState,
        generation: Long,
        reason: String
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            exposure = state.exposure.copy(
                confirmedIso = null,
                confirmedExposureTimeNs = null,
                status = ControlStatus.FAILED,
                message = reason
            )
        )
    }

    fun onFocusFailed(
        state: ManualControlState,
        generation: Long,
        reason: String
    ): ManualControlState {
        if (generation != state.generation) return state
        return state.copy(
            focus = state.focus.copy(
                confirmedDiopters = null,
                status = ControlStatus.FAILED,
                message = reason
            )
        )
    }

    /**
     * 讓目前的控制世代失效。
     *
     * 呼叫時機：鏡頭切換、preview 重綁、進入背景、session 重建。
     * 保留 requested（使用者填的值不該因為進個背景就消失），
     * 但清空 confirmed 並把狀態退回 PENDING。
     */
    fun invalidate(state: ManualControlState): ManualControlState = state.copy(
        generation = state.generation + 1,
        exposure = state.exposure.copy(
            confirmedIso = null,
            confirmedExposureTimeNs = null,
            status = if (state.mode == ManualMode.MANUAL) ControlStatus.PENDING else ControlStatus.IDLE,
            message = null
        ),
        focus = state.focus.copy(
            confirmedDiopters = null,
            status = if (state.mode == ManualMode.MANUAL) ControlStatus.PENDING else ControlStatus.IDLE,
            message = null
        )
    )

    private fun clampedMessage(verdict: ManualExposurePolicy.Verdict.Clamped): String {
        val what = buildList {
            if (verdict.isoClamped) add("ISO")
            if (verdict.exposureClamped) add("曝光時間")
        }.joinToString("、")
        return "CLAMPED: $what 已夾限到硬體範圍"
    }
}
