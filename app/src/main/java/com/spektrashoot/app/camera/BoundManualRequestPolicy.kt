package com.spektrashoot.app.camera

/**
 * R9.8-C3-03 (V13) — 快門必須用「已綁定」的請求，不能用「剛要求」的。
 *
 * ## 這個型別修的是什麼
 *
 * `setManualCaptureRequest()` 把新值記進 `manualCaptureRequest`，然後
 * `mainHandler.post { bindPreviewAndCapture(owner) }` —— 重綁是非同步的。
 * 而 `takePhoto()` 算 JPEG 手動鍵時讀的是 `manualCaptureRequest`：
 *
 * ```kotlin
 * val manualPlan = ManualCapturePlanner.plan(manualCapabilities, manualCaptureRequest, null)
 * val jpegManualOptions = ManualJpegRequestPolicy.options(manualPlan, manualCaptureRequest)
 * ```
 *
 * 於是這個序列會說謊：
 *
 *  1. 目前綁定的是 ISO 400。
 *  2. 使用者拖到 ISO 1600。`manualCaptureRequest` 立刻變 1600，
 *     重綁還排在 mainHandler 佇列裡。
 *  3. 使用者按快門。`takePhoto` 讀到 1600，log 與回報都寫 1600。
 *  4. 但真正拍照的 `ImageCapture` 還是綁著 400 的那一個。
 *
 * 照片是 ISO 400，UI 說 1600。這與 C3-01 是同一類錯誤的不同層：
 * C3-01 是「結果配錯了快門」，這裡是「快門配錯了綁定」。
 *
 * ## 修法
 *
 * 兩個 revision：`requested`（使用者最後一次要求）與 `applied`（真的掛在
 * 目前 ImageCapture 上的）。快門只在兩者相符時才允許用該 ImageCapture
 * 拍攝；不符時安全排隊，等重綁落地後再拍。
 *
 * ## 為什麼要合併更新
 *
 * 滑杆每動一格就 unbind/bind 一次，預覽會連續黑屏。所以 `requested`
 * 連續變動時只保留最後一筆（`coalesce`），中間的 revision 直接作廢 ——
 * 它們描述的要求從未抵達硬體，也不需要抵達。
 */
object BoundManualRequestPolicy {

    /**
     * 目前綁定狀態。
     *
     * @param requestedRevision 使用者最後一次要求的版本；每次 `setManualCaptureRequest` 遞增
     * @param appliedRevision 真的掛在目前 ImageCapture 上的版本
     * @param boundCameraId 目前 ImageCapture 所屬的相機 id
     * @param options 已綁定的請求鍵；`appliedRevision` 相符時這就是快門會用的值
     * @param bindStatus 綁定進行到哪
     */
    data class State(
        val requestedRevision: Long = 0L,
        val appliedRevision: Long = 0L,
        val boundCameraId: String? = null,
        val options: ManualJpegRequestPolicy.RequestOptions =
            ManualJpegRequestPolicy.RequestOptions(),
        val bindStatus: BindStatus = BindStatus.IDLE
    ) {
        /** 已綁定的版本是否就是使用者最後要求的版本。 */
        val isSynchronized: Boolean
            get() = requestedRevision == appliedRevision && bindStatus == BindStatus.IDLE
    }

    enum class BindStatus {
        /** 沒有進行中的重綁。 */
        IDLE,

        /** 重綁已排入 mainHandler，尚未完成。 */
        PENDING,

        /** 上一次重綁失敗；目前綁定的仍是舊值。 */
        FAILED
    }

    /**
     * 快門該不該現在拍。
     */
    sealed class Admission {
        /** 可以拍，且必須用 [options] 這組鍵。 */
        data class Proceed(val options: ManualJpegRequestPolicy.RequestOptions) : Admission()

        /**
         * 綁定落後；等它落地再拍。
         *
         * @param waitForRevision 等到這個 revision 被套用為止
         */
        data class Queue(val waitForRevision: Long, val reason: String) : Admission()

        /**
         * 綁定失敗，且重試不會自己好。呼叫端要用「已綁定的舊值」拍，
         * 並在回報裡說清楚實際套用的是舊值 —— 不能假裝新值生效。
         */
        data class ProceedWithStaleBind(
            val options: ManualJpegRequestPolicy.RequestOptions,
            val reason: String
        ) : Admission()
    }

    /**
     * 決定這次快門怎麼處理。
     *
     * @param state 目前綁定狀態
     * @param shutterCameraId 這次快門要用的相機 id
     * @param waitAlreadyTimedOut 呼叫端是否已經等過一次（避免無限排隊）
     */
    fun admit(
        state: State,
        shutterCameraId: String,
        waitAlreadyTimedOut: Boolean = false
    ): Admission {
        // 相機不同：目前綁定的 ImageCapture 屬於另一顆鏡頭，絕對不能用。
        val bound = state.boundCameraId
        if (bound != null && bound != shutterCameraId) {
            return Admission.Queue(
                waitForRevision = state.requestedRevision,
                reason = "BOUND_TO_ANOTHER_CAMERA: 綁定在 $bound，快門要求 $shutterCameraId"
            )
        }

        if (state.isSynchronized) {
            return Admission.Proceed(state.options)
        }

        if (state.bindStatus == BindStatus.FAILED) {
            // 失敗已經確定；再排隊只會讓快門永遠按不下去。
            return Admission.ProceedWithStaleBind(
                options = state.options,
                reason = "REBIND_FAILED: 重綁失敗，實際套用的是 revision ${state.appliedRevision}"
            )
        }

        if (waitAlreadyTimedOut) {
            return Admission.ProceedWithStaleBind(
                options = state.options,
                reason = "REBIND_TIMEOUT: 等不到 revision ${state.requestedRevision}，"
                    + "實際套用的是 revision ${state.appliedRevision}"
            )
        }

        return Admission.Queue(
            waitForRevision = state.requestedRevision,
            reason = "REBIND_PENDING: 等 revision ${state.requestedRevision} 綁定"
        )
    }

    /**
     * 合併連續變更：只保留最後一筆要求。
     *
     * 回傳新的 requestedRevision。滑杆拖動時 `requested` 一直前進，
     * 但真正需要重綁的只有最後那個值。
     */
    fun requestChange(state: State): State =
        state.copy(
            requestedRevision = state.requestedRevision + 1L,
            bindStatus = if (state.bindStatus == BindStatus.FAILED) BindStatus.PENDING else BindStatus.PENDING
        )

    /** 重綁排入佇列。 */
    fun markBindScheduled(state: State): State = state.copy(bindStatus = BindStatus.PENDING)

    /**
     * 重綁完成。
     *
     * @param appliedRevision 這次真的掛上去的 revision
     * @param options 掛上去的鍵
     * @param cameraId 這次綁定的相機
     */
    fun markBindCompleted(
        state: State,
        appliedRevision: Long,
        options: ManualJpegRequestPolicy.RequestOptions,
        cameraId: String?
    ): State = state.copy(
        appliedRevision = appliedRevision,
        options = options,
        boundCameraId = cameraId ?: state.boundCameraId,
        bindStatus = BindStatus.IDLE
    )

    /** 重綁失敗；已綁定的值維持不變。 */
    fun markBindFailed(state: State): State = state.copy(bindStatus = BindStatus.FAILED)

    /**
     * 這個 revision 還需不需要重綁。
     *
     * 條件是「它仍是最新的要求」且「它還沒被綁過」。滑杆拖了 20 格、
     * 只有最後一格該落地時，中間 19 次的 callback 醒來都會看到
     * `requestedRevision` 已經超過自己而直接返回。
     *
     * 為什麼不是「大於 appliedRevision」：那樣每一個中間 revision 都
     * 會通過，於是拖一次滑杆就 unbind/bind 20 次，預覽連續黑屏 ——
     * 正是 V13 明令禁止的「每一個 Slider 小變化都立即造成一輪昂貴的
     * Unbind／Bind」。
     */
    fun shouldBind(state: State, revision: Long): Boolean =
        revision == state.requestedRevision && revision > state.appliedRevision
}
