# R9.3 Slice 2 — Honest SENSOR_PIXEL_MODE MAXIMUM_RESOLUTION RAW capture

Date: 2026-11-05. Branch: `feat/r9-3-raw-computational`. Slice 1 (capability reporting)
is PR #15 / CI `42006342018` GREEN. This slice makes MAXIMUM_RESOLUTION an operable
end-to-end capture mode, gated on real per-device facts — never a "50MP" label on a
binned 12MP frame.

## What was actually implemented (user-operable)

- A new quality mode `MAX_RESOLUTION` appears in the camera UI chip **only** when the
  bound lens declares `REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR`
  (16) AND reports real `RAW_SENSOR` sizes in the MAXIMUM_RESOLUTION stream map.
- Selecting it routes through the real Camera2 + `DngCreator` path (never CameraX
  JPEG), requests `CaptureRequest.SENSOR_PIXEL_MODE = SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`
  (1), configures the `ImageReader` from the max-res stream map's largest RAW size,
  and **verifies** `CaptureResult.SENSOR_PIXEL_MODE` before writing the DNG.
- If capability is absent, max-res sizes are missing, the API level is < 31, or the
  HAL reports DEFAULT/omits the key, capture fails explicitly
  (`MAX_RES_RAW_SIZE_UNAVAILABLE / DEVICE_PENDING`, `MAX_RES_NOT_VERIFIED: ...`) —
  no silent downgrade to a falsely-labeled JPEG.
- Unsupported lenses downgrade honestly to `jpeg(max)` with a `downgradeReason`.

## Files

| File | Change |
| --- | --- |
| `camera/MaxResolutionCapturePolicy.kt` | NEW pure-Kotlin truth table: `request`, `verifyCaptureResult`, `largestMaxResRawSize`. JVM-tested. |
| `camera/LensDescriptor.kt` | +`supportsUltraHighRes`, +`maximumResolutionRawSizes` (additive, defaulted). |
| `camera/CaptureQualityPolicy.kt` | +`QualityMode.MAX_RESOLUTION`, +`requiresMaxResolution`/`maxResRawSize` on the decision, capability-gated `decide` branch + `availableModes`. |
| `camera/CameraCapabilityScanner.kt` | Probe UHR capability + max-res RAW sizes (SDK>=31 guarded, catch→honest false). |
| `camera/DngCaptureSession.kt` | Max-res size selection, `SENSOR_PIXEL_MODE` request, `CaptureResult` verification, `Success.pixelModeVerified`. |
| `camera/CameraManager.kt` | Pass `requiresMaxResolution`/`maxResRawSize` into DNG capture; honest log. |
| `ui/MainActivity.kt` | `MAX-RES` chip label. |
| `test/.../MaxResolutionCapturePolicyTest.kt` | NEW 11 JVM tests. |
| `test/.../MaxResolutionQualityModeTest.kt` | NEW 5 JVM tests. |

## Verification (this commit, real Gradle)

- TDD RED: `MaxResolutionCapturePolicyTest` + `MaxResolutionQualityModeTest` →
  `Unresolved reference 'MaxResolutionCapturePolicy' / 'MAX_RESOLUTION' / 'supportsUltraHighRes'`.
- TDD GREEN: both focused suites → BUILD SUCCESSFUL.
- `:app:compileDebugKotlin :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace`
  → BUILD SUCCESSFUL. **252 JVM tests / 0 failures / 0 errors / 0 skipped (27 classes)**.
  Lint 0 errors (86 Warning / 2 Hint). All 6 patched files pure LF (HEAD+WT), numstat identical
  with/without `--ignore-cr-at-eol`.

## Honest limits

- `DEVICE_PENDING`: no X200 Pro / MIAD01 runtime evidence that the HAL actually emits
  `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`; the code fails closed until it does.
- `RAW+JPEG` simultaneous capture remains HAL-dependent (see `CaptureQualityPolicy`
  downgrade note); `MAX_RESOLUTION` delivers a single max-res DNG, not a fake pair.
- All API-31 keys are runtime-guarded so `minSdk=30` builds stay lint-clean.
