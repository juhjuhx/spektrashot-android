# SpektraShot — Architecture (R8)

> 本文件是 Android／Native／Vulkan／Storage／Camera 資料流的**唯一權威入口**。
> 取代 `archive/ARCHITECTURE_R6.md`（R6 觀點，仍保留於 archive 供歷史對照）。
> 所有路徑相對於 `app/src/main/`。設計取捨見 `ADR/`。
> R10（2026-11-26）：Native Engine 語言/C ABI **維持現狀**（C++20 + 手寫 C ABI，見
> [ADR-007](ADR/ADR-007-rust-port-evaluation.md)）；無實證瓶頸前不移植 Rust。

---

## 1. 分層與依賴方向（R8 §9 原則）

```
UI / CameraSkin                       app/ui/, app/ui/theme/
        │  (Compose state, 只呼叫 ViewModel / UseCase)
        ▼
ViewModel / Use Cases                 app/ui/SpektraShotViewModel.kt
        │                            app/library/FilmRollUseCase.kt
        ├── FilmRollRepository        app/library/FilmRollRepository.kt  ── Room
        ├── RecipeRepository          app/library/RecipeRepository.kt    ── 本地 JSON
        ├── PhotoRepository / DAO     app/library/FilmRollDao.kt        ── Room
        ├── ContactSheetRepository   app/library/ContactSheetRepository.kt
        └── RenderCoordinator        app/render/RenderCoordinator.kt
                    │
                    ├── FAST Backend            app/render/FastRenderer.kt
                    └── SpectralSession          app/engine/SpektraLabEngine.kt
                                │
                                ├── JNI              app/src/main/cpp/spektralab/jni/spektralab_jni.cpp
                                └── SpektraLab C++20 / Vulkan Compute
                                            (libspektrafilm_engine.so, libjpeg-turbo, volk)
```

**不變式**：
- Film Roll、照片資料庫、Contact Sheet **不直接操控 JNI Global Result**。
- 原本 RenderCoordinator 的職責集中在渲染排程與 Session；R8 是加法，不是推倒重建。
- `CameraSkin` 只負責呈現，所有 Skin 共用同一 CameraManager / FilmRecipe / FilmRoll / RenderCoordinator。

---

## 2. UI 層（Kotlin / Jetpack Compose Material 3）

| 檔案 | 職責 |
| --- | --- |
| `java/com/spektrashoot/app/ui/MainActivity.kt` | 單一 NavHost／畫面切換、`WindowSizeClass`、`activeSkin`（`mutableStateOf`）、權限、 OEM 拍攝 |
| `java/.../ui/CameraScreen`（同檔） | 取景、快門、底片膠捲 LazyRow、ZoomStopRow、QualityModeChip、Skin 切換 |
| `java/.../ui/DarkroomScreen.kt` | Before/After、FILM/PRINT/DETAIL、配方對話框、存檔；`PreviewPane` / `ControlPanel` 共用給並排與堆疊 |
| `java/.../ui/FilmRollScreen.kt` | Roll List／Create／Rename／Select／Detail／Frame Gallery／DevelopmentActionBar |
| `java/.../ui/ContactSheetScreen.kt` | 縮圖網格、欄列設定、匯出 |
| `java/.../ui/AdaptiveLayoutPolicy.kt` | 600dp 並排門檻、0.6/0.4 權重、間距決策（純 Kotlin、可 JVM 測） |
| `java/.../ui/theme/CameraSkin.kt` / `CameraSkinCatalog.kt` | 13 個顏色／字串欄位；4 個原創外觀 + byId/next |
| `java/.../ui/SpektraShotTheme.kt` | `LocalCameraSkin = staticCompositionLocalOf`，把 skin 注入整個 composition tree |

**狀態**：`SpektraShotViewModel` 持有 UI state（`mutableStateOf`）、`rollScope`（Main.immediate）、
`batchDevCoordinator`、`batchProgress`。WorkManager 的阻塞 `.get()` 一律包在
`withContext(Dispatchers.IO)`，不佔用主執行緒。

---

## 3. 相機層（CameraX + Camera2 Interop）

| 檔案 | 職責 |
| --- | --- |
| `java/.../camera/CameraManager.kt` | 生命週期綁定、`Preview` + `ImageCapture`、鏡頭選擇、品質模式、JPEG/DNG 拍攝 |
| `java/.../camera/CameraCapabilityScanner.kt` | Camera2 掃描實體鏡頭、等效焦距（`focalMm*43.2666/sensorDiagonalMm`）、RAW 能力 |
| `java/.../camera/CameraCatalog.kt` | `backLensOptions` / `frontLensOptions` / `mainBackLens` / `uiZoomStops()` / `toJson()` |
| `java/.../camera/LensDescriptor.kt` | 鏡頭資料類別 + `LensType`（<24 UW、<70 MAIN、<150 TELE、else PERISCOPE） |
| `java/.../camera/CameraSelectionPolicy.kt` | 指定鏡頭 → 退階鏈，`SelectionResult(requestedLens, boundLens, fellBack, reason)` |
| `java/.../camera/CaptureQualityPolicy.kt` | `QualityMode` → `CaptureQualityDecision(captureMode, outputFormatLabel, requiresDngPath, downgradeReason)` |
| `java/.../camera/RawCaptureCapabilities.kt` | `REQUEST_AVAILABLE_CAPABILITIES_RAW` + `RAW_SENSOR` 輸出尺寸探測 |
| `java/.../camera/DngCaptureSession.kt` | Camera2 `RAW_SENSOR` → `TotalCaptureResult` → `DngCreator.writeImage()` → DNG |
| `java/.../camera/RawInputModule.kt` | byte-order-aware TIFF/DNG 探測（II/MM），`describePipelineStage()` |

**JPEG 路徑**：`CameraManager.takePhoto()` → `ImageCapture.takePicture(OutputFileOptions,...)` →
callback 在主執行緒 → `SpektraShotViewModel.processCapturedFile()`。

**RAW 路徑**（`qualityDecision.requiresDngPath == true`）：
`RawCaptureCapabilities.probe()` 能力閘門 → main `unbindAll()`（避免 CameraX/Camera2 搶相機）→
背景 `DngCaptureSession.capture(outFile, facing, preferredCameraId)` →
`RawInputModule` 診斷 → **無論成敗** main `bindPreviewAndCapture(owner)` 還原預覽 →
成功 `onSuccess` / 失敗 `onError("RAW_SENSOR_UNSUPPORTED: ... / DEVICE_PENDING")`。

---

## 4. 資料層（Room / 本地持久化）

`FilmRollDatabase : RoomDatabase()`（companion `getInstance(context)`），v2 → migration 1→2。
DAO `FilmRollDao`（`@Dao interface`）提供 `insertPhoto`（`onConflict=REPLACE`）、`insertFrame`、
`reserveNextFrame()`（原子）、`updateRollCover`、`updatePhotoDevelopment` / `updateFrameDevelopment`、
`finishRollWithError`。

**原子提交**（M1-B）：`FilmRollRepository.commitDevelopedFrame()` 用
`androidx.room.withTransaction { dao.updatePhotoDevelopment(...); dao.updateFrameDevelopment(...) }`
—— process death 不會留下「developed 但無 processedAssetUri」的孤兒列。

**持久化資產**（M4-A P0）：`CaptureAssetPolicy.persistentDir()` =
`getExternalFilesDir(Environment.DIRECTORY_PICTURES)/SpektraShot/originals`；
`FilmRollUseCase.persistAsset()` 在寫入 Room 前把 cacheDir 來源複製過去並驗證長度，
`persistentName()` 保留 `.dng` 副檔名。失敗只記 warning、不中斷拍攝（來源仍可用）。
成片寫入 `.../PICTURES/SpektraShot/developed`。

**RecipeRepository**：小型本地 FilmRecipe JSON 倉庫（R7 保留），R8 以相容層共存，
不強迫一次全部遷移到 Room。`rename()` 同步更新外層 `name` 與 `recipeJson.recipeName`（R8-F05）。

---

## 5. 渲染層（RenderCoordinator）

`RenderCoordinator`（每個長生命週期實例一個 `Executors.newSingleThreadExecutor()` + main Handler）：
- 三種後端：`FAST`（ColorMatrix 快速預覽）、`SPECTRAL_PREVIEW`、`SPECTRAL_FULL`。
- `RenderBackendPolicy`：裝置能力 → 後端選擇、`exportMaxPixels` / `fitsStorageBuffer()` 記憶體預算。
- `SpectralSession`：Persistent Session、Reprint、Negative Reuse（R7 有效資產，不重寫）。
- `renderExport(sourceFile, recipe, outputFile, onComplete)`：在 renderExecutor 執行，
  callback 回 Main；SPECTRAL 路徑 `SpectralEngine.openSession(bitmap).exportJpeg(quality=95, tier="full")`。
- `renderExportAwait()`（`app/render/RenderExportAwait.kt`）：`suspendCancellableCoroutine` 轉接，
  供 WorkManager worker 逐格等候；取消時僅丟棄結果（Native 無 `spk_cancel`）。
- `shutdown()`（M1-D）：`cancel() → clearCaches() → renderExecutor.shutdown()`，
  由短生命週期的 batch worker 在 `finally` 呼叫；長生命週期 ViewModel 實例**不可**呼叫。
- `OutputComposition`（`render/OutputComposition.kt`）：Native 顯影**之後**的 Bitmap 排版
  （邊框／日期／Film Edge／幀號／Crop），`compose()` 無設定時原樣回傳。

### JNI / Native 邊界
- `app/src/main/cpp/spektralab/jni/spektralab_jni.cpp`：`nativeExportJpeg` 使用**區域**
  `spk_result result{}`，不與全域 `static spk_result g_result{}` 爭用 → 批次匯出可安全排隊。
- 全域 result slot 風險僅限 `renderBegin / copyArgbRange / reprint` 預覽路徑，
  由 `SpektraLabEngine.Session` 的 `private static final Object RENDER_LOCK` 同步（單呼叫粒度）。
  詳見 `ADR/ADR-004-jni-global-result-slot.md`。R8 保持單執行緒，不無故大改 ABI。
- Fast fallback 由 `DevelopmentStatusPolicy` 誠實標記，見 `ADR/ADR-003-native-invalidation-authority.md`。

---

## 6. 批次顯影（WorkManager）

`app/library/BatchDevelopmentCoordinator.kt`：
- `enqueue(rollId, recipe)`：唯一工作名 `devroll_<rollId>`，`ExistingWorkPolicy.KEEP`
  （重複點擊不取消進行中），指數退避；`getWorkInfosForUniqueWork(...).get()` 只在 IO 執行。
- `CoroutineWorkerCompat.doWork()`：
  `FilmRollDatabase.getInstance` → `FilmRollRepository` → `getRoll` / `getPhotosByRoll` /
  `getFramesByRoll`（一次預載，`associateBy` 避免 O(n²)）→ `startDevelopment` →
  逐格 `renderExportAwait` + `OutputComposition` + `commitDevelopedFrame`（原子）→
  `setProgress` → `completeDevelopment` / `updateRollStatus(PARTIALLY_DEVELOPED)` / `finishRollWithError`。
- `isStopped` → `Result.retry()`（process death 後只重跑未完成的格）。
- `observeProgress()`：`Flow<BatchProgressState>`，`flowOn(Dispatchers.IO)`、500ms 輪詢；
  `fastFallback` 由 `PROGRESS_FAST` 傳到 UI（`DevelopmentActionBar` 顯示降級警告）。
- `hasActiveWork()`：process-death 重新進入畫面時重新掛上進度觀察。

---

## 7. Contact Sheet

`ContactSheetCompositor`（純 Bitmap 操作，可單獨測試）+ `ContactSheetRepository`（Room 記錄）
+ `ContactSheetScreen`。以 Film Roll 為資料來源，使用快取縮圖，**不重跑 SpektraLab 光譜顯影**。
支援不同張數、缺失照片、不同比例、手機／平板、橫向／直向，輸出 JPEG/PNG 並保留
底片與 Frame 資訊。

---

## 8. 裝置分級與品質分級（沿用 R7）

| 層級 | 條件 | 行為 |
| --- | --- | --- |
| Tier A | Vulkan 可用、compute limits 足夠 | SPECTRAL_FULL |
| Tier B | Vulkan 可用但受限 | SPECTRAL_PREVIEW |
| Tier C | 無 Vulkan | FAST-only fallback（誠實標記，不冒充光譜） |

`FAST` / `SPECTRAL_PREVIEW` / `SPECTRAL_FULL` 的排程見 `RenderBackendPolicy`；
50MP 等大型來源的輸出策略見 `ADR/ADR-006-export-pixel-budget.md`。

---

## 9. 執行緒模型

| 工作 | 執行緒 |
| --- | --- |
| CameraX Preview / UI state | main |
| `ImageCapture` callback | CameraX executor → main Handler |
| Native Vulkan 呼叫 | RenderCoordinator 專用 single-thread executor |
| Batch Development | WorkManager `CoroutineWorker`（Dispatchers.Default） |
| Room 寫入 | suspend DAO（Room 自帶 executor） |
| WorkManager `.get()` 阻塞呼叫 | `withContext(Dispatchers.IO)`（不可在 main） |

---

## 10. 建置與 CI

`app/build.gradle.kts`：AGP 8.13.2 / Kotlin 2.3.0 / JDK 17 / compileSdk 36 / minSdk 30 /
NDK 29.0.14206865 / CMake 3.22.1 / abiFilters `arm64-v8a`；
Room 2.8.5 以 **KAPT**（`id("org.jetbrains.kotlin.kapt")` + `kapt(libs.androidx.room.compiler)`）處理；
WorkManager `work-runtime-ktx` 2.10.1；CameraX 1.4.0。

`.github/workflows/ci.yml`：JVM Tests → Lint → Native CMake Build → Assemble Debug APK →
APK SHA-256 → Upload APK Artifact。**不寫死 SDK 絕對路徑**；跨機器重建見 `BUILDING.md`。

> 歷史教訓（M0）：Room 2.6.1 內 jarjar 的 kotlinx-metadata-jvm 只認 ≤2.0.0，
> Kotlin 2.3.0 產生 metadata 2.3.0 → `kaptDebugKotlin` 崩潰。升級 Room 2.8.5 後修復。
> KSP 版本字串 `2.3.0-1.0.29` 不存在（KSP2 為 `2.3.0`..`2.3.13`），勿再引用。
