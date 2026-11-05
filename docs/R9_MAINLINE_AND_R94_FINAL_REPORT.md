# R9 Mainline + R9.4 — Final Engineering Report

MISSION=SPEKTRASHOT_R9_MAINLINE_AND_R94
Generated=2026-11-06 00:05 (+08:00)
Repo=https://github.com/juhjuhx/spektrashot-android (PRIVATE)

## §10 Status block (only verified values)

MISSION=SPEKTRASHOT_R9_MAINLINE_AND_R94
PROJECT_ID=SPEKTRASHOT_ANDROID_R9
ORIGINAL_MAIN_SHA=31b6c2b3d9e89ae7d0420dfba5f431768639f744
FINAL_MAIN_SHA=7c63a835affe2935c02d2949fd724951c6b5c2e0
INTEGRATION_MERGE_SHA=2f5bda61e6e743d6e92dbe045a0091aeae0f8064
R94_A1_A2_MERGE_SHA=c05359c671b6041f2237c8b7042c0b2c6218b7c6
R94_B_MERGE_SHA=7c63a835affe2935c02d2949fd724951c6b5c2e0
WORK_BRANCH=docs/r9-4-final-handoff (handoff docs); product on main
CI_RUN=https://github.com/juhjuhx/spektrashot-android/actions/runs/42059118582
CI_CONCLUSION=completed success (12/12 build steps + post steps)
CHATGPT_P0_01_FILENAME_COLLISION=FIXED (commit e433dde; 11 collision + 8 helper tests)
CHATGPT_P1_02_PERSISTENT_ROOT=FIXED (commit e433dde; isUnderPersistentRoot)
PR12_LUNA_SOURCE=OPEN_DRAFT_NOT_MERGED
PR13_PR14_PR15=CLOSED_MERGED_VIA_PR16
PR16=CLOSED_MERGED (2f5bda61e6e743d6e92dbe045a0091aeae0f8064)
PR17=CLOSED_MERGED (c05359c671b6041f2237c8b7042c0b2c6218b7c6)
PR18=CLOSED_MERGED (7c63a835affe2935c02d2949fd724951c6b5c2e0)
VERSION_CODE=14
VERSION_NAME=R9.4.0-alpha
DEBUG_APPLICATION_ID=com.spektrashoot.app.debug (aapt2-verified)
JVM_TESTS=332/0/0/0 (34 classes)
LINT=0 errors (86 Warning / 3 Hint)
NATIVE_BUILD=PASS (arm64-v8a, 4 .so incl libspektrafilm_engine.so)
ANDROID_TEST_COMPILE=PASS
ANDROID_TEST_RUN=RUN_PENDING (no device)
APK_VERSION=R9.4.0-alpha (code 14)
APK_PATH=dist/SpektraShot-R9.4-B-debug.apk
APK_SIZE_BYTES=85309827
APK_SHA256_LOCAL=779bb8bd684849fe2b3019f2c89b13cc404f5068f5d62462f150ecbdf0defaa8
APK_SHA256_FINAL_MAIN_RUNNER=a397004c06facba36ff551b561b3fccc25ef3704811ec5ece838619cd7456935
DEVICE_X200_PRO=DEVICE_PENDING
DEVICE_MIAD01=DEVICE_PENDING
P0_BLOCKERS=NONE (K-01/K-02 RESOLVED; P0-01 FIXED)
P1_BLOCKERS=WORKFLOW_SCOPE (K-03, BLOCKED_BY_PERMISSION, non-blocking); DEVICE_PENDING; ANDROID_TEST_RUN_PENDING
NEXT_R9_TASK=R9.4 DAG: B AF/AE/Zoom observed-state; C orphan/partial reconciliation; D measured Native perf; E Compose 收束; F capability-gated imaging
AUDIT_HANDOFF_PATH=AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/
ACTUAL_SKILLS_USED=using-superpowers, writing-plans, executing-plans, test-driven-development, verification-before-completion
UNAVAILABLE_SKILLS=code-review-excellence, performance-optimization (ChatGPT = independent reviewer)
CURRENT_BLOCKERS=K-03 workflow scope; device DEVICE_PENDING; androidTest RUN_PENDING
NEXT_EXACT_ACTION=Continue R9.4 DAG via TDD + full gate + PR + CI GREEN + merge; device acceptance on X200 Pro / MIAD01; K-03 via GitHub web UI or workflow-scoped PAT.

## 1. What was delivered

Starting from ChatGPT's CONDITIONAL APPROVAL of PR #16 (two blockers), this mission:
1. **Fixed P0-01 (durable asset filename collision)** with TDD: `CaptureAssetPolicy.alternateName()`
   + `MAX_NAME_ATTEMPTS` name reallocation, `DurableAssetStore` publish via plain
   `Files.move()` (no REPLACE_EXISTING / no ATOMIC_MOVE) with a pre-move `target.exists()`
   re-check inside a `publishLock`. RED 9/11 -> helper compile RED -> GREEN 48/48.
   Real lesson recorded: `ATOMIC_MOVE` overwrites on some platforms, so it was dropped.
2. **Fixed P1-02 (persistent storage location identification)**: `isUnderPersistentRoot()`
   replaces the naive "anything not under cacheDir is durable" gate; `externalCacheDir`
   and prefix-sibling temp roots are rejected, only the two legitimate roots pass through.
   `DurableSaveResult.Success/Failure` + `canCommit()` preserved.
3. **Merged PR #16 directly to main** (not sequential #13->#14->#15), real 2-parent merge
   `2f5bda6`; tidy comments on #12-#15; #12 kept as LUNA technical source.
4. **Bumped version 14 / R9.4.0-alpha** and delivered the R9.4 DAG's first three slices:
   - A1 `BuildIdentityPolicy` + `BuildConfig.GIT_SHA` (real .git/HEAD, honest UNKNOWN).
   - A2 `BuildIdentityDisplay` in diagnostics UI (App version / Build SHA / applicationId).
   - B `BoundCameraDisplay` — read the ACTUAL bound Camera ID back via Camera2CameraInfo;
     a fallback is never shown as VERIFIED and never leaves a stale lens name; the
     Camera2 interop lint opt-in is handled with @OptIn + @SuppressLint.
   Each: TDD RED -> GREEN -> full gate -> commit -> PR -> CI GREEN -> merge to main.

## 2. Verification evidence (fresh)

- Full gate `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace` -> BUILD SUCCESSFUL
  2m29s (final R9.4-B), 332 tests / 0 failures, Lint 0 errors, 4 native .so.
- Six CI runs all `completed success`: 42042063225 (#16), 42043681340 (main),
  42051957361 (#17), 42053807811 (main), 42058051349 (#18), **42059118582 (final main)**.
- Final main merge `7c63a83` verified: 2 parents (c05359c + cf64732), PR #18 merged=true,
  remote main ref = `7c63a83`. No force push, no squash, no direct main commits.

## 3. Honest limitations (AGENTS.md §2)

- `DEVICE_PENDING`: no X200 Pro / MIAD01 attached. No HAL evidence for MAXIMUM_RESOLUTION,
  Ultra HDR gain maps, or real camera binding behavior on hardware. All capability gates
  fail closed / downgrade honestly.
- `RUN_PENDING`: `compileDebugAndroidTestKotlin` PASSES (compiles) but instrumentation
  tests were never executed on a device/emulator.
- `BLOCKED_BY_PERMISSION` (K-03): the `gho_` OAuth token lacks `workflow` scope;
  `.github/workflows/ci.yml` was NOT pushed. The `compileDebugAndroidTestKotlin` CI step
  exists only as a local YAML + patch (`integration/ci_androidtest_step.yml|.patch`).
- Two pre-existing local uncommitted files preserved and NOT committed:
  ` M .github/workflows/ci.yml`, `?? SPEKTRASHOT_R8_建制報告.md`.
- Runner APK SHA differs from local APK SHA (different build host/signing) — reported
  separately, never conflated.

## 4. Cross-machine handoff
Read `docs/START_HERE.md`, `AGENTS.md`, `.agent-state/R9_RUN_STATE.json`, and
`AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/NEXT_TASK.md`. The 10-file audit package
(README, BASELINE_MANIFEST, BRANCH_RELATIONSHIP, LUNA_DELTA_LEDGER,
INTEGRATION_DECISIONS, CHANGED_FILES, BUILD_TEST_RESULTS, DEVICE_TEST_STATUS,
KNOWN_ISSUES, NEXT_TASK) is in-repo and CI-traceable.

## 5. Next version backlog
See NEXT_TASK.md sections 3 and 6. R9.4-B (continued) through R9.4-F, device acceptance,
and the K-03 workflow step. No server/login/cloud dependency (local-first preserved).
