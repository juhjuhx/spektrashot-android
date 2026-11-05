# SpektraShot R9.1–R9.3 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Complete the existing SpektraShot camera, film-roll, darkroom, performance, diagnostics, and gated RAW features through installable R9.1, R9.2, and R9.3 debug APKs.

**Architecture:** Keep the current Compose/CameraX/Camera2/Room/WorkManager/SpektraLab architecture. Selectively port verified upstream patterns behind the existing camera, persistence, and render seams. Durable original storage precedes Room frame commit; Post-Print tone remains a separate non-destructive render layer.

**Tech Stack:** Kotlin, Jetpack Compose, CameraX 1.6.2, Camera2, Room, WorkManager, C++20, Vulkan, Gradle, GitHub Actions.

**Spec:** `docs/R9_DESIGN.md` plus the user-supplied “SPEKTRASHOT R9.1–R9.3 — OPEN-SOURCE INTEGRATION & FULL CAMERA COMPLETION” requirements.

## Global Constraints

- Preserve the existing SpektraLab engine; do not recreate R7/R8.
- Preserve Single Shot and all user originals/Room data.
- Never label FAST/LUT as SPECTRAL_FULL.
- Do not expose controls that the active camera does not support.
- Do not claim X200 Pro/MIAD01 behavior without device evidence.
- A Frame URI may be committed only after a complete durable write and validation.
- Do not run concurrent native renders while a shared JNI result slot is in use.
- Check every upstream README, LICENSE, relevant source and commit before porting it.
- Run actual Gradle/CI builds for APK claims; Python/static checks are not build proof.

## Review Focus

- Process death between original-file write and Room commit: recovery must retain the original and allow retry (DurableAssetStore recovery test).
- Null/unwritable destination or partial copy: persistence must fail visibly, never return a cache URI as permanent (DurableAssetStore failure tests).
- Unsupported AF or physical-lens fallback: result UI and diagnostics must report actual capability/bound camera (camera policy tests).
- Aspect change between preview and capture/export: identical crop geometry and output dimensions (aspect/crop geometry tests).
- Rapid shutter, cancel, and stale preview requests: unique frame reservations and no stale result publication (capture queue/render gate tests).

---

## Dependency DAG

```
A baseline/checkpoint
  └─ B upstream + license audit
      ├─ C durable original store
      │   └─ D Film Roll camera route + active roll restore
      │       └─ E committed Frame → Darkroom → export back to roll
      ├─ F AF result/lock + touch mapping
      ├─ G continuous zoom + honest physical camera binding
      ├─ H EV/AE/manual controls + metadata
      └─ I preview/capture/film/paper aspect geometry
C–I ─ J operation diagnostics + Instrumentation acceptance
J ─ K R9.1 CI/APK
K ─ L Post-Print recipe + global tone controls
L ─ M curves, preview cancellation/cache and render benchmarks
M ─ N shutter feedback, bounded capture queue and film advance
N ─ O R9.2 CI/APK
K + B ─ P gated RAW/high-resolution capability path
P ─ Q conditional multi-frame pipeline and device validation
Q ─ R R9.3 CI/APK
```

Only one integration task is active at a time. Camera subfeatures may be implemented in separate commits after B, but share a single owner for CameraManager/MainActivity integration.

## File Owners and Responsibilities

| Owner | Files | Responsibility |
|---|---|---|
| Lead implementation agent | `.agent-state/R9_RUN_STATE.json`, `docs/R9_HANDOFF.md`, plan and ledger | Checkpoint, decisions, upstream attribution and acceptance evidence |
| Persistence slice | `app/src/main/java/com/spektrashoot/app/library/CaptureAssetPolicy.kt`, `FilmRollUseCase.kt`, related library files | Durable source write, validation and frame commit order |
| Roll/camera UI slice | `ui/MainActivity.kt`, `ui/FilmRollScreen.kt`, `ui/SpektraShotViewModel.kt` | Capture-mode route, active roll, capacities, restart restore and frame navigation |
| Camera slice | `camera/CameraManager.kt`, existing camera policy/catalog files, camera composables | AF, zoom, EV, truthful active camera and capture geometry |
| Darkroom slice | `ui/DarkroomScreen.kt`, recipe/render files, new focused tone files if needed | Source loading, recipe snapshot, Post-Print editing and output |
| Test owner | Existing `app/src/test/java/com/spektrashoot/app/` and `app/src/androidTest/` | Regression, persistence, policy and end-to-end checks; tests stay with their owning slice |

## Tasks

### Task A: Baseline and checkpoint

**Files:** `.agent-state/R9_RUN_STATE.json`, `docs/R9_HANDOFF.md`

- [x] Confirm repository access, remote default branch, exact main SHA, and baseline CI.
- [x] Create `feat/r9-1-camera-roll-durable-darkroom` from main.
- [ ] Record checkout/worktree, branch SHA, CI and device status before implementation.

**Acceptance:** Baseline is `31b6c2b3d9e89ae7d0420dfba5f431768639f744`; CI run 41874808913 is success; R8 records remain intact.

### Task B: Upstream and license audit

**Files:** `docs/R9_UPSTREAM_LEDGER.md`, `THIRD_PARTY_NOTICES.md` only if a port creates a new attribution duty.

- [ ] For each listed repository, read README, LICENSE, relevant source and record exact upstream commit.
- [ ] Compare SpektraLab v1.5.0e against current Android native source and patches; record only actual delta.
- [ ] Mark each proposal PORT / REUSE EXISTING / DEFER with rationale before editing product code.

**Acceptance:** Every source in the ledger has verified license and commit evidence; no GPL/CC attribution obligation is omitted.

### Task C: Durable original storage

**Files:** `library/CaptureAssetPolicy.kt`, `library/FilmRollUseCase.kt`, relevant repository/use-case tests.

- [ ] Add a regression test proving unavailable destination and incomplete copy do not produce a durable asset result.
- [ ] Run the focused test and confirm it fails for the cache fallback.
- [ ] Implement the smallest durable-store seam: write to stable app-owned original storage, verify complete bytes, preserve the recoverable source on failure, and return an explicit failure.
- [ ] Commit Room URI/frame metadata only after durable write validation; make abandoned reservation retryable.
- [ ] Run focused JVM tests, then `./gradlew :app:testDebugUnitTest --no-daemon`.

**Acceptance:** No Room Frame references cacheDir or a partial/nonexistent file; failure is surfaced and source remains recoverable.

### Task D: Film Roll capture route

**Files:** `ui/MainActivity.kt`, `ui/FilmRollScreen.kt`, `ui/SpektraShotViewModel.kt`, roll/capture policy tests.

- [ ] Add a real Single Shot / Film Roll switch to the camera screen.
- [ ] Add Create 135/36 and 120/6×6/12 choices; selecting or creating a roll enters its capture mode.
- [ ] Persist and restore `activeRollId` after process restart.
- [ ] Show roll name, exposed frames and remaining capacity; add “continue shooting” from Roll Detail.
- [ ] Route only Film Roll captures to that roll; Single Shot must not reserve a roll frame.
- [ ] Commit each frame only after Task C's durable write; test no capacity consumption on failed save.
- [ ] Run focused tests and review the camera → roll navigation path.

**Acceptance:** A user can start/continue a selected roll from the camera; restart restores it; format capacity and Single Shot isolation are correct.

### Task E: Frame to Darkroom

**Files:** `ui/MainActivity.kt`, `ui/FilmRollScreen.kt`, `ui/DarkroomScreen.kt`, `ui/SpektraShotViewModel.kt`, recipe snapshot tests.

- [ ] Replace the frame TODO with loading by Photo ID and durable source URI.
- [ ] Restore that frame's Recipe Snapshot and open the existing Darkroom screen.
- [ ] Save edits/exports as a developed output associated with the same roll/frame without replacing the original.
- [ ] Reopen the same frame and recover the last saved recipe.
- [ ] Verify Contact Sheet thumbnails come from actual source/developed images and never placeholder frames.

**Acceptance:** Roll Frame → Darkroom → edit/preview/export → reopen path operates on the selected photo and preserves its original.

### Task F: Focus

**Files:** `camera/CameraManager.kt`, camera capability/policy code, `ui/MainActivity.kt`, focused camera tests.

- [ ] Add AF/AE metering support query and map PreviewView touch coordinates through its metering point factory.
- [ ] Return nonblocking SUCCESS/FAILURE/CANCELLED state; display AF progress and result.
- [ ] Gate AF lock, focus timeout and manual focus distance by active-camera capability.
- [ ] Log supported/unsupported result and observed AF outcome in diagnostics.

**Acceptance:** Unsupported AF is explicit; supported touch focus reports actual future result without blocking shutter/UI.

### Task G: Continuous zoom and lens identity

**Files:** `camera/CameraManager.kt`, camera catalog/selection policy, `ui/MainActivity.kt`, camera policy tests.

- [ ] Drive continuous slider and pinch through CameraControl.setZoomRatio within ZoomState min/max.
- [ ] Keep quick stops as shortcuts only; coalesce superseded zoom requests.
- [ ] Display physical lens only if selected and bound camera identity confirms it; otherwise display actual fallback with crop zoom.
- [ ] Record requested/applied ratio, active logical/physical ID and equivalent focal length.

**Acceptance:** UI zoom matches CameraX state; unsupported lens fallback is truthful and does not break preview.

### Task H: EV and manual exposure

**Files:** `camera/CameraManager.kt`, `ui/MainActivity.kt`, exposure policy tests, capture metadata.

- [ ] Add EV slider from the active camera's range and step; show current EV and connect touch-metering drag to brightness.
- [ ] Gate AE lock, ISO, shutter and manual focus by Camera2 characteristics.
- [ ] Persist actual CaptureResult exposure time, ISO, compensation and camera IDs per photo.

**Acceptance:** EV commands change CameraControl state; unsupported manual modes are absent; saved metadata is from capture results.

### Task I: Aspect and output geometry

**Files:** `camera/CameraManager.kt`, capture recipe/metadata, `ui/MainActivity.kt`, existing output composition/crop tests.

- [ ] Separate capture aspect, physical film format and print-paper layout in state.
- [ ] Add 4:3, 3:2, 1:1 and 16:9 crop framing using one deterministic crop rectangle.
- [ ] Apply the same crop to saved/exported pixels and retain selected aspect on Frame/Recipe.
- [ ] Verify Paper Fit/Fill and film edge/date placement against output bounds.

**Acceptance:** Preview overlay and exported pixel dimensions/crop agree; 135/120 capacity remains independent of aspect.

### Task J: Diagnostics and end-to-end evidence

**Files:** diagnostics models/repository, camera/roll/render call sites, `ui/MainActivity.kt`, `app/src/androidTest/`.

- [ ] Add privacy-safe bounded JSON event buffer for discovery, binding, focus, zoom, EV, shutter, durable persistence, roll/frame, render, export, performance and errors.
- [ ] Provide camera-screen export/copy JSON actions; exclude pixels, tokens, personal data and private filesystem paths.
- [ ] Add Instrumentation flow for capture → persist → roll frame → restart/reopen where emulator permits; prepare adb script for real devices.
- [ ] Produce separate X200 Pro and MIAD01 reports; absent hardware remains DEVICE_PENDING.

**Acceptance:** JSON parses, ring buffer is bounded, no private paths/data leak, and the complete 135 workflow has runnable device steps.

### Task K: R9.1 Alpha package

**Files:** version metadata, CI workflow/artifacts, `docs/R9_HANDOFF.md`.

- [ ] Run JVM tests, lint, Native CMake and actual debug APK assemble in CI.
- [ ] Verify artifact is produced from the R9.1 branch commit; record commit, CI URL, APK bytes and SHA-256.
- [ ] Install and exercise on X200 Pro and MIAD01 when available; record capability deltas independently.

**Acceptance:** `SpektraShot-R9.1-alpha-debug.apk` is built from the feature SHA; no stale APK rename; CI green; device status explicit.

### Task L: Post-Print tone recipe

**Files:** tone recipe/persistence, darkroom render coordination, `ui/DarkroomScreen.kt`, tone policy tests.

- [ ] Define separate Film, Print and Post-Print recipe layers and stable defaults.
- [ ] Implement Exposure/Brightness, Contrast, Highlights, Shadows, Whites, Blacks, Saturation, Vibrance, Temperature and Tint.
- [ ] Persist recipe per frame and support reset/before-after/reopen.
- [ ] Apply tone changes without rerunning negative development when source negative/session is reusable.

**Acceptance:** Reopening the frame restores every tone parameter and full-resolution output matches preview geometry.

### Task M: Tone curves and measured render responsiveness

**Files:** tone curve model/editor, render coordinator/cache/invalidation, perf trace and fixtures.

- [ ] Add Master and RGB tone curves with a non-destructive curve representation.
- [ ] Cancel/replace stale preview requests; keep result publication gated by request identity.
- [ ] Measure input→visible preview, Film render, Print reprint, tone update, JNI/upload/readback/decode and full export with fixed device/image/profile/tier fixture.
- [ ] Compare cache and memory changes against baseline; only add VMA/libyuv if measured benefit exists.
- [ ] Preserve single-writer JNI Result Slot and thermal/memory budgets.

**Acceptance:** p50/p95 and peak memory are recorded on named devices; no stale preview publication or unverified speed claim.

### Task N: Shutter queue and film advance

**Files:** capture coordinator, reservation policy, camera UI, queue tests and PerfTrace.

- [ ] Separate immediate shutter feedback from durable write and spectral rendering state.
- [ ] Bound capture queue/backpressure; atomically allocate frame number; retry failed durable writes without consuming capacity.
- [ ] Measure capture request→sensor result and request→durable asset; coalesce duplicate tap only after defining queue semantics.
- [ ] Add AUTO/MANUAL advance; keep animation off the write critical path.

**Acceptance:** repeated shutter taps do not lose or duplicate originals/frames; queue saturation is visible and bounded.

### Task O: R9.2 Alpha package

**Acceptance:** CI builds the named R9.2 APK from current source SHA; record CI, APK hash/size, tone features, performance fixture and device status.

### Task P: Gated RAW and high-resolution support

**Files:** Camera2/CameraX capture policy, RAW path, device probes, diagnostics and tests.

- [ ] Read CameraCharacteristics and actual CaptureResult for RAW_SENSOR, max resolution, pixel mode and extensions.
- [ ] Keep JPEG/DNG provenance honest; add RAW+JPEG only when API/HAL capture request supports it.
- [ ] Compare SpektraLab v1.5.0e delta first; preserve existing tiling/JNI ownership and add only missing fixes.

**Acceptance:** capability policy is unit-testable and unsupported modes degrade to working JPEG capture.

### Task Q: Conditional multi-frame imaging

**Files:** separate high-cost pipeline, bounded frame buffer, alignment/merge tests and device reports.

- [ ] Research MotionCam only as architecture reference; prototype public Camera2 burst/raw inputs under a bounded memory budget.
- [ ] Keep multi-frame work off normal shutter path and cancel safely on thermal/memory pressure.
- [ ] Compare output quality, latency and memory against single-frame baseline on supported hardware.

**Acceptance:** feature remains gated unless reproducible image-quality benefit and resource bounds are demonstrated.

### Task R: R9.3 Alpha package

**Acceptance:** CI builds the named R9.3 APK from current source SHA; record exact artifact/hash/size and capability/device report. Never claim access to OEM-private imaging algorithms.
