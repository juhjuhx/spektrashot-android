# Handoff — SpektraShot Android

## R2 · 先對帳

從 [R2](FILM_BODY_R2.md) 及 [同一回執](https://github.com/juhjuhx/spektrashot-android/issues/43#issuecomment-8111358491) 比對來源、測試與未驗項目。`2774c33` 只用於比較。公開倉庫不可執行私庫 Release。不要把歷史 manifests 或舊裝置結果當成本輪憑證。全槽清冊及還原帳留在本機。

## 2026-12-27｜整改起點（尚未發版）

- **從哪裡開始**：讀 `AGENTS.md`，再用 `git fetch origin`、`git status -sb`、`git log -1 origin/main` 確認現況。盤點時 GitHub 倉庫為**公開**，`main` = `c9707d476a31fd9aadd0546fa6f9e2c79def67d3`。舊文件的 PRIVATE 標記不代表現況。
- **已合併**：[PR #42](https://github.com/juhjuhx/spektrashot-android/pull/42)（R9.9-A2.2）把手動模式、ISO、曝光時間與對焦距離的狀態轉移交由 `CameraRouteController` 經 `ManualControlTransitions` 處理。PR 所述本機七項通過是先前建置的紀錄，不是本輪驗證。
- **接手 #43**：先核對 [工單 writer 與 source SHA](https://github.com/juhjuhx/spektrashot-android/issues/43)。`CameraScreen` / `ShutterBar` 管操作；`CameraRouteController` 管硬體請求；Room 成功後才讀格；`MainActivity` 管卷與印樣返回；`DarkroomRoute` 保留匯出鎖。`d352eb2` 為不可直接交付的雙盤實驗，不要當成最終版。
- **下一步**：依 [設計與驗收表](FILM_BODY.md) 在 X200 Pro、MIAD01 補實拍四角、原片與輸出、批次恢復、E20 和 TalkBack，目前 `DEVICE_PENDING`。核對當次七門回執；保持 #24 未結，勿覆寫 #40 / #44 或啟動 Hosted CI。見 [歸檔索引](FILM_BODY_ARCHIVE.md)。
- **公開前**：只選取審過的變更；排除本機路徑、帳號、裝置資訊、照片、密鑰、私有設定及未清理的歷史。不要將本機歸檔包上傳。

---

## 歷史紀錄：R8（以下不是目前進度）

**交棒時間**：2026-11-04 21:20 (+08:00 / Asia/Taipei)
**目前里程碑**：**`MISSION=SPEKTRASHOT_R8_FULL_ENGINEERING` 結案**。M0–M5 全數合併 main 且 CI 綠（最後一個產品程式碼 commit = `09ef5d92f00185bdf0317ec5c16e739ad9f6b06d`，PR #6 run `41830724114` SUCCESS）。74 JVM tests / Lint 0 / Native CMake / assembleDebug 全綠；版本化 APK `dist/SpektraShot-R8-Full-Engineering-debug.apk`（SHA `e2ca2da47732…0c40`，versionCode 8 / R8.0.0）。§7 文件收束完成。
**下一個動作**：X200 Pro 實機驗收（`DEVICE_PENDING`）→ Instrumentation/E2E tests（`NOT_RUN`）→ 線性 RAW 自訂 ISP → R9 Backlog。**不需要再改產品程式碼即可達到 code-complete。**
**唯一權威結案狀態**：`docs/R8_FINAL_REPORT.md`（MISSION 格式）；機器可讀狀態：`.agent-state/RUN_STATE.json`；新 Agent 第一入口：`docs/START_HERE.md`。

---

## -0.3 本輪（M5 Adaptive UI / CameraSkins）交付摘要（2026-11-04 20:31）

- **AdaptiveLayoutPolicy.kt（新建）**：集中 600dp 並排門檻、0.6/0.4 權重、width/height 間距決策；純 Kotlin 無 Android 依賴 → 7 個 JVM 真相表測試（手機堆疊、600dp 切換、平板/展開摺疊/橫向並排、間距真相表、權重總和=1）。過去 DarkroomScreen 與 CameraScreen 各自硬編閾值容易漂移，現在統一委派。
- **DarkroomScreen.kt**：把「影像預覽」與「控制面板」原文抽出為 `PreviewPane` / `ControlPanel` 兩個共用 composable；`BoxWithConstraints.maxWidth >= 600.dp` 時用 Row 並排（預覽 0.6 / 控制 0.4、兩欄 fillMaxHeight），窄螢幕維持原 Column + `panelMaxHeight` 55% 上限。**只改外層排列**：Before/After 長按、引擎徽章、FILM/PRINT/DETAIL 三頁、配方對話框、存檔按鈕全部逐字保留。
- **MainActivity.kt CameraScreen**：依 `WindowSizeClass` 以 AdaptiveLayoutPolicy 調整間距（Expanded 28dp、Compact 12dp、其他 20dp；短視窗/橫向 2dp 垂直留白），把高度留給取景器；字級繼續用 MaterialTheme typography / sp，不寫死。
- **CameraSkinCatalog.kt（新建）**：4 個原創外觀 `DefaultMaterial3Skin` / `MechanicalSlrSkin`（軍綠黃銅）/ `RangefinderSkin`（冷灰銀藍）/ `PolaroidSkin`（奶油白暖橘）；`byId` 未知值安全回退、`next` 封閉循環。8 個 JVM 測試。
- **共用狀態（關鍵不變式）**：`SpektraShotTheme` 新增 `LocalCameraSkin = staticCompositionLocalOf<CameraSkin>` 並接受 `skin:` 參數；`MainActivity` 以 Activity 層級 `activeSkin: CameraSkin by mutableStateOf(...)` 持有單一狀態，CameraScreen 頂部列新增外觀切換膠囊（`Icons.Default.Palette` + `skin.name`）。CameraScreen、DarkroomScreen、DiagnosticsDialog 與所有 helper composable 全部改讀 `LocalCameraSkin.current`。**換 Skin 不重建 CameraManager、FilmRecipe、FilmRoll、RenderCoordinator**，符合 R8.5「Skin 只負責操作與呈現」；未引入 Three.js 或任何新依賴。
- **本機完整驗證**：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --stacktrace` → BUILD SUCCESSFUL 2m7s，**74 tests / 0 failures / 0 errors**（AdaptiveLayoutPolicyTest 7 + CameraSkinCatalogTest 8 + CameraCatalogTest 6 + CaptureAssetPolicyTest 9 + CaptureQualityPolicyTest 10 + DevelopmentStatusPolicyTest 10 + FilmRenderValidationHarnessTest 7 + RawInputModuleTest 9 + StabilityTest 8）；Lint 0 errors（lint-results-debug.xml 實查）；assemble 含 Native CMake arm64-v8a。APK 77,587,551 bytes，**SHA-256 `ec17e3aa4d7cd02e2398c7783c89a5146cee6b56a6b9c397ee26f2a606ffb098`**（與 R7 `062f6ccd...`、Runner `fb58d375...`、M4 `fd2ab5ce...` 皆不同，絕不混同）。
- **教訓**：CameraSkins patch 造成 `CameraSkin` 重複 import → `Conflicting import: imported name 'CameraSkin' is ambiguous`；移除第二個 import 後 compileDebugKotlin 成功。Kotlin backtick 測試名不可含 `/`（M4-A 已學過），本輪測試名皆合法。

---

## -0.2 本輪（M4 RAW/DNG）交付摘要（2026-11-04 19:35）

- **M4-A（P0 資料遺失）**：過去 `CameraManager.takePhoto()` 把原始 JPEG/DNG 寫進 `context.cacheDir`，`FilmRollUseCase` 直接把這些 cacheDir 絕對路徑存進 Room（從不搬移）；系統清 cache 會讓整卷原始檔、成片、Batch Development 與 Contact Sheet 全失效。新增 `CaptureAssetPolicy.kt`（`isUnderCache` 防 `/cache_evil` 誤判、`persistentDir` = `getExternalFilesDir(PICTURES)/SpektraShot/originals`、`persistentName` 保留 `.dng` 副檔名）；`FilmRollUseCase.persistAsset()` 在 Room 寫入前把來源複製到持久化目錄並驗證長度，失敗只記 warning、不中斷拍攝。9 個 JVM 測試。
- **M4-B（誠實性）**：`CaptureQualityPolicy` 舊版把 RAW 模式的 `outputFormatLabel` 標 `"dng"`，但 `takePhoto()` 仍只產 CameraX JPEG = 把 JPEG 說成 RAW。現在 `CaptureQualityDecision` 加 `requiresDngPath`；RAW / RAW_PLUS_JPEG 在有 RAW 能力時強制走 Camera2 + DngCreator，無能力則誠實退回 `jpeg(max)` + `downgradeReason`；RAW+JPEG 明確標 `DEVICE_PENDING`。10 個 JVM 測試。
- **M4-B（端序 bug）**：`RawInputModule.probe()` 舊版用 `RandomAccessFile.readInt()`（固定大端）讀 TIFF magic / IFD offset，但 Android `DngCreator` 寫 **little-endian ("II") TIFF** → 真實 DNG 會被誤判。整檔改為 byte-order-aware（`readU16`/`readU32`/`inlineValue` 依 II/MM）。9 個 JVM 測試同時覆蓋 II 與 MM、JPEG 拒絕、無 DNGVersion、BAD_IFD_OFFSET。
- **M4-C（真正接線）**：`DngCaptureSession.capture()` 加 `preferredCameraId`（從多鏡頭目錄選有 RAW_SENSOR stream 的鏡）；`CameraManager.captureRawDng()` = `RawCaptureCapabilities.probe` 能力閘門 → 主執行緒 `cameraProvider.unbindAll()`（CountDownLatch 等待，避免 CameraX/Camera2 搶相機）→ 背景 `DngCaptureSession` → `RawInputModule` pipeline stage 診斷 → **無論成敗一律重新 `bindPreviewAndCapture` 還原預覽（不黑畫面）** → DNG 直接寫持久目錄（不進 cacheDir）。`takePhoto()` 只在 `requiresDngPath` 時改走此路。新增 `availableQualityModes()`/`cycleQualityMode()`/`probeRawCapabilities()`，`CameraScreen` 頂部 `QualityModeChip` 依鏡頭能力顯示/隱藏 RAW。`RawCaptureCapabilities` / `DngCaptureSession` / `RawInputModule` / `applyQualityMode` 不再是 class-without-call。
- **M4-D（RawInput 邊界）**：`BatchDevelopmentCoordinator.developFrame()` 對來源呼叫 `RawInputModule.probe()`，記錄 pipeline stage，`Unreadable` 標失敗，`ValidDng` 渲染失敗時附加 `DEVICE_PENDING` 提示；誠實註記線性 Sensor RAW → 自訂 ISP 仍為 DEVICE_PENDING（目前是平台 sRGB 解碼），絕不把 sRGB 解碼說成線性 RAW。
- **本機完整驗證**：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon` → BUILD SUCCESSFUL 2m40s，**59 tests / 0 failures / 0 errors**、Lint 0 errors、assemble 含 Native CMake arm64-v8a。APK 77,568,827 bytes，SHA-256 `fd2ab5ce2fa0ed8d4426011418994924d0d3fb2ae3ae76350680793fae17ebdf`（與 R7 `062f6ccd...`、Runner `fb58d375...`、M3 `d78429b1...` 皆不同，絕不混同）。
- **DEVICE_PENDING**：RAW 感測、DNG 色彩、RAW+JPEG 同步擷取、線性 RAW 自訂 ISP 皆需 X200 Pro 實機；能力閘門已保證不支援時不冒充 DNG。
- **一次性重新授權請求（m04701，仍待回覆但不阻塞）**：`gho_` token 缺 `workflow` scope → ci.yml 無法經 API 推送；請用戶補授 workflow-scope PAT 或用 GitHub 網頁編輯 ci.yml 加 `--stacktrace --info`。

---

## -0.1 本輪（M3 多鏡頭）交付摘要（2026-11-04 17:45）

- **M1/M2 已上 main**：commit `21fb4be1f7ab...`，PR #3 run `41805191924` = SUCCESS 12/12，merge commit `7084cdbdef47f6adbdd9479555f50da4ea9a0efa`（main HEAD），main CI `41806290994` = SUCCESS 16 steps。main 上 `DevelopmentStatusPolicy.kt` HTTP 200 已核對。
- **一次性重新授權請求已提出（m04701）**：`gho_` token 缺 `workflow` scope → ci.yml 無法經 API 推送；請用戶補授 workflow-scope PAT 或用 GitHub 網頁編輯 ci.yml 加 `--stacktrace --info`。CI 現已轉綠，此僅為往後可直接看 Caused by，不阻塞 M3/M4/M5。
- **M3 UI（MainActivity.kt）**：CameraScreen 掛 `cameraManager.onStateChanged` → `cameraRevision` 驅動重組（DisposableEffect 還原 callback）；後置鏡且 catalog 完成時顯示 `ZoomStopRow`（底片列與快門列之間）；每顆可綁後置鏡一個檔位，label = 等效焦距 / 主鏡等效焦距（如 0.6×/1×/2×，**非硬編**）；selected 以 `activeLens.cameraId` 判定（CameraSelectionPolicy 退階時不說謊）；單鏡顯示誠實文字；額外過濾 lensFacing=BACK 防前置鏡混入。
- **M3 資料層修復（CameraCatalog.kt）**：`mainBackLens` 改 `minByOrNull { |eq-35mm| }`（舊 `firstOrNull {>=24}` 會誤選 26mm 廣角）；`uiZoomStops()` 不再退回 `lenses`（舊邏輯會混入前置鏡），去重 key 改 `"%.1f".format(eq/mainEq)`（舊 `round().toInt()` 把 0.6× 與 1× 合併），無等效焦距各自保留。
- **M3 測試（CameraCatalogTest.kt）**：6 個 JVM 真相表測試鎖住上述兩項誠實性修復。
- **本機完整驗證**：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon` → BUILD SUCCESSFUL 2m8s，**31 tests / 0 failures / 0 errors**、Lint 0 errors、assemble 含 Native CMake arm64-v8a。APK 77,564,491 bytes，SHA-256 `d78429b1d79c619004c4d7040d1d489f65f9f45417132d74075a0dd8cc9cf72e`（與 R7 / 本地 c55cfa93 / Runner fb58d375 / M1M2 ca88cacd 皆不同，絕不混同）。
- **重要教訓**：bare push 到 feature 分支**不觸發 CI**（ci.yml 只 `push:[main]` / `pull_request:[main]`）→ 每個里程碑必須開 PR 才會跑 CI。

---

## 0.0 本輪（M1/M2）交付摘要

- **M1-A 資料丟失／假失敗**：`developFrame()` 現在**必定**產出 `finalOut`（無 OutputComposition 時直接 `tempOut.renameTo(finalOut)`，零重編碼）；過去預設 STOCK 配方會因 `finalOut` 不存在而把每一格標 `failed`，產出零成片。
- **M1-B 非原子寫入**：`commitDevelopedFrame()` 用 `androidx.room.withTransaction`（Room 2.8.5）原子提交 photos + roll_frames 的狀態與成片 URI；frames 一次預載，消除 O(n²) 重查。
- **M1-C FAST 不誠實**：新增純 Kotlin `DevelopmentStatusPolicy`（10 個 JVM 真相表測試），`FRAME_DEVELOPED_FAST`、`rollStatus`、`finalWorkState`、`fastFallback` 一路接到 `BatchProgressState` 與 UI 警示文字，不再把降級輸出說成完整光譜。
- **M1-D 資源洩漏**：`RenderCoordinator.shutdown()` + worker `try/finally`，每卷自帶的 executor 不再洩漏。
- **M2 使用者路徑閉環**：過去 `startBatchDevelopment` / `batchProgress` **零 UI 呼叫者**，整條 WorkManager 管線使用者不可達。`RollDetailScreen` 新增 `DevelopmentActionBar`（收卷 → 整卷顯影 → 進度／取消 → FAST／部分顯影品質提示）；`enqueue` 移至 `Dispatchers.IO`；`observeBatchProgressIfRunning()` 在 process death 後重新掛上進度 Flow。
- **本機真實驗證**：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon` → BUILD SUCCESSFUL 1m48s，25 tests / 0 failures / 0 errors，Lint 0 errors，含 Native CMake arm64-v8a。APK 77,548,607 bytes，SHA-256 `ca88cacdeb999d1ea8ef6809c2ec5c70d6d721c9b097595f65545888d22ce0a9`（本輪產物，與 R7 `062f6ccd...`、本地 `c55cfa93...`、Runner `fb58d375...` 皆不同，絕不混同）。

---

## 0. 本輪最重要的發現（必讀）

- **KAPT 崩潰根因**：`room-compiler 2.6.1` 內 jarjar 的 `kotlinx-metadata-jvm` 只認 `@Metadata <= 2.0.0`，但 Kotlin 2.3.0 產生 2.3.0 → `IllegalArgumentException: Provided Metadata instance has version 2.3.0, while maximum supported version is 2.0.0`（`PojoProcessor.onPreProcess`）。與 `--add-opens`、KAPT 設定、Room compiler alias 全無關。
- **修法**：`gradle/libs.versions.toml` 的 `room = "2.6.1"` → `"2.8.5"`（保留 KAPT，最小改動）。KSP 曾試過但 `ksp = "2.3.0-1.0.29"` 版本號根本不存在（KSP2 命名為 `2.3.0`..`2.3.13`）。
- **環境突破**：runtime policy 改為 danger-full-access 後，`git` 與 `./gradlew` 本機都可執行（先前 CreatePipe error=5 消失）。本地有 JDK 17 + Android SDK + NDK 29.0.14206865 + CMake 3.22.1，**可完整重現並驗證 CI 的每一個步驟**。
- **隱藏債務現形**：KAPT 修好後暴露 39 個 `compileDebugKotlin` 錯誤（遠端 R8 代碼從未成功編譯過，一直被 KAPT 崩潰掩蓋）+ 3 個 lint error，全部已修（詳 RUN_STATE `verification`）。
- **本地驗證結果（決定性證據）**：
  - `:app:testDebugUnitTest` BUILD SUCCESSFUL（15 tests，0 failures）
  - `:app:lintDebug` BUILD SUCCESSFUL（0 errors，83 warnings）
  - `:app:assembleDebug` BUILD SUCCESSFUL（3m 2s，含 CMake/ninja arm64-v8a Native 建置）
  - APK：76,911,357 bytes，SHA-256 `c55cfa936113151624e6672746c68849ea12f34d864471dcac7868194aa5b6f0`（**本機驗證產物，非 R7 APK、非 GitHub Runner APK，三者 SHA 不同為正常**）
- **Token 權限**：`gho_` OAuth token scopes = `gist, read:org, repo`，**缺 `workflow`** → `.github/workflows/ci.yml` 無法經此 token 推送。依 m04023：提出**一次**官方重新授權請求，或請用戶用 GitHub 網頁編輯 ci.yml 加上 `--stacktrace --info`。本次推送**排除 ci.yml**，程式碼修復本身已足以讓 CI 轉綠。

### 0.1 M0 結果（2026-11-04 15:50）

| 項目 | 值 |
| --- | --- |
| 修復 commit | `9616b0fc5e90b895adc9aeded4eaba70df061278`（feat/r8-batch-development，parent `fa9e6ec`） |
| CI run（feature） | [41793417114](https://github.com/juhjuhx/spektrashot-android/actions/runs/41793417114) — **conclusion=success，12/12 steps** |
| Runner APK SHA-256 | `fb58d375d0b4c81f964c586e0cbcfb830c70361b79a3db4e6df811178b348607`（28,179,869 bytes zipped artifact） |
| 本機 APK SHA-256 | `c55cfa936113151624e6672746c68849ea12f34d864471dcac7868194aa5b6f0`（76,911,357 bytes）— 兩者不同為正常（不同 signer/time/環境） |
| PR #2 | 已合併（merge commit `81f3a72e2e1a9cb2546b4c79664dcb7375bbe013`，雙 parent 保留 19 commits 歷史），`merged=true` |
| main 新建置設定 | `id("org.jetbrains.kotlin.kapt")` + `kapt(libs.androidx.room.compiler)` + `room = "2.8.5"` |
| main push CI | run 41794899104（合併觸發）→ **conclusion=success，12/12 步驟** |
| 已知技術債 | `gradle/libs.versions.toml` 仍留有未使用的 `ksp = "2.3.0-1.0.29"` / `ksp` alias 宣告（build.gradle.kts 未引用，Gradle 不解析，不影響建置）；下次清潔時移除 |

---

## 1. 起點

| 項目 | 值 |
| --- | --- |
| Repo | https://github.com/juhjuhx/spektrashot-android（PRIVATE） |
| 基線 main | `8f36a4a30d3dd2dd413885f942d53f5ad728e9d2`（R7 交付） |
| R7 APK commit | `cea60d2` |
| R7 APK SHA-256 | `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358` |
| R7 CI | run [41556719918](https://github.com/juhjuhx/spektrashot-android/actions/runs/41556719918) SUCCESS |
| 工作目錄 | `D:\666\spektrashot-canonical` |

---

## 2. 這一輪做了什麼

### 2.1 審查

產出 `docs/R8_REVIEW_FINDINGS.md`，14 條 finding：

| 級別 | 總數 | 已修 | 未解 |
| --- | --- | --- | --- |
| P0 | 2 | 2 | 0 |
| P1 | 7 | 7 | 0 |
| P2 | 5 | 3 | 2 |

兩條未解的 P2 都是**刻意**不改：
- **R8-F10** JNI 全域 result slot：目前所有渲染都走同一個 `renderExecutor`，
  序列化本身就保證安全。在還沒有平行渲染需求時改 ABI 是負收益。
- **R8-F14** `DeviceBenchmark` 用了 `gson`，而 R7 沒有這個依賴。
  需要改用 `org.json`，但該檔尚未接進任何路徑，所以暫不阻塞。

OCR（Alibaba Open Code Review）標記 `NOT_RUN`：npm 安裝被封鎖（EPERM），
且沒有可授權的 Provider 處理私有原始碼。改用本地獨立審查，**不計入 OCR**。

### 2.2 P0 修正

**P0-A MediaStore 假成功**（`ui/SpektraShotViewModel.kt`）
`openOutputStream()` 回傳 null 時，原本仍會把 item 標成成功並發布。
現在：取不到 stream 就清理該 MediaStore entry 並回傳 false；
寫入包在 `out.use{}` 內並 `flush()`；`IS_PENDING=0` 只在寫入成功後才更新；
catch 分支也清理未完成的 entry。

> 注意：這個修法的第一版本身有型別錯誤（用 `Boolean` 冒充 `OutputStream`），
> 是型別檢查抓出來的。見 R8_REVIEW_FINDINGS 的註記。

**P0-B README / 授權**（`README.md`、`THIRD_PARTY_NOTICES.md`）
原本寫「Camera2 MVP / OpenGL ES 3.0 LUT / Apache-2.0」。實際是
CameraX + Camera2 Interop、Vulkan Compute、SpektraLab C++20。
授權改為分層說明：App 骨架 Apache-2.0、SpektraLab 與 JNI 橋接
GPL-3.0-or-later、spektrafilm profiles CC BY-SA 4.0、libjpeg-turbo
IJG/BSD/zlib、volk MIT。發行的 APK 整體以 GPL-3.0-or-later 散布。

### 2.3 P1 修正

| ID | 內容 | 檔案 |
| --- | --- | --- |
| R8-F03 | Reprint 判定改由 Native `spk_set_params` 的 `out_json` 決定 | `spektralab_jni.cpp`、`SpektraLabEngine.java`、`SpectralSession.kt`、`RenderCoordinator.kt` |
| R8-F04 | Source cache 加位元組預算與 `trimSourceCache()` | `RenderCoordinator.kt` |
| R8-F05 | `RecipeRepository.rename()` 同步 `recipeJson` 內的 `recipeName` | `RecipeRepository.kt` |
| R8-F06 | 匯出前以 `inJustDecodeBounds` + `inSampleSize` 套用像素預算 | `RenderCoordinator.kt` |
| R8-F07 | `DngCreator` 補上 `CaptureResult`（原本用錯建構子，DNG 色彩資料全預設） | `DngCaptureSession.kt` |
| R8-F08 | `FilmRollRepository` 的 `withContext` 誤用在非 suspend 函式 | `FilmRollRepository.kt` |
| R8-F09 | `RawCaptureCapabilities` 把 `List` 當 `Array` 用 | `RawCaptureCapabilities.kt` |

R8-F03 的關鍵：`spk_engine.h:210` 早就寫明 `out_json` 會回
`{"invalidated": ..., "params": {...}}`，但 JNI 傳的是 `nullptr`，
把引擎權威的失效判斷丟掉了。新增 `nativeSetParamsWithInvalidation()`，
舊的 `nativeSetParams` 保留以維持 ABI 相容。

### 2.4 R8 新增模組

| 里程碑 | 檔案 | 狀態 |
| --- | --- | --- |
| R8.1 | `library/FilmRollEntity.kt`、`FilmRollDao.kt`、`FilmRollDatabase.kt`、`FilmRollRepository.kt` | CODE_DONE |
| R8.2 | `library/ContactSheetCompositor.kt`、`ContactSheetRepository.kt`、`ContactSheetEntity.kt` | CODE_DONE |
| R8.3 | `model/FilmRecipe.kt`（schema v3）、`finish/OutputComposition.kt` | CODE_DONE |
| R8.4 | `camera/RawCaptureCapabilities.kt`、`DngCaptureSession.kt`、`RawInputModule.kt` | CODE_DONE |

---

## 3. 驗證狀態

| 檢查 | 結果 |
| --- | --- |
| `python scripts/kotlin_check.py` | **PASS**（32 Kotlin + 1 Java；1318 條診斷全歸因於 11 個未快取的 AndroidX/Compose 函式庫） |
| `python scripts/bracecheck.py` | PASS |
| `./gradlew assembleDebug` | **BLOCKED** — 沙箱拒絕 `CreatePipe` |
| NDK build | **BLOCKED** — 同上 |
| 實機測試 | **DEVICE_PENDING** |

Gradle 的 `CreatePipe error=5` 是**執行環境**限制，不是專案缺陷。
在一般機器或 CI 上不會發生。判定方式見 `docs/BUILDING.md` §7.1。

**因此：本輪沒有任何 APK 產出。** 不要把它寫成已建置。

---

## 4. 下一步（明確的單一動作）

> 把 Film Roll、Contact Sheet、OutputComposition 接進
> `SpektraShotViewModel` 與 `MainActivity` 導航，
> 讓使用者真的能走完「建立底片卷 → 拍攝 → 加入 Frame → 查看整卷 → 出接觸印相」。

具體切片順序：

1. `MainActivity` 導航加 `roll_list` / `roll_detail` / `contact_sheet` 路由
2. `SpektraShotViewModel` 持有 `FilmRollRepository`、`ContactSheetRepository`
3. `processCapturedFile` 成功後呼叫 `addPhotoToRoll()`（需有 active roll）
4. `renderExport()` 接 `OutputComposition.compose()`
5. Roll 詳情頁用 Coil 讀縮圖
6. 每步跑 `python scripts/kotlin_check.py`

---

## 5. 送上去

```sh
bash scripts/ghx.sh status
bash scripts/ghx.sh push
python scripts/ghx_tree_diff.py 8f36a4a30d3d <new_sha>
```

`ghx_push.py` 走 GitHub Git Data API，不需要 git 子行程。
推完一定核對 diff，確認沒有誤刪。

---

## 6. 會被問到的三個問題

**Q：為什麼沒有 APK？**
A：本執行環境封鎖子行程管道（`CreatePipe error=5`），Gradle 守護行程
無法啟動。這與專案本身無關。`ghx.sh` 能推送、`kotlin_check.py` 能驗型別，
但編譯成 APK 需要一個正常環境或 CI。

**Q：R8.1 算完成了嗎？**
A：不算。資料層完成且通過型別檢查，但使用者點不到那個畫面。
依 `AGENTS.md` §9，要有第 5 條（使用者能走到）才算完成。

**Q：效能有變好嗎？**
A：不知道。沒有實機，所有效能數字都是 `DEVICE_PENDING`。
本輪做的是**記憶體安全**（像素預算、快取上限），不是速度優化。
