package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 #107 — GPU 首幀看門狗的行為測試（假時鐘）：前後景暫停／重新計時、延後重綁、過期回呼。
 */
class GpuFirstFrameWatchdogTest {

    private class FakeScheduler : GpuFirstFrameWatchdog.Scheduler {
        private class Task(val at: Long, val runnable: Runnable) {
            var cancelled = false
            var done = false
        }

        private var now = 0L
        private val tasks = mutableListOf<Task>()

        override fun postDelayed(runnable: Runnable, delayMs: Long) {
            tasks += Task(now + delayMs, runnable)
        }

        override fun removeCallbacks(runnable: Runnable) {
            tasks.filter { it.runnable === runnable }.forEach { it.cancelled = true }
        }

        fun advance(ms: Long) {
            now += ms
            while (true) {
                val due = tasks.filter { !it.done && !it.cancelled && it.at <= now }.minByOrNull { it.at } ?: break
                due.done = true
                due.runnable.run()
            }
        }

        /** 最近一次排程的 runnable（可保留參考，模擬晚到的舊回呼）。 */
        fun lastScheduled(): Runnable? = tasks.lastOrNull()?.runnable

        val pending: Int get() = tasks.count { !it.cancelled && !it.done }
    }

    private val timeout = PreviewStagePolicy.GPU_FIRST_FRAME_TIMEOUT_MS

    private fun fixture(): Pair<GpuFirstFrameWatchdog, FakeScheduler> {
        val scheduler = FakeScheduler()
        return GpuFirstFrameWatchdog(timeout, scheduler) to scheduler
    }

    @Test
    fun armedWatchdogFiresOnceAtTheTimeoutWithItsEpoch() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(7L) { fired += it }
        assertEquals(GpuFirstFrameWatchdog.State.ARMED, watchdog.state)

        clock.advance(timeout - 1)
        assertTrue(fired.isEmpty())

        clock.advance(1)
        assertEquals(listOf(7L), fired)
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)

        // 不會再重複觸發。
        clock.advance(timeout * 3)
        assertEquals(listOf(7L), fired)
    }

    @Test
    fun backgroundPauseCancelsTheDeadlineSoItNeverFiresWhileStopped() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(3L) { fired += it }

        clock.advance(timeout / 2)
        watchdog.pause()
        assertEquals(GpuFirstFrameWatchdog.State.PAUSED, watchdog.state)
        assertEquals(0, clock.pending)

        // 背景待很久也不算逾時。
        clock.advance(timeout * 10)
        assertTrue(fired.isEmpty())
        assertEquals(GpuFirstFrameWatchdog.State.PAUSED, watchdog.state)
    }

    @Test
    fun onStartAloneDoesNotRestartTheDeadlineUntilTheStreamResumes() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(4L) { fired += it }
        watchdog.pause()

        watchdog.resume(4L, streaming = false)
        assertEquals(GpuFirstFrameWatchdog.State.PAUSED, watchdog.state)
        clock.advance(timeout * 2)
        assertTrue(fired.isEmpty())

        watchdog.resume(4L, streaming = true)
        assertEquals(GpuFirstFrameWatchdog.State.ARMED, watchdog.state)
        clock.advance(timeout - 1)
        assertTrue(fired.isEmpty())
        clock.advance(1)
        assertEquals(listOf(4L), fired)
    }

    @Test
    fun foregroundResumeRearmsWithoutWaitingForGpuStreaming() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(4L) { fired += it }
        watchdog.pause()

        // r6：ON_START 回到前景就重新完整計時，不依賴 GPU 把串流推到 STREAMING。
        watchdog.resumeInForeground(4L)
        assertEquals(GpuFirstFrameWatchdog.State.ARMED, watchdog.state)
        clock.advance(timeout - 1)
        assertTrue(fired.isEmpty())
        clock.advance(1)
        assertEquals(listOf(4L), fired)
    }

    @Test
    fun foregroundResumeWithStaleEpochDropsTheWaitAndDoesNothingWhenIdleOrArmed() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(2L) { fired += it }
        watchdog.pause()
        watchdog.resumeInForeground(1L)
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)
        clock.advance(timeout * 2)
        assertTrue(fired.isEmpty())

        // IDLE 時 resumeInForeground 不會誤開計時。
        watchdog.resumeInForeground(1L)
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)

        // ARMED 時 resumeInForeground 不會重置已在跑的期限。
        watchdog.arm(3L) { fired += it }
        clock.advance(timeout - 5)
        watchdog.resumeInForeground(3L)
        clock.advance(5)
        assertEquals(listOf(3L), fired)
    }

    @Test
    fun streamResumeRestartsTheFullTimeoutNotTheRemainder() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(5L) { fired += it }

        clock.advance(timeout - 10)
        watchdog.pause()
        clock.advance(500)
        watchdog.resume(5L, streaming = true)

        // 重新完整計時：原本剩 10ms，現在要再等滿 timeout。
        clock.advance(timeout - 1)
        assertTrue(fired.isEmpty())
        clock.advance(1)
        assertEquals(listOf(5L), fired)
    }

    @Test
    fun staleTimerCallbackForAnOlderEpochIsIgnoredAfterRebind() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(1L) { fired += it }
        // 重綁：新 epoch 直接取代舊計時器。
        watchdog.arm(2L) { fired += it }

        clock.advance(timeout)
        assertEquals("only the current epoch may fire", listOf(2L), fired)
    }

    @Test
    fun cancelledCallbackDeliveredLateCannotFireOrOverwriteTheNewArm() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(1L) { fired += it }
        val epoch1Runnable = requireNotNull(clock.lastScheduled())
        watchdog.pause()
        // 平台晚到的舊回呼（已取消但被呼叫）→ 已不是當前計時器，直接忽略。
        epoch1Runnable.run()
        assertTrue(fired.isEmpty())

        watchdog.resume(1L, streaming = true)
        watchdog.arm(2L) { fired += it }
        // 新 epoch 已 ARMED；舊 epoch 1 的 runnable 晚到時 timer 已不是它 → 不得觸發。
        epoch1Runnable.run()
        assertTrue("a stale callback must not fire the new epoch", fired.isEmpty())

        clock.advance(timeout)
        assertEquals(listOf(2L), fired)
    }

    @Test
    fun staleTimerOfTheSameEpochAfterResumeCannotFireEarly() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(5L) { fired += it }
        val firstTimer = requireNotNull(clock.lastScheduled())
        clock.advance(timeout - 100)
        watchdog.pause()
        watchdog.resume(5L, streaming = true)
        // 同一 epoch，但這是重新計時前的舊計時器 → 不得提前觸發。
        firstTimer.run()
        assertTrue(fired.isEmpty())
        clock.advance(timeout - 1)
        assertTrue(fired.isEmpty())
        clock.advance(1)
        assertEquals(listOf(5L), fired)
    }

    @Test
    fun resumeWithADifferentEpochDropsThePausedWait() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(1L) { fired += it }
        watchdog.pause()

        watchdog.resume(2L, streaming = true)
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)
        assertEquals(0, clock.pending)
        clock.advance(timeout * 2)
        assertTrue(fired.isEmpty())
    }

    @Test
    fun disarmCancelsBothArmedAndPausedWait() {
        val (watchdog, clock) = fixture()
        val fired = mutableListOf<Long>()
        watchdog.arm(1L) { fired += it }
        watchdog.disarm()
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)
        assertEquals(0, clock.pending)
        clock.advance(timeout * 2)
        assertTrue(fired.isEmpty())

        watchdog.arm(2L) { fired += it }
        watchdog.pause()
        watchdog.disarm()
        watchdog.resume(2L, streaming = true)
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)
        clock.advance(timeout * 2)
        assertTrue(fired.isEmpty())
    }

    @Test
    fun pauseIsANoOpWhenNothingIsArmed() {
        val (watchdog, clock) = fixture()
        watchdog.pause()
        assertEquals(GpuFirstFrameWatchdog.State.IDLE, watchdog.state)
        assertFalse(clock.pending > 0)
    }
}
