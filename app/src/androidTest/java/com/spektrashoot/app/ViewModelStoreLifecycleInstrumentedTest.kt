package com.spektrashoot.app

import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.ui.SpektraShotViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * RG-R99-03 — 真正的 ViewModel 最終銷毀（不是只有 Direct RenderCoordinator 循環）。
 *
 * [ViewModelLifecycleStressInstrumentedTest] 直接構造 RenderCoordinator 驗證
 * shutdown 冪等與 executor 關閉；本 class 補上「經由真正的 ViewModelStore.clear()
 * 觸發 onCleared()」這條路徑，因為那才是 config change 之後、Activity 真正
 * 被銷毀時會走的路。設定變更 (configuration change) 會重用同一個 ViewModel，
 * **不會**呼叫 onCleared()，所以本測試刻意用 ViewModelStore.clear() 代表最終銷毀。
 *
 * 執行緒收束 / native session / PSS / 閒置 CPU 的量化需 Perfetto 在實機量測，
 * 此處只做有界觀察（DEVICE_PENDING / PERF_PENDING），不宣稱加速百分比。
 */
@RunWith(AndroidJUnit4::class)
class ViewModelStoreLifecycleInstrumentedTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun viewModelStoreClearTriggersCoordinatorShutdown() {
        val vm = SpektraShotViewModel(app)
        val store = ViewModelStore()
        store.put("vm", vm)

        assertFalse("live ViewModel must not have a shutdown coordinator",
            vm.renderCoordinator.isShutdown())

        // Real final destruction: ViewModelStore.clear() → ViewModel.clear() → onCleared().
        store.clear()

        assertTrue("onCleared() must shut down the render executor",
            vm.renderCoordinator.isShutdown())
    }

    @Test
    fun repeatedClearIsIdempotentAndDoesNotThrow() {
        val vm = SpektraShotViewModel(app)
        val store = ViewModelStore()
        store.put("vm", vm)
        store.clear()
        // A repeated shutdown() (the call onCleared() makes) must not re-run
        // clearCaches() on an already-shutdown executor — the
        // RejectedExecutionException found by the 30-cycle instrumentation.
        // onCleared() itself is protected; exercise the same public coordinator
        // call it makes (idempotence is a RenderCoordinator contract).
        vm.renderCoordinator.shutdown()
        vm.renderCoordinator.shutdown()
        assertTrue("executor must remain shutdown after repeated shutdown",
            vm.renderCoordinator.isShutdown())
    }

    @Test
    fun boundedTerminationIsObservedWithoutHardAssertion() {
        val vm = SpektraShotViewModel(app)
        val store = ViewModelStore()
        store.put("vm", vm)
        store.clear()
        // Native init (SpectralEngine.initialize) may keep the worker briefly;
        // bounded wait is observation only, never a hard pass/fail criterion.
        val terminated = vm.renderCoordinator.awaitTermination(3_000)
        android.util.Log.i(
            "LifecycleStore",
            "terminatedWithin3s=$terminated isShutdown=${vm.renderCoordinator.isShutdown()}"
        )
        assertTrue("coordinator must at least be shutdown", vm.renderCoordinator.isShutdown())
    }
}
