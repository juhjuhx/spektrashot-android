# Changelog

## R8.0.0 - Full Engineering（2026-11-04，main `09ef5d92`）

從 R7 Functional Alpha 接續：獨立 Code Review → P0 修復 → 跨電腦工程交接 →
Film Roll / Contact Sheet / 畫幅 / RAW-DNG / 多鏡頭 / 自適應 UI 全數交付並合併 main。

- **M0 CI Recovery**：定位 `kaptDebugKotlin` 崩潰根因（Room 2.6.1 的
  kotlinx-metadata-jvm 不認 Kotlin 2.3.0 的 @Metadata 2.3.0）→ 升級 Room 2.8.5
  保留 KAPT；修復 39 個 compileDebugKotlin + 3 個 Lint 錯誤；main 恢復可建置。
- **M1 Batch Development 硬化**：修復「預設顯影零成片」資料錯誤、Room
  `withTransaction` 原子提交、FAST 回退誠實標記、worker 資源釋放；新增
  `DevelopmentStatusPolicy` + 10 JVM tests。
- **M2 Film Roll 開發 UI**：補上使用者可達的「整卷顯影」觸發與進度條
  （先前 WorkManager 管線無 UI 呼叫者）。
- **M3 多鏡頭**：CameraCatalog 主鏡/焦段去重誠實性修復 + ZoomStopRow；6 JVM tests。
- **M4 RAW/DNG**：`CaptureAssetPolicy` 修復 cacheDir 資料遺失（P0）、
  RAW 能力閘門 + Camera2 `DngCreator` 真實接線、unbind/rebind 不黑畫面、
  `RawInputModule` 端序修正、QualityModeChip；線性 RAW ISP / RAW+JPEG 標
  `DEVICE_PENDING`。19 JVM tests。
- **M5 Adaptive UI + CameraSkins**：`AdaptiveLayoutPolicy` 600dp 並排暗房、
  4 個原創外觀共用單一狀態（不重建相機/引擎）；15 JVM tests。
- **文件收束**：`PRODUCT_SPEC.md` / `ARCHITECTURE.md` 建立、`START_HERE` /
  `ROADMAP` / `R8_TODO` / `AGENTS` / `BUILDING` / `ADR` 更新、過期文件移入
  `docs/archive/`。
- **驗證**：74 JVM tests / 0 failures、Lint 0 errors、Native CMake arm64-v8a、
  `assembleDebug` 全綠；PR #2-#6 與 main push CI 全數 SUCCESS。
- 詳見 `docs/R8_FINAL_REPORT.md`（MISSION 格式最終狀態）。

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
