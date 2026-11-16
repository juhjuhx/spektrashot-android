# Changelog

## R9.8 Engineering Preview (2026-11-16, feat/r9-8-c4-engineering `b7ed2aa`)

### V17 Engineering Preview Hardening
- **V17-01 GitHeadReader worktree commondir fix**: Reads \`commondir\` file and resolves parent \`.git\` directory for linked worktrees. GitHeadReaderTest (6 tests) + WorktreeGitHeadTest (1 test) PASS.
- **V17-02 ci-local.sh local CI hardening**: NDK health check, Room schema asset verification (v1-v4 + pageErrors column), JUnit XML parser with JSON output, native symbol verification, APK receipt with SHA-256/signature/size, ci-receipt.json + individual summary files. ALL GATES PASS: JVM 1066/1066, Lint PASS, Native build PASS, assembleDebug PASS, assembleRelease PASS.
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
