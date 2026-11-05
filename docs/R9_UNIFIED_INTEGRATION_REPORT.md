# R9 UNIFIED INTEGRATION — FINAL REPORT (§15 FORMAT)

Generated: 2026-11-05T20:51:00+08:00 (+08:00). Single writer: DSH / HY4 free.
All values below correspond to real code, a real build, or a real CI run.
Anything not yet verified is marked `PENDING` / `BLOCKED_BY_PERMISSION` /
`DEVICE_PENDING` / `RUN_PENDING` — never silently omitted.

---

## Status block

```
MISSION=SPEKTRASHOT_R9_UNIFIED_INTEGRATION
PROJECT_ID=SPEKTRASHOT_ANDROID_R9 (RESOLVED by human; X200 directive retracted for this session)

SOURCE_MAIN_SHA=31b6c2b3d9e89ae7d0420dfba5f431768639f744 (unchanged)
SOURCE_PR12_SHA=8ebeb946c2712ba785862b576a01bdf16ab294ef (Luna draft, selective source ONLY, NOT merged)
SOURCE_PR15_SHA=18f5628b8b9a93cffe49a66319fe9cb16d49eb2e (live head; directive stale baseline 71320ac corrected)
INTEGRATION_BRANCH=integration/r9-unified-owner-handover-20261105
INTEGRATION_CODE_COMMIT=0d2d180fc9f9e03a9e1a709a58b277badebdd16e
INTEGRATION_HANDOFF_COMMIT=SEE_GIT_LOG (self-referential SHA not hardcoded, m08000 §14)
DRAFT_PR=https://github.com/juhjuhx/spektrashot-android/pull/16
CI_RUN=42028971227 SUCCESS (code head 0d2d180) + 42031926354 SUCCESS (final head 99fbe2f)
CI_STATUS=completed success (both runs; job 127250220881 / 127260283254, 16/16 steps each)

LUNA_UNIQUE_FEATURES_FOUND=21  SHARED_PATHS=17  MAINLINE_UNIQUE=44
SELECTIVELY_PORTED=2 (INT-01, INT-03)
ALREADY_IMPLEMENTED=1 (INT-04)
MAINLINE_SUPERSEDES=2 (INT-02, INT-06)
DEFERRED=1 (INT-05; BuildShaPolicy + 9 Luna test files unevaluated)

INT-01_DURABLE_STORE=DONE (temp-file + fsync + SHA-256 re-read + source-length recheck + atomic rename + filesDir fallback; 9 fault tests)
INT-03_RGB_TONE_CURVES=DONE (Master/R/G/B in PostPrintTone; NO SCHEMA_VERSION bump; NO second processor; 10 fixed-vector tests; UI channel selector)
INT-02_FILM_ROLL_TRANSACTION=MAINLINE_SUPERSEDES (no port)
INT-04_CONTACT_SHEET=ALREADY_IMPLEMENTED (no port)
INT-05_DIAGNOSTICS=DEFERRED
INT-06_CAMERA_PARITY=MAINLINE_SUPERSEDES (R9.3 policies preserved)

R9_3_FEATURES_PRESERVED=HighResCapabilityPolicy, MaxResolutionCapturePolicy, OutputFormatPolicy, SENSOR_PIXEL_MODE verification, DngCaptureSession RAW_SENSOR hard check, CameraX 1.6.2 Ultra HDR

JVM_TESTS=281 PASS (30 classes; 0 failures / 0 errors / 0 skipped; +19 new)
TDD_RED=CONFIRMED (missing production API)  TDD_GREEN=CONFIRMED
LINT=0 errors (86 Warning / 3 Hint)
COMPILE_DEBUG_KOTLIN=PASS
COMPILE_DEBUG_ANDROID_TEST_KOTLIN=PASS (compiles; NOT executed)
NATIVE_CMAKE_BUILD=PASS (arm64-v8a; 4 .so incl. libspektrafilm_engine.so)
ASSEMBLE_DEBUG=PASS
ANDROID_TEST_RUN=RUN_PENDING

APK_VERSION=R9.3.0-alpha (versionCode 13; additive integration, no bump)
APK_PATH=dist/SpektraShot-R9-Integrated-debug.apk (gitignored; LOCAL artifact)
APK_SIZE_BYTES=85273623
APK_SHA256=8792cdfb4851e2f18f13749aeb3651ff029257ca9a499169af3c3bc5bc7d4295
RUNNER_APK_SHA256_CODE=0d22fbe74bd0e385a662330a8f6c456e42dea4309a3e7d8cf7cb47c3f74a9a0a (run 42028971227)
RUNNER_APK_SHA256_FINAL=75c8e7005fa74eb3799cb3ef03ce2f8de9ff8d3d36e515aa533152a5c03b4cd0 (run 42031926354)
RUNNER_APK_SHA256=two distinct CI builds, never conflated with local 8792cdfb4851e2f18f13749aeb3651ff029257ca9a499169af3c3bc5bc7d4295

CI_ANDROIDTEST_STEP=BLOCKED_BY_PERMISSION (local integration/ci_androidtest_step.yml + .patch provided; remote ci.yml unchanged)
GATES=projectIdentity RESOLVED / NO_MORE_WRITES RESOLVED / workflowScope KEPT BLOCKED_BY_PERMISSION

DEVICE_X200_PRO=DEVICE_PENDING  DEVICE_MIAD01=DEVICE_PENDING
PARALLEL_PRS=#12(draft)/#13/#14/#15 all OPEN; no unilateral merge; no force push

AUDIT_HANDOFF_PATH=AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/ (in-repo, 10 files, EXECUTED status)
NEXT_EXACT_ACTION=Owner + ChatGPT independent audit; choose authoritative R9.1 branch; resolve K-03 via GitHub web-UI workflow edit or workflow-scoped PAT; X200 Pro / MIAD01 device acceptance; merge R9.1→R9.2→R9.3→this integration.
```

---

## 1. What was delivered

Selective, behavior-verified integration of the parallel Luna draft PR #12 into the
mainline R9.3 tree, with **no merge** of PR #12. Two real functional gaps were closed:

- **INT-01** — durable original-asset storage hardened to survive interrupted writes:
  temp-file + `fsync` + SHA-256 verification + atomic publish + internal-storage fallback.
- **INT-03** — independent Master / R / G / B tone curves with a Darkroom channel
  selector, sharing one pure pixel function between preview and whole-roll export.

Everything else was classified and deliberately **not** ported (see
`AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/INTEGRATION_DECISIONS.md` for rationale).

## 2. Why this is not "just a report"

- Real Kotlin source changed in 4 production files + 2 new test files (19 new JVM tests).
- Real Gradle build ran the full AGENTS.md §5 gate: `BUILD SUCCESSFUL in 2m 40s`.
- A real Debug APK was produced (85,273,623 B) with 4 native libraries.
- A real DRAFT PR (#16) with two real CI runs: `42028971227` (code head) and `42031926354` (final head) — both **completed success**, 16/16 steps each.
- All prior PRs and main are untouched; no force push, no merge, no fabricated status.

## 3. Verification evidence

| Check | Command / source | Result |
| --- | --- | --- |
| TDD RED | focused `:app:testDebugUnitTest` | correct failure (missing API) |
| TDD GREEN | focused `:app:testDebugUnitTest` | 19/19 PASS |
| Full gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace` | BUILD SUCCESSFUL 2m40s |
| JVM | `app/build/test-results/testDebugUnitTest/*.xml` | 281 / 0 / 0 / 0 (30 classes) |
| Lint | `app/build/reports/lint-results-debug.xml` | 0 Error / 0 Fatal |
| Native | CMake arm64-v8a | 4 `.so` in APK |
| CI (code head) | GitHub Actions run `42028971227` | SUCCESS (job `127250220881`, 16/16) |
| CI (final head) | GitHub Actions run `42031926354` | SUCCESS (job `127260283254`, 16/16) |

## 4. Known blockers (unchanged / newly recorded)

- `BLOCKED_BY_PERMISSION` — `gho_` OAuth token lacks `workflow` scope; remote
  `.github/workflows/ci.yml` cannot be edited via API. Human chose to keep it blocked.
  Local YAML + patch + exact web-UI steps are in `integration/`.
- `DEVICE_PENDING` — no X200 Pro / MIAD01 hardware validation.
- `RUN_PENDING` — instrumentation tests compile but were never executed.
- `PARALLEL_WORK` — PR #12–#15 all OPEN; owner/ChatGPT must choose the authoritative
  R9.1 branch. No unilateral decision was made here.
- `INT-05 DEFERRED` — one event protocol only; `BuildShaPolicy` and 9 Luna test files
  need a separate contract decision.

## 5. Independent audit entry point

`AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/` — 10 files: README, BASELINE_MANIFEST,
BRANCH_RELATIONSHIP, LUNA_DELTA_LEDGER, INTEGRATION_DECISIONS, CHANGED_FILES,
BUILD_TEST_RESULTS, DEVICE_TEST_STATUS, KNOWN_ISSUES, NEXT_TASK.

ChatGPT should diff `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e..0d2d180fc9f9e03a9e1a709a58b277badebdd16e` (code) and review the full handoff package.
Specific audit questions are listed in `NEXT_TASK.md`.

## 6. Next backlog (R9.4 / later)

- Resolve K-03 (workflow edit via web UI or `workflow`-scoped PAT).
- Owner chooses authoritative R9.1 branch (PR #12 vs #13), then merges
  R9.1 → R9.2 → R9.3 → this integration.
- Device acceptance on X200 Pro / MIAD01 (`docs/R9_3_ALPHA_ACCEPTANCE.md` §7).
- INT-05 contract decision; multi-frame NR / HDR bracketing / SR (capability-gated,
  never blocking normal capture); RAW+JPEG HAL; measured VMA/libyuv evaluation.
- Real-process-death durability test for INT-01 on a device.
