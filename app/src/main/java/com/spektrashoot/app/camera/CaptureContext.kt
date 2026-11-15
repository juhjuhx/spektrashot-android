package com.spektrashoot.app.camera

import java.util.concurrent.atomic.AtomicLong

/**
 * R9.8-C3-01 (V13) — 一次快門的身分證。
 *
 * ## 這個型別修的是什麼
 *
 * `MainActivity` 原本收到手動拍攝結果時，用的是**當下**的
 * `manualState.generation` 與**當下**的 `requestedIso`：
 *
 * ```kotlin
 * cameraManager.onManualCaptureResult = { outcome ->
 *     val requestedIso = manualState.exposure.requestedIso      // ← 當下
 *     val requestedNs  = manualState.exposure.requestedExposureTimeNs
 *     ManualControlTransitions.onExposureConfirmed(
 *         manualState, manualState.generation, iso = requestedIso, ...)  // ← 當下
 * }
 * ```
 *
 * 於是這個序列會出錯：
 *
 *  1. 使用者設 ISO 400，按快門（相機開始 3 秒的長曝光）。
 *  2. 覺得太慢，把滑杆拉到 ISO 1600。
 *  3. 快門完成，回呼帶著 `manual=confirmed`。
 *  4. UI 讀到「當下」的 1600，把它標成「已確認 1600」。
 *
 * 照片其實是 ISO 400。使用者看到 1600 被確認，下一張照著拍，全部曝光不足。
 * 這與 R97-07 是同一類錯誤（把要求當成確認），但更難發現 —— 中間隔了
 * 一次真實的硬體操作，時間差讓「當下」看起來很合理。
 *
 * ## 修法
 *
 * 快門被接受的那一刻，把當時的所有輸入凍結成一個不可變的 `CaptureContext`，
 * 附上單調遞增的 `captureId`。結果回呼帶著同一個 id 回來；UI 只接受
 * `captureId` 與「當前最新快門」相符的結果，並且用 context 裡凍結的值
 * 去寫 confirmed 欄位，不是用當下的值。
 *
 * ## 為什麼用 AtomicLong 而不是時間戳
 *
 * 同一毫秒可以有兩次快門（連拍），時間戳會撞號；`AtomicLong` 不會。
 * 而且 id 只需在一個行程內單調，不需要跨重啟穩定。
 */
data class CaptureContext(
    /** 單調遞增，用來判斷「這個結果屬於哪一次快門」。 */
    val captureId: Long,
    /** 快門被接受時的 `ManualControlState.generation`。 */
    val requestGeneration: Long,
    /** 快門被接受時的相機 id；換鏡頭後舊結果必須作廢。 */
    val cameraId: String,
    /** 凍結的手動要求；null 代表該項沒有要求。 */
    val requestedIso: Int?,
    val requestedExposureTimeNs: Long?,
    val requestedFocusDiopters: Float?,
    /** planner 實際決定送出的值（可能因能力被夾限或降級）。 */
    val plannedIso: Int?,
    val plannedExposureTimeNs: Long?,
    val plannedFocusDiopters: Float?,
    /** 這次快門走哪條路徑。 */
    val route: CaptureRoute
) {
    /** 這次快門有沒有要求手動曝光。 */
    val wantsManualExposure: Boolean
        get() = requestedIso != null && requestedExposureTimeNs != null

    /** 這次快門有沒有要求手動對焦。 */
    val wantsManualFocus: Boolean get() = requestedFocusDiopters != null

    companion object {
        /**
         * 行程內單調計數器。刻意不用 `System.currentTimeMillis()`：
         * 連拍時同一毫秒可以有兩次快門，時間戳會撞號。
         */
        private val counter = AtomicLong(0L)

        fun nextId(): Long = counter.incrementAndGet()

        /** 測試用：把計數器歸零，讓斷言可以寫死數字。 */
        internal fun resetForTesting() {
            counter.set(0L)
        }
    }
}

/**
 * 一次快門的回報：凍結的 context 加上事後結論。
 *
 * 兩者一起送，呼叫端就沒有機會「用當下的值配上這次的結論」——
 * 那正是 V13-C3-01 要修的錯誤。
 */
data class ManualCaptureReport(
    val context: CaptureContext,
    val outcome: ManualCaptureOutcome
)

/** 快門走的路徑。兩條路的 CaptureResult 可得性不同。 */
enum class CaptureRoute {
    /** CameraX `ImageCapture.takePicture`：不暴露 TotalCaptureResult。 */
    JPEG,

    /** Camera2 `DngCaptureSession`：能讀回 CaptureResult 核對。 */
    DNG
}

/**
 * 結果與當前狀態的比對結論。
 *
 * `STALE` 與 `WRONG_CAMERA` 都是「丟掉」，但原因不同，分開記錄才知道
 * 哪一種比較常發生 —— 如果 `WRONG_CAMERA` 很多，代表鏡頭切換後的
 * 結果回呼太慢，那是另一個問題。
 */
enum class CaptureResultMatch {
    /** 可以套用。 */
    MATCH,

    /** 這是舊快門的結果，已有更新的快門發出。 */
    STALE,

    /** 相機已切換，這個結果屬於舊鏡頭。 */
    WRONG_CAMERA,

    /** 沒有任何快門在等待結果。 */
    NO_PENDING_CAPTURE
}

/**
 * 判斷一個回來的結果該不該被套用。
 *
 * 純函式，不碰 Android，所以「切鏡頭後舊結果被丟棄」這種情境可以在
 * JVM 裡斷言，不需要真的開相機。
 */
object CaptureResultIdentity {

    /**
     * @param resultContext 回呼帶回來的 context（快門時凍結的那份）
     * @param latestContext 目前最新一次快門的 context；null 代表沒有等待中的快門
     * @param currentCameraId 目前綁定的相機 id
     */
    fun match(
        resultContext: CaptureContext,
        latestContext: CaptureContext?,
        currentCameraId: String
    ): CaptureResultMatch {
        if (latestContext == null) return CaptureResultMatch.NO_PENDING_CAPTURE

        // 鏡頭先判：換鏡頭後即使 captureId 相符，值也不屬於這台相機。
        if (resultContext.cameraId != currentCameraId) return CaptureResultMatch.WRONG_CAMERA

        // 只有「最新那一次」的結果可以被套用。中間的快門若晚到，
        // 它描述的是使用者已經改過的舊設定。
        if (resultContext.captureId != latestContext.captureId) return CaptureResultMatch.STALE

        return CaptureResultMatch.MATCH
    }

    /** `MATCH` 以外都必須丟棄，不得用來更新任何 confirmed 欄位。 */
    fun isApplicable(match: CaptureResultMatch): Boolean = match == CaptureResultMatch.MATCH
}
