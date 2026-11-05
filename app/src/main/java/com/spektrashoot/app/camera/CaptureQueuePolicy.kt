package com.spektrashoot.app.camera

/**
 * R9.2-C — 快門體驗與連拍基礎（純 Kotlin，可 JVM 測，不碰 CameraX / Room / JNI）。
 *
 * 存在的理由：原本 [CameraManager.takePhoto] 以 600ms debounce **默默丟掉**
 * 連續點擊，且 MainActivity 的快門按鈕被 `viewModel.isProcessing`（SPECTRAL
 * 顯影狀態）鎖住 —— 擷取狀態與存檔/顯影狀態混在一起。R9.2-C 改為：
 *
 *  1. 每次按下立即給 PRESSED 回饋（視覺/觸覺），不等待 SPECTRAL。
 *  2. 以「待處理擷取數」做 backpressure，而不是時間 debounce 丟事件。
 *  3. 檔名 / Photo ID 加上單調序號，即使 System.currentTimeMillis() 相同也不碰撞。
 *  4. 失敗的 Frame Reservation 不 Commit，容量不被消耗（由 FilmRollUseCase 保證）。
 *
 * 刻意不做的事情：不捏造 ZSL、不假裝支援 HAL multi-frame、不在這裡碰 Native
 * Session（JNI global Result Slot 共用時嚴禁平行 Native render）。
 */
object CaptureQueuePolicy {

    /** 同時允許排隊的擷取上限；超過即明確回報 CAPTURE_QUEUE_FULL，不靜默丟棄。 */
    const val MAX_PENDING = 3

    /** 擷取回饋狀態：與 SPECTRAL/存檔狀態分離，純 UI 用。 */
    enum class Feedback { IDLE, PRESSED, SAVING, COMMITTED, FAILED }

    /** 過片模式：AUTO = 拍完自動預備下一格；MANUAL = 需使用者確認（未來連拍/機械過片）。 */
    enum class Advance { AUTO, MANUAL }

    data class Admission(
        val accepted: Boolean,
        val pendingAfter: Int,
        val reason: String? = null
    )

    /**
     * 判斷這次快門是否可進入擷取佇列。
     * @param pending 目前已排隊、尚未完成檔案寫入的擷取數。
     */
    fun admit(pending: Int, maxPending: Int = MAX_PENDING): Admission {
        if (maxPending <= 0) {
            return Admission(false, pending, "CAPTURE_QUEUE_FULL")
        }
        if (pending >= maxPending) {
            return Admission(false, pending, "CAPTURE_QUEUE_FULL")
        }
        return Admission(true, pending + 1)
    }

    /**
     * 單調序號 + 時間戳，保證同一毫秒內連續快門也不会覆盖前一个文件。
     * 副檔名沿用來源真實格式（.dng 不会被改成 .jpg —— R8.4 誠實不變式）。
     */
    fun fileName(prefix: String, stampMs: Long, sequence: Long, extension: String): String {
        val ext = extension.trim().trimStart('.').ifBlank { "jpg" }
        return "${prefix}_${stampMs}_${sequence}.$ext"
    }

    /** 與 [fileName] 不同的命名空間，保證 Photo ID 不與檔名互相碰撞。 */
    fun photoId(prefix: String, stampMs: Long, sequence: Long): String =
        "${prefix}_${stampMs}_${sequence}_id"

    fun feedbackOnPress(): Feedback = Feedback.PRESSED
    fun feedbackOnSaveStart(): Feedback = Feedback.SAVING
    fun feedbackOnCommitted(): Feedback = Feedback.COMMITTED
    fun feedbackOnFailed(): Feedback = Feedback.FAILED

    /** 只有 PRESSED / SAVING 算「處理中」；COMMITTED / FAILED / IDLE 都讓快門可再按。 */
    fun isBusy(state: Feedback): Boolean =
        state == Feedback.PRESSED || state == Feedback.SAVING

    fun shouldAutoAdvance(mode: Advance): Boolean = mode == Advance.AUTO
}
