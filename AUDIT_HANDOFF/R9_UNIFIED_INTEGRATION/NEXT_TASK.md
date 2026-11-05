# NEXT_TASK — R9 mainline + R9.4 (TERMINAL HANDOFF, supersedes all earlier plans)

> STATUS (2026-11-06 00:05 (+08:00)): `MISSION=SPEKTRASHOT_R9_MAINLINE_AND_R94` core objective DELIVERED.
> ChatGPT's two PR #16 blockers (P0-01 filename collision, P1-02 persistent-root
> validation) FIXED; PR #16/#17/#18 all merged into `main` as real 2-parent merges;
> **final main = `7c63a835affe2935c02d2949fd724951c6b5c2e0`**, final main CI `42059118582` SUCCESS.
> R9.4-A1 (build identity), A2 (identity display), B (bound-camera honesty) are
> on main with CI green. K-01/K-02 RESOLVED. K-03 workflow scope remains
> BLOCKED_BY_PERMISSION and is NON-BLOCKING. Device work is DEVICE_PENDING.

## 1. Mainline chain (all verified via GitHub API, no force push)
| Step | Merge commit | Parents | CI |
| --- | --- | --- | --- |
| original main | `31b6c2b3d9e89ae7d0420dfba5f431768639f744` | - | (R7/R8 baseline) |
| PR #16 R9.1-R9.3 + LUNA + P0/P1 fixes | `2f5bda61e6e743d6e92dbe045a0091aeae0f8064` | 31b6c2b3d9e8 + e433dde | 42042063225 (PR) / 42043681340 (main) SUCCESS |
| PR #17 R9.4-A1/A2 | `c05359c671b6041f2237c8b7042c0b2c6218b7c6` | 2f5bda6 + 751e8fb | 42051957361 (PR) / 42053807811 (main) SUCCESS |
| PR #18 R9.4-B | `7c63a835affe2935c02d2949fd724951c6b5c2e0` | c05359c + cf64732 | 42058051349 (PR) / **42059118582 (main) SUCCESS** |

PR states: #12 OPEN/draft (LUNA technical source, NOT merged); #13/#14/#15
auto-closed as merged via #16; #16/#17/#18 closed merged. Integration comments posted.

## 2. For the independent auditor (ChatGPT) — final verification
```sh
git fetch origin
git log --oneline --first-parent origin/main -8
git show --stat 7c63a835affe2935c02d2949fd724951c6b5c2e0            # 2 parents c05359c671b6 + cf6473262943
git diff 31b6c2b3d9e8..origin/main --stat
```
Questions worth asking:
1. P0-01: does `Files.move()` (no REPLACE_EXISTING / no ATOMIC_MOVE) + the pre-move
   `target.exists()` re-check + `alternateName()` truly guarantee "never overwrite"
   under 8-thread concurrent capture? (11 collision + 8 helper tests, full gate 332.)
2. P1-02: does `isUnderPersistentRoot()` reject `externalCacheDir`/prefix-sibling
   temp roots while allowing the two legitimate roots, preserving
   `DurableSaveResult.Success/Failure` + `canCommit()`?
3. R9.4-B: is the Camera ID shown in diagnostics the one read back from the bound
   `Camera` (Camera2CameraInfo), and is a fallback never shown as VERIFIED / never
   left showing the stale requested lens name? (11 tests, lint opt-in handled.)
4. Did any R9.3 feature (HighRes / MaxResolution DNG / Ultra HDR gate) regress?
5. Are the two pre-existing uncommitted local files still preserved and uncommitted?

## 3. Exact next action for the owner / next agent
The mainline objective is complete. Remaining work is the R9.4 DAG (each slice:
Inspect -> TDD RED -> GREEN -> full gate -> commit -> PR -> CI GREEN -> merge):
- **R9.4-B (cont.)** AF/AE/Zoom *observed* state (FocusMeteringResult / ZoomState /
  ExposureState already probed in CameraControlPolicy; surface measured values in
  diagnostics, do NOT fabricate). Preserve MAX-RES / Ultra HDR gates.
- **R9.4-C** Film Roll orphan/partial-frame reconciliation after process death.
- **R9.4-D** measured Native performance instrumentation (cold/warm/reprint/full
  export; no fabricated percentages; DEVICE_PENDING until X200 Pro).
- **R9.4-E** Compose/ViewModel 收束 only where touched; no big rewrite.
- **R9.4-F** capability-gated computational imaging (multi-frame NR / HDR / SR),
  never blocking normal capture.

**Device acceptance (DEVICE_PENDING)**: install the versioned R9.4 APK on
X200 Pro / MIAD01, run `docs/R9_3_ALPHA_ACCEPTANCE.md` section 7 adb scripts
(parse real applicationId, never hardcode), export both diagnostic JSON reports.
Do NOT uninstall an existing app on a signature mismatch — back up first.

**K-03 workflow (BLOCKED_BY_PERMISSION)**: `.github/workflows/ci.yml` lacks the
`compileDebugAndroidTestKotlin` step. Edit it via GitHub web UI using
`integration/ci_androidtest_step.patch` (steps: `integration/CI_ANDROIDTEST_STEP_README.md`),
OR supply a `workflow`-scoped PAT (`gho_` token has `gist, read:org, repo` only).
Non-blocking; androidTest COMPILES locally but is RUN_PENDING on device.

## 4. Hard rules carried forward (AGENTS.md)
- No fabrication: CODE_DONE != usable; DEVICE_PENDING / NOT_RUN / BLOCKED markers.
- No fabricated perf numbers. No rewrite for architecture beauty (keep R7 assets:
  Persistent SpectralSession, spk_reprint, PhotoResult.sourceKey,
  RenderBackendPolicy, FAST fallback).
- Film Roll / Contact Sheet / UI must NOT touch JNI global result slot;
  RenderCoordinator sole scheduler; film edge/date/border = Output Composition;
  never JPEG-as-RAW; originals in MediaStore/getExternalFilesDir NOT cacheDir.
- Single-writer: app/build.gradle.kts, gradle/libs.versions.toml, MainActivity.kt,
  Room schema, cpp/. No force push. Never commit token/keystore/photos/ci.yml/建制報告.
- Verification gate `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  :app:compileDebugAndroidTestKotlin --no-daemon` -> BUILD SUCCESSFUL + 0 failures +
  Lint 0 errors. Update RUN_STATE.json + this file per slice.

## 5. Environment (cross-machine recovery)
Repo: https://github.com/juhjuhx/spektrashot-android (PRIVATE). JDK 17, Android SDK
(platform/build-tools/NDK/CMake via SDK Manager), Gradle Wrapper. Build:
`export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"; export ANDROID_HOME="/c/Users/USER/AppData/Local/Android/Sdk";
export ANDROID_SDK_ROOT="$ANDROID_HOME"; ./gradlew :app:assembleDebug --no-daemon`.
Token at `/d/666/.spektrashot/gh_token` (repo-external). Native python3 needs
`D:/666/...` (NOT MSYS `/d/...`). `git commit -F <file>` (avoid backtick -m).
Read `docs/START_HERE.md`, `AGENTS.md`, `.agent-state/R9_RUN_STATE.json`, this file.

## 6. Backlog
- INT-05 contract decision (short Git SHA in diagnostics — partly addressed by
  BuildIdentityPolicy.gitShaShort); evaluate the 9 unevaluated Luna test files
  against the 332-test mainline suite.
- RAW+JPEG HAL path; measured VMA/libyuv evaluation; Skins (presentation only).
