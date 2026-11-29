package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9-B / R04 — structural contract for the DarkroomRoute extraction.
 *
 * MainActivity must stay an App Shell: the darkroom branch's Activity-coupled
 * share logic (FileProvider URI + ACTION_SEND chooser + cacheDir preview file)
 * belongs to a DarkroomRoute composable, and DarkroomScreen must remain a pure
 * screen receiving callbacks. Mirror of CameraRouteBoundaryTest.
 */
class DarkroomRouteBoundaryTest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/$name",
            "../app/src/main/java/com/spektrashoot/app/ui/$name"
        )
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$name not found from ${File(".").absolutePath}")
    }

    private val mainActivity by lazy { source("MainActivity.kt") }
    private val darkroomRoute by lazy { source("DarkroomRoute.kt") }
    private val darkroomScreen by lazy { source("DarkroomScreen.kt") }

    @Test
    fun mainActivityDelegatesDarkroomBranch() {
        assertTrue("MainActivity must call DarkroomRoute", mainActivity.contains("DarkroomRoute("))
        // The darkroom share is identified by its image payload, not by the
        // FileProvider/ACTION_SEND prefix: MainActivity legitimately keeps the
        // diagnostics-JSON and perf-log shares, which share that exact prefix
        // but send "application/json". Asserting on the prefix alone fails for
        // the wrong reason and stops testing the stated intent.
        assertFalse(
            "MainActivity App Shell must not own the darkroom photo share payload",
            mainActivity.contains("type = \"image/jpeg\"")
        )
        assertFalse(
            "MainActivity App Shell must not own the darkroom share chooser title",
            mainActivity.contains("分享相片")
        )
        assertFalse(
            "MainActivity App Shell must not own the darkroom share subject",
            mainActivity.contains("SpektraShot 底片相片")
        )
    }

    @Test
    fun darkroomRouteOwnsActivityShare() {
        assertTrue(darkroomRoute.contains("fun DarkroomRoute("))
        assertTrue("route must own the ACTION_SEND chooser", darkroomRoute.contains("Intent.ACTION_SEND"))
        assertTrue("route must own the FileProvider URI", darkroomRoute.contains("FileProvider.getUriForFile"))
        assertTrue("route must render the pure screen", darkroomRoute.contains("DarkroomScreen("))
    }

    @Test
    fun darkroomScreenRemainsPure() {
        assertFalse(
            "DarkroomScreen is a pure screen and must not build ACTION_SEND intents",
            darkroomScreen.contains("Intent.ACTION_SEND")
        )
        assertFalse(darkroomScreen.contains("FileProvider.getUriForFile"))
    }
}
