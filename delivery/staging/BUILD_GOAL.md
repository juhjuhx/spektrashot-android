# BUILD_GOAL — R9.9-A2 Camera Interaction Ownership

**Product branch:** `feat/r08-a2-camera-route-controller`
**HEAD:** `656d808` (P1-A2.1: Rebind acceptance docs to this build — ci-local ALL GATES PASSED)
**Base:** `main` = `0063cc432abde3c23e3e603203eb7a4cdd957b69` (APPROVED_TREE=eb4df627ff5781035992082d00648bcc920370a0)
**PR:** https://github.com/juhjuhx/spektrashot-android/pull/41
**Date:** 2026-12-11

## Goal

Route all typed hardware capture commands through `CameraRouteController`:
- `setManualMode(AUTO)` sends only `host.setManualCaptureRequest(NONE)` — no extra ISO/EV reset
- `CameraRouteController` constructor: all 5 `onRequest*` callbacks are required params (no silent empty lambda defaults)
- Typed callbacks on `CameraScreen` — no unnecessary hardware operation responsibility

## Preserved (not re-written)

- `ManualStartValuePolicy.resolve`, `seedExposure`, ISO/shutter combination requests
- MEASURED / DEFAULT / CAPABILITY_FLOOR semantics
- Pending / Confirmed semantics
- MF-only device behavior
- Original Focus value
- CameraManager HAL, rebind, capture identity, probe generation, PreviewView contract

## Build artifacts

| Artifact | Path | SHA-256 |
|---|---|---|
| Debug APK | `app/build/outputs/apk/debug/app-debug.apk` | `70db7ba99a759e6bc57946ac0602c391c3aceb04dc6c0e495acfc351bc45d01c` |
| Internal QA APK | `app/build/outputs/apk/internalQa/app-internalQa.apk` | `cf5e98728a65fafcaa9e97c41858db9b5a3f303dcb5c2b5387003a083f773722` |
| Release APK (unsigned) | `app/build/outputs/apk/release/app-release-unsigned.apk` | `b8303d30b06c50b7fb8e5c62263da1da3af25b5a9f2538221c74645bd0937613` |

## Verification

- Local CI 7 gates: ALL PASSED (NDK, Room, APK, JVM, Lint, Native, Tooling)
- JVM tests: 1271 tests, 0 failures, 0 errors
- `CameraRouteControllerTest`: 31 tests, 0 failures
- All 6 Manual Policy tests: BUILD SUCCESSFUL
- Source commit: `0063cc432abde3c23e3e603203eb7a4cdd957b69` (merged main)
- Product branch commit: `656d808`

## Next milestone

R9.9-A2 → A2.2 → R9.9-B → R9.9-C → R10 → Release
