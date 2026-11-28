# Changelog

## V19 Native Concurrency, Camera E2E & Release Acceptance (2026-11-17, `418b351`)

V19 did not add features. It made the gate honest and the artifacts self-describing, and in doing so found four more defects in the build and the script rather than in the app.

- **V19-01 EngineDoubleClose root cause**: the failing assertion required the opener thread to win a 20 ms race (`Thread.sleep(20)` then `assertTrue(opened>=1)`). Forcing `sleep(0)` produced `opened=0 refused=12` with **no** SIGSEGV/SIGABRT/Scudo/FORTIFY in logcat — the criterion was testing the scheduler, not native lifetime. Rewritten with CountDownLatch handshakes; 5/5 consecutive green, full class 9/9. Mutation evidence: removing the native deferral in `engineBeginClose` still makes the suite abort with `FORTIFY: pthread_mutex_lock called on a destroyed mutex` + SIGABRT, so the test still catches the real defect.
- **V19-02 Emulator camera recovery**: `spektra_r95_test.avd/config.ini` had `hw.camera.front = none` and `hw.gpu.enabled = no`. Relaunched with `-camera-back emulated -camera-front emulated -gpu swiftshader_indirect`; `dumpsys media.camera` now reports 2 devices. `ManualCameraWiringInstrumentedTest` went from 5 skipped to 5 passed.
- **V19-03 Camera E2E**: real app run — capture → `RENDER_SUCCEEDED (FAST, 10ms)` → darkroom → export `928x696` → `SAVE_SUCCEEDED`. Exported JPEG pulled and byte-verified (SOI/EOI, decodes 464x696, sha256 `e1d227b7…`). Film roll `roll_1794905768599` created and its DB row verified.
- **V19-04 Instrumentation counting**: Gradle printed "Finished 142 tests"; the JUnit XML contains 135 testcases across 22 classes (128 passed, 0 failed, 7 skipped). The XML is authoritative and the discrepancy is recorded, not smoothed.
- **V19-05 Local CI negative-path acceptance**: added `scripts/ci-local-negative-test.sh` with 9 injected-failure cases plus a must-pass control. It found four more gate defects: an absent native library left the receipt able to read ALL GATES PASSED; `process_apk` hardcoded `overall="PASS"` regardless of signature; `set -e` aborted the script on a rejected signature before any receipt was written; and the injection seams were not exported, so `bash -c` gates died on `unbound variable`. Meta-lesson recorded: a negative test that only asserts non-zero exit can pass for unrelated breakage, so each case now also greps for the expected reason.
- **V19-06a APK source provenance**: `BuildConfig.GIT_SHA` was **empty in both APKs**. Root cause is the linked-worktree ref layout — the worktree gitdir's `HEAD` says `ref: refs/heads/<branch>` but the ref lives in the **commondir**. Same defect V17-01 fixed in `GitHeadReader`; `app/build.gradle.kts` had its own copy. Split into `resolveGitDir` / `resolveRefsDir` / `readRefSha` with packed-refs fallback. New `BuildConfigGitShaTest` asserts a resolved 40-hex SHA (deliberately not equality with current HEAD, which would recreate the V18-FIX-01 time bomb).
- **V19-06b Release signing**: `assembleRelease` emitted `app-release-unsigned.apk`, which cannot be installed (`apksigner verify` → `Missing META-INF/MANIFEST.MF`). The documented debug-keystore signing had always been done by hand outside Gradle, so a clean checkout could never reproduce the artifact the docs described. Release now uses the debug signing config — no release keystore, no secrets, identity unchanged.
- **V19-07 Filesystem-clock flake**: `PublishOwnershipPolicyTest.realFileIdentityChangesWhenFileIsReplaced` recreated a file within one timestamp tick. Measured here: `fileKey()` null in 20/20 samples, NTFS creationTime granularity ≈15 ms, identical FileTime in 2/40 samples. Fixed by sleeping 50 ms (20/20 distinguishable) rather than weakening the assertion. 5/5 green.
- **V19-08 D:/666 consolidation**: 14 worktrees verified, APKs archived as `SpektraShot-R9.8-V19-{debug,release}-418b351.apk`, `APK_MANIFEST.json` updated (V18 pair demoted to historical), `WORKTREE_MANIFEST.json` regenerated from `git worktree list --porcelain`.

**Gate of record**: `.agent-state/artifacts/ci-local/ci-receipt-20261117-185630.json` — sourceSha `552e3a2`, exit 0, all 6 gates PASS, JVM **1068/1068** (0 failed / 0 errors / 0 skipped), native PASS 20,700,752 B 4/4 symbols, debug APK `10ab09a2…` 90,013,993 B, release APK `2ecaff99…` 66,431,349 B, both signature-verified and SHA-matched. `:app:assembleRelease` is bit-reproducible at a fixed HEAD.

Two RED receipts are committed alongside the green one on purpose: `ci-receipt-20261117-181206.json` (exposed the unsigned release APK) and `ci-receipt-20261117-183050.json` (exposed the flake). A receipt set containing only green runs cannot demonstrate that the gate is capable of going red.

## R9.8 Engineering Preview (2026-11-17, feat/r9-8-c4-engineering `1263e0a`)

### V18 Autonomous Release Hardening & Independent Review
- **V18-01 Repair Broken Checkpoint**: Fixed V17_CHECKPOINT.json JSON syntax (missing comma after pushedAt). Validated with python3 -m json.tool.
- **V18-02 Native CI Receipt Integrity**: Fixed ci-local.sh native library path discovery (dynamic CMake build dir hash), NDK llvm-nm usage, correct symbols (spk_engine_create). nativeSummary overall=PASS.
- **V18-03 APK Signature Verification**: Fixed apksigner exit code parsing (0 = verified). Both debug and release APKs show signature_verified=1. Release APK SHA-256: `27aa7106f2f19bb13de07823a295323a20e12279859bc8c691b0570105aab3a0`, 66,475,068 bytes.
- **V18-04 Source and Dependency Provenance**: Auto-generated accurate Build Receipt from Version Catalog/Gradle Resolution (AGP=8.13.2, Kotlin=2.3.0, Room=2.8.5, CameraX=1.6.2, ksp=2.3.0-1.0.29). build-receipt-V18-04.json created.
- **V18-05 Correct Merge Strategy**: MERGE_MATRIX.md updated with actual GitHub PR states. The sequential #21→#30 plan recorded at the time was **later found wrong** (see V18-15) and is retained only as history. Actual structure: main → #31 → #32 → #34, with #33 independent.
- **V18-06 Actual APK Functional Acceptance**: Emulator-5554 API 34: MainActivity launch ~9s, instrumentation 135 tests (134 PASS, 1 FAILURE EngineDoubleClose — ENVIRONMENT_LIMITATION), FilmRollJourney 2/2 PASS, ManualCameraWiring 5 skipped (ENVIRONMENT_LIMITATION).
- **V18-07 D:/666 Physical Consolidation**: 14 worktrees (1 canonical + 13 linked), 10 pre-existing backups SHA-256 verified, WORKTREE_MANIFEST.json + MIGRATION_LEDGER.json created.
- **V18-08 README/Documentation**: Updated README.md, START_HERE.md, BUILDING.md, CHANGELOG.md, ROADMAP.md with machine-generated stats. Separated main merged vs draft vs APK manifest vs source/build commit vs local CI vs instrumentation vs device pending vs CI billing.
- **V18-09 Final Source Freeze and Build**: full `scripts/ci-local.sh` run, ALL GATES PASSED at `1263e0a`.
- **V18-10 OpenCodeReview**: `ocr` v1.13.10 present but no independent LLM endpoint configured (`OCR_LLM_URL`/`OCR_LLM_TOKEN`/`OCR_LLM_MODEL` unset; `ocr review` errors with `resolve LLM endpoint: no valid LLM endpoint configured`). Status recorded as **SELF_REVIEW_ONLY**; no CODE_APPROVED issued.
- **V18-11 Final APK Acceptance**: install + launch + render verified on emulator-5554. Camera path untestable (CameraX: `No available camera can be found. Cams:1 Id:1 Lens:1`). Verdict CONDITIONAL_PASS / DEVICE_PENDING.
- **V18-12 Final Report and Handoff**: seven delivery artifacts under `docs/V18/`; APKs archived to `D:/666/SpectraShot/artifacts/apk/` with `APK_MANIFEST.json`.
- **V18-13 Recovery-First Takeover**: git state, dirty inventory, toolchain and state-file verdicts recorded in `.agent-state/V18_RECOVERY_RECEIPT.json` before any write. No reset/clean/stash was performed on the predecessor's work.
- **V18-14 Local Gate Integrity Hardening** — **seven defects found in `scripts/ci-local.sh` itself**:
  1. `run_gate` could not record a failing gate (`output=$(cmd | tee …)` under `set -euo pipefail` aborted the script before the FAIL branch) → `local rc=0; "$@" 2>&1 | tee … || rc=$?`
  2. Room schema gate used `app/schemas/4.json` + `data["tables"]` (neither exists) and skipped its body when the file was missing → correct DB-qualified path, hard fail on missing version, real column assertions
  3. JVM gate ran `:app:testDebugUnitTest` which Gradle marked UP-TO-DATE → **zero tests executed**; now `:app:cleanTestDebugUnitTest :app:testDebugUnitTest`
  4. `ROOT_DIR` was not exported into `bash -c` gates → they silently evaluated `/app/schemas`
  5. gate ran only `assembleDebug` while the receipt signed a hours-old `app-release.apk` → gate now builds both variants
  6. no cross-check between gate exit codes and published summaries → post-gate consistency check added (native PASS, jvm PASS, both APKs signature_verified=1)
  7. `WorktreeGitHeadTest` hardcoded SHA `adbd4da…` → expectation now derived from `git rev-parse HEAD`; added `worktreeIsLinkedAndUsesCommondir()`
  Net effect: **1067 tests actually execute** (was 0), Room schemas are genuinely asserted, and both APKs are rebuilt in-run.
- **V18-15 Stacked-PR Patch-Parity Audit**: `git cherry HEAD origin/<branch>` against all eight legacy branches yields **0 patch-equivalent commits each** (19/9/2/17/18/19/35/10 unique respectively). They are not merged and must not be merged mechanically. Recorded in `MERGE_MATRIX.md` and `docs/V18/V18_PR_REVIEW_MATRIX.md`.

### V17 Engineering Preview Hardening
- **V17-01 GitHeadReader worktree commondir fix**: Reads \`commondir\` file and resolves parent \`.git\` directory for linked worktrees. GitHeadReaderTest (6 tests) + WorktreeGitHeadTest (1 test) PASS.
- **V17-02 ci-local.sh local CI hardening**: NDK health check, Room schema asset verification (v1-v4 + pageErrors column), JUnit XML parser with JSON output, native symbol verification, APK receipt with SHA-256/signature/size, ci-receipt.json + individual summary files. Reported ALL GATES PASS at the time — **but V18 recovery proved this script could not fail correctly**: it ran zero JVM tests, verified zero Room schemas and signed a stale release APK. Every receipt from this era is invalid evidence.
- **V17-03 APK Release Candidate**: \`assembleRelease\` (debuggable=false), signed with Android debug keystore (INTERNAL_TEST_ONLY). SHA-256: \`27aa7106f2f19bb13de07823a295323a20e12279859bc8c691b0570105aab3a0\`, 66,475,068 bytes. Full Build Receipt with git SHA, deps, NDK, AGP, Kotlin, BuildConfig fields, native symbols.
- **V17-04 APK Acceptance on Emulator**: emulator-5554 (API 36), MainActivity displayed in 5.088s, screenshots captured. CONDITIONAL_PASS — app installs/launches; ManualCameraActivity not in release manifest; system SecurityException warnings are pre-existing camera service issues.
- **V17-05 OpenCodeReview**: PR #34 updated with V17 evidence, ChatGPT CODE APPROVED review requested.

### V16 Engineering Completion & Quality
- **V16-04 build.gradle.kts gitHeadSha() worktree-aware fix**: Supports \`.git\` file with \`gitdir:\` prefix, reads actual \`.git/worktrees\` directory HEAD. GitHeadReader.kt + 6 tests.
- **V16-03 scripts/ci-local.sh local CI gate**: Reproduces full build gate locally.
- **V16-05~V16-08**: Native/JNI/memory regression, Android Instrumentation 142 tests, APK build/install/launch verification on emulator-5554.
- D:/666 consolidation verified (10 SHA-256 backups). README rewritten R9.8.

### V15 Export Memory Admission + C3/C4 Lifecycle
- **V15-P1-01**: RenderCoordinator.renderExport() reads real \`persistentSession\` state (was hardcoded \`false\`) for correct memory admission.
- **V15-P1-02**: ExportSessionPolicyTest budgetAllows logic corrected.
- **V15-P1-03**: Double-decode confirmed sequential (no simultaneous dual-bitmap), no change needed.
- **V15-P2-04**: Native Pool Trim verified — spk_session_release trims only when sessions empty; spk_trim_pool callable anytime with keep_bytes; complementary not redundant.
- **V15-C3-05**: ManualControlLifecycleAcceptanceTest 13 tests; bindCapabilitiesInternal sets UNSUPPORTED for unsupported cameras.

### V14 C3-04d inconclusive-is-not-failure + C3/C4 Integration
- **C3-04c**: ShutterSliderScale logarithmic 1/3-stop mapping (STEPS_PER_STOP=3), fixed linear ns compression defect.
- **C3-04d**: ControlStatus.INCONCLUSIVE added; bindCapabilities preserveVerdict same-camera rebind; JPEG path inconclusive→not FAILED. 15 tests.
- **C3/C4 Integration**: Clean merge \`165c628\`, JVM 1032/1032, APK \`a6da98b5\`.

## R8.0.0 - Full Engineering（2026-11-04，main `09ef5d92`）

從 R7 Functional Alpha 接續：獨立 Code Review → P0 修復 → 跨電腦工程交接 →
Film Roll / Contact Sheet / 畫幅 / RAW-DNG / 多鏡頭 / 自適應 UI 全數交付並合併 main。

- **M0 CI Recovery**：定位 \`kaptDebugKotlin\` 崩潰根因（Room 2.6.1 的
  kotlinx-metadata-jvm 不認 Kotlin 2.3.0 的 @Metadata 2.3.0）→ 升級 Room 2.8.5
  保留 KAPT；修復 39 個 compileDebugKotlin + 3 個 Lint 錯誤；main 恢復可建置。
- **M1 Batch Development 硬化**：修復「預設顯影零成片」資料錯誤、Room
  \`withTransaction\` 原子提交、FAST 回退誠實標記、worker 資源釋放；新增
  \`DevelopmentStatusPolicy\` + 10 JVM tests。
- **M2 Film Roll 開發 UI**：補上使用者可達的「整卷顯影」觸發與進度條
  （先前 WorkManager 管線無 UI 呼叫者）。
- **M3 多鏡頭**：CameraCatalog 主鏡/焦段去重誠實性修復 + ZoomStopRow；6 JVM tests。
- **M4 RAW/DNG**：\`CaptureAssetPolicy\` 修復 cacheDir 資料遺失（P0）、
  RAW 能力閘門 + Camera2 \`DngCreator\` 真實接線、unbind/rebind 不黑畫面、
  \`RawInputModule\` 端序修正、QualityModeChip；線性 RAW ISP / RAW+JPEG 標
  \`DEVICE_PENDING\`。19 JVM tests。
- **M5 Adaptive UI + CameraSkins**：\`AdaptiveLayoutPolicy\` 600dp 並排暗房、
  4 個原創外觀共用單一狀態（不重建相機/引擎）；15 JVM tests。
- **文件收束**：\`PRODUCT_SPEC.md\` / \`ARCHITECTURE.md\` 建立、`START_HERE` /
  \`ROADMAP\` / \`R8_TODO\` / \`AGENTS\` / \`BUILDING\` / \`ADR\` 更新、過期文件移入
  \`docs/archive/\`。
- **驗證**：74 JVM tests / 0 failures、Lint 0 errors、Native CMake arm64-v8a、
  \`assembleDebug\` 全綠；PR #2-#6 與 main push CI 全數 SUCCESS。
- 詳見 \`docs/R8_FINAL_REPORT.md\`（MISSION 格式最終狀態）。

## R6 (in progress)
- GitHub private repo consolidation (juhjuhx/spektrashot-android)
- CI pipeline: Gradle JVM tests, Android Lint, Native CMake build, assembleDebug, APK artifact, SHA-256
- R5 changes committed and pushed to GitHub

## R5
- SpektraLab C++/Vulkan spectral film engine integration
- Material 3 darkroom UI
- Film stock & paper catalogue
- Render validation harness

## R4
- CameraX preview and JPEG capture
- Material 3 camera interface
- ColorMatrix fast preview

## R3
- Device diagnostics JSON export
- OEM camera intent mode

## R2
- Camera2 preview and capture
- Film preset system
- MediaStore save
