package com.spektrashoot.app.camera

/**
 * R06-R99-01 — decides whether [CameraManager.startCamera] must (re)bind.
 *
 * Before R9.9-A the initial `startCamera()` ran from the Activity lifetime, so
 * it executed exactly once. Extracting `CameraRoute` moved that call into a
 * `LaunchedEffect(Unit)` inside a *conditional* branch of the App Shell, so
 * camera → darkroom → camera re-enters composition, re-runs the effect, and
 * re-binds. `CameraManager.bindPreviewAndCapture` starts with
 * `provider.unbindAll()`, which tears down a preview that was already correct
 * and can swallow a pending capture/RAW request.
 *
 * This policy keeps the bind idempotent by *owner identity*: the same Activity
 * instance that is already bound does not rebind. Everything that is a real
 * reason to rebind still rebinds:
 *  - no provider yet (first start, or a previous bind failed),
 *  - a different owner (configuration change, or a new Activity),
 *  - an explicit lens / aspect-ratio / quality / recovery request, which the
 *    caller signals with `hasPendingBindReason`.
 */
internal object CameraInitPolicy {

    /**
     * @param providerReady the CameraX provider exists and a previous bind
     *   completed for some owner.
     * @param boundOwnerMatches the owner currently bound is the *same instance*
     *   as the caller's owner.
     * @param hasPendingBindReason an explicit rebind request is outstanding
     *   (pending lens selection, aspect-ratio or quality change, recovery).
     * @return true when the caller must run a full bind.
     */
    fun shouldBind(
        providerReady: Boolean,
        boundOwnerMatches: Boolean,
        hasPendingBindReason: Boolean
    ): Boolean {
        if (hasPendingBindReason) return true
        if (!providerReady) return true
        return !boundOwnerMatches
    }
}
