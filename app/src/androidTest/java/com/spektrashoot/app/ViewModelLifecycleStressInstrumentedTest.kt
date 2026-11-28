package com.spektrashoot.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.render.RenderCoordinator
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference

/**
 * R9.9-C — 30 次 ViewModel 生命週期循環的資源收束觀察（instrumentation）。
 *
 * 每個 ViewModel 最終 onCleared() 會呼叫 RenderCoordinator.shutdown()。本測試
 * 驗證兩個硬性正確性：
 *  1. shutdown() 冪等 —— 第二次呼叫不得拋 RejectedExecutionException
 *     （30-cycle 實機首次執行確實抓到這個缺陷，見 commit 訊息）；
 *  2. shutdown() 之後 executor 立刻進入 isShutdown 狀態，不再接受新工作。
 *
 * 同時記錄執行緒數、heap、awaitTermination 結果與 GC 後的存活數供觀察。
 * **不**宣稱加速百分比，也**不**硬斷言執行緒必須在 2 秒內結束 —— init 的
 * SpectralEngine.initialize 是 native 工作，在 emulator 上可能很久才返回，
 * shutdown() 只保證「不再接新工作 + 目前任務完成後執行緒結束」，不能中斷
 * 正在執行的 native 呼叫。PSS / Native allocation / 閒置 CPU 需 Perfetto 在
 * 實機量測（DEVICE_PENDING / PERF_PENDING）。
 */
@RunWith(AndroidJUnit4::class)
class ViewModelLifecycleStressInstrumentedTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun thirtyShutdownCyclesAreIdempotentAndCloseExecutor() {
        val refs = mutableListOf<WeakReference<RenderCoordinator>>()
        val threadsBefore = Thread.activeCount()

        repeat(30) { i ->
            val c = RenderCoordinator(context)
            refs += WeakReference(c)
            c.shutdown()
            c.shutdown() // 冪等：不得拋 RejectedExecutionException
            assertTrue("executor $i must be shutdown", c.isShutdown())
            if (i % 10 == 0) {
                val heapUsed = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
                val terminated = c.awaitTermination(3_000)
                android.util.Log.i(
                    "LifecycleStress",
                    "cycle=$i threads=${Thread.activeCount()} heapUsed=$heapUsed " +
                        "terminatedWithin3s=$terminated"
                )
            }
        }
        // 觀察性 GC：讓已 shutdown 的 coordinator 有機會被回收（不硬斷言数量，
        // native 任務可能短暫保留；重點是沒有生命週期結構永久抓住它）。
        repeat(4) { System.gc(); Thread.sleep(50) }
        val live = refs.count { it.get() != null }
        android.util.Log.i(
            "LifecycleStress",
            "afterGC threadsBefore=$threadsBefore threadsAfter=${Thread.activeCount()} " +
                "liveCoordinators=$live/30"
        )
        assertTrue("shutdown must never leave executor accepting work", refs.all { it.get()?.isShutdown() ?: true })
    }
}
