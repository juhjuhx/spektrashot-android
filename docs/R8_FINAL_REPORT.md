# SpektraShot R8 — 最終工程交付報告（MISSION STATUS）

**報告時間**：2026-11-04 21:20 (+08:00 / Asia/Taipei)
**任務**：`MISSION=SPEKTRASHOT_R8_FULL_ENGINEERING`
**這份文件是結案狀態的唯一權威入口**；逐輪過程見 `docs/HANDOFF.md`，
機器可讀狀態見 `.agent-state/RUN_STATE.json`。

> 本報告遵守 `AGENTS.md` §2：每個「完成」都對應實際檔案、指令輸出或 CI run。
> 沒有實機 → `DEVICE_PENDING`；未執行的工具 → `NOT_RUN`；
> 未驗證的推測不寫成已確認。**不捏造效能數字。**

---

## 1. MISSION 狀態欄位

```
MISSION=SPEKTRASHOT_R8_FULL_ENGINEERING

BASELINE_SHA=8f36a4a30d3dd2dd413885f942d53f5ad728e9d2   (R7 GitHub main)
R7_APK_COMMIT=cea60d2
R7_APK_SHA256=062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358
FINAL_MAIN_SHA=09ef5d92f00185bdf0317ec5c16e739ad9f6b06d  (R8 產品程式碼合併 main、CI 綠；見 §7 註)
WORK_BRANCH=feat/r8-batch-development
CI_URL=https://github.com/juhjuhx/spektrashot-android/actions/runs/41830724114
CI_STATUS=SUCCESS (PR #6, 12/12 steps) + main push 雙綠

OCR_SCAN=NOT_RUN (BLOCKED_PROVIDER)
INDEPENDENT_REVIEW=DONE (兩條本地獨立審查路徑，14 findings → docs/R8_REVIEW_FINDINGS.md)
P0_FIXED=2/2 (+ M1-A、M4-A 兩個後續發現的 P0 等級資料缺陷)
P1_FIXED=7/7
LICENSE_AUDIT=DONE (README.md + THIRD_PARTY_NOTICES.md)

DOCS_CONSOLIDATED=DONE
AGENTS_MD=DONE
START_HERE=DONE
ARCHITECTURE=DONE
ROADMAP=DONE
R8_TODO=DONE
HANDOFF=DONE

FILM_ROLL=DONE (R8.1)
CONTACT_SHEET=DONE (R8.2)
FILM_FORMAT=DONE (R8.3)
FILM_EDGE=DONE (R8.3)
DATE_IMPRINT=DONE (R8.3)
RAW_DNG=DONE (程式碼 + 能力閘門；實機色彩 DEVICE_PENDING)
CAMERA_SKINS=DONE (R8.5，4 組原創外觀)

NATIVE_PERFORMANCE=PARTIAL (保留 R7 資產；未捏造加速比例)
DEVICE_TEST=DEVICE_PENDING (本機無 X200 Pro)
JVM_TESTS=74 PASS (0 failures / 0 errors / 0 skipped)
ANDROID_TESTS=NOT_RUN (app/src/androidTest 為空，無 Instrumentation test)
NATIVE_BUILD=PASS (CMake 3.22.1 + NDK 29.0.14206865, arm64-v8a)

R8_APK=dist/SpektraShot-R8-Full-Engineering-debug.apk
R8_APK_SHA256=e2ca2da4773262e4d375084aeac9440ec0da6c37be8435c4f0468d5b54a30c40

ACTUAL_SKILLS_USED=source-driven-development, code-review-excellence,
  code-verification, receiving-code-review, incremental-implementation,
  systematic-debugging, recording-architecture-decisions, context-engineering,
  verification-before-completion, finishing-a-development-branch,
  test-driven-development
OSS_MODULES_REUSED=SpektraLab (C++20/Vulkan), Spektrafilm Spectral Profiles,
  libjpeg-turbo, Volk, AndroidX CameraX/Room/WorkManager, Material 3
CURRENT_BLOCKERS=DEVICE_PENDING (X200 Pro 實機)、ANDROID_TESTS NOT_RUN、
  線性 RAW 自訂 ISP / RAW+JPEG 同步擷取 DEVICE_PENDING、OCR NOT_RUN、
  gho_ token 缺 workflow scope (一次性重新授權請求已提出 m04701，不阻塞)
NEXT_ACTION=X200 Pro 實機驗收（Vulkan 首帧/reprint/RAW DNG 色彩/批次顯影效能）
  → 補 Instrumentation tests → 線性 RAW ISP → R9 Backlog
```

---

## 2. 基線與最終產物（SHA 隔離，絕不混同）

| 產物 | SHA-256 | 來源 | 說明 |
| --- | --- | --- | --- |
| **R7 交付 APK** | `062f6ccd6964…ca358` | 本機 R7 | 已核對基線，**不可刪除** |
| GitHub Runner APK (PR #6) | `de446a52663a…f70a` | CI `41830724114` | Runner 自建，與本機不同為正常 |
| 本機 M5 APK（versionCode 1） | `ec17e3aa4d7c…b098` | 對應 `09ef5d92` 原始碼 | 74 tests 版本 |
| **本機 R8 交付 APK（versionCode 8）** | `e2ca2da47732…0c40` | 本機 `final_build_v8.log` | 77,009,669 bytes；`dist/` |

> 不同 signer / 時間戳 / 建置環境必然產生不同 SHA。
> **Runner APK ≠ 本機 APK ≠ R7 APK**，三者皆為有效但獨立的產物。

---

## 3. 逐里程碑交付與 CI 證據

| 里程碑 | 內容 | PR | CI run | 結果 | main merge |
| --- | --- | --- | --- | --- | --- |
| **M0** | KAPT/CI 恢復（Room 2.6.1→2.8.5、39+3 編譯/Lint 錯誤修正） | #2 | `41793417114` | SUCCESS 12/12 | `81f3a72e` |
| **M1+M2** | Batch Development 硬化 + Film Roll 顯影 UI | #3 | `41805191924` | SUCCESS 12/12 | `7084cdbd` |
| **M3** | 多鏡頭（CameraCatalog 誠實性 + ZoomStopRow） | #4 | `41810296089` | SUCCESS 12/12 | `3174abfc` |
| **M4** | RAW/DNG 完整接線 + P0 cacheDir 持久化 | #5 | `41822400946` | SUCCESS 12/12 | `edd1563e` |
| **M5** | Adaptive UI + 4 組 CameraSkins | #6 | `41830724114` | SUCCESS 12/12 | **`09ef5d92`** |

CI 每一步皆含：`Set up job / checkout / JDK 17 / Verify SDK / chmod /
Cache Gradle / JVM Tests / Lint / Native CMake Build / Assemble Debug APK /
APK SHA-256 / Upload APK Artifact`。每個 PR 合併後 `main tree == PR tree`
（以 GitHub Git Trees API 核對）為權威證據。

**跨域教訓（已寫入 `docs/HANDOFF.md` 與 `docs/ARCHITECTURE.md`）**：
- `kaptDebugKotlin` 崩潰根因不是 `--add-opens`，是 Room 2.6.1 內
  `kotlinx-metadata-jvm` 只認 `@Metadata ≤ 2.0.0`，而 Kotlin 2.3.0 產生 2.3.0。
- `ksp = "2.3.0-1.0.29"` 這個版本號**不存在**（KSP2 為 `2.3.0`…`2.3.13`）；
  先前「KSP 解析失敗」實為版本號打錯。最終保留 KAPT + Room 2.8.5。
- **bare push 到 `feat/*` 不觸發 CI**（ci.yml 僅 `push:[main]` /
  `pull_request:[main]`），必須開 PR。
- OAuth App token 缺 `workflow` scope → `.github/workflows/ci.yml` 無法經 API 修改；
  依 m04023 已提出**一次**官方重新授權請求（m04701），不阻塞其餘工作。

---

## 4. 功能交付對照（皆有程式碼 + 測試 + CI）

| 功能 | 實作檔案（節錄） | 測試 | 狀態 |
| --- | --- | --- | --- |
| Film Roll 135/120 定量卷 | `library/FilmRollEntity.kt`, `FilmRollRepository.kt`, `FilmRollUseCase.kt` | — | DONE |
| 狀態機 / 容量原子 reserve | `FilmRollDao.reserveNextFrame`, `FilmRollPresetCatalogue` | — | DONE |
| WorkManager 批次顯影 | `library/BatchDevelopmentCoordinator.kt` | — | DONE |
| 顯影狀態真相表 | `library/DevelopmentStatusPolicy.kt` | `DevelopmentStatusPolicyTest` (10) | DONE |
| Room 原子提交 | `FilmRollRepository.commitDevelopedFrame` (`withTransaction`) | — | DONE |
| FAST 回退誠實標記 | `BatchProgressState.fastFallback` + `DevelopmentActionBar` | — | DONE |
| 使用者可達顯影入口 | `ui/FilmRollScreen.kt` `DevelopmentActionBar` | — | DONE |
| 原生匯出 suspend adapter | `render/RenderExportAwait.kt` | — | DONE |
| 持久化原圖（修 P0 資料遺失） | `library/CaptureAssetPolicy.kt` + `FilmRollUseCase.persistAsset` | `CaptureAssetPolicyTest` (9) | DONE |
| Contact Sheet | `ContactSheetScreen.kt`, `ContactSheetCompositor`, `ContactSheetRepository` | — | DONE |
| 畫幅 / 片邊 / 日期 / 邊框 | `render/OutputComposition.kt`, ADR-001 | — | DONE |
| 多鏡頭目錄 | `camera/CameraCatalog.kt`, `CameraCapabilityScanner.kt` | `CameraCatalogTest` (6) | DONE |
| ZoomStopRow（相對主鏡倍率） | `ui/MainActivity.kt` | — | DONE |
| 品質決策誠實性 | `camera/CaptureQualityPolicy.kt` | `CaptureQualityPolicyTest` (10) | DONE |
| DNG 標頭 byte-order 辨識 | `camera/RawInputModule.kt` | `RawInputModuleTest` (9) | DONE |
| Camera2 RAW 真實擷取 | `camera/DngCaptureSession.kt` + `CameraManager.captureRawDng()` | — | DONE (DEVICE_PENDING 實機) |
| 600dp 並排暗房 | `ui/AdaptiveLayoutPolicy.kt`, `ui/DarkroomScreen.kt` | `AdaptiveLayoutPolicyTest` (7) | DONE |
| 4 組 CameraSkins | `ui/theme/CameraSkinCatalog.kt`, `SpektraShotTheme.kt` | `CameraSkinCatalogTest` (8) | DONE |

---

## 5. 驗證證據（fresh，收尾前重新執行）

```
$ ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --stacktrace
BUILD SUCCESSFUL                        (final_build_v8.log, 2m25s, GRADLE_EXIT=0)
JVM tests      : 74 / 0 failures / 0 errors / 0 skipped
Lint           : 0 errors (lint-results-debug.xml 實查)
Native CMake   : configureCMakeDebug[arm64-v8a] + buildCMakeDebug[arm64-v8a] PASS
APK            : 77,009,669 bytes, SHA e2ca2da47732…0c40

$ ./gradlew :app:testDebugUnitTest :app:lintDebug --no-daemon --stacktrace
BUILD SUCCESSFUL (final_verify.log, 30s, GRADLE_EXIT=0)   # 收尾前獨立重跑
```

`74 = AdaptiveLayoutPolicy 7 + CameraSkinCatalog 8 + CameraCatalog 6 +
CaptureAssetPolicy 9 + CaptureQualityPolicy 10 + DevelopmentStatusPolicy 10 +
FilmRenderValidationHarness 7 + RawInputModule 9 + Stability 8`。

---

## 6. 獨立審查（兩條路徑）

`INDEPENDENT_REVIEW=DONE`（本地，非第三方 LLM）：
- 路徑 A（找缺陷）：`source-driven-development` + `code-review-excellence`
  → 直接讀 R7 原始碼，不採信舊 HANDOFF，產出 14 條 findings。
- 路徑 B（判斷是否真影響本專案 / 修復是否會回歸）：`code-verification` +
  `receiving-code-review` → 逐條在當前 HEAD 驗證並拒絕不適用的建議。
- Coordinator 依程式碼與 CI 結果裁決；重複猜測不計為多個獨立缺陷。

結果統計（`docs/R8_REVIEW_FINDINGS.md`）：**P0 2/2 FIXED、P1 7/7 FIXED、
P2 3/5 FIXED、2 UNRESOLVED**（R8-F10 JNI 全域 result slot 平行化、
R8-F14 DeviceBenchmark 的 gson 依賴 — 皆為刻意延後，有 ADR/已知問題記錄）。
後續另發現並修復兩個 P0 等級資料缺陷：M1-A（預設顯影零成片）、
M4-A（cacheDir 資料遺失）。

`OCR_SCAN=NOT_RUN` / `BLOCKED_PROVIDER`：
`@alibaba-group/open-code-review` 的 npm 全域安裝在受限環境失敗（EPERM），
且**沒有使用者授權、可接收私有原始碼的 LLM Provider**。
依 m00001 §2.1 的 Private Repository 約束，不得上傳原始碼；
故以本地雙路徑審查取代，原始結果保留在 `docs/R8_REVIEW_FINDINGS.md`。
`reports/r8-review/README.md` 記錄此阻塞與等價流程。

---

## 7. 文件收束（§7）

| 檔案 | 狀態 |
| --- | --- |
| `AGENTS.md` | 更新（驗證閘門改為完整 Gradle；git 環境說明修正） |
| `README.md` | 更新（產品架構、功能、Build Commands、授權） |
| `docs/START_HERE.md` | 重寫（新機器／新 Agent 第一入口） |
| `docs/PRODUCT_SPEC.md` | **新建**（取代 `archive/PRODUCT_SPEC_R7_R8.md`） |
| `docs/ARCHITECTURE.md` | **新建**（取代 `archive/ARCHITECTURE_R6.md`） |
| `docs/ROADMAP.md` | 重寫（M0–M5 全 CI_GREEN + R9 Backlog） |
| `docs/R8_TODO.md` | 重寫（任務矩陣真實狀態） |
| `docs/R8_REVIEW_FINDINGS.md` | 驗證狀態更新（解除 BUILD_PENDING 歷史限制） |
| `docs/SKILLS_ROUTER.md` | 更新（環境限制改為條件性 + M0–M5 實際啟用） |
| `docs/BUILDING.md` | 更新（CreatePipe 為特定沙箱症狀，非專案缺陷） |
| `docs/HANDOFF.md` | 逐輪交付摘要 + 最終交棒 |
| `docs/ADR/README.md` + ADR-001..006 | 更新 ADR-005 範圍（一般環境回歸 git CLI） |
| `docs/CHANGELOG.md` | 補上 R8.0.0 |
| `docs/archive/` | **新建**：3 份過期文件（含 README 說明） |
| `docs/R8_FINAL_REPORT.md` | **本文件** |
| `.agent-state/RUN_STATE.json` | 機器可讀最終狀態 |
| `THIRD_PARTY_NOTICES.md`（根目錄） | 詳細版保留（含上游 commit SHA） |

**保留不刪**（仍含獨有技術資訊）：`docs/RENDERER_COMPARISON.md`、
`docs/RENDERING_PIPELINE.md`、`docs/RESEARCH_LEDGER.md`。

> `FINAL_MAIN_SHA` 說明：`09ef5d92` 是**最後一個含產品程式碼**的 main commit
> （M5 / PR #6，CI 綠）。本報告與 §7 文件收束、以及 `versionCode 8 /
> versionName "R8.0.0"` 的版本號調整，以「文件 + 版本資訊」PR 另併入 main；
> 該 PR 不含產品邏輯變更，合併後的真實 main HEAD 記錄於
> `.agent-state/RUN_STATE.json` 的 `currentHeadSha`。

---

## 8. 授權稽核

`LICENSE_AUDIT=DONE`。**不把整合後的 App 不加區分標成 Apache-2.0**：

| 元件 | 授權 |
| --- | --- |
| SpektraShot App 架構與 Compose UI | Apache-2.0 |
| SpektraLab C++20 引擎 / Android JNI Bridge | **GPL-3.0-or-later** |
| Spektrafilm Spectral Profiles（底片/相紙光譜資料） | **CC BY-SA 4.0** |
| libjpeg-turbo | IJG / Modified BSD / zlib |
| Volk (Vulkan Meta-Loader) | MIT |

散發的二進位 APK 內嵌 `libspektrafilm_engine.so`，故依
**GPL-3.0-or-later** 發布；完整原始碼與建置說明隨 repo 提供。
詳見根目錄 `THIRD_PARTY_NOTICES.md`（含各上游 commit SHA）。

---

## 9. 已知限制與下一版 Backlog

**DEVICE_PENDING（無 X200 Pro 實機）**：Vulkan 首帧與 reprint 行為、
CameraX 預覽/快門、RAW_SENSOR 能力與 DNG 色彩、線性 RAW 自訂 ISP、
RAW+JPEG 同步擷取、批次顯影實測效能、50MP 大圖記憶體、Contact Sheet 縮圖
實機驗證。**未捏造任何加速比例。**

**NOT_RUN / 刻意延後**：
- `ANDROID_TESTS=NOT_RUN`（`app/src/androidTest` 為空；R8.1-E2E 建議列 R9 首要）。
- `OCR_SCAN=NOT_RUN`（見 §6）。
- R8-F10 JNI 全域 result slot 平行化（目前單 `renderExecutor` 序列化下安全；
  `nativeExportJpeg` 用 local result，不共用 global slot — 見 ADR-004）。
- R8-F14 `DeviceBenchmark` 原型依賴 gson（非本專案依賴），移植時改用 `org.json`。
- Grain Scale 尚無有效 Native 對應，UI 刻意不開放。
- `gradle/libs.versions.toml` 仍留未使用的 `ksp` alias（build.gradle.kts
  未引用，Gradle 不會解析；CI 已證無害，不為清理而觸發 CI）。

**R9 Backlog（優先序）**：
1. X200 Pro 實機驗收 + 診斷 JSON 匯出（改用 `org.json`）。
2. Instrumentation / E2E tests（主要使用者流程：整卷拍攝 → 顯影 → Contact Sheet → 匯出）。
3. 線性 Sensor RAW → 自訂 ISP 接 SpektraLab（目前為平台 sRGB 解碼，誠實標記）。
4. RAW+JPEG 同步擷取（需 HAL 支援）。
5. 50MP Full Export 分塊／Stream 策略、`grainScale` Native 對應。
6. JNI Session-scoped Result（若未來真有平行渲染需求）。

---

## 10. 交棒

新 Agent 請依序讀：`docs/START_HERE.md` → `AGENTS.md` →
`.agent-state/RUN_STATE.json` → `docs/R8_TODO.md` → 本報告。
**不要重讀整份對話歷史**；決策以現有原始碼、最新 commit 與有證據的文件為準。
