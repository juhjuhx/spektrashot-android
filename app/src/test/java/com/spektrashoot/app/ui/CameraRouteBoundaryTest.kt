package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9-A / RG-R99 — structural contract for the CameraRoute extraction.
 *
 * MainActivity must be an App Shell (navigation + dialogs) rather than owning
 * Activity-result launchers, and CameraScreen must stay a pure screen. The
 * Activity-coupled launchers (permission / gallery / OEM camera) and the
 * initial permission probe belong to exactly one route composable.
 *
 * Source-level assertions are used because constructing a ComponentActivity or
 * a Compose launcher in a JVM unit test requires an Android instrumentation
 * environment; the compile + full gate covers semantics.
 */
class CameraRouteBoundaryTest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/$name",
            "../app/src/main/java/com/spektrashoot/app/ui/$name"
        )
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$name not found from ${File(".").absolutePath}")
    }

    private val mainActivity by lazy { source("MainActivity.kt") }
    private val cameraRoute by lazy { source("CameraRoute.kt") }
    private val cameraScreen by lazy { source("CameraScreen.kt") }

    @Test
    fun mainActivityDelegatesToCameraRoute() {
        assertTrue("MainActivity must call CameraRoute", mainActivity.contains("CameraRoute("))
        assertFalse(
            "MainActivity must not own Activity-result launchers",
            mainActivity.contains("rememberLauncherForActivityResult")
        )
        assertFalse(
            "MainActivity must not run the initial permission probe",
            mainActivity.contains("ActivityResultContracts.RequestPermission")
        )
    }

    @Test
    fun cameraRouteOwnsTheActivityLaunchers() {
        assertTrue(cameraRoute.contains("fun CameraRoute("))
        assertTrue(cameraRoute.contains("rememberLauncherForActivityResult"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.RequestPermission"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.GetContent"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.TakePicture"))
        assertTrue("route must still render the pure screen", cameraRoute.contains("CameraScreen("))
    }

    @Test
    fun cameraScreenRemainsFreeOfLaunchers() {
        assertFalse(
            "CameraScreen is a pure screen and must not own Activity launchers",
            cameraScreen.contains("rememberLauncherForActivityResult")
        )
    }
}
