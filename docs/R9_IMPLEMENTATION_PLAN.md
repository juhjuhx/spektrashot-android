# SpektraShot R9.1–R9.3 Implementation Plan (Full Camera Completion)

> **For agentic workers:** REQUIRED SUB-SKILL: `executing-plans` (inline, FAST lane) to implement task-by-task. Steps use checkbox (`- [ ]`) syntax. Only 2–4 skills per slice; deep independent Code Review belongs to ChatGPT after GitHub delivery. Resume from `.agent-state/R9_RUN_STATE.json` + this plan + `docs/R9_HANDOFF.md`; do NOT re-read whole history or redo done features.

**Announce:** "I'm using the writing-plans skill to create the implementation plan." (writing-plans); execution supplied inline by the mission → no review pause.

**Goal:** Repair the *user-operable* photography flow on vivo X200 Pro / MOONDROP MIAD01. Deliver a usable film camera + darkroom + installable APK. **Progress is measured by complete user-operable camera features, not new DAO/ViewModel/interface placeholders/reports.**

**Architecture (§12, gradual — no separate Gradle projects):** CameraScreen→CameraViewModel→CameraUseCase→CameraBackend→CameraX/Camera2; FilmRollScreen→FilmRollViewModel→FilmRollUseCase→FilmRollRepository→Room + **DurableAssetStore**; DarkroomScreen→DarkroomViewModel→Development/Tone UseCases→RenderCoordinator→SpektraLab/Vulkan→Post-Print Tone Pipeline→OutputWriter. Extract only features being modified from `MainActivity.kt` / `SpektraShotViewModel.kt`. Interfaces only with real users. Reserve iOS/external-USB/new-backend ports but Android is the only deliverable.

**Tech Stack:** Kotlin 2.3.0, Compose M3, CameraX 1.6.2 + Camera2 interop, Room 2.8.5/KAPT, WorkManager 2.10.1, C++20/Vulkan/JNI (SpektraLab), org.json, JUnit4. **No whole Fork, no rewrite of SpektraLab, no mixing two native spectral models, no giant new deps, no cloud/login.**

**Spec / Global Constraints:**
- Baseline main `31b6c2b3d9e89ae7d0420dfba5f431768639f744` (CI `41874808913` SUCCESS, 98 JVM tests). Branch `feat/r9-1-film-roll-camera`.
- `DurableAssetStore`: durable save THEN Frame Commit; NEVER mark a cacheDir file as permanent success; explicit error + recoverable source on failure; preserve EXIF/timestamp/cameraId; user-accessible MediaStore backup; never delete existing user photos/Room data.
- Single Shot preserved; Film Roll mode = NO per-shot full spectral compute; NEVER fake SPECTRAL_FULL with FAST/LUT.
- Originals survive failed development / app restart / cache clear.
- Skills per slice: using-superpowers (route), executing-plans (inline), test-driven-development (RED→GREEN), systematic-debugging (only on real faults). `finishing-a-development-branch` at PR.
- TDD: NO production code without a failing test first. High-risk Camera/Room/Native data-correctness tests mandatory. Full JVM/Lint/Native/APK gate at each PR. No static Python checker as substitute for real Android compile.
- Shared-file single Owner: `MainActivity.kt`, `SpektraShotViewModel.kt`, `FilmRollUseCase.kt`, `FilmRollRepository.kt`/`FilmRollDao.kt`, `CameraManager.kt`, Room schema, JNI, Gradle, `R9_RUN_STATE.json` = **Coordinator only**.
- Bare `feat/*` push does NOT trigger CI (ci.yml only `push:[main]` / `pull_request:[main]`) → open PR. `git commit -F <file>` (backticks in `-m` get shell-substituted). `:app:clean` must be its own Gradle invocation. EOL: `diff <(git diff --cached --numstat) <(git diff --cached --ignore-cr-at-eol --numstat)`.

**Review Focus (ChatGPT after GitHub):** DurableAssetStore failure semantics, Room Frame Commit ordering, Single Shot/Film Roll isolation, camera capability honesty (no fake manual/RAW), Native result-slot concurrency.

---

## Dependency DAG (R9.1 → R9.2 → R9.3)

| Task | Intent (user-visible slice) | Depends on | Owner (single writer) | Acceptance | Milestone |
| --- | --- | --- | --- | --- | --- |
| R9-00 | Skills read, baseline verified, branch from main, local mods preserved | — | Coordinator | ✅ DONE: branch `feat/r9-1-film-roll-camera` @ `31b6c2b3d` | R9.1 |
| R9-01 | Checkpoint docs: this plan, `R9_UPSTREAM_LEDGER.md`, `R9_RUN_STATE.json`, `R9_HANDOFF.md` + SDD ledger | R9-00 | Coordinator (+ subagent for ledger) | 4 files valid, JSON valid, DAG + Owner + acceptance | R9.1 |
| **P0-02** | **DurableAssetStore**: replace `persistAsset` cache fallback; durable save→Frame Commit; honest failure | R9-01 | Coordinator | JVM test RED→GREEN (null root / copy fail / zero-length / dedup); no cache path committed | R9.1 |
| **P0-01** | **Film Roll ↔ Camera wiring**: mode switch UI, activeRollId+captureMode persistence, 135 36 / 120 6×6 12 presets, roll name/remaining on camera page, "繼續拍攝" in RollDetail, SingleShot must NOT join roll | P0-02 | Coordinator | JVM test for prefs/mode/preset; user path: create roll→capture→restart→resume | R9.1 |
| **P0-03** | **Roll Frame → Darkroom**: replace TODO; PhotoEntity→PhotoResult + Recipe Snapshot; real Darkroom; save developed image back to roll atomically; reopen continues editing | P0-01 | Coordinator | Focused test for frame→PhotoResult mapping + recipe snapshot; no TODO left | R9.1 |
| P1-01 | Focus: AF capability probe, `isFocusMeteringSupported`, collect MeteringPoint/FocusMeteringResult (SUCCESS/FAILURE/CANCELLED), touch-focus UI, honest unsupported | P0-03 | Coordinator | Focused test for result mapping; no fake AF | R9.1 |
| P1-02 | Continuous zoom: `setZoomRatio`, real ZoomState min/max, pinch + slider, shortcuts only, save real zoom/cameraId | P1-01 | Coordinator | Focused test for zoom clamping | R9.1 |
| P1-03 | EV + capture aspect: EV slider from camera-reported range/step, current EV; 4:3/3:2/1:1/16:9 composition; preview+crop+export consistent | P1-02 | Coordinator | Focused test for EV clamp + aspect crop rect | R9.1 |
| DIAG-11 | Diagnostics JSON operational event ring buffer (camera/bind/focus/zoom/EV/shutter/persist/frame/render/export), no PII; camera-page Export/Copy | P1-03 | Coordinator | Focused test for event schema + ring bounds | R9.1 |
| **R9.1-GATE** | Full JVM/Lint/Native/APK; PR→CI GREEN→merge; `SpektraShot-R9.1-alpha-debug.apk` + SHA-256/size/manifest | DIAG-11 | Coordinator | CI SUCCESS + versioned APK (fresh clean build) | **R9.1 APK** |
| R9.2-A | Post-Print Tone Pipeline (non-destructive brightness/contrast/highlights/shadows/whites/blacks/sat/vibrance/temp/tint + master & RGB tone curves + reset + before/after + recipe persistence + full-size export) | R9.1-GATE | Coordinator (+ upstream D selective port) | Focused tone tests; Brightness-only does NOT re-run Negative | R9.2 |
| R9.2-B | Render cache invalidation by changed layer, coalesce stale previews, reuse Negative/Print session, buffer/thumbnail reuse; no fabricated % | R9.2-A | Coordinator | Benchmark fixture; JSON timing export | R9.2 |
| R9.2-C | Shutter latency: immediate feedback, capture state ≠ save state, MINIMIZE_LATENCY, capture queue backpressure, atomic frame number, failure doesn't consume capacity | R9.2-B | Coordinator | Focused queue/atomicity test | R9.2 |
| **R9.2-GATE** | PR→CI GREEN→merge; `SpektraShot-R9.2-alpha-debug.apk` | R9.2-C | Coordinator | CI SUCCESS + APK | **R9.2 APK** |
| R9.3 | High-quality/computational (RAW/RAW+JPEG via public APIs, OEM Extensions HDR/Night, Ultra High Res SENSOR_PIXEL_MODE, conditional multi-frame) — per-device gated, never fake OEM private algos | R9.2-GATE | Coordinator | DEVICE_PENDING markers; no regression to JPEG shutter | **R9.3 APK** |

**WIP <= 2.** Each slice: READ CHECKPOINT → READ RELEVANT SOURCE/SKILL → IMPLEMENT REAL FEATURE → FOCUSED TEST → COMMIT → PUSH/PR → CI → UPDATE STATE → NEXT TASK.

**R9.1 first completion criterion (must satisfy to claim Film Roll done):** 建立 135 36 格 → 拍 3 張 → 重新開 App → 原卷及 3 張原圖存在 → 回卷繼續拍攝 → 收卷 → 選配方沖印 → 查看成片 → 點開一格進暗房. (DEVICE_PENDING where no physical device; workspace implements + builds + tests all code paths.)

---

## Slice T1 (P0-02): DurableAssetStore

**Files:**
- Create: `app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt` — pure-Kotlin result type `sealed class DurableSaveResult { data class Success(file: File); data class Failure(reason, recoverableSource: File?) }` + `object DurableAssetStore` with `fun save(cacheSource: File, externalPicturesRoot: File?, role: String): DurableSaveResult` (null root → Failure; copy → verify exists+nonzero+length match; on any failure delete partial target, keep source, return Failure with reason). NO cache fallback returning success.
- Create: `app/src/test/java/com/spektrashoot/app/DurableAssetStoreTest.kt` — JUnit4: success copies to persistent dir; null Pictures root → Failure (never a cache "success"); copy failure / zero-length → Failure + partial deleted; source outside cache passes through as already-durable Success; .dng extension preserved; validation rejects incomplete URIs.
- Modify: `app/src/main/java/com/spektrashoot/app/library/FilmRollUseCase.kt` — `persistAsset` → use DurableAssetStore; `captureWithoutDevelopment()` and `recordPhoto()` abort Frame Commit on `Failure` (keep recoverable source, surface explicit error), commit only `Success` path with the durable absolute path.
- Modify (if needed): `README`/in-code doc for the app-originals location.

**Interfaces/Consumes/Produces:** consumes `CaptureAssetPolicy.resolveTarget/persistentName/isUnderCache`; produces a validated durable `File` or an explicit failure. `FilmRollUseCase` is the only caller (single owner).

**Steps:**
- [ ] Write `DurableAssetStoreTest.kt`; run `./gradlew :app:testDebugUnitTest --tests '*DurableAssetStoreTest'` → **watch RED** (`Unresolved reference 'DurableAssetStore'`).
- [ ] Implement `DurableAssetStore.kt`; run focused test → **GREEN**.
- [ ] Refactor `FilmRollUseCase` to abort-on-Failure + durable-only commit; run focused + full JVM suite → GREEN.
- [ ] Commit `feat(r9.1): P0-02 DurableAssetStore — no cacheDir success, Frame Commit after durable save`.

## Slice T2 (P0-01): Film Roll ↔ Camera

**Files:**
- Modify: `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt` — persist `captureMode` + `activeRollId` in `prefs()` ("spektrashoot"); restore in `init`; `createRoll(name, filmStockId, presetId, onDone)` accepts `FilmRollPreset` (135_36 / 120_6x6_12 selectable) → `filmRollUseCase.createRoll(capacity=preset.defaultCapacity, presetId=preset.id, filmFormat=preset.filmFormat)`; `enterFilmRollMode(rollId)` sets activeRollId + switchCaptureMode(FilmRoll); `exitToSingleShot()`; **SingleShot path MUST NOT call `recordPhotoToRoll`** (guard by captureMode); expose `activeRollName` / `remainingFrames` helpers.
- Modify: `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt` — CameraScreen top row: Single Shot / Film Roll switch chip + roll name + "剩餘 N 格"; roll created → offer "開始拍攝"→enterFilmRollMode→close roll screens→Camera; Roll Detail "繼續拍攝" button.
- Modify: `app/src/main/java/com/spektrashoot/app/ui/FilmRollScreen.kt` — `CreateRollDialog` preset picker (135 36 / 120 6×6 12) via `FilmRollPresetCatalogue`; `FilmRollListScreen`/`RollDetailScreen` "繼續拍攝" callback.
- Create: `app/src/test/java/com/spektrashoot/app/FilmRollModePolicyTest.kt` — pure policy test for mode persistence keys, preset→capacity mapping, SingleShot-isolation invariant.

**Steps:** failing test → RED → implement → GREEN → full JVM + Lint → commit.

## Slice T3 (P0-03): Roll Frame → Darkroom

**Files:**
- Create: `app/src/main/java/com/spektrashoot/app/library/FrameToDarkroom.kt` — pure mapping `fun frameToPhotoResult(entity: PhotoEntity): FrameOpenResult?` (validates durable original/processed path existence, parses `recipeSnapshotJson` via `FilmRecipe.fromJsonString` with `defaultFor` fallback, builds `PhotoResult`), plus `fun recipeForFrame(entity): FilmRecipe`.
- Create: `app/src/test/java/com/spektrashoot/app/FrameToDarkroomTest.kt` — path validation, recipe snapshot parse, missing-file → null, processed-preferred.
- Modify: `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt` — `fun openFrameForEditing(photo: PhotoEntity): Boolean` loads via FrameToDarkroom, sets `resultPhoto` + `currentRecipe` from snapshot + `editingFrameId` marker; `savePhotoToGallery` on a frame writes the developed image back via `FilmRollRepository.commitDevelopedFrame(rollId, frameNumber, processedUri, "developed")` (existing `withTransaction` path) so reopening continues editing.
- Modify: `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt` — replace `onOpenFrame` TODO with `viewModel.openFrameForEditing(photo)` → navigate to Darkroom when true, else honest error.
- Verify ContactSheetRepository already uses real roll photos (no fake frames).

**Steps:** failing test → RED → implement → GREEN → full JVM + Lint → commit.

## Slices T4–T6 (P1-01/02/03 + DIAG-11): focus, zoom, EV/aspect, diagnostics events

Each: focused JVM test for the pure policy/mapping part → real CameraManager/Compose wiring → full JVM/Lint → commit. Selective upstream ports recorded in `R9_UPSTREAM_LEDGER.md` (GrapheneOS/ImageSaver durability, jetpack-camera-app FocusMetering/ZoomController, camera-samples EV/Zoom). Device-only capability honest DEVICE_PENDING.

## Gate (R9.1-GATE)

- [ ] `./gradlew :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon` → all green, record test count.
- [ ] `./gradlew :app:clean` (separate) then `./gradlew :app:assembleDebug --no-daemon` → fresh APK.
- [ ] Copy to `dist/SpektraShot-R9.1-alpha-debug.apk`; compute SHA-256 + size; write manifest with Git SHA / CI URL / features / DEVICE_PENDING / unsupported items.
- [ ] Push branch → open PR → CI GREEN (12 steps) → merge → verify main tree == PR tree → update RUN_STATE → checkpoint reply.

---

## Notes / Rulings (executing-plans "Rulings, not stalls")

- **Ruling:** P0-02 first — because P0-01/P0-03 all persist/read originals; fixing durability first prevents the other two from cementing cache paths. Cost if wrong: rework of two call sites (small).
- **Ruling:** Reuse existing `commitDevelopedFrame` (proven `withTransaction`) for P0-03 save-back instead of new DAO — one less Room change. Cost if wrong: none (already atomic).
- **Ruling:** Pure-Kotlin policies (DurableAssetStore, FrameToDarkroom, mode/preset/EV/zoom policies) get JVM tests; Android camera capability plumbing is compile+Lint gated only (can't unit-test CameraX Futures without Robolectric, out of scope). Cost if wrong: device-only bugs surface in DEVICE_PENDING.
- **Ruling:** Upstream survey delegated to ONE read-only subagent (dispatching-parallel-agents, independent task) while Coordinator investigates P0 source locally — no shared-file conflict.

## Superseded

The previous `R9 Fast Engineering` plan (R9-00/01/10/11/20/12/30/70) is COMPLETE and merged through PR #11 (main `31b6c2b3d`). Its checkpoints remain in `CHANGELOG.md` / `R8_FINAL_REPORT.md` / git history. This plan replaces it for the R9.1–R9.3 mission (`MISSION=SPEKTRASHOT_R9_FULL_COMPLETION`).
