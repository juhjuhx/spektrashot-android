package com.spektrashoot.app.camera

/**
 * P0 #107 — GPU 首幀看門狗狀態機（純 Kotlin，可 JVM 行為測試）。
 *
 * 期限只在「前景・串流中」有效：
 *  - [arm]：新的 WITH_GPU 綁定開始計時；
 *  - [pause]（App ON_STOP / 串流中斷）：取消計時，記住仍在等首幀；期限不在背景走完；
 *  - [resume]（ON_START 後串流恢復）：同一 epoch 才重新完整計時；
 *  - [disarm]（重綁 / 釋放）：失效並清狀態；
 *  - 每個計時器帶 arm 當時的 epoch；舊計時器、舊 epoch 的回呼一律忽略，不覆蓋新綁定。
 */
class GpuFirstFrameWatchdog(
    private val timeoutMs: Long,
    private val scheduler: Scheduler
) {
    /** 計時器排程（Android 端由 Handler 實作；測試用假時鐘）。 */
    interface Scheduler {
        fun postDelayed(runnable: Runnable, delayMs: Long)
        fun removeCallbacks(runnable: Runnable)
    }

    enum class State { IDLE, ARMED, PAUSED }

    var state: State = State.IDLE
        private set

    var armedEpoch: Long = -1L
        private set

    private var timer: Runnable? = null
    private var onTimeout: ((Long) -> Unit)? = null

    /** 開始計時（新的 WITH_GPU 綁定）。舊計時器先取消。 */
    fun arm(epoch: Long, onTimeout: (Long) -> Unit) {
        this.onTimeout = onTimeout
        armedEpoch = epoch
        startTimer()
    }

    /** ON_STOP：取消計時但記住仍在等首幀；期限不在背景走完。 */
    fun pause() {
        if (state != State.ARMED) return
        cancelTimer()
        state = State.PAUSED
    }

    /**
     * ON_START（streaming=false，只把狀態告訴看門狗）或串流恢復（streaming=true）。
     * 只有「同一 epoch、仍在等」且串流已恢復時才重新完整計時；epoch 已換 → 丟棄。
     */
    fun resume(epoch: Long, streaming: Boolean) {
        if (state != State.PAUSED) return
        if (epoch != armedEpoch) {
            reset()
            return
        }
        if (streaming) startTimer()
    }

    /**
     * P0 #107 r6：ON_START 回到前景就重新完整計時——不依賴 GPU 已串流。
     * 靜默停住的 GPU processor 不會把影像推到 STREAMING；等它就等於永遠等不到。
     * 只有「同一 epoch、正在等首幀（PAUSED）」才重新計時；epoch 已換 → 丟棄。
     */
    fun resumeInForeground(epoch: Long) {
        if (state != State.PAUSED) return
        if (epoch != armedEpoch) {
            reset()
            return
        }
        startTimer()
    }

    /** 重綁 / 釋放：取消計時並清狀態（含 PAUSED）。 */
    fun disarm() = reset()

    private fun startTimer() {
        cancelTimer()
        state = State.ARMED
        val forEpoch = armedEpoch
        val runnable = object : Runnable {
            override fun run() {
                // 同一個看門狗若已 pause 或已重新 arm，這個 runnable 不再是當前計時器 → 忽略。
                if (timer !== this || state != State.ARMED || armedEpoch != forEpoch) return
                timer = null
                state = State.IDLE
                armedEpoch = -1L
                val callback = onTimeout
                onTimeout = null
                callback?.invoke(forEpoch)
            }
        }
        timer = runnable
        scheduler.postDelayed(runnable, timeoutMs)
    }

    private fun cancelTimer() {
        timer?.let { scheduler.removeCallbacks(it) }
        timer = null
    }

    private fun reset() {
        cancelTimer()
        state = State.IDLE
        armedEpoch = -1L
        onTimeout = null
    }
}
