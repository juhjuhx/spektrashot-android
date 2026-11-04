# SpektraShot R9 Fast Engineering Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (inline, FAST lane) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Only 2–4 skills per task; deep review belongs to ChatGPT after GitHub delivery.

**Goal:** Deliver R9 as short, dependency-ordered, user-visible vertical slices starting from verified R8 main `92591c43aae5`, keeping CI green — no R8 re-audit, no full rewrite.

**Architecture:** Keep the R8 layering; add high-cohesion, low-coupling modules at real seams. Platform-neutral models (no `Context`, no Android classes) stay JVM-testable; Android collection stays in adapters. Single source of truth, one-way flow, no second native engine.

**Tech Stack:** Kotlin 2.3.0, Compose M3, CameraX 1.4.0 + Camera2, Room 2.8.5/KAPT, WorkManager 2.10.1, org.json (platform + `testImplementation("org.json:json:20240303")`), JUnit4.

---

## Dependency DAG

| Task | Intent | Depends on | Owner (single writer) | Acceptance |
| --- | --- | --- | --- | --- |
| R9-00 | Skill route, reconcile main, preserve local mods, branch | — | Coordinator | branch `feat/r9-device-diagnostics` from `92591c43` |
| R9-01 | This plan + seed `R9_RUN_STATE.json` | R9-00 | Coordinator | 2 files exist, JSON valid |
| **R9-10** | **Typed `DeviceCapabilityReport` + advertised-vs-observed + secret mask + schema test** | R9-01 | Coordinator | JVM test RED→GREEN |
| **R9-11** | **Wire report into `DeviceDiagnostics.collect()` + Copy-to-clipboard action** | R9-10 | Coordinator | App path builds; Copy + Share both work |
| R9-70 | Focused check → commit → push → PR → CI green | R9-11 | Coordinator | CI SUCCESS, PR merged |
| R9-12 | Instrumented/emulator E2E scaffold (create roll → capture → persist → develop → contact sheet) | R9-02 | Android Test | androidTest compiles (`RUN_PENDING` w/o device) |
| R9-20 | CameraX >=1.6 stable eval on isolated branch + real lens routing | R9-02 | Camera | CI + lens metadata, fallback kept |
| R9-30 | Opt-in perf trace + bounded thumbnail/batch memory | R9-02 | Native/UI | trace JSON, no fabricated % |
| R9-40 | Feature-state modularity + responsive UI | R9-10 + R9-20 | UI | user journey preserved |
| R9-50 | GrainScale / recipe I/O / local edits / portable ports | R9 core | by scope | working slice / ADR |
| R9-60 | PR/CI/APK/handoff per milestone | milestone | Coordinator | CI URL + SHA-256 |

**WIP <= 2.** Shared files (`build.gradle.kts`, Room schema, JNI, `MainActivity.kt`, `RUN_STATE`) single-owner. Bare `feat/*` push does not trigger CI (ci.yml only `push:[main]` / `pull_request:[main]`) → open PR.

---

## Task 1 (R9-10 + R9-11): Device Capability Report & Diagnostics (CURRENT BATCH)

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
