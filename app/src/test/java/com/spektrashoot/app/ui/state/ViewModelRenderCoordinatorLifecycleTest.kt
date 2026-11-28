package com.spektrashoot.app.ui.state

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9-C — final ViewModel destruction must shut down the RenderCoordinator.
 *
 * `RenderCoordinator` owns a single non-daemon renderExecutor thread. Calling
 * only `clearCaches()` in `SpektraShotViewModel.onCleared()` queues session
 * cleanup onto that executor but never terminates the thread — so each true
 * ViewModel destruction leaks one thread. (Configuration changes reuse the
 * same ViewModel and do not call onCleared(); that distinction is deliberate.)
 *
 * This is a source-level contract test because instantiating RenderCoordinator
 * in a plain JVM unit test requires Android Looper/Handler. It fails RED until
 * onCleared() actually calls shutdown(), and it fails again if the call is
 * removed. Real thread/PSS measurement stays DEVICE_PENDING / Perfetto work.
 */
class ViewModelRenderCoordinatorLifecycleTest {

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
        assertTrue("onCleared() not found in SpektraShotViewModel", start >= 0)
        // Bound the window to the function's own braces so we don't match a later call.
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
    fun onClearedCallsRenderCoordinatorShutdown() {
        assertTrue(
            "R9.9-C: onCleared() must call renderCoordinator.shutdown() to release " +
                "the non-daemon render executor on final ViewModel destruction. " +
                "clearCaches() alone only queues cleanup and leaks the thread.",
            onClearedBody.contains("renderCoordinator.shutdown()")
        )
    }

    @Test
    fun onClearedStillCancelsScopeAndReleasesOtherResources() {
        // Guard against fixing the leak by deleting the existing cleanup steps.
        assertTrue("rollScope.cancel() must remain", onClearedBody.contains("rollScope.cancel()"))
        assertTrue("ioExecutor.shutdownNow() must remain", onClearedBody.contains("ioExecutor.shutdownNow()"))
        assertTrue("film roll must still close", onClearedBody.contains("filmRollUseCase.close()"))
    }

    @Test
    fun clearCachesAloneIsNotTreatedAsShutdown() {
        // A bare clearCaches() (the old defect) must not satisfy the contract.
        val body = """
            override fun onCleared() {
                renderCoordinator.clearCaches()
                ioExecutor.shutdownNow()
            }
        """.trimIndent()
        assertFalse(
            "a body with only clearCaches() must fail the shutdown contract",
            body.contains("renderCoordinator.shutdown()")
        )
    }
}
