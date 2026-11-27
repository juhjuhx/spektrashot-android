package com.spektrashoot.app.ui.state

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RG-R99 lifecycle follow-up — final destruction must drop the debounced
 * preview reprocess callback.
 *
 * `scheduleReprocess()` posts an 80 ms delayed Runnable onto the main handler.
 * That Runnable captures `this` and calls `reprocessCurrentPhoto()`, which
 * submits to `renderCoordinator`'s executor. `onCleared()` (final ViewModel
 * destruction) calls `renderCoordinator.shutdown()`, so if the delayed Runnable
 * is still queued when the ViewModel is destroyed it will fire afterwards and
 * submit onto a shut-down executor — a main-thread RejectedExecutionException
 * plus work on a dead ViewModel. `onRetake()` already cancels the pending
 * callback; `onCleared()` must do the same.
 *
 * Source-level contract test: instantiating SpektraShotViewModel needs an
 * Android Looper, so this asserts the method body directly (same established
 * pattern as ViewModelRenderCoordinatorLifecycleTest).
 */
class ViewModelPendingReprocessLifecycleTest {

    private val viewModelSource: String by lazy {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt",
            "../app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt"
        )
        candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("SpektraShotViewModel.kt source not found from ${File(".").absolutePath}")
    }

    private val onClearedBody: String by lazy {
        val start = viewModelSource.indexOf("override fun onCleared()")
        assertTrue("onCleared() not found", start >= 0)
        val open = viewModelSource.indexOf('{', start)
        assertTrue("onCleared() body open brace not found", open >= 0)
        var depth = 0
        var end = open
        for (i in open until viewModelSource.length) {
            when (viewModelSource[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) { end = i; break }
                }
            }
        }
        viewModelSource.substring(open, end)
    }

    @Test
    fun onClearedDropsPendingReprocessCallback() {
        val removes = onClearedBody.contains("removeCallbacks(pendingReprocess)") ||
            (onClearedBody.contains("pendingReprocess?.let") &&
                onClearedBody.contains("removeCallbacks(it)"))
        assertTrue(
            "onCleared() must removeCallbacks on the pending reprocess Runnable " +
                "and null it: the 80 ms debounced reprocess Runnable captures the " +
                "ViewModel and submits to renderCoordinator after shutdown(), which " +
                "throws RejectedExecutionException on the main thread. A null-safe " +
                "guarded form (pendingReprocess?.let { removeCallbacks(it) }) is " +
                "preferred over removeCallbacks(null), which would clear ALL handler " +
                "messages.",
            removes
        )
        assertTrue("pendingReprocess must be nulled after removal", onClearedBody.contains("pendingReprocess = null"))
    }

    @Test
    fun onClearedStillShutsDownCoordinator() {
        assertTrue(
            "renderCoordinator.shutdown() must remain",
            onClearedBody.contains("renderCoordinator.shutdown()")
        )
    }
}
