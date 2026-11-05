# SPEKTRASHOT R9 — FULL COMPLETION REPORT

Generated: 2026-11-05 (Asia/Taipei). Supersedes R8 `docs/R8_FINAL_REPORT.md` as the live product status.

```
MISSION=SPEKTRASHOT_R9_FULL_COMPLETION

MAIN_SHA=31b6c2b3d9e89ae7d0420dfba5f431768639f744
FEATURE_BRANCH=feat/r9-1-film-roll-camera / feat/r9-2-post-print-tone / feat/r9-3-raw-computational
LATEST_COMMIT=1f8dab9385504dcd48d06b3dcecc49c8ea358e20 (last PRODUCT/VERSION commit = R9.3 GATE)
FINAL_DOCS_COMMIT=HEAD of feat/r9-3-raw-computational at delivery (docs/state checkpoint;
                 query `git ls-remote ... refs/heads/feat/r9-3-raw-computational`; not chased to avoid infinite SHA-recording regression)
PR_URL=https://github.com/juhjuhx/spektrashot-android/pull/13 (R9.1)
       https://github.com/juhjuhx/spektrashot-android/pull/14 (R9.2)
       https://github.com/juhjuhx/spektrashot-android/pull/15 (R9.3)
CI_URL=41984814654 (R9.1 GATE) / 42001814324 (R9.2 GATE)
       42006342018 / 42011479058 / 42014896534 / 42016294036 (R9.3 slices 1-3 + GATE)
CI_STATUS=SUCCESS (all PR + main-push runs for R8 baseline; all four PR #15 runs GREEN;
          PR #13/#14 GATE runs GREEN). See §3.

UPSTREAM_INTEGRATED=google/jetpack-camera-app FocusMetering + ZoomStateManager (Apache-2.0, CONCEPT port → AF/zoom),
                    android/camera-samples CameraXExposureController (EV range/step, CONCEPT port),
                    GrapheneOS/Camera ImageSaver (MIT, durable-save→Frame-Commit ordering, CONCEPT port → DurableAssetStore),
                    CameraX 1.6.2 public ImageCaptureCapabilities / setOutputFormat / SENSOR_PIXEL_MODE (javap-verified)
UPSTREAM_DEFERRED=thetechgeekko/Spektrafilm-android (GPL-3.0, second native model — reject mixing),
                  SAINTTaiYi/SpektraLab-Android band-dispatch delta (UNVERIFIED),
                  OEM HDR/Night Extensions (status strings only), VMA/libyuv (only if measured),
                  multi-frame NR/HDR bracketing/super-resolution (no fabricated results)
                  Full ledger: docs/R9_UPSTREAM_LEDGER.md (238 lines, no upstream code copied)

FILM_ROLL_CAPTURE=DONE (Single Shot / Film Roll mode switch, 135 36-frame & 120 6x6 12-frame
                  selectable rolls, every shutter adds a Frame to the SELECTED roll,
                  activeRollId + captureMode persist across app restart, Single Shot never
                  pollutes a roll, roll name/remaining banner, "繼續拍攝")
DURABLE_STORAGE=DONE (DurableAssetStore: no cacheDir-as-success fallback, durable save BEFORE
                  Frame Commit, explicit failure + retryable source, EXIF/timestamp/camera ID preserved)
ROLL_FRAME_DARKROOM=DONE (RollDetailScreen.onOpenFrame opens real Darkroom from Photo ID +
                  Recipe Snapshot, edits/Preview/Export, developed image saved back to original
                  roll atomically, reopening the same photo continues editing)
MULTI_LENS=DONE (CameraCatalog uiZoomStops, mainBackLens nearest-35mm, fallback selection)
FOCUS=DONE (CameraX isFocusMeteringSupported probe + ListenableFuture<FocusMeteringResult>
                  collection, RUNNING/SUCCESS/FAILURE/CANCELLED/UNSUPPORTED UI, tap-to-focus)
CONTINUOUS_ZOOM=DONE (CameraControl.setZoomRatio + real ZoomState min/max + pinch gesture + slider)
CAPTURE_EV=DONE (camera-reported EV range/step Rational, EV slider, honest unsupported marking)
POST_BRIGHTNESS=DONE (11-param Post-Print Tone pipeline, brightness-only edits do NOT re-run SPECTRAL)
TONE_CURVE=DONE (master 256-point monotonic LUT + 4 presets, RGB tone pipeline layer, reset)
ASPECT_RATIO=DONE (4:3 / 3:2 / 1:1 / 16:9, reproducible center crop, CameraX native hint,
                  recipe/Frame metadata persistence, export JPEG truly has chosen ratio)
SHUTTER_LATENCY=DONE (removed silent 600ms debounce, capture queue with backpressure,
                  immediate haptic + visual feedback, capture state separated from file-save state)
NATIVE_PERFORMANCE=PARTIAL (opt-in phase timing + fixed benchmark fixture with p50/p95,
                  negative/empty samples never silently 0, no fabricated %, JNI global result slot
                  serialization preserved; 50MP+ tiling DEFERRED)
RAW_PIPELINE=DONE (Camera2 RAW_SENSOR → DngCreator, capability-gated SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                  DNG with CaptureResult verification, capability-gated Ultra HDR JPEG via public
                  CameraX API, honest downgrade; RAW+JPEG simultaneous remains HAL-dependent)
DIAGNOSTICS_JSON=DONE (DeviceCapabilityReport v2: advertised vs observed, high-res capabilities,
                  supportedOutputFormats/ultraHdrStatus, opt-in OperationTrace redacted ring buffer,
                  Copy + Export JSON in Diagnostics dialog)

APK_VERSION=R9.3.0-alpha (versionCode 13)
APK_PATH=dist/SpektraShot-R9.3-alpha-debug.apk
APK_SHA256=ac631cc6e42cbd211c642a512b64662313f5d45efed0687c1ad59bfd6b062c8d (local)
RUNNER_APK_SHA256=6c6f57a64da7b4a6e16b3f474706876e9a8cb0e71a02e5cb4471c997294c2b12 (CI 42016294036)
APK_SIZE=84,477,937 bytes
DEVICE_STATUS=DEVICE_PENDING (X200 Pro / MIAD01 runtime HAL evidence unavailable)
COMPLETED_TASKS=R9-00, R9-01, P0-02, P0-01, P0-03, P1-01/02/03, ASPECT, DIAG-11,
               R9.1-GATE, R9.2-A/C/B/GATE, R9.3-1/2/3/GATE (19 slices)
BLOCKERS=PARALLEL_WORK (owner draft PR #12 overlaps R9.1; PR #12/#13/#14/#15 all kept OPEN,
         no unilateral merge), WORKFLOW_SCOPE (gho_ token lacks workflow scope; ci.yml not pushed),
         DEVICE_PENDING
NEXT_EXACT_ACTION=Owner: independently review PR #12/#13/#14/#15 (ChatGPT), choose authoritative
         R9.1 branch, merge R9.1 → R9.2 → R9.3 in dependency order; install the R9.3-alpha APK
         on X200 Pro + MIAD01, run the adb acceptance scripts in docs/R9_3_ALPHA_ACCEPTANCE.md §7;
         then R9.4 backlog: multi-frame NR/HDR bracketing/super-resolution, RAW+JPEG HAL support,
         VMA/libyuv only if measured.
```

## 1. What was delivered (user-operable, not placeholders)

| Milestone | APK | Git HEAD | PR / CI |
| --- | --- | --- | --- |
| R9.1-alpha | `dist/SpektraShot-R9.1-alpha-debug.apk` (84,346,865 B, `44ad5eae…`) | `a6a73c0` | PR #13 · CI `41984814654` SUCCESS |
| R9.2-alpha | `dist/SpektraShot-R9.2-alpha-debug.apk` (84,428,785 B, `8bba879d…`) | `90a3287` | PR #14 · CI `42001814324` SUCCESS |
| R9.3-alpha | `dist/SpektraShot-R9.3-alpha-debug.apk` (84,477,937 B, `ac631cc6…`) | `1f8dab9` | PR #15 · CI `42006342018` / `42011479058` / `42014896534` / `42016294036` SUCCESS |

The final docs/state checkpoint commit follows `1f8dab9` on the same branch (docs-only, no
product code change); its SHA is deliberately not chased here — query `git ls-remote` for the live
HEAD. Each APK is a fresh clean `./gradlew :app:clean` (separate invocation) + `:app:assembleDebug`
build with a distinct versionCode; **no old APK was renamed to fake a new one**. Local and
GitHub Runner APKs have different SHAs (different signer/time/env) — they are never conflated,
and neither is conflated with R7 `062f6ccd…`.

## 2. The three P0 real-user-flow defects (all fixed)

- **P0-01 Film Roll ↔ Camera**: `switchCaptureMode(FilmRoll)` had ZERO UI callers, `captureMode`
  reset on restart, `createRoll` hardcoded 36 frames, SingleShot appended to the active roll,
  and `ensureActiveRoll().firstOrNull()` wrote the shutter to the WRONG roll when >1 roll existed.
  Now: mode chip + roll banner + 135/120 preset picker + persisted `activeRollId`/`captureMode` +
  `rollId` plumbed into `captureWithoutDevelopment` (instrumented regression test compiles).
- **P0-02 原圖持久化**: `persistAsset()` returned the cacheDir source on any failure while Room
  recorded "success". Now `DurableAssetStore` fails closed: durable save verified (exists, non-empty,
  length match, not under cache) BEFORE `addPhotoToRoll`; explicit `CaptureOutcome.failureReason`
  with a retryable source; no false "原始照片仍已保存" message.
- **P0-03 Roll Frame → Darkroom**: `MainActivity.onOpenFrame` was a literal TODO. Now
  `FrameDarkroomPolicy.resolve()` builds a `PhotoResult` from the real PhotoEntity + recipe
  snapshot, opens the real Darkroom, and `persistFrameSaveBack()` writes the developed image
  back to the original roll via the atomic `commitDevelopedFrame` transaction.

## 3. Verification evidence

- **262 JVM tests / 0 failures / 0 errors / 0 skipped (28 classes)** at the R9.3 GATE;
  `:app:lintDebug` 0 errors (86 Warning / 2 Hint); `:app:compileDebugAndroidTestKotlin`
  BUILD SUCCESSFUL; native CMake `arm64-v8a` + `packageDebug` in the clean GATE build.
- Every production slice followed TDD (RED with the correct "Unresolved reference" → GREEN).
- Every PR: 16/16 CI steps GREEN (JVM Tests / Lint / Native CMake Build / Assemble Debug APK /
  APK SHA-256 / Upload APK Artifact).
- All pushed commits: no `.github/workflows/ci.yml`, no `SPEKTRASHOT_R8_建制報告.md`,
  no `gho_/ghp_/github_pat_` secrets; EOL clean (`--numstat` identical with/without
  `--ignore-cr-at-eol`).
- **DEVICE_PENDING**: no X200 Pro / MIAD01 runtime evidence. Max-res DNG and Ultra HDR fail
  closed / downgrade honestly until the real capability is observed. Instrumentation tests
  `RUN_PENDING` (compiled, not executed). No performance-improvement percentages were
  fabricated; benchmark samples that are empty/invalid are reported `valid=false`.

## 4. Coordination & known blockers

- `main` remains `31b6c2b3d…` — deliberately untouched. A parallel owner draft **PR #12**
  (`feat/r9-1-camera-roll-durable-darkroom`, 34 commits) overlaps R9.1; our PR #13/#14/#15
  are CI-GREEN but kept OPEN. No unilateral merge, no force push. Owner/ChatGPT independent
  review chooses the authoritative branch; PR #15's CI builds its own head tree, so verification
  is valid regardless of merge order.
- `.github/workflows/ci.yml` was NOT pushed: the `gho_` OAuth token lacks the `workflow` scope
  (Contents/Workflow API 404). A one-time official re-auth request was raised at m04701
  (supply a PAT with `workflow` scope, or edit ci.yml via the GitHub web UI). Non-blocking:
  CI is GREEN without it.

## 5. Cross-machine recovery

A new machine/agent reads, in order: `docs/START_HERE.md` → `AGENTS.md` →
`.agent-state/R9_RUN_STATE.json` → `docs/R9_HANDOFF.md` → `docs/R9_IMPLEMENTATION_PLAN.md`
(DAG + File Owner) → `docs/R9_UPSTREAM_LEDGER.md` → this report → the per-milestone
acceptance docs (`R9_1_ALPHA_ACCEPTANCE.md` / `R9_2_ALPHA_ACCEPTANCE.md` /
`R9_3_ALPHA_ACCEPTANCE.md`). Build instructions: `docs/BUILDING.md` (JDK 17 / SDK 36 /
NDK 29 / CMake 3.22.1 / `./gradlew`). No SDK absolute path is committed; no secrets committed.

## 6. R9.4 backlog (not started)

- Multi-frame NR / HDR bracketing / super-resolution with a fixed benchmark fixture.
- `RAW+JPEG` simultaneous capture where HAL actually supports it (never fake-paired).
- 50MP+ stream/tiling from the verified SpektraLab-Android band-dispatch delta.
- VMA / libyuv only after measured gains.
- X200 Pro + MIAD01 per-device acceptance reports (two separate devices).
