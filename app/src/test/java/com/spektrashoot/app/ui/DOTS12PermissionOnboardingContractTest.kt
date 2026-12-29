package com.spektrashoot.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-12 (owner 8187255018 / R5-B) — permission rationale, permanent-denial
 * recovery to system settings, and the one-time skippable first-run welcome.
 *
 * These are contract tests on the pure [PermissionOnboardingPolicy] plus
 * structural assertions on [CameraRoute] / [SpektraShotViewModel] so a later
 * refactor cannot silently drop the rationale or the settings recovery path.
 */
class DOTS12PermissionOnboardingContractTest {

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun afterDenialMapsRationaleToAskAgainAndPermanentToSettings() {
        assertEquals(
            PermissionDenialOutcome.ASK_AGAIN,
            PermissionOnboardingPolicy.afterDenial(shouldShowRationale = true)
        )
        assertEquals(
            PermissionDenialOutcome.PERMANENTLY_DENIED,
            PermissionOnboardingPolicy.afterDenial(shouldShowRationale = false)
        )
    }

    @Test
    fun shouldShowWelcomeIsTrueUntilSeen() {
        assertTrue(PermissionOnboardingPolicy.shouldShowWelcome(welcomeSeen = false))
        assertFalse(PermissionOnboardingPolicy.shouldShowWelcome(welcomeSeen = true))
        assertEquals("welcome_seen", PermissionOnboardingPolicy.PREFS_WELCOME_SEEN)
        assertTrue("welcome must offer a skip control", PermissionOnboardingPolicy.WELCOME_SKIP.isNotBlank())
        assertTrue("welcome must offer a start control", PermissionOnboardingPolicy.WELCOME_START.isNotBlank())
    }

    @Test
    fun cameraRouteExplainsPermissionBeforeLaunchingSystemPrompt() {
        val route = readRepoFile("java/com/spektrashoot/app/ui/CameraRoute.kt")
        val effectIdx = route.indexOf("LaunchedEffect(Unit)")
        val rationaleIdx = route.indexOf("showPermissionRationale = true", effectIdx)
        assertTrue("LaunchedEffect must set showPermissionRationale when permission missing", rationaleIdx > effectIdx)
        assertTrue(
            "system prompt must only be launched from the rationale confirm button",
            route.contains("permissionLauncher.launch(Manifest.permission.CAMERA)")
        )
        assertTrue(
            "denial must consult shouldShowRequestPermissionRationale",
            route.contains("shouldShowRequestPermissionRationale(")
        )
        assertTrue(route.contains("PermissionOnboardingPolicy.afterDenial(rationale)"))
        assertTrue(route.contains("permissionPermanentlyDenied = true"))
        assertTrue(route.contains("PermissionOnboardingPolicy.RATIONALE_TITLE"))
        assertTrue(route.contains("PermissionOnboardingPolicy.RATIONALE_CONFIRM"))
        assertTrue(route.contains("PermissionOnboardingPolicy.RATIONALE_LATER"))
    }

    @Test
    fun cameraRouteOffersSettingsRecoveryAndRecheckOnPermanentDenial() {
        val route = readRepoFile("java/com/spektrashoot/app/ui/CameraRoute.kt")
        assertTrue(route.contains("Settings.ACTION_APPLICATION_DETAILS_SETTINGS"))
        assertTrue(route.contains("Uri.fromParts(\"package\", context.packageName, null)"))
        assertTrue(route.contains("PermissionOnboardingPolicy.PERMANENT_TITLE"))
        assertTrue(route.contains("PermissionOnboardingPolicy.PERMANENT_TEXT"))
        assertTrue(route.contains("PermissionOnboardingPolicy.OPEN_SETTINGS"))
        assertTrue(route.contains("PermissionOnboardingPolicy.RECHECK"))
        assertTrue(route.contains("PermissionOnboardingPolicy.STILL_DENIED_MESSAGE"))
        // Re-check grants the camera start when the user comes back with permission.
        val recheckIdx = route.indexOf("PermissionOnboardingPolicy.RECHECK")
        val recheckBlock = route.substring((recheckIdx - 900).coerceAtLeast(0), recheckIdx)
        assertTrue(recheckBlock.contains("ContextCompat.checkSelfPermission("))
        assertTrue(recheckBlock.contains("cameraManager.startCamera(lifecycleOwner)"))
    }

    @Test
    fun welcomeIsSkippableAndPersistedOnce() {
        val route = readRepoFile("java/com/spektrashoot/app/ui/CameraRoute.kt")
        assertTrue(route.contains("viewModel.shouldShowWelcome()"))
        assertTrue(route.contains("PermissionOnboardingPolicy.WELCOME_TITLE"))
        assertTrue(route.contains("PermissionOnboardingPolicy.WELCOME_TEXT"))
        assertTrue(route.contains("PermissionOnboardingPolicy.WELCOME_SKIP"))
        assertTrue(route.contains("viewModel.markWelcomeSeen()"))
        // Skip and start both persist the flag and close the dialog.
        val skipIdx = route.indexOf("PermissionOnboardingPolicy.WELCOME_SKIP")
        val skipBlock = route.substring((skipIdx - 400).coerceAtLeast(0), skipIdx)
        assertTrue(skipBlock.contains("welcomePending = false"))
        assertTrue(skipBlock.contains("viewModel.markWelcomeSeen()"))

        val vm = readRepoFile("java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("fun shouldShowWelcome(): Boolean"))
        assertTrue(vm.contains("PermissionOnboardingPolicy.PREFS_WELCOME_SEEN"))
        assertTrue(vm.contains("fun markWelcomeSeen()"))
    }

    @Test
    fun welcomeNeverBlocksTheFirstShot() {
        val route = readRepoFile("java/com/spektrashoot/app/ui/CameraRoute.kt")
        val screenIdx = route.indexOf("FilmBodyCameraScreen(")
        val welcomeIdx = route.indexOf("PermissionOnboardingPolicy.WELCOME_TITLE")
        assertTrue("camera screen must still be rendered", screenIdx > 0)
        assertTrue("welcome dialog is rendered after the camera screen (not an early return)", welcomeIdx > screenIdx)
        assertFalse(
            "welcome must not be a blocking gate around the camera screen",
            route.substring(0, screenIdx).contains("if (welcomePending)")
        )
        // Welcome waits until the permission dialogs are resolved so two dialogs never stack.
        assertTrue(route.contains("welcomePending && !showPermissionRationale && !permissionPermanentlyDenied"))
    }
}
