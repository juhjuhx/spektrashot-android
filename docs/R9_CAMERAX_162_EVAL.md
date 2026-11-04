# R9-20: CameraX 1.4.0 → 1.6.2 Upgrade Evaluation

**Branch:** `feat/r9-camerax-162` (isolated, branched from `main 0f000cb8` = R9-10/11 merge)
**Date:** 2026-11-04
**Verdict:** CI-buildable locally. **DEVICE_PENDING** — no X200 Pro, so no runtime
verification of preview / capture / multi-lens binding / RAW DngCaptureSession.
Deep independent review belongs to ChatGPT after the GitHub commit.

## Why 1.6.2 and not 1.7.0-rc01

| Version | Status | Note |
| --- | --- | --- |
| 1.4.0 | baseline | R8/R9-10 shipped version |
| 1.5.x | stable | `SessionConfig` / FeatureGroup / UltraHDR; `ImageCaptureCapabilities` becomes public |
| **1.6.2** | **stable (2026-03-25 1.6.0 line)** | CameraPipe unified stack; chosen target |
| 1.7.0-rc01 | RC (2026-10-21) | adds physical-camera `CameraSelector`; NOT stable → DEFER |

Source: [AndroidX Camera release notes](https://developer.android.com/jetpack/androidx/releases/camera)

## What changed

1. `gradle/libs.versions.toml:17` `camerax = "1.4.0"` → `"1.6.2"`.
   All four artifacts (`camera-core`, `camera-camera2`, `camera-lifecycle`,
   `camera-view`) exist at 1.6.2. No other dependency was upgraded.
2. `CameraManager.getRawJpegCapabilityStatus()` — removed R8's **reflection**
   probe (`getMethod("getImageCaptureCapabilities")` +
   `getField("OUTPUT_FORMAT_RAW_JPEG")`) and replaced it with the stable public
   API `ImageCapture.getImageCaptureCapabilities(CameraInfo)` and
   `ImageCapture.OUTPUT_FORMAT_RAW_JPEG` / `OUTPUT_FORMAT_RAW` constants
   (verified by `javap` on `camera-core-1.6.2.aar`).
   Return values are **status strings**, not booleans: `SUPPORTED`,
   `RAW_ONLY_SUPPORTED`, `UNSUPPORTED_ON_CURRENT_PIPELINE`,
   `CAMERA_INFO_NOT_BOUND`, `QUERY_FAILED: <class>` — never claim "unsupported"
   when the query simply failed or the camera was not bound.
3. `DeviceCapabilityReport.ObservedBinding` gains
   `cameraxRawJpegCapability`; `DeviceDiagnostics.buildCapabilityReport()`
   calls the real API. This gives the previously dead `getRawJpegCapabilityStatus()`
   a real call site, and separates CameraX's advertised output-format support
   from the Camera2 RAW_SENSOR capability we probe for DNG.
4. `DeviceCapabilityReportTest` +1 test pinning that the status is emitted
   verbatim (81 tests total).

## Preserved invariants (verified by javap / build / lint)

- `Camera2CameraInfo.from(CameraInfo).cameraId` still exists in 1.6.2
  (`camera-camera2-1.6.2.aar`) → the multi-lens `addCameraFilter` selector in
  `CameraManager.buildCameraSelector()` is unchanged. The
  `ExperimentalCamera2Interop` annotation is no longer `@RequiresOptIn` in 1.6.2
  (compiler warning "@OptIn has no effect" — harmless, kept for 1.4 compat).
- `ProcessCameraProvider.bindToLifecycle` / `unbindAll` / `PreviewView` /
  `ImageCapture.Builder` / `CameraControl` / `FocusMeteringAction` unchanged.
- The RAW DNG path (`captureRawDng()` → `unbindAll()` → `DngCaptureSession` →
  rebind) is unchanged. **Runtime conflict with CameraPipe is unverified**
  without a device → DEVICE_PENDING.
- Camera2 fallback chain in `buildCameraSelector()` (`if match.isEmpty() cameras`)
  is intact, so a failed physical-id match never produces an empty camera list
  (black preview).
- No new dependency, no cloud, no second native engine. `minSdk=30` unchanged;
  no `NewApi` / `minSdk` lint findings.

## Measured APK size (honest, clean build)

| Build | APK bytes | SHA-256 | dex (uncompressed) |
| --- | --- | --- | --- |
| R9-10 (1.4.0) | 77,690,551 | `7555c573…` | 58.99 MB |
| R9-20 (1.6.2) **clean build** | **84,215,793** | `819e6fef798e3de4d3d9d4a95a66fbc503f0fe76b11270eb2140efbcd6d37ee7` | 65.82 MB |

Real delta: **+6.5 MB compressed (+6.8 MB dex)** from CameraPipe transitives
(`camera-camera2-pipe`, `camera-video`, `camera-featurecombinationquery`,
`viewfinder-core`, `dagger`). No fabricated performance claims: this is file
size only, not speed.

⚠️ **Lesson (do not repeat):** the first incremental `assembleDebug` after the
dependency bump produced a **108,312,303-byte** APK with ~24 MB of zero-padding
gaps between local file headers (stale incremental dex alignment). A
`./gradlew :app:clean :app:assembleDebug` produced the true 84,215,793-byte APK.
Never report an incremental APK's SHA/size as a release artifact. This is the
same class of trap as the earlier CRLF false-diff and the Runner-vs-local SHA
distinction.

## Verification (local, real Gradle)

```
./gradlew :app:clean :app:assembleDebug --no-daemon      → BUILD SUCCESSFUL (44 tasks, native CMake arm64-v8a)
./gradlew :app:testDebugUnitTest :app:lintDebug --no-daemon → BUILD SUCCESSFUL
  → 81 tests / 0 failures / 0 errors / 0 skipped
  → Lint 0 errors (81 warnings/hints, none Error/Fatal)
./gradlew :app:dependencies --configuration debugRuntimeClasspath
  → androidx.camera.*:1.6.2 resolved (camera-camera2-pipe 1.6.2 present)
```

## Decision

- **CODE_DONE / CI_VERIFIED** for the build & API migration on this isolated branch.
- **DEVICE_PENDING**: must NOT be claimed as a working multi-lens camera until
  X200 Pro verifies preview, JPEG shutter, lens switching, and RAW DNG rebind.
- Physical-camera `CameraSelector` (1.7.0-rc01) is **DEFERRED** — RC only, and
  the current Camera2-interop selector already provides honest per-lens binding
  with fallback. Revisit when 1.7 is stable.
- R8/R9-10 `main 0f000cb8` remains authoritative and untouched by this branch
  until the PR is reviewed + CI green + merged.
