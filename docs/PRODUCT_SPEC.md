# SpektraShot — Product Specification (R8)

> 本文件是產品功能的**唯一權威入口**。取代 `archive/PRODUCT_SPEC_R7_R8.md`（R7 觀點）。
> 每個「已完成」項目都對應實際程式碼；未實機驗收者標 `DEVICE_PENDING`。
> 版本歷程見 `ROADMAP.md`，缺陷與修復進度見 `R8_REVIEW_FINDINGS.md`。

---

## 1. 產品是什麼

SpektraShot 是一個**完全離線、local-first** 的 Android 底片攝影 App。
它不是套 LUT 的濾鏡相機：它以 SpektraLab（C++20 / Vulkan Compute）做**物理光譜模擬**
——曝光、顯影耦合、Grain、Halation、DIR、相紙印相、Preflash、掃描——再輸出 JPEG。
Android 端為 Kotlin + Jetpack Compose Material 3，相機為 CameraX（Camera2 Interop）。

R8 把產品從「單張即拍即顯影」推進成**真正的底片卷工作流**：
整卷拍攝（不逐張顯影）→ 收卷 → 整卷批次光譜沖印 → Contact Sheet → 單格再編輯 → 匯出。

**不變的技術基底**：Kotlin、Compose M3、CameraX、Camera2 Interop、JNI、SpektraLab C++20、
Vulkan Compute、Local-first。**不加入**伺服器、登入、雲端同步、遠端渲染。

---

## 2. 核心拍攝顯影管線

### 2.1 Single Shot（即拍即顯影，R7 保留）
```
CameraX ImageCapture → JPEG（持久化）→ RenderCoordinator
  → FAST 預覽 / SPECTRAL_PREVIEW / SPECTRAL_FULL
  → DarkroomScreen（FILM / PRINT / DETAIL 調整、Before/After）
  → OutputComposition（非破壞式邊框／日期／畫幅）→ MediaStore 匯出
```

### 2.2 Film Roll（整卷拍攝 → 批次沖印，R8 主線）
```
建立底片卷（指定 Film Stock / ISO / 畫幅 / 容量）
  → 逐格拍攝：只持久化原始檔 + Frame 中繼資料（**不做逐張光譜顯影**）
  → 容量滿 / 使用者提前收卷 → AWAITING_DEVELOPMENT
  → 使用者按「整卷顯影」→ WorkManager 唯一工作（KEEP，不重複）
  → 逐格 RenderCoordinator.renderExportAwait()（SPECTRAL_FULL）
      · 原子提交（Room withTransaction：photos + roll_frames 同步）
      · OutputComposition 後疊加
      · 成片寫入 getExternalFilesDir(PICTURES)/SpektraShot/developed
  → Roll DEVELODED / PARTIALLY_DEVELOPED / ERROR
  → Contact Sheet / 單格再編輯 / JPEG 匯出
```

**誠實不變式**：FAST 回退（引擎非 SPECTRAL 或 tier 非 SPECTRAL_FULL）會被標記為
`developed_fast` 並在 UI 顯示「降級為 FAST 輸出」警告；不會被當成完整光譜成片。
詳見 `DevelopmentStatusPolicy.kt`、`BatchDevelopmentCoordinator.kt`。

---

## 3. 已交付功能（對應程式碼）

| 里程碑 | 功能 | 關鍵程式碼 |
| --- | --- | --- |
| R7 | FilmRecipe 與 Native 光譜參數整合 | `model/FilmRecipe.kt`、`render/RenderCoordinator.kt` |
| R7 | 底片／相紙／曝光／顯影／Grain／Halation／DIR／印相濾色／Preflash | `model/FilmRecipe.kt`、Native SpektraLab |
| R7 | Persistent SpectralSession、JNI Reprint、Negative Reuse | `render/RenderCoordinator.kt`、`engine/SpektraLabEngine.kt` |
| R7 | Material 3 FILM／PRINT／DETAIL 暗房、Before/After、渲染狀態 | `ui/DarkroomScreen.kt` |
| R7 | 本地 Film Recipes、DeviceCapabilityProfile、RenderBackendPolicy、SPECTRAL_FULL JPEG、MediaStore | `library/RecipeRepository.kt`、`render/RenderBackendPolicy.kt`、`ui/SpektraShotViewModel.kt` |
| R8.0 | MediaStore 寫入成功判定（P0-A）、README／授權更新（P0-B） | `saveFileToMediaStore()`、`README.md`、`THIRD_PARTY_NOTICES.md` |
| R8.1 | Film Roll：Room 持久化底片卷與 Frame、建立／重命名／選擇／詳細／封面／空狀態、容量限制 | `library/FilmRollEntity.kt`、`FilmRollDao.kt`、`FilmRollRepository.kt`、`FilmRollUseCase.kt`、`ui/FilmRollScreen.kt` |
| R8.1 | 135 / 120 定量底片卷預設（135=36/24、half=72/48；120 6x4.5=15/16、6x6=12、6x7=10、6x9=8） | `library/FilmRollPresetCatalogue.kt` |
| R8.2 | Contact Sheet：縮圖網格、幀號／底片名／卷名／日期、JPEG/PNG 匯出、不重跑完整顯影 | `library/ContactSheetCompositor.kt`、`ContactSheetRepository.kt`、`ui/ContactSheetScreen.kt` |
| R8.2 | 整卷批次光譜顯影（WorkManager、原子提交、FAST 誠實、資源釋放、重試／部分完成） | `library/BatchDevelopmentCoordinator.kt`、`DevelopmentStatusPolicy.kt` |
| R8.3 | Film Format / Film Edge / Date Imprint / Border / Crop：非破壞式輸出後疊加，不改 Vulkan 核心 | `render/OutputComposition.kt` |
| R8.4 | RAW / DNG：Camera2 RAW_SENSOR 能力閘門、DngCreator 產出真 DNG、RAW+JPEG 明確 `DEVICE_PENDING` | `camera/DngCaptureSession.kt`、`camera/RawCaptureCapabilities.kt`、`camera/RawInputModule.kt`、`camera/CaptureQualityPolicy.kt` |
| R8.4 | P0 持久化：原始檔不再只留 cacheDir，寫入前搬到 `getExternalFilesDir(PICTURES)` | `library/CaptureAssetPolicy.kt`、`FilmRollUseCase.kt` |
| R8.5 | Adaptive UI：平板／展開摺疊／橫向並排暗房（600dp、60/40）、字級縮放、间距決策 | `ui/AdaptiveLayoutPolicy.kt`、`ui/DarkroomScreen.kt`、`ui/MainActivity.kt` |
| R8.5 | CameraSkins：4 個原創外觀（Material 3 / 機械 SLR / 經典旁軸 / 拍立得）共用同一相機與引擎 | `ui/theme/CameraSkinCatalog.kt`、`ui/SpektraShotTheme.kt` |
| R8.5 | Multi-Lens：Camera2 實體鏡頭掃描、等效焦距、ZoomStopRow 真實鏡頭切換 | `camera/CameraCapabilityScanner.kt`、`CameraCatalog.kt`、`CameraManager.kt` |

---

## 4. 底片卷資料模型（R8.1）

`FilmRollEntity`：rollId、name、filmStock、iso、filmFormat、recipeId、createdAt、
capacity / exposedCount / remainingCount、coverImageUri、status、loadedAt / finishedAt / developedAt、
developmentRecipeId、cameraId / lensId。

`PhotoEntity`：photoId、rollId、frameNumber、originalAssetUri、processedAssetUri、
recipeSnapshotJson、captureTimestamp、renderStatus、cameraId / lensId、
focalLengthMm / equivalentFocalLengthMm、iso、shutterSpeed。

`RollFrameEntity`：`(rollId, frameNumber)` 複合主鍵、photoId、original/processedAssetReference、
recipeSnapshotJson、captureTimestamp、renderStatus。

**狀態機**：
`NEW → LOADED → EXPOSING → FULL | FINISHED_EARLY → AWAITING_DEVELOPMENT → DEVELOPING → DEVELOPED | PARTIALLY_DEVELOPED | ERROR → ARCHIVED`

- `reserveNextFrame()` 以原子方式保留幀號，避免併發拍攝重複。
- 原圖與成片皆持久化於 app 外部儲存，**不依賴 `cacheDir`**（見 `CaptureAssetPolicy`）。
- Contact Sheet 縮圖使用快取縮圖，**不載入整卷 Full Resolution Bitmap**。

---

## 5. 畫幅與輸出合成（R8.3）

分清兩件事：
- **Native Film Format**：影響光譜底片模型中的物理尺寸與顆粒比例（`FilmRecipe.filmFormatMm`）。
- **Output Composition**：邊框、日期、Film Edge、幀號、Crop（`OutputComposition.kt`），
  在 Native 顯影**之後**以 Bitmap 合成，屬於排版操作，不塞進 Vulkan 光譜核心。

`presetForRecipe()`：`filmFormatMm` 0.1–20 → HALF_FRAME、20.1–40 → FRAME_35MM、
40.1–60 → MEDIUM_66、60.1–65 → MEDIUM_645、其餘 → MEDIUM_67。
配方無任何合成設定時 `compose()` 原樣回傳（零重編碼）。

---

## 6. RAW / DNG（R8.4）

- **能力閘門**：`RawCaptureCapabilities.probe()` 讀 `REQUEST_AVAILABLE_CAPABILITIES_RAW`
  與 `SCALER_STREAM_CONFIGURATION_MAP.getOutputSizes(RAW_SENSOR)`；不支援時誠實退回 JPEG(max)
  並給 `downgradeReason`，**絕不把 JPEG 重新包裝標成 RAW**。
- **產出**：`DngCaptureSession` 用 Camera2 `openCamera` + `ImageReader(RAW_SENSOR)` +
  `TEMPLATE_STILL_CAPTURE` + `DngCreator(chars, TotalCaptureResult).writeImage(...)` 寫真 DNG；
  只接受 `image.format == RAW_SENSOR`。
- **不黑畫面**：切到 Camera2 前 `unbindAll()`，結束後無條件 `bindPreviewAndCapture()` 還原預覽。
- **線性 RAW**：`RawInputModule` 以 byte-order-aware 方式辨識 DNG（II / MM TIFF）；
  Batch Development 對 ValidDng 標註「平台 sRGB 解碼、線性 RAW ISP = `DEVICE_PENDING`」，
  不把 OEM ISP 過的 JPEG 當線性 RAW 重複處理。
- **RAW+JPEG 同步擷取**需 HAL 支援，標 `DEVICE_PENDING`；本輪先交付 DNG。

---

## 7. 多鏡頭（M3）

`CameraCapabilityScanner` 以 Camera2 掃描實體鏡頭，計算 35mm 等效焦距
（`focalMm * 43.2666 / sensorDiagonalMm`），誠實標註 null（不捏造）。
`CameraCatalog.uiZoomStops()` 去重後提供真實焦段；`ZoomStopRow` 顯示相對主鏡倍率
（如 0.6× / 1× / 2×），選中態落在**實際綁定**的鏡頭（退階時不說謊）。
`CameraManager.selectLens()` 透過 `Camera2CameraInfo` 綁定指定 cameraId。

---

## 8. 自適應 UI 與 CameraSkins（R8.5）

- `AdaptiveLayoutPolicy`：≥600dp 時暗房並排（預覽 0.6 / 控制 0.4），窄螢幕維持堆疊；
  Expanded 寬度 28dp 間距、Compact 高度 2dp 垂直留白；字級一律 MaterialTheme / sp。
- `CameraSkinCatalog`：4 個原創外觀，`LocalCameraSkin` 為全 App 共用的單一狀態。
  **換 Skin 不重建 CameraManager / FilmRecipe / FilmRoll / RenderCoordinator**，
  不引入 Three.js。

---

## 9. 明確不做的邊界

- 不加入登入、雲端同步、遠端渲染、伺服器。
- 不把整合後的 App 整體標成 Apache-2.0（見 `THIRD_PARTY_NOTICES.md` 的 GPL-3.0 義務）。
- 不在無實機時捏造 Vulkan / CameraX 實機行為或效能提升比例。
- 不為了架構漂亮全面重寫 R7 的 Persistent Session / Reprint / Source Cache / Backend Policy。

---

## 10. 尚未完成 / 裝置待驗

- **DEVICE_PENDING**：X200 Pro 等實機的 Vulkan 首次／預熱渲染、Reprint、Full Export、
  RAW 處理、多鏡頭實體綁定；無實機時僅交付診斷與 JSON 匯出。
- `Grain Scale` 尚無有效 Native 對應，UI 未開放該控制（沿用 R7 已知限制）。
- Android Instrumentation / E2E Test 仍不足（現為 74 JVM tests）；實機為主的路徑待補。
- 詳細待辦見 `R8_TODO.md`、下一版本 Backlog 見 `ROADMAP.md`。
