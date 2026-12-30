# DAZZ 清潔室研究 R1 — PTC RESEARCH D00-DAZZ

> 來源工單：https://github.com/juhjuhx/spektrashot-android/issues/90
> 研究分支：`docs/dazz-clean-room-r2`（基於最新 main `380a89888324682832feb354040ec35f6837d5c0`，docs-only 差異；前版 `research/dazz-clean-room-r1` head `2dfe805` 依初審意見不合併）
> 樣本：匿名 `OWNER_SAMPLE`（Owner 合法交付之 APK 本體；本檔僅記錄其 SHA-256／版本／簽章與工具證據，不記錄本機路徑；原始檔案與原始 log 留本機）
> 執行：Mira PI 科研助理（獨立 Craft Anything / clean-room 研究）；研發審查助理另會話核驗證據。
> 產出限制：僅本文件、`DAZZ_CLEAN_ROOM_R1.json`、`DAZZ_BENCHMARK_PROTOCOL_R1.md` 三份；不發布 APK、不 merge、不修改產品程式碼/CI/現役分支；不繞過 DRM、付費功能、加密資產或授權檢查；不抄襲專有資產。

---

## 0. 摘要（TL;DR）

- **D0 身分和輸入**：已辨識並完成 Owner 交付樣本 `OWNER_SAMPLE`（SHA-256 `61e64b232c55a19bb7293fb67fe23dde5bad4af9ff48190a6bf14bd8cf9a0a7d`，53,527,300 bytes）的靜態鑑識；apksigner v2 簽章驗證通過，版本 `com.camerafilm.lofiretro` 5.0.56 / vCode 559。**重要差異**：該 APK 套件名與標籤為 `com.camerafilm.lofiretro` / "OMO Rolls"，**並非**工單所指官方 Dazz (`com.dazz.cam.vintage.camera`，DAZZ PTE. LTD.)。**官方 Dazz 本體仍待**（`APK_BYTES_PENDING`，若 Owner 提供官方同名 App 之合法正版樣本）；本樣本只能作為同類產品獨立對照，其靜態證據不得當作 Dazz 內部架構證明。hash/簽章驗證只證檔案完整性，不證原廠來源。
- **D1 可重復靜態鑑識**：已在隔離唯讀暫存目錄完成，使用 apksigner / aapt2 / apkanalyzer / Python zipfile，未解包越界、未外洩反編譯原始碼、內部字串、憑證、付費素材、LUT、noise 貼圖、shader 或 UI 資產。詳細見 D1 與 `DAZZ_CLEAN_ROOM_R1.json`。
- **D2–D6**：無實機（X200 Pro / MIAD01 未連接）且未安裝該 App，故 D3 黑盒試驗與 D4 速度/記憶體實測標記 `NOT_EXECUTED`；D2 產品圖譜僅以公開商店頁面為參考，標記 `SOURCE/HYPOTHESIS`。D5 轉化為 SpektraShot 設定與 D6 驗收/回流已依 #88 與既有光譜管線給出 KEEP/REUSE/REFACTOR/REJECT 建議與驗收門檻。

---

## D0 身分和輸入（Identity & Input）

| 項目 | 值 | 來源 / 工具 |
|------|-----|-------------|
| 樣本 | `OWNER_SAMPLE`（Owner 合法交付之 APK 本體，本機保留，不記錄路徑） | Owner 交付 |
| SHA-256 | `61e64b232c55a19bb7293fb67fe23dde5bad4af9ff48190a6bf14bd8cf9a0a7d` | 工具實算 SHA-256（本機 log 留查） |
| 體積 | 53,527,300 bytes（約 53.5 MB） | 檔案系統 |
| 套件名 | `com.camerafilm.lofiretro` | `aapt2 dump badging` / `apkanalyzer manifest print` |
| 應用標籤 | `OMO Rolls` | `aapt2 dump badging` |
| versionCode | 559 | `aapt2 dump badging` |
| versionName | 5.0.56 | `aapt2 dump badging` |
| compileSdk / targetSdk / minSdk | 36 / 36 / 24 | `aapt2 dump badging` / manifest |
| 簽章驗證 | v2 scheme PASS；1 位簽署者 | `apksigner verify --print-certs -v` |
| 簽署者 DN | CN=mons, OU=mons, O=mons, C=US | apksigner |
| 簽署者 cert SHA-256 | `58254fe878a3778f63813673c1580e6c5ad9b7d88ef7bfcd0a14cec05165cc24` | apksigner |
| 金鑰演算法 | RSA 2048 bits | apksigner |
| 是否官方 Dazz | **不能確認亦不能排除**（樣本為 OMO Rolls；官方 Dazz 本體 `APK_BYTES_PENDING`） | 套件名 `com.camerafilm.lofiretro` ≠ 官方 `com.dazz.cam.vintage.camera` |

**D0 結論**：已辨識提供樣本（`OWNER_SAMPLE`）：SHA-256 已記錄、apksigner v2 驗證通過、package/版本/簽章已記錄——但 hash/簽章只證**檔案完整性**，不證**原廠來源**。該樣本 package `com.camerafilm.lofiretro` / 標籤「OMO Rolls」與工單參考的官方 Dazz (`com.dazz.cam.vintage.camera` / DAZZ PTE. LTD.) 不符，**不能確認亦不能排除其為官方 Dazz**；官方 Dazz 本體研究維持 `APK_BYTES_PENDING`。是否將此 OMO Rolls 樣本保留為同類產品獨立對照，由 Owner 確認；後續研究不以「這是官方 Dazz」為前提，其靜態證據不得當作 Dazz 內部架構證明。

---

## D1 可重復靜態鑑識（Reproducible Static Forensics）

### D1.1 方法與工具
- 工作目錄：隔離唯讀暫存目錄；僅對原件唯讀讀取，不安裝、不執行、不越界解包。
- 工具與版本：
  - `apksigner` (Android SDK build-tools 35.0.0)：`verify --print-certs -v`
  - `aapt2` (Android SDK build-tools 35.0.0)：`dump badging`、`dump manifest`
  - `apkanalyzer` (Android SDK cmdline-tools，JDK 17.0.2 執行)：`apk summary`、`manifest print`
  - Python `zipfile`（唯讀）：列舉 ZIP 成員、重複檢查、`testzip()` 完整性
- 原則：只列出事實與架構層推論；**不外傳任何反編譯原始碼、內部字串、憑證、付費素材、LUT、noise 貼圖、shader、UI 資產或 APK 本身**。

### D1.2 調查事實
| 調查項 | 事實 |
|--------|------|
| ZIP 成員總數 | 1831 |
| ZIP 完整性 (`testzip`) | 通過（無損壞） |
| 重複成員 | 0 筆（無重複路徑） |
| META-INF 成員 | 114 筆 |
| DEX 檔 | `classes.dex`、`classes2.dex`、`classes3.dex`（共 3 份） |
| `resources.arsc` / `AndroidManifest.xml` | 皆存在 |
| 頂層資源 | `res` 1085、`assets` 542、`lib` 32 |
| `minSdk` / `targetSdk` / `compileSdk` | 24 / 36 / 36 |
| 使用權限 | `com.android.vending.BILLING`、`CAMERA`、`RECORD_AUDIO`、`INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE`、`com.google.android.gms.permission.AD_ID`、`READ_EXTERNAL_STORAGE` (maxSdk 32)、`WRITE_EXTERNAL_STORAGE` (maxSdk 28) |
| 硬體功能宣告 | `android.hardware.camera` (required)、`autofocus`、`camera.front`、`microphone` |
| 可見框架依賴 | CameraX (camera2/core/lifecycle/video/view)、Compose Material3、Hilt、Room、WorkManager、Firebase/Play billing/ads/analytics、Yandex mobileads、AppMetrica |
| META-INF 佈建 SDK 痕跡 | Yandex mobileads、AppMetrica analytics、Firebase、Google Play billing（廣告/計費/分析 SDK 存在） |

### D1.3 推論（架構層，非確定事實）
- 具有相機、麥克風、網路與計費權限，符合一款「相機＋濾鏡/付費內容＋廣告」類 App 的典型權限集；`BILLING` 與廣告 SDK 痕跡顯示存在付費/訂閱與免費廣告雙軌商業化。
- 以 CameraX 為相機抽象層，Compose Material3 為 UI，原生庫 32 筆（`lib/`）暗示含 native 影像處理；但 native 庫名稱與功能屬內部資訊，未展開，不列入本報告。
- Dazz 官方文案聲稱部分機型可「保存負片後重處理曝光與色溫」，**本 APK 靜態資訊不足以確認其為 RAW 路徑或 Android 端是否已實作**，不得自行推定。

### D1.4 合規註記
未解包 DEX 內部、未反編譯、未提取內部字串、資產（LUT/noise/shader/UI）未被複製，未繞過任何付費或授權檢查。所有觀察僅限 APK 容器層與 manifest 可見部分。

---

## D2 觀測式產品圖譜（Product Flow Map）

此節僅以公開可引來源（Dazz 官方 App Store / Google Play 頁面說明、#88 FIMO/AGC 報告中的公開參考）整理，**未在本裝置上實測**，故標記 `SOURCE/HYPOTHESIS`。

| 環節 | 公開文案 / 參考 | 狀態 |
|------|----------------|------|
| 啟動與首次載入 | 商店頁面未披露細節 | NOT_EXECUTED |
| 選卷 / 換卷（135 / half / 120 / instant / CCD 分類） | 官方 iOS 文案涉及「風格/底片」概念 | SOURCE（未實測） |
| 焦段 / ISO / 快門 / EV / WB 調整 | 商店頁面未披露 | NOT_EXECUTED |
| capture → review → reprocess → export | 官方 iOS 聲稱「保存負片後重處理曝光與色溫」 | SOURCE；Android 是否為 RAW 不確定 |
| 快預覽 vs 全品質成品 | #88 FIMO 報告參考（預覽/成品分流） | SOURCE（非 Dazz 實測） |
| 直出 / 保留原片 | 未知 | NOT_EXECUTED |
| 背景恢復 | 未知 | NOT_EXECUTED |
| 付費功能劃界 | 商店頁面有內購項目（BILLING 權限印證） | SOURCE（具體付費牆未實測） |

**state transition（參考草圖，未驗證）**：
`啟動 → 選卷 → 取景/快預覽 → 快門(capture) → 成品預覽(review) → 重處理(reprocess，若支援) → 匯出(export/durable)`。每環節是否付費、是否平台差異，未確認，不列為事實。

---

## D3 自有圖像黑盒試驗（Black-box Image Test）

**狀態：`NOT_EXECUTED`**。原因：無已安裝且可合法使用的 App、無實機，且 Owner 未提供自攝/合成測試圖與可比較的風格樣本。依工單，不等待、不宣稱已逆向；試驗圖僅限具合法再利用權的自有圖，公開報告用合成圖、匿名統計或示意圖。

擬定條件（待 Owner 供 App 與圖後執行）：中性灰階、色卡與膚色、曝光階梯、黑背景亮點、平坦灰、斜邊、逆光、夜景；每條件 ≥5 次（隨機顆粒 ≥10 張）；記錄輸出尺寸、ICC/EXIF、JPEG/HEIF、均值/變異、暗部/高光 roll-off、色偏、顆粒 PSD 與亮度相依性、halo 半徑與曝光相依性、中心/邊緣差異；以未處理原片對照。

---

## D4 速度與記憶體實驗（Speed & Memory）

**狀態：`NOT_EXECUTED`**。原因：無 X200 Pro / MIAD01 實機（DEVICE_PENDING），無可安裝 App。依工單，沒有足夠樣本即 NOT_EXECUTED；iOS 與 Android 硬體差異不可當引擎速度證據；Dazz 不可見內部 stage 不猜測。

擬定量測（待裝置與 App 到位後執行）：與 SpektraShot 同裝置、相同解析度與輸出格式、同素材、冷啟＋暖啟、≥10 次；記錄 tap→首張可見 preview、tap→capture result、tap→可開啟 durable export、換卷→生效、連拍 5 張/20 張、p50/p95、峰值記憶體/熱狀態；分辨預覽快與匯出快。SpektraShot 端用現有 PerfLog/RenderBenchmarkFixture 逐段計時。

---

## D5 轉化為 SpektraShot 具體設定（KEEP / REUSE / REFACTOR / REJECT）

以下以 #88 FIMO/AGC 報告、D0–D4 事實、公開可授權上游（PhotonCamera、Spektrafilm/agx-emulsion、CameraX）交叉核實。保留原有 R6 光譜權威；不為了模仿而降品質、偷縮圖或取代為靜態濾鏡。只提出自有參數契約、預設名稱與獨立實作建議，**不能照抄商業產品**。

| # | 建議動作 | 分類 | 證據 / 置信度 | 現有類別或檔案 | 前置依賴 | 預期效益 | 對應 R6 任務 |
|---|----------|------|-------------|--------------|----------|----------|-------------|
| D5-01 | 快預覽與高品質成品雙軌，無重複解碼/編碼 | REUSE（架構已有） | #88 §3 FIMO preview/成品分流；SpektraShot `LiveFilmPreview`/`GlesFilmRenderer` | `render/LiveFilmPreview.kt`, `GlesFilmRenderer.kt`, `RenderCoordinator` | RenderCoordinator 序列化（R8-F10） | 降低預覽延遲，成品品質不受預覽路徑影響 | R6 既有預覽管線 |
| D5-02 | 底片/顯影/掃描/creative look 分層；原片與 recook recipe 可重現 | REFACTOR | #88 §5 FilmRecipe `SCHEMA_VERSION=6`、PostPrintTone、OutputComposition | `model/FilmRecipe.kt`, `finish/PostPrintTone.kt`, `OutputComposition.kt` | Recipe schema 升 v7（向下相容） | 風格與顯影分離，reproducible | R6-05 LookPreset |
| D5-03 | 分離 film roll、camera body、aspect、lens | REUSE | SpektraShot 架構已有 FilmRoll/ContactSheet/RenderCoordinator；#88 §5.1 FilmStockCatalogue | `model/FilmStockCatalogue.kt`, `RenderCoordinator` | 無 | 模組邊界清晰，避免第二套相機引擎 | R6-06 film pack |
| D5-04 | 自有光譜模型的曝光依賴 halation、grain、tone response、畸變與暗角 | REUSE | SpektraShot `params.hpp` ~98 欄位（SHOOT/PRINT）已含 halation/grain/density gamma；#88 §5.2 缺口：vignette/ chromatic aberration 尚無 recipe 層 | `app/src/main/cpp/spektralab/core/params.hpp` | R6-03 vignette/CA（可並行） | 物理優先、Look LUT 後綴 | R6-01 / R6-03 |
| D5-05 | 3D LUT 匯入＋強度＋預覽/輸出（Look LUT） | REUSE（參考後獨立實作） | #88 R6-01；PhotonCamera `CubeLutParser`/`LutConverter`（Apache-2.0）；FIMO 每卷自帶 LUT（僅參考架構，不複製資產） | `PostPrintTone` 之後、`OutputComposition` 之前之 GPU pass（新增） | LUT parser 與安全解壓（zip-slip 防護） | 「像 FIMO 一樣可玩」但保留物理 grain/halation | R6-01 |
| D5-06 | RAW 噪聲模型＋單幀降噪；3 幀合併 spike | REFACTOR（高風險） | #88 R6-02；AGC DNG S/O 噪聲模型（僅格式參考，不複製 `.c`）；PhotonCamera `RawLumaDenoiseCurve` | `RawLinearInput.kt` (LibRaw) | CaptureTuning JSON（R6-08）、X200 Pro 實機（DEVICE_PENDING） | 弱光噪點是最大畫質瓶頸 | R6-02 |
| D5-07 | CaptureTuning JSON（裝置/鏡頭分組） | REUSE（獨立實作） | #88 R6-08；PhotonCamera `RawTuningConfiguration` JSONC（Apache-2.0） | 新增 JSONC 設定層 | JSONC parser；未知欄位忽略與回退 | 安全的 AGC 風格「調參」替代方案（不做 memory patch） | R6-08 |
| D5-08 | LookPreset 庫＋匯入匯出（AGC 風格遷移，不 1:1） | REFACTOR | #88 R6-05；AGC 70 風格參數拓撲（命名參考，不照抄裝置記憶體 patch）；Argentroom 125 presets（分類參考） | 新增 `LookPreset` JSON | schema 驗證、未知欄位回退、越界 clamp | 風格可分享、可遷移，但獨立參數契約 | R6-05 |
| D5-09 | Film metadata / 場景標籤＋可安裝 film pack | REUSE（擴充） | #88 R6-06；FIMO bundle `data` metadata（僅結構參考，不複製資產／名稱） | `FilmStockCatalogue.kt`, `assets/resources/profiles/` | manifest.json schema/版本/授權/SHA-256；zip-slip 防護；不加密、不線上商店 | 可安裝、可驗證、可移除的 film pack | R6-06 |
| D5-10 | 16-bit / 無損匯出（TIFF/PNG） | REFACTOR | #88 R6-04；Argentroom 16-bit PNG/TIFF/32F TIFF | 匯出固定 `.jpg`（需新增） | Android Bitmap 16-bit 限制（可能需 native libtiff/自寫 PNG） | 暗房母片與無損工作流 | R6-04 |
| D5-11 | 鏡頭暗角＋橫向色散（Shoot 層） | REFACTOR | #88 R6-03；`view_process.cpp:79-80` 現有 view-only vignette 數學可重用 | `params.hpp` 無 vignette/chromatic 欄位 | schema v7；GPU/native 徑向 cos⁴ / 多項式暗角 | 物理光學而非靜態濾鏡 | R6-03 |
| D5-12 | GPU/CPU 對齊與效能 gate | REUSE | #88 R6-09；Kiro `gpu_vulkan_lut_di.cpp`；SpektraShot `SpectralSelfTest` | `render/SpectralSelfTest.kt` | 合成小圖 CI 測試 | 所有 GPU 改動的 parity 與效能不回歸 | R6-09 |

**原則重申**：保留原有 R6 光譜權威；不為了模仿而降品質、偷縮圖或取代為靜態濾鏡；不抄襲專有資產或繞過付費限制。

---

## D6 獨立驗收與回流（Acceptance & Feedback）

### D6.1 驗收門檻
- `git diff --check` 通過；僅提交白名單三檔（`docs/research/DAZZ_CLEAN_ROOM_R1.md`、`.json`、`.md`）。
- `DAZZ_CLEAN_ROOM_R1.json` 可解析；每筆 evidence 引用可追溯（source_url/version、classification、confidence）。
- 無私有二進位、無反編譯輸出、無內部字串/憑證/付費素材進入公開 repo。
- 大檔、測試圖、原始靜態輸出保留本地獨立資料夾，不上公開 repo / 雲端掃描服務；清理自己已確認可重建的暫存，不觸碰 Owner 原件。

### D6.2 回流映射
- PI 比對最新 main，合併研究結論（非 APK），更新 D00 / F01 / P01 / L02 任務映射。
- 實質新需求經 PI 另立 BUILD 工單，已有工作勿重派。
- 研究結果因無 APK（原件確實為 OMO Rolls，非官方 Dazz）與無實機，分別標記 `APK_BYTES_PENDING`（靜態部份已完成）/`DEVICE_PENDING`，**不作產品 gate FAIL、也不謊稱已完成**。
- 不阻塞原本 R5/R6 施工；不另開產品 writer；最多一個研究 writer，審查助理唯讀。

---

## 附錄：工具與證據標籤

| 工具 | 版本 / 執行環境 | 用途 |
|------|----------------|------|
| certutil | Windows 內建 | SHA-256 |
| apksigner | Android SDK build-tools 35.0.0 | 簽章驗證 `--print-certs -v` |
| aapt2 | Android SDK build-tools 35.0.0 | `dump badging`、`dump manifest` |
| apkanalyzer | Android SDK cmdline-tools，JDK 17.0.2 | `apk summary`、`manifest print` |
| Python `zipfile` | 唯讀 | ZIP 成員列舉、重複檢查、完整性 |

證據標籤（詳見 `DAZZ_CLEAN_ROOM_R1.json`）：`SHA256_APK`, `APK_PKG_VER`, `APK_SIGN_V2`, `ZIP_STRUCTURE`, `PERMISSIONS`, `FRAMEWORKS`, `META_INF_SDKS`, `D0_DISCREPANCY`, `FIMO_AGC_R88_REPORT`, `DAZZ_PUBLIC_STORE`。

---

**狀態**：D0–D1 已完成並如實記錄（樣本 `OWNER_SAMPLE` 已辨識；官方 Dazz 本體 `APK_BYTES_PENDING`）；D2–D6 依可用資料與 NOT_EXECUTED 標記完成設計與建議；等待 Owner 確認 OMO Rolls 樣本是否保留為同類獨立對照、是否提供官方 Dazz 合法正版樣本，以及 X200 Pro 實機以解除 DEVICE_PENDING。

---

## R2 更新（2026-12-30，docs-only 重寫）

- 本文件已隨 #93（`docs/dazz-clean-room-r2`，基於最新 main `380a898`）重寫為 **docs-only** 差異：僅含 #90 白名單三份研究文件，不含 `.agent-state/RUN_STATE.json`；前版 #92 head `2dfe805` 依初審意見不合併、已關閉。
- 樣本一律以匿名 `OWNER_SAMPLE` 稱呼；本機路徑、私有 storage locator 與宿主工作目錄已从公開文件移除，原始檔案與原始 log 留本機。
- D0 明確區分「已辨識提供樣本」（OMO Rolls，`com.camerafilm.lofiretro`）與「官方 Dazz 本體仍待」（`APK_BYTES_PENDING`）；hash/簽章只證檔案完整性，不證原廠來源；樣本靜態證據不得當作 Dazz 內部架構證明。
- 基準測試協定 `platform` 欄位拆為 `dazz_official` / `owner_sample_omo` / `spektrashot`，OMO Rolls 量測不得冒充官方 Dazz。
- 與 main 既有 `docs/research/R6_CAMERA_REFERENCES.md/.json`（#91，REF-DAZZ-SAMPLE-OMO-ROLL）銜接：本文件即其 `PENDING_REPORT (#90)` 之报告，供 PI 回收進 D00/F01/P01/P02/L02。
