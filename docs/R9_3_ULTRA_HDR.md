# R9.3 Slice 3 — Capability-gated Ultra HDR JPEG output

Date: 2026-11-05. Branch: `feat/r9-3-raw-computational`.
Slice 1 = high-resolution capability model (PR #15 CI `42006342018` GREEN).
Slice 2 = honest SENSOR_PIXEL_MODE MAXIMUM_RESOLUTION DNG (CI `42011479058` GREEN).
This slice adds a genuinely user-operable high-quality output format from the
CameraX 1.6.2 **public** API, verified against real per-bind capabilities.

## What was actually implemented (user-operable)

- A new quality mode `ULTRA_HDR` ("UHDR" chip) appears in the camera's quality chip
  **only** when `ImageCapture.getImageCaptureCapabilities(cameraInfo)
  .supportedOutputFormats` really contains `OUTPUT_FORMAT_JPEG_ULTRA_HDR` (1) on the
  bound pipeline. It is filtered out of `availableQualityModes()` when the
  capability was never queried or does not advertise it.
- Selecting it calls `ImageCapture.Builder.setOutputFormat(OUTPUT_FORMAT_JPEG_ULTRA_HDR)`
  on the real bind. The effective `outputFormatLabel` is resolved by the honest
  policy: `jpeg(ultra-hdr)` only on `APPLIED`, otherwise `jpeg` with an explicit
  `downgradeReason` — never a fake "HDR" label on a standard JPEG.
- `QUERY_FAILED` (capabilities not obtainable) is reported separately from
  `UNSUPPORTED` (asked and got a negative answer): "could not ask" is never
  presented as "hardware does not support it".
- The real RAW/DNG path always takes precedence (`RAW_PATH_TAKES_PRECEDENCE`);
  there is no invented "Ultra HDR DNG".
- The observed `supportedOutputFormats` string and the honest
  `ultraHdrStatus` are added to `DeviceCapabilityReport.observed`, visible in
  the Copy/Export Diagnostics JSON. No private paths, tokens or PII.

## Files

| File | Change |
| --- | --- |
| `camera/OutputFormatPolicy.kt` | NEW pure-Kotlin truth table (`resolve`, `supportedFormatsLabel`). JVM-tested. |
| `camera/CaptureQualityPolicy.kt` | +`QualityMode.ULTRA_HDR`, +`requestsUltraHdr` on decision, `decide` branch, `availableModes`. |
| `camera/CameraManager.kt` | Real `getImageCaptureCapabilities` query at bind, `lastSupportedOutputFormats`, `outputFormatDiagnostic`, `availableQualityModes()` filters UHDR, `setOutputFormat` only when applied, `getSupportedOutputFormatsLabel()`. |
| `ui/MainActivity.kt` | `UHDR` chip label. |
| `diagnostics/DeviceCapabilityReport.kt` | +`observed.supportedOutputFormats` / `ultraHdrStatus`. |
| `diagnostics/DeviceDiagnostics.kt` | Feed the two new observed facts. |
| `test/.../OutputFormatPolicyTest.kt` | NEW 10 JVM tests. |

## Verification (real Gradle)

- TDD RED: `OutputFormatPolicyTest` → `Unresolved reference 'OutputFormatPolicy'`.
- TDD GREEN: focused suite BUILD SUCCESSFUL.
- `:app:compileDebugKotlin :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace`
  → BUILD SUCCESSFUL. **262 JVM tests / 0 failures / 0 errors / 0 skipped (28 classes)**.
  Lint 0 errors (86 Warning / 2 Hint). All patched files pure LF, numstat identical
  with/without `--ignore-cr-at-eol`.

## Honest limits

- `DEVICE_PENDING`: no X200 Pro / MIAD01 runtime evidence that the HAL/pipeline
  advertises or produces Ultra HDR gain maps; `APPLIED` is only reported when the
  real `supportedOutputFormats` contains the constant at bind time.
- OEM HDR/Night **Extensions** (ExtensionsManager) remain `NOT_QUERIED`/probed
  status strings only; no fake Night mode is offered.
- Multi-frame NR/HDR bracketing/super-resolution remain deferred (R9.3 backlog),
  per "heavy multi-frame must not block normal shooting".
