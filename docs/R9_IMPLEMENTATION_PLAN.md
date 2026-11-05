# SpektraShot R9 Fast Engineering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline, FAST lane) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Only 2–4 skills per task; deep review belongs to ChatGPT after GitHub delivery.

**Goal:** Deliver R9 as short, dependency-ordered, user-visible vertical slices from verified main `31b6c2b3d9e89ae7d0420dfba5f431768639f744`, keeping CI green — no R8 re-audit, no full rewrite.

**Architecture:** Keep the R8 layering; add high-cohesion, low-coupling modules at real seams. Platform-neutral models (no `Context`, no Android classes) stay JVM-testable; Android collection stays in adapters. Single source of truth, one-way flow, no second native engine.

**Tech Stack:** Kotlin 2.3.0, Compose M3, CameraX **1.6.2** (R9-20, was 1.4.0) + Camera2, Room 2.8.5/KAPT, WorkManager 2.10.1, org.json (platform + `testImplementation("org.json:json:20240303")`), JUnit4.

---

## Dependency DAG

| Task | Intent | Depends on | Owner (single writer) | Acceptance |
| --- | --- | --- | --- | --- |
| R9-00 | Skill route, reconcile main, preserve local mods, branch | — | Coordinator | branch `feat/r9-device-diagnostics` from `92591c43` |
| R9-01 | This plan + seed `R9_RUN_STATE.json` | R9-00 | Coordinator | 2 files exist, JSON valid |
| **R9-10** | **Typed `DeviceCapabilityReport` + advertised-vs-observed + secret mask + schema test** | R9-01 | Coordinator | JVM test RED→GREEN |
| **R9-11** | **Wire report into `DeviceDiagnostics.collect()` + Copy-to-clipboard action** | R9-10 | Coordinator | App path builds; Copy + Share both work |
| R9-70 | Focused check → commit → push → PR → CI green | R9-11 | Coordinator | CI SUCCESS, PR merged |
| R9-12 | Instrumented/emulator E2E scaffold + NEW-roll exposure fix | R9-02 | Android Test | ✅ DONE: androidTest compiles, 85 JVM tests, `RUN_PENDING` w/o device |
| R9-20 | CameraX >=1.6 stable eval on isolated branch + real lens routing | R9-02 | Camera | ✅ DONE: 1.6.2 on `feat/r9-camerax-162`, PR #9 CI GREEN, merged `01106bc43` |
| R9-30 | Opt-in perf trace + bounded thumbnail/batch memory | R9-02 | Native/UI | ✅ DONE: 98 JVM tests / 0 failures, clean APK `ca55ad5c…`, no fabricated % |
| R9-40 | Feature-state modularity + responsive UI | R9-10 + R9-20 | UI | user journey preserved |
| R9-50 | GrainScale / recipe I/O / local edits / portable ports | R9 core | by scope | working slice / ADR |
| R9-60 | PR/CI/APK/handoff per milestone | milestone | Coordinator | CI URL + SHA-256 |

**WIP <= 2.** Shared files (`build.gradle.kts`, Room schema, JNI, `MainActivity.kt`, `RUN_STATE`) single-owner. Bare `feat/*` push does not trigger CI (ci.yml only `push:[main]` / `pull_request:[main]`) → open PR.

---

## Task 1 (R9-10 + R9-11): Device Capability Report & Diagnostics (COMPLETED IN BASELINE; preserved)

**Files:**
- Create: `app/src/main/java/com/spektrashoot/app/diagnostics/DeviceCapabilityReport.kt` — pure Kotlin data model, no Android classes.
- Create: `app/src/test/java/com/spektrashoot/app/DeviceCapabilityReportTest.kt` — JUnit4 schema/honesty tests.
- Modify: `app/src/main/java/com/spektrashoot/app/diagnostics/DeviceDiagnostics.kt` — add `capabilityReport` sub-object via a `fun buildCapabilityReport(...)` adapter that translates existing `collectCameras`/`collectVulkan`/`collectCameraRuntimeState`/`collectSystem`/`collectMemory` JSON into the typed model.
- Modify: `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt` — `DiagnosticsDialog` gains a `onCopyJson: () -> Unit`; Activity copies `DeviceDiagnostics.collect(...).toString(2)` to clipboard; add a "複製 JSON" TextButton beside "匯出 JSON".

**Design (binding):**
- `DeviceCapabilityReport` holds: `schemaVersion=1`, `generatedAtMs`, app identity, android build, `lenses: List<LensCapability>` (advertised, from CameraCharacteristics), `observed: ObservedBinding` (actual bound camera/state/quality/raw diagnostic), `vulkan: VulkanCapability`, `deviceStatus`.
- `LensCapability`: cameraId, facing, physicalCameraIds, focalLengthsMm, equivalentFocalLengthMm, sensorPhysicalSizeMm, hardwareLevel, advertisedCapabilities, supportsRawSensor, rawSensorSizes, jpegSizes, hasAf, hasOis, isLogicalCamera.
- `toJson(): JSONObject` — deterministic, org.json only.
- `validate(): List<String>` — returns schema violations; empty = valid. Invariants enforced:
  - `generatedAtMs > 0`
  - cameraId unique across lenses
  - if `observed.boundCameraId != null` it MUST appear in `lenses` (`ORPHAN_BOUND_CAMERA`) — advertised-vs-observed honesty
  - a lens with `supportsRawSensor=true` MUST have `rawSensorSizes.isNotEmpty()` (`RAW_WITHOUT_SIZES`)
  - `schemaVersion == SCHEMA_VERSION`
- `sanitizeSecret(raw: String?): String` — NEVER emits raw value; returns `"REDACTED"` for null/blank, else `"sha256:<first12hex>"` of SHA-256 (MessageDigest, try/catch → `"REDACTED"`). Build.FINGERPRINT/serial go through this.
- No gson. No cloud. No new dependency. Existing `exportToJsonFile()` share path preserved; new Copy path added.

- [ ] **Step 1: Write the failing test** — `DeviceCapabilityReportTest.kt` with 5 tests:
  1. `toJson emits schemaVersion and separates advertised lenses from observed binding`
  2. `validate rejects an observed bound camera that is not advertised` (honesty)
  3. `validate accepts a fully consistent report` (empty violations)
  4. `validate flags RAW declared without RAW sizes`
  5. `sanitizeSecret never returns the raw secret`
- [ ] **Step 2: Run RED** — `./gradlew :app:testDebugUnitTest --tests '*DeviceCapabilityReportTest' --no-daemon` → FAIL (unresolved reference / feature missing).
- [ ] **Step 3: Implement minimal** `DeviceCapabilityReport.kt` to satisfy tests.
- [ ] **Step 4: Run GREEN** — same command → PASS; then full `:app:testDebugUnitTest` (suite must stay green).
- [ ] **Step 5: Wire** `DeviceDiagnostics.buildCapabilityReport()` + `collect()` adds `capabilityReport`; `MainActivity` Copy action.
- [ ] **Step 6: Focused check** — `./gradlew :app:testDebugUnitTest :app:compileDebugKotlin :app:lintDebug --no-daemon` → BUILD SUCCESSFUL, Lint 0.
- [ ] **Step 7: Commit** — `git add` the 4 files + state/plan; commit with `-F` message file.
- [ ] **Step 8: Push + PR + CI** — single push, open PR to main, watch to SUCCESS, merge.
- [ ] **Step 9: Checkpoint** — update `.agent-state/R9_RUN_STATE.json` + `docs/R9_HANDOFF.md`.

**Global Constraints:** Preserve the 135/120 roll user path. Never claim JPEG is RAW or FAST output is SPECTRAL_FULL. No fabricated performance numbers. `DEVICE_PENDING` without X200 Pro. `ci.yml` is NOT pushed (gho_ token lacks `workflow` scope; already raised once). Local-only R8 files (`.github/workflows/ci.yml` mod, `SPEKTRASHOT_R8_建制報告.md`) are preserved and never staged.

**Self-Review:** Spec coverage — R9-10/11 items map to Task 1 Steps 1–6; R9-00/01/70 map to bootstrap/delivery rows. No placeholders: all 5 tests named with expected assertions; exact paths and commands given. Type consistency: `DeviceCapabilityReport.validate()` / `sanitizeSecret()` / `SCHEMA_VERSION` used identically in test and impl below.

---

## Checkpoint 2026-11-04 23:30 (+08:00) — first two slices delivered

| Slice | Branch | PR | CI | main |
| --- | --- | --- | --- | --- |
| R9-10/11 DeviceCapabilityReport + Copy JSON | `feat/r9-device-diagnostics` | #8 | `41849618192` success (12/12) + main push `41850821118` success | `0f000cb8` |
| R9-20 CameraX 1.6.2 + stable RAW capability API | `feat/r9-camerax-162` | #9 | `41856960685` success (12/12) + main push `41858353281` (watching) | `01106bc43` |

- JVM tests: 74 (R8) → 80 (R9-10) → **81** (R9-20), 0 failures / Lint 0.
- `main tree 121db3de66c88bd0e3087e5cb49ea676d1915faa == PR #9 head tree` (authoritative).
- R9-20 clean APK `dist/SpektraShot-R9-CameraX162-debug.apk` 84,215,793 bytes, SHA `819e6fef…`.
- **Lesson:** incremental `assembleDebug` after a dependency bump produced a bogus
  108,312,303-byte APK (~24 MB stale dex padding). Always `:app:clean :app:assembleDebug`
  before reporting a versioned SHA. Same class of trap as the CRLF false-diff and
  the Runner-vs-local SHA distinction.
- **Lesson:** `curl -o file` empty ≠ request failed (PR creation returned 201 but no
  file); always confirm via the list endpoint before retrying (M4/R9 shared).
- **DEFERRED:** 1.7.0-rc01 physical-camera `CameraSelector` (RC only).
- **DEVICE_PENDING:** X200 Pro preview/JPEG shutter/lens-switch/RAW DNG rebind under
  CameraPipe. No emulator here → `androidTest` still empty; R9-12 remains RUN_PENDING.

**Next exact action:** after the main push CI confirm, start R9-12 (instrumented E2E
scaffold with `androidTest` deps already present) OR R9-30 (opt-in perf trace with
bounded thumbnail memory), whichever is dependency-ready first. Do not re-audit R8.

---

## Checkpoint 2026-11-05 00:04 (+08:00) — R9-12

- **Real bug fixed (TDD RED→GREEN):** `createRoll()` persists `NEW` but
  `canExpose()` accepted only `LOADED`/`EXPOSING`, and no UI calls
  `loadRoll()`/`startExposing()` → every new roll silently rejected capture.
  DAO's `incrementExposedCount` already had `WHEN status='NEW' THEN 'EXPOSING'`,
  proving design intent. Fixed `FilmRollEntity.kt:272`; 4 regression tests.
- **Instrumented E2E scaffold:** `FilmRollJourneyInstrumentedTest.kt` covers
  create → captureWithoutDevelopment → persist-outside-cacheDir → atomic
  `commitDevelopedFrame` → Contact Sheet record, on an in-memory Room DB.
  `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL. **RUN_PENDING** —
  no emulator/X200 Pro here; run `connectedDebugAndroidTest` on a device.
- 85 JVM tests / 0 failures / Lint 0 / clean native-CMake assemble.
- Versioned APK `dist/SpektraShot-R9-E2E-Scaffold-debug.apk`, SHA
  `8c573564e264fc0ae62c5391ef286f710a631f74809a63787e63ee1f95dbf85f`.
- **Lesson:** `:app:clean` combined with test/lint/assemble in ONE Gradle
  invocation deadlocks (`Unable to make progress running work`). Run clean
  separately.
- Next: PR #10 → CI → merge; then R9-30 (opt-in perf trace) or R9-40
  (feature-state modularity). See `docs/R9_12_E2E_SCAFFOLD.md`.
- **Delivered:** PR #10 CI `41864198588` SUCCESS (12/12; ~11 min queued on
  GitHub-hosted runner, job-level concluded before run-level), merged
  `5a4003746`; main tree `0dc85927…` == PR head tree; main push CI
  `41867758214` SUCCESS. **Lesson:** a `queued` run for many minutes is runner
  availability, not a code failure; watcher timeout ≠ failure, query the job.

---

## Checkpoint 2026-11-05 00:58 (+08:00) — R9-30

- **Two real defects fixed (TDD RED→GREEN, 13 new pure-Kotlin tests):**
  `PerfLog` was always-on + unbounded (`ConcurrentLinkedQueue<JSONObject>`);
  `ContactSheetRepository.materializeContentUri` left one file per distinct
  `content://` URI forever. Now `PerfTraceBuffer(256)` is opt-in (default OFF,
  zero allocation when off, honest `droppedEntries`/`traceTruncated` in export)
  and `ThumbnailCachePolicy.prunePlan` bounds `sheet_sources` to
  64 entries / 16 MiB, always keeping at least the newest file.
- Diagnostics dialog has an explicit 效能追蹤 Switch persisted in
  `SharedPreferences`; no new dependency, no Room/JNI change.
- **98 JVM tests / 0 failures**, Lint 0 errors, clean native-CMake assemble.
- Versioned APK `dist/SpektraShot-R9-PerfOptIn-debug.apk`, SHA
  `ca55ad5c837136c6d20113cdfe6a9cb401d8dccbea79ca4bfdf4202494e487d1`.
- No fabricated speed/memory %; no device measurement. See
  `docs/R9_30_PERF_OPT_IN.md`.
- Next: PR → CI → merge; then R9-40 (feature-state modularity) or R9-50.

---

## R9.1–R9.3 Full Camera Completion Extension (2026-11-05)

The earlier R9-10/11/12/20/30 slices remain part of this plan and are preserved above. R9-10/11 Diagnostics JSON, R9-12 NEW-roll exposure fix/E2E scaffold, R9-20 CameraX 1.6.2, and R9-30 opt-in PerfTrace/bounded thumbnail cache are already in the baseline history. Do not recreate them. Current main baseline is 31b6c2b3d9e89ae7d0420dfba5f431768639f744; its CI run 41874808913 is SUCCESS.

### Dependency DAG and single-writer ownership

```
R9-00 recovery / preserve prior checkpoint
  └─ U upstream README + LICENSE + source + immutable commit audit
      ├─ S durable asset store + explicit failure
      │   └─ R atomic Room frame commit + camera Film Roll route / restart restore
      │       └─ D real Frame → Darkroom → recipe restore → export to same roll
      ├─ F focus capability/result and touch metering
      ├─ Z continuous zoom + bound physical/logical camera identity
      ├─ E EV/AE/manual-control gating + actual CaptureResult metadata
      └─ A capture crop/aspect + paper/print output geometry
S–A ─ J operation diagnostics and real capture-to-roll instrumentation
J ─ R9.1 CI APK + X200 Pro / MIAD01 acceptance
R9.1 ─ T Post-Print global tone recipe ─ C master/RGB curves
C ─ P render publication/cancellation/cache + fixed-device benchmark
P ─ Q shutter feedback, bounded capture queue and film advance
Q ─ R9.2 CI APK
R9.1 + U ─ H capability-gated RAW/pixel/high-resolution support
H ─ M conditional burst/merge pipeline on measured devices
M ─ R9.3 CI APK
```

| Owner | Owned file groups | Acceptance boundary |
|---|---|---|
| Lead/coordinator (single writer for integration) | .agent-state/R9_RUN_STATE.json, docs/R9_IMPLEMENTATION_PLAN.md, docs/R9_HANDOFF.md, docs/R9_UPSTREAM_LEDGER.md, MainActivity.kt navigation | No lost prior state; one integrated user route per slice |
| Storage/Room slice | library/DurableAssetStore.kt, CaptureAssetPolicy.kt, FilmRollUseCase.kt, FilmRollRepository.kt, DAO/entity and their tests | Original is complete/durable before Room points to it; frame allocation and commit are atomic |
| Camera slice | camera/CameraManager.kt, camera capability/selection policy, camera composables and tests | UI reflects bound camera state and only advertises real hardware/API support |
| Darkroom slice | ui/DarkroomScreen.kt, frame loading in SpektraShotViewModel.kt, recipe/render tests | Selected Photo ID and stored recipe survive leave/reopen/export |
| Tone/performance slice | tone recipe/editor, render coordinator/cache and benchmark fixtures | Non-destructive output; p50/p95/peak memory evidence; no shared JNI slot race |

### R9.1 Tasks

#### S — Durable original storage (durable capture path completed; user-accessible export remains open)

Files: app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt, CaptureAssetPolicy.kt, FilmRollUseCase.kt; app/src/test/java/com/spektrashoot/app/library/DurableAssetStoreTest.kt.

Interface: DurableAssetStore.persist(source: File, role: String): DurableAssetStore.Result, where Result.Stored(file) means the returned file is outside cache and fully verified, and Result.Failed(source, reason) retains the recoverable source. Store to app-owned persistent storage (external app files when available, internal files fallback), copy original bytes unchanged, write through a same-directory temporary file, sync/verify before publication, and never return a cache source as success.

- [x] Add tests for successful persistent fallback and all-destination write failure; source bytes must remain unchanged.
- [x] Observe focused CI RED before adding DurableAssetStore (PR #12 run 41969017204 failed only on the missing class).
- [x] Integrate the result into both Film Roll capture and existing photo-to-roll persistence; a Failed result must not commit any source URI to Room and surfaces a clear storage error.
- [x] Commit Frame metadata only after Stored; a failed store leaves the source recoverable and does not call the Room frame commit.
- [x] Run focused/full CI: PR run 41974012229 passed JVM tests, Android instrumentation compile, Lint, Native CMake, Assemble Debug APK, SHA-256 and artifact upload at code head 0fefbc0bd517bf632ba6c3d93c9a0fa6ff831a71; instrumentation was compiled, not device-executed.

#### R — Atomic frame commit and camera route

Files: library/FilmRollRepository.kt, FilmRollDao.kt, Room policy/tests, ui/SpektraShotViewModel.kt, ui/MainActivity.kt, ui/FilmRollScreen.kt.

- [x] Replace read-only reserveNextFrame() capture path with commitNextPhotoToRoll transaction: validate status/capacity, allocate frame, insert Photo + RollFrame + snapshot and increment counters atomically; parallel one-frame test proves only one commit succeeds.
- [x] Add camera-page Single Shot / Film Roll switch; Single Shot capture no longer writes into a selected roll.
- [x] Provide selectable 135/36 and 120/6×6/12 capacities from the new-roll picker; record preset ID, physical format and capacity.
- [x] Persist and restore activeRollId across process death.
- [x] Expose continue-shooting from Roll Detail and show roll name/used/remaining count in the viewfinder.
- [x] Film Roll shutter uses UUID photo IDs; failed durable save never commits and Room failure does not increment capacity. Concurrent commit test covers capacity.
- [x] Add Room concurrent-capacity test and 135/36 plus 120/6×6/12 preset tests; latest CI run 41974012229 passed.

#### D — Frame to Darkroom

Files: ui/MainActivity.kt, ui/FilmRollScreen.kt, ui/SpektraShotViewModel.kt, ui/DarkroomScreen.kt, recipe/asset tests.

- [x] Replace onOpenFrame TODO with Photo ID lookup and durable source decode.
- [x] Load the frame's Recipe Snapshot and open the existing Darkroom; Film Roll capture still skips spectral development.
- [x] Save durable developed output and recipe to the same Photo/Frame; the source original URI and bytes remain unchanged.
- [x] Reopen the same Photo ID through Room and restore its saved recipe snapshot.
- [x] Contact Sheet resolves each PhotoEntity by frame number and decodes processedAssetUri then durable originalAssetUri; focused JVM regression tests pass.

#### F/Z/E/A — Camera controls and capture geometry

Files: camera/CameraManager.kt, camera capability policy/catalog, ui/MainActivity.kt, capture metadata and focused tests.

- [x] AF tap uses PreviewView metering coordinates, AF-only support query, non-blocking FocusMeteringResult, RUNNING/SUCCESS/FAILURE/CANCELLED UI and an AF-lock action. Manual focus distance remains pending.
- [x] Continuous zoom uses CameraControl.setZoomRatio clamped by ZoomState min/max, a slider and pinch gestures; physical lens binding verification/metadata remains pending.
- [x] Camera EV slider is generated only from the bound CameraInfo EV range and step. AE lock, manual ISO/shutter and real CaptureResult/EXIF metadata remain pending.
- [x] R9.1 aspect code: CameraX UseCaseGroup/ViewPort shares the selected crop between preview and capture; capture ratio, physical film format and paper Fit/Fill are separate recipe fields. JVM aspect tests pass; device visual/capture verification remains DEVICE_PENDING.
- [ ] Each control has unsupported/fallback tests; no fake sliders and no OEM-private claims.

#### J — Diagnostics and R9.1 release

- [x] Add bounded local operation ring (256 events) to Diagnostics JSON: camera discovery/bind, focus, zoom, EV, shutter/capture, durable asset, roll/frame and render/export results. Events contain fixed enum codes and timestamps only.
- [x] Add sanitized APP_BUILD_SHA to the report; unknown for local/malformed builds.
- [x] Reuse existing Diagnostics JSON copy/export actions; recentOperations is included in the exported report.
- [ ] Prepare adb acceptance steps and instrumented capture→durable save→roll→reopen flow. Existing R9-12 scaffold compiles but was not executed; preserve DEVICE_PENDING until hardware/emulator evidence.
- [ ] PR CI must pass :app:testDebugUnitTest, lint, Native CMake and assembleDebug. Record APK SHA/size/artifact from that exact branch SHA.
- [ ] Device reports for vivo X200 Pro and MOONDROP MIAD01 are separate; unattached devices stay DEVICE_PENDING.

R9.1 acceptance remains open: create 135/36 roll → shoot 3 originals → restart → recover all originals → continue shooting → close roll → batch develop → real Contact Sheet → open frame in Darkroom → edit/preview/export → reopen and continue. Contact Sheet now resolves real frame assets and its mapping tests pass. Device/emulator execution remains DEVICE_PENDING.



## Checkpoint — 2026-11-05 (R9.1 camera/diagnostics slice)

| Slice | Status | Evidence | Remaining gate |
|---|---|---|---|
| Film Roll capture, durable originals, frame-to-darkroom | Implemented in the existing app | PR #12 CI builds; original write precedes Room commit | Run capture/restart/develop flow on emulator and vivo X200 Pro / MIAD01 |
| Roll original MediaStore backup | Implemented | Completed-stream publish path; JPEG/DNG MIME preserved; CI 41979068583 | Verify with device gallery/file manager |
| Capture and paper aspect | Implemented in code | CameraX UseCaseGroup + ViewPort, recipe-persisted paper aspect/Fit-Fill, JVM tests and CI 41979068583 | Verify preview crop, saved JPEG and edge/date geometry on devices |
| Operation diagnostics | Implemented in code | Bounded local event ring, fixed event/result codes, APP_BUILD_SHA, JSON export, CI 41981138513 | Device reports |
| R9.2 Post-Print tone | Not started | Spektrafilm sources audited; no GPL code copied | Build SpektraShot-owned recipe and cached-preview pipeline |
| R9.3 advanced capture | Not started | Public APIs remain capability-gated | Continue after R9.1/R9.2 with device evidence |

Dependency order:
1. [x] Add APP_BUILD_SHA and test real Contact Sheet frame-to-asset selection.
2. Complete actual Camera2 CaptureResult/EXIF exposure metadata and device acceptance.
3. Add persisted Post-Print tone recipe, global controls, curves and full-size export.
4. Measure preview/export latency and memory before changing scheduling or adding dependencies.
5. Add RAW/high-resolution/multi-frame capture only when returned CameraCharacteristics and CaptureResult prove support.

### R9.2 Tasks

#### T/C — Post-Print tone and curves

Add an independent persisted Post-Print recipe (exposure/brightness, contrast, highlights, shadows, whites, blacks, saturation, vibrance, temperature, tint; then Master/R/G/B tone curves). Film emulsion/exposure and Print paper/enlarger exposure remain separate. Include Before/After, reset, frame-level persistence and full-size export. Use Spektrafilm only after ledger verification; do not mix its Native engine into SpektraLab.

#### P/Q — Measured rendering and shutter

Measure input→visible preview, Film render, Print reprint, tone update, full export, JNI, upload/readback/decode, peak memory, p50/p95 on fixed image/profile/tier/device fixtures. Cancel/replace stale previews and gate result publication by request identity. Preserve one writer for the JNI global result slot. Add bounded capture queue, prompt shutter feedback, idempotent frame numbering and AUTO/MANUAL advance; run expensive development off the shutter path. VMA/libyuv are deferred unless a fixture proves value.

R9.2 completion requires the CI APK from the source SHA plus persisted tone reopening, curve/export checks and measured named-device performance; no speedup is claimed without before/after numbers.

### R9.3 Tasks

#### H/M — Capability-gated high-quality capture

Check actual CameraCharacteristics and CaptureResult for RAW_SENSOR, RAW+JPEG, maximum resolution, SENSOR_PIXEL_MODE and OEM extensions. Extend public Camera2/CameraX capability policy only where the active device binds and returns verified output. Keep RAW/high-resolution/multi-frame off the normal shutter path; use bounded memory and cancellation/thermal gates. Compare SpektraLab v1.5.0e source deltas before any Native port. MotionCam is architecture reference only; no private OEM algorithm claims.

R9.3 completion requires CI APK hash/size and separate device capability reports. Unsupported modes must fall back to ordinary JPEG capture without false UI labels.

## Current recovery rulings

- The main baseline contains existing R9-10/11/12/20/30 work; those are preserved as completed and are not rebuilt.
- No local checkout is present in this environment, so the feature branch is being updated through the authenticated GitHub connector. Local dirty-worktree state and local Gradle/APK verification are therefore unavailable; preserve this limitation until a local checkout is restored.


## Checkpoint — 2026-11-05 (Build SHA + Contact Sheet source validation)

- Code head: `14547e16b3497aaa6fd9ef18da557fd49d8eae17`; CI [#41981138513](https://github.com/juhjuhx/spektrashot-android/actions/runs/41981138513) SUCCESS.
- Diagnostics BuildConfig embeds a validated hexadecimal `GITHUB_SHA`; local/malformed builds report `unknown`.
- Contact Sheet maps actual PhotoEntity frames to numbered slots, prefers a valid developed asset and falls back to the durable original; gaps remain empty. JVM tests passed.
- Generic intermediate APK SHA-256: `2c07cccc0c634ebfe7a66d57f2356b7aa0574c3c99834767992fb0db382ffcfd`; artifact ID `13394367511`, ZIP 31,043,116 bytes. It remains R8.0.0 / not R9.1 Alpha; device execution is pending.
- Next: persist Post-Print tone controls, apply them from the cached untoned preview without invalidating the Native film/print fingerprints, then add full-size export support.
