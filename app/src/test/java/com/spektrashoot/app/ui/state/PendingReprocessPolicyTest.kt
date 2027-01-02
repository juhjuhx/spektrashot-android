package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-G0：可控時鐘測試 slider → 立即匯出 → 取消/換圖 的 80ms pendingReprocess 補排。
 */
class PendingReprocessPolicyTest {

    private class FakeClock(var nowMs: Long = 0L)

    private class FakeScheduler(private val clock: FakeClock) {
        data class Job(val runnable: Runnable, val dueAtMs: Long, val seq: Long)

        val jobs = mutableListOf<Job>()
        private var seq = 0L

        fun postDelayed(runnable: Runnable, delayMs: Long) {
            jobs += Job(runnable, clock.nowMs + delayMs, ++seq)
        }

        fun remove(runnable: Runnable) {
            jobs.removeAll { it.runnable === runnable }
        }

        fun advanceTo(targetMs: Long) {
            while (true) {
                val next = jobs.filter { it.dueAtMs <= targetMs }
                    .minWithOrNull(compareBy<Job> { it.dueAtMs }.thenBy { it.seq }) ?: break
                jobs.remove(next)
                clock.nowMs = next.dueAtMs
                next.runnable.run()
            }
            clock.nowMs = targetMs
        }
    }

    private fun controller(
        clock: FakeClock,
        scheduler: FakeScheduler,
        onTask: () -> Unit,
    ) = PendingReprocessController(
        clockMs = { clock.nowMs },
        schedule = { r, delay -> scheduler.postDelayed(r, delay) },
        cancel = { r -> scheduler.remove(r) },
        task = onTask,
    )

    @Test
    fun sliderThenImmediateExportReschedulesOnceAfterExportAtLatestGeneration() {
        val clock = FakeClock()
        val scheduler = FakeScheduler(clock)
        var runs = 0
        val c = controller(clock, scheduler) { runs++ }
        val ticket = PendingReprocessPolicy.freeze("photo-A", "digest-r2", 7)

        // slider 拖動：t=0 排 80ms 後 reprocess
        c.schedule(ticket)
        assertEquals(80L, c.dueAtMs())
        assertEquals(1, scheduler.jobs.size)

        // 使用者立即按匯出：t=10 取消 pending 並凍結 ticket
        clock.nowMs = 10
        val (hadPending, frozen) = c.suspendForExport()
        assertTrue(hadPending)
        assertEquals(ticket, frozen)
        assertFalse(c.hasPending())
        assertTrue(scheduler.jobs.isEmpty())
        scheduler.advanceTo(79)
        assertEquals("取消後的舊 callback 不得在匯出途中執行", 0, runs)

        // 匯出成功/失敗/原片任一結尾：t=50 同 photo/recipe/preview gen → 補排一次（沿用 80ms）
        clock.nowMs = 50
        val resumed = c.resumeAfterExport(
            hadPendingAtSubmit = hadPending,
            ticket = frozen,
            currentPhotoId = "photo-A",
            currentRecipeDigest = "digest-r2",
            currentPreviewGeneration = 7,
        )
        assertTrue(resumed)
        assertEquals(130L, c.dueAtMs())
        assertTrue("第二次補排不得重複", !c.resumeAfterExport(
            hadPendingAtSubmit = hadPending,
            ticket = frozen,
            currentPhotoId = "photo-A",
            currentRecipeDigest = "digest-r2",
            currentPreviewGeneration = 7,
        ))
        assertEquals(1, scheduler.jobs.size)

        scheduler.advanceTo(129)
        assertEquals(0, runs)
        scheduler.advanceTo(130)
        assertEquals(1, runs)
        assertFalse(c.hasPending())
        // 執行完畢後不再重複
        scheduler.advanceTo(500)
        assertEquals(1, runs)
    }

    @Test
    fun photoSwitchLeaveOrDigestChangeDropsDeferredReprocess() {
        val clock = FakeClock()
        val scheduler = FakeScheduler(clock)
        var runs = 0
        val c = controller(clock, scheduler) { runs++ }
        val ticket = PendingReprocessPolicy.freeze("photo-A", "digest-r2", 7)

        c.schedule(ticket)
        val (hadPending, frozen) = c.suspendForExport()
        assertTrue(hadPending)

        assertFalse(
            "換圖丟棄",
            c.resumeAfterExport(true, frozen, "photo-B", "digest-r2", 7)
        )
        assertFalse(
            "離頁（resultPhoto=null）丟棄",
            c.resumeAfterExport(true, frozen, null, "digest-r2", 7)
        )
        assertFalse(
            "匯出途中配方已更新（generation/digest 不同）丟棄",
            c.resumeAfterExport(true, frozen, "photo-A", "digest-r3", 7)
        )
        assertFalse(
            "preview 已更新為最新 generation 時不重複補排",
            c.resumeAfterExport(true, frozen, "photo-A", "digest-r2", 8)
        )
        assertFalse(
            "被取消的匯出丟棄",
            c.resumeAfterExport(true, frozen, "photo-A", "digest-r2", 7, cancelled = true)
        )
        assertFalse(
            "提交時本來沒有 pending reprocess 就不補排",
            c.resumeAfterExport(false, frozen, "photo-A", "digest-r2", 7)
        )
        assertTrue(scheduler.jobs.isEmpty())
        scheduler.advanceTo(1000)
        assertEquals(0, runs)
    }

    @Test
    fun newSliderDuringExportWinsAndNoDuplicateReschedule() {
        val clock = FakeClock()
        val scheduler = FakeScheduler(clock)
        var runs = 0
        val c = controller(clock, scheduler) { runs++ }
        val oldTicket = PendingReprocessPolicy.freeze("photo-A", "digest-r2", 7)
        c.schedule(oldTicket)
        val (hadPending, frozen) = c.suspendForExport()
        assertTrue(hadPending)

        // 匯出途中使用者又拖 slider → 新 ticket 已排程
        val newTicket = PendingReprocessPolicy.freeze("photo-A", "digest-r3", 7)
        clock.nowMs = 20
        c.schedule(newTicket)
        assertEquals(100L, c.dueAtMs())

        // 舊匯出完成：不得再補排或覆蓋新的 pending
        clock.nowMs = 30
        assertFalse(c.resumeAfterExport(true, frozen, "photo-A", "digest-r3", 7))
        assertEquals(1, scheduler.jobs.size)
        assertEquals(100L, c.dueAtMs())

        scheduler.advanceTo(100)
        assertEquals(1, runs)
    }
}
