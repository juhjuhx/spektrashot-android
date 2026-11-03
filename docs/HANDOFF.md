# Handoff — SpektraShot Android

## Current State (R7.4–R7.5)

- GitHub repo: https://github.com/juhjuhx/spektrashot-android (private)
- Branch: `main`
- R7.4–R7.5 delivered: full Darkroom control surface, recipe persistence,
  reprint routing, persistent session, device backend policy.

## What is implemented

### Darkroom (FILM / PRINT / DETAIL)
- FILM: Film Stock、Film Exposure EV、Push/Pull（Development Emulation）、
  Development Gamma、Film Format（half/35mm/645/6x6/6x7）、DIR Couplers。
- PRINT: Paper Profile（彩色／黑白／電影印片／Direct Scan）、Print Exposure、
  Magenta / Yellow Filtration、Preflash（0–1）、Glare、Direct Scan 提示。
- DETAIL: Grain amount、Halation amount / boost / scatter（scatter 0–1）、
  Glare、Render stats 顯示。
- 每個控制項都寫入 `FilmRecipe` → `spk_set_params` JSON → 重新渲染。
- Before/After 長按比較、實際引擎徽章（SPECTRAL/FAST）、渲染路徑徽章
  （Film Render / Paper Reprint / FAST）、Resize/Reset/Save Recipe。

### Render pipeline
- `RenderCoordinator` 以「目前編輯照片」為單位持有 Persistent SpectralSession。
- 來源識別使用 `PhotoResult.sourceKey`（photoId + path + size + mtime），
  不用 `Bitmap.hashCode`。
- 底片側參數未變、只有印相側改變 → `spk_reprint()`，重用 Native 負片。
- 底片側參數改變 → 完整 `spk_render()`，並更新 film fingerprint。
- 換照片會關閉舊 Session，不跨照片共用負片。
- 原圖 bitmap 有 LRU 快取（最多 2 張），slider 變動不重複解碼。
- 預覽依 `RenderBackendPolicy.previewMaxLongEdge` 縮圖解碼（低記憶體裝置
  1280／一般 2048／高階 2560），Full Export 仍從原始檔重新解碼。

### Recipe persistence
- `RecipeRepository`（SharedPreferences + JSON array，schemaVersion = 2）。
- Save / Load / Rename / Duplicate / Delete / Recent / Reset to Film Defaults。
- 舊版配方可載入，缺失欄位回退預設值。

### Export
- `renderExport()` 以原始檔案解碼、Native full tier、4:4:4 JPEG（ICC + EXIF），
  寫入 MediaStore（Pictures/SpektraShot）。
- SPECTRAL 失敗時回退 FAST，UI 會顯示實際執行引擎與錯誤原因。

### Device capability
- `DeviceCapabilityProfile`：API/ABI、記憶體、Vulkan device/limits、
  Camera2 RAW / sensor 像素。
- `RenderBackendPolicy`：`canUseSpectral`、`previewMaxLongEdge`、
  `exportMaxPixels`、`fitsStorageBuffer()`。
- RenderCoordinator 實際使用 policy 決定是否走 SPECTRAL 與預覽解碼尺寸。

## Build / test

- `./gradlew assembleDebug` PASS
- `./gradlew testDebugUnitTest` PASS（15 tests: 7 + 8）
- Native CMake build PASS（arm64-v8a）

## Known limitations / next

1. `grainScale` 尚未有實際 Native 對應，UI 不提供可操作滑桿（避免無效控制）。
2. Adaptive layout 目前以「預覽優先 + 控制區可捲動」為主，
   tablet/landscape 的並排版型仍可再加強。
3. 無實機（vivo X200 Pro）可測 → 所有裝置行為標記 DEVICE_PENDING。
4. R8 尚未開始：Film Roll、Contact Sheet、Film Edge、Date Imprint、
   Half Frame 已是資料層可選格式但 UI/輸出流程未完成、RAW/DNG、Camera Skins。

## Blockers

- 無實機可做 on-device smoke test（DEVICE_PENDING）。
