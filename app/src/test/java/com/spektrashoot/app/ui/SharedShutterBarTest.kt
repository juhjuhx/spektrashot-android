package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9 / R04 — shared UI consolidation.
 *
 * `components/ShutterBar.kt` is the documented single authority for the fixed
 * shutter row (SPK-P1-007: 52/78/52dp, haptic, pressed colour, busy spinner).
 * CameraScreen duplicated the entire inline row instead of using it, so the two
 * copies could drift. This contract asserts the screen delegates to the shared
 * component and no longer owns a second copy of the visual spec.
 */
class SharedShutterBarTest {

    private fun source(path: String): String {
        val candidates = listOf(path, "../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    private val screen by lazy { source("app/src/main/java/com/spektrashoot/app/ui/CameraScreen.kt") }
    private val bar by lazy { source("app/src/main/java/com/spektrashoot/app/ui/components/ShutterBar.kt") }

    @Test
    fun cameraScreenDelegatesToSharedShutterBar() {
        assertTrue(
            "CameraScreen must render the shared ShutterBar instead of an inline " +
                "duplicate shutter row",
            screen.contains("ShutterBar(")
        )
    }

    @Test
    fun cameraScreenNoLongerOwnsInlineShutterVisualSpec() {
        assertFalse(
            "the inline 78dp shutter Box with its own border/colour was the " +
                "duplicated spec; it must be removed once ShutterBar is used",
            screen.contains(".size(78.dp)")
        )
    }

    @Test
    fun sharedBarStillOwnsHapticColorAndBusySpinner() {
        assertTrue("shared bar must keep haptic feedback", bar.contains("performHapticFeedback"))
        assertTrue("shared bar must keep pressed colour", bar.contains("Feedback.PRESSED"))
        assertTrue("shared bar must keep busy spinner", bar.contains("isBusy(captureFeedback)"))
        assertTrue("shared bar must keep the 78dp shutter", bar.contains(".size(78.dp)"))
    }

    @Test
    fun frozenCaptureContextIsStillPassedAtClickTime() {
        assertTrue(
            "the click must still freeze the immutable capture context",
            screen.contains("beginShutterCapture(")
        )
    }
}
