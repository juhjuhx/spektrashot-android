# SpektraShot R9.3-alpha — Acceptance & Delivery Record

Date: 2026-11-05 (Asia/Taipei). Branch: `feat/r9-3-raw-computational`.
Status: **CODE DONE / LOCAL VERIFIED / CI VERIFICATION = see §1**.

## 1. Deliverable APK

| Field | Value |
| --- | --- |
| APK path | `dist/SpektraShot-R9.3-alpha-debug.apk` |
| versionCode / versionName | 13 / `R9.3.0-alpha` |
| Size | 84,477,937 bytes |
| Local SHA-256 | `ac631cc6e42cbd211c642a512b64662313f5d45efed0687c1ad59bfd6b062c8d` |
| Runner SHA-256 (GATE head `1f8dab9`, versionCode 13) | `6c6f57a64da7b4a6e16b3f474706876e9a8cb0e71a02e5cb4471c997294c2b12` (CI `42016294036`, job `127207547511`, 16/16 steps SUCCESS) |
| Runner SHA-256 (slice-3 head `61fa6be`, versionCode 12) | `2a6894484862e8cfaf5e5be1049cd9247bd874ac1c02a62279be5168136eb121` (CI `42014896534`) |
| Build | `./gradlew :app:clean` (separate invocation) then `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --stacktrace` → BUILD SUCCESSFUL 3m19s, native CMake arm64-v8a, `packageDebug` |
| Packaged native libs | 4 `.so` incl. `lib/arm64-v8a/libspektrafilm_engine.so` (packaging proof, NOT device correctness) |

> Both Runner SHAs belong to real PR #15 CI builds (the GATE one on the actual
> versionCode-13 tree). Local and Runner APKs are different builds (different
> signer/time/env); their SHAs are never conflated with each other or with R7
> `062f6ccd...`. GATE CI `42016294036` = completed success, 16/16 steps.

## 2. Feature changes in R9.3

| Slice | User-operable feature | Evidence |
| --- | --- | --- |
| 1 | Per-device high-resolution / computational capability model in Copy/Export Diagnostics JSON: UHR capability, real max-res RAW/JPEG sizes, binning factor, max-res pixel array size, OEM extension query status (honest strings) | `HighResCapabilityPolicy` 13 JVM tests; `DeviceCapabilityReport` SCHEMA_VERSION 2; PR #15 CI `42006342018` SUCCESS |
| 2 | `MAX-RES` quality mode: only offered when UHR capability + real max-res RAW sizes exist; requests `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`, verifies `CaptureResult`, fails closed on mismatch | `MaxResolutionCapturePolicy` 11 + `MaxResolutionQualityModeTest` 5; commit `71320ac`; PR #15 CI `42011479058` SUCCESS |
| 3 | `UHDR` quality mode: only offered when real `ImageCaptureCapabilities.supportedOutputFormats` contains `OUTPUT_FORMAT_JPEG_ULTRA_HDR`; `setOutputFormat` only on APPLIED; honest downgrade | `OutputFormatPolicy` 10 JVM tests; commit `61fa6be`; PR #15 CI `42014896534` SUCCESS |

## 3. Verification

- **262 JVM tests / 0 failures / 0 errors / 0 skipped (28 classes)**, JUnit4.
- `:app:lintDebug` 0 errors (86 Warning / 2 Hint — no Error/Fatal, no NewApi/minSdk errors).
- `:app:compileDebugKotlin` and `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL.
- Native CMake `arm64-v8a` build + `packageDebug` executed in the clean GATE build.
- All `.kt` files pure LF (HEAD and working tree), `git diff --numstat` identical with/without `--ignore-cr-at-eol`.
- Safety: no `.github/workflows/ci.yml`, no `SPEKTRASHOT_R8_建制報告.md`, no `gho_/ghp_/github_pat_` secrets in any pushed commit.

## 4. DEVICE_PENDING / not done (honest)

- X200 Pro / MIAD01 runtime evidence that the HAL emits `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` or produces Ultra HDR gain maps: **NOT AVAILABLE**. Both features fail closed / downgrade honestly until the real capability is observed.
- OEM HDR/Night **Extensions** are reported as capability/status strings only — no fake Night/HDR button.
- `RAW+JPEG` simultaneous output remains HAL-dependent (`RAW_PLUS_JPEG` downgrade note); `MAX_RESOLUTION` delivers a single verified max-res DNG, not a fake pair.
- Multi-frame NR / HDR bracketing / super-resolution: **DEFERRED** (heavy multi-frame must not block normal shooting; no fabricated results).
- Instrumentation / connected Android tests: `RUN_PENDING` (no device/emulator). `FilmRollJourneyInstrumentedTest` compiles but has not executed.

## 5. Upstream integration (m06518 §OSS)

No upstream source code was copied into these slices. Concept ports used:
- `google/jetpack-camera-app` (Apache-2.0) FocusMetering / ZoomStateManager — R9.1 AF/zoom/EV.
- `android/camera-samples` CameraXExposureController — R9.1 EV.
- `GrapheneOS/Camera` (MIT) ImageSaver durable-save→Frame-Commit ordering — R9.1 `DurableAssetStore`.
- CameraX 1.6.2 **public** `ImageCaptureCapabilities` / `setOutputFormat` / `SENSOR_PIXEL_MODE` — R9.3 (verified by javap, no private OEM APIs).
Deferred: `thetechgeekko/Spektrafilm-android` (GPL-3.0, second native model), `SAINTTaiYi/SpektraLab-Android` band-dispatch delta (UNVERIFIED), OEM Extensions, VMA/libyuv (only if measured). Full ledger: `docs/R9_UPSTREAM_LEDGER.md`.

## 6. PR / CI coordination

- `main` remains `31b6c2b3d9e89ae7d0420dfba5f431768639f744` (unchanged).
- Open PRs: #12 (parallel owner draft, same R9.1 topic), #13 (R9.1 CI-green), #14 (R9.2 CI-green), #15 (R9.3, base main). **All kept OPEN, no unilateral merge / no force push** — owner/ChatGPT independent review chooses the authoritative branch. PR #15's CI builds its head tree, so verification is valid regardless of the merge order.
- `.github/workflows/ci.yml` was intentionally NOT pushed: the `gho_` OAuth token lacks the `workflow` scope (one-time official re-auth request raised at m04701; non-blocking).
- GATE CI run `42016294036` (head `1f8dab9`, versionCode 13): **completed success**,
  job `127207547511` 16/16 steps. Runner APK SHA-256
  `6c6f57a64da7b4a6e16b3f474706876e9a8cb0e71a02e5cb4471c997294c2b12`.

## 7. Device acceptance scripts (prepared, not executed)

```
adb install -r dist/SpektraShot-R9.3-alpha-debug.apk
adb shell am start -n com.spektrashoot.app/.ui.MainActivity
# In-app: 診斷與設定 → 複製 JSON / 匯出 JSON → verify:
#   capabilityReport.highResCapabilities[*].availablePixelModes
#   capabilityReport.observed.supportedOutputFormats / ultraHdrStatus
#   operationTrace (opt-in)
adb logcat -s SpektraDng CameraCapabilityScanner SpektraShot
./gradlew :app:connectedDebugAndroidTest   # RUN_PENDING
```
