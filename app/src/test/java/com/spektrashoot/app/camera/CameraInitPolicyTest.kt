package com.spektrashoot.app.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R06-R99-01 — camera initialization must run once per Activity, not once per
 * route re-entry.
 *
 * Before R9.9-A the initial `startCamera()` ran from the Activity lifetime, so
 * it executed exactly once. Extracting `CameraRoute` moved that call into a
 * `LaunchedEffect(Unit)` inside a *conditional* branch of the App Shell, so
 * camera → darkroom → camera re-enters composition, re-runs the effect, and
 * re-binds the camera. `bindPreviewAndCapture` starts with
 * `provider.unbindAll()`, which tears down a preview that was already correct
 * and can swallow a pending capture/RAW request.
 *
 * The fix is a genuinely idempotent bind: [CameraManager.startCamera] consults
 * this policy before touching the provider. Explicit lens changes, aspect-ratio
 * changes and recovery paths still rebind — they pass `hasPendingBindReason`.
 */
class CameraInitPolicyTest {

    @Test
    fun firstStartAlwaysBinds() {
        assertTrue(
            "no provider yet → the first startCamera must bind",
            CameraInitPolicy.shouldBind(
                providerReady = false,
                boundOwnerMatches = false,
                hasPendingBindReason = false
            )
        )
    }

    @Test
    fun reEntryWithSameOwnerSkipsRedundantBind() {
        assertFalse(
            "camera → darkroom → camera re-runs the route effect with the same " +
                "Activity; the camera is already bound to that owner, so " +
                "rebinding would only unbind a working preview",
            CameraInitPolicy.shouldBind(
                providerReady = true,
                boundOwnerMatches = true,
                hasPendingBindReason = false
            )
        )
    }

    @Test
    fun newOwnerAfterConfigurationChangeRebinds() {
        assertTrue(
            "a configuration change produces a new Activity instance; the old " +
                "binding belongs to a destroyed owner and must be replaced",
            CameraInitPolicy.shouldBind(
                providerReady = true,
                boundOwnerMatches = false,
                hasPendingBindReason = false
            )
        )
    }

    @Test
    fun pendingLensChangeStillRebindsOnSameOwner() {
        assertTrue(
            "an explicit lens / aspect-ratio / recovery request is a real reason " +
                "to rebind and must not be suppressed by the idempotence guard",
            CameraInitPolicy.shouldBind(
                providerReady = true,
                boundOwnerMatches = true,
                hasPendingBindReason = true
            )
        )
    }

    @Test
    fun permissionGrantedLaterStillBinds() {
        assertTrue(
            "granting the camera permission after a denial calls startCamera " +
                "again with no provider bound yet; that path must still bind",
            CameraInitPolicy.shouldBind(
                providerReady = false,
                boundOwnerMatches = true,
                hasPendingBindReason = false
            )
        )
    }
}

/**
 * R06-R99-01 wiring — the policy is useless if `startCamera` does not consult
 * it. This is a source contract because `CameraManager` needs a real
 * `LifecycleOwner` + CameraX provider and cannot be unit-constructed here.
 */
class CameraInitPolicyWiringTest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/$name",
            "../app/src/main/java/com/spektrashoot/app/camera/$name"
        )
        return candidates.firstOrNull { java.io.File(it).isFile }
            ?.let { java.io.File(it).readText() }
            ?: throw AssertionError("$name not found from ${java.io.File(".").absolutePath}")
    }

    private val cameraManager by lazy { source("CameraManager.kt") }

    @Test
    fun startCameraConsultsThePolicy() {
        assertTrue(
            "startCamera must gate the bind on CameraInitPolicy",
            cameraManager.contains("CameraInitPolicy.shouldBind(")
        )
        assertTrue(
            "the gate must compare the bound owner by instance identity",
            cameraManager.contains("boundOwner === lifecycleOwner")
        )
        assertTrue(
            "a pending lens selection is a real reason to rebind",
            cameraManager.contains("hasPendingBindReason = pendingLensSelection != null")
        )
    }

    @Test
    fun ownerIsRecordedOnlyAfterASuccessfulBind() {
        val bindAt = cameraManager.indexOf("provider.bindToLifecycle(")
        val recordAt = cameraManager.indexOf("boundOwner = lifecycleOwner")
        assertTrue("bindToLifecycle must still exist", bindAt >= 0)
        assertTrue(
            "boundOwner must be recorded after bindToLifecycle succeeds",
            recordAt > bindAt
        )
    }

    @Test
    fun failedBindAndReleaseClearTheOwner() {
        assertTrue(
            "a failed bind must clear boundOwner so the next startCamera retries",
            cameraManager.contains("boundOwner = null")
        )
        val releaseAt = cameraManager.indexOf("fun release()")
        assertTrue("release() must exist", releaseAt >= 0)
        assertTrue(
            "release() must clear boundOwner",
            cameraManager.indexOf("boundOwner = null", releaseAt) > releaseAt
        )
    }

    @Test
    fun successfulBindClearsPendingLensSelection() {
        val bindAt = cameraManager.indexOf("provider.bindToLifecycle(")
        assertTrue("bindToLifecycle must still exist", bindAt >= 0)
        val clearAfterBind = cameraManager.indexOf("pendingLensSelection = null", bindAt)
        assertTrue(
            "pendingLensSelection must be cleared after a successful bind, not "
            + "only on failure (otherwise every re-entry re-binds destructively)",
            clearAfterBind > bindAt
        )
    }
}
