# 給 ChatGPT DOTS 的閱讀材料 — SpektraShot 現況審查與優化建議（2026-12-29）

> **讀者：ChatGPT DOTS。**
> 這份文件是唯讀審查（read-only review）的完整結果，目的是讓 DOTS 讀完之後回覆：
> 1. 哪些元件／內容值得優先優化；
> 2. 哪些開源專案值得試用、參考或納入，哪些應避免；
> 3. 解拜爾矩陣與「類 Google 相機」計算攝影管線的下一步怎麼做。
>
> 本 PR **只新增這份文件**：沒有改任何程式碼、版本號、`.agent-state`，也不是派工單。
> 依 issue #43 的既有指示，這份文件不構成「完成」宣告；它只記錄「現在實際有什麼、缺什麼」。
> DOTS 的回覆可以先當成建議，再由 repo owner（juhjuhx）決定要不要變成下一輪 PTC 派工。

- 審查日期：2026-12-29
- 基準：`main` @ `72bf898`（vc37，`R9.9.2-rc-film-mech`，channel `INTERNAL_QA`）
- 審查方式：閱讀 repo 程式碼（Kotlin / JNI / C++ / Compose）、`docs/`、issue #43、PR 列表、`.agent-state/NEXT_AGENT_HANDOFF.json`。
- **無實機**（`adb devices` 為空）：所有實機行為、效能、記憶體數字維持 `DEVICE_PENDING`，本文件不捏造任何實機數據。
- 狀態語彙依 `AGENTS.md`：`CODE_DONE` / `CI_GREEN` / `DEVICE_PENDING` / `NOT_RUN` / `BLOCKED`。

---

## 1. 目前進度盤點

### 1.1 已合併（vc28–vc37）

| vc | PR | 內容 |
| --- | --- | --- |
| 28 | #58 | A1/A2 切片＋ manifest 綁定 |
| 29 | #59 | B1 **LibRaw 解拜耳線性 RAW ingress** |
| 30 | #61 | C1 即時預覽共用 CropSpec |
| 31 | #62 | D1 效能／記憶體 harness |
| 32 | #60 | E1 品牌與 handoff |
| 33 | #64 | R5 C1a1/C1a2 相機優先外殼＋鏡頭路由 |
| 34 | #65 | R5 C1b 型別化預覽結果（Applied / NativeOnly / Failed）與有界交付 |
| 35 | #66 | D1 RAW 准入／ownership＋ ProPhoto primaries 轉換 |
| 36 | #67 | E1 handoff 文件更新（把 openDefects 縮成 DEVICE_PENDING，被 #43 退回，維持未結案） |
| 37 | #68 | D1 RAW 准入 v2：LibRaw metadata-only geometry probe＋嚴格有界 IFD/SubIFD 走訪＋溢位安全 |

### 1.2 開著未合併

- PR **#44**：`docs: Film Body redesign direction and PI handoff`（`docs/film-body-20261227`）
- PR **#40**：`R08 CI migration: seven-gate parity and artifact delivery`（`feat/r08-ci-migration-7gates`）
- Issue **#43**（PTC 主派工單）、**#24**（R9.6 真機：OOM／Vulkan stall／M3 layout）、**#27**（DSH harness）、**#35**（未移植 slice）、**#39**（CI／workspace 交接）

### 1.3 權威未完成清單（`.agent-state/NEXT_AGENT_HANDOFF.json` 的 `openDefects`）

1. **R5 C1a1/a2 缺口**（#43 驗收意見）：body defaults 的真實 geometry／aspect／focal／CropSpec；stock／roll 不相容守衛；`R5DarkroomHeader` 接上實際結果頁、header／tab 重疊、重複 ISO。
2. **R5 鏡頭判定**：真實 physical readback＋confirmed-epoch gating；Camera2 logical children 焦距 metadata；前／後鏡頭垂直翻轉（vertical flip）恢復；暴露可用畫幅比率。
3. **R5 回顧縮圖**：目前全尺寸解碼（`FilmBodyCameraScreen.kt` 的 `reviewThumb`），要改成取樣縮圖／Coil 到 54dp。
4. **GPU 即時預覽**：要真的是 SurfaceProcessor 路徑（現在是型別化有界交付，**不是 GPU 路徑**）。
5. **RAW 准入 v2**（vc37）已落地；但估算只是 ingress 下界（`INGRESS_LOWER_BOUND_NOT_PIPELINE_PEAK`），完整管線峰值需要真機 12MP／50MP DNG 校正 → `DEVICE_PENDING`。
6. **真機驗收**（ASUS X200 Pro／MIAD01）→ `DEVICE_PENDING`；instrumented suites（R5 journey、`RawLinearInputInstrumentedTest`、`D1PerformanceBenchmarkInstrumentedTest`）未在 hosted CI 執行，需要真機。
7. 本機 `ReleaseManifestTest` 2 個 stale root manifest 失敗（CI 會重產 manifest，非產品問題）。

---

## 2. 後端拍攝管線：實際狀態（有讀程式碼，不是讀文件名）

| 項目 | 實際狀態 | 證據（檔案） | 備註 |
| --- | --- | --- | --- |
| 解拜爾矩陣（demosaic） | ✅ **真的做了**（LibRaw 0.22.3，AHD 預設） | `app/src/main/cpp/spektrashot_raw_ingress.cpp` | 呼叫 `libraw_dcraw_process`：`output_color=4`（ProPhoto D65）、`gamm=1/1`（線性）、`output_bps=16`、`half_size=0`、`no_auto_bright=1`、`user_flip=0`；`user_qual` 未設 → LibRaw 預設 0（AHD）。`nativeCopyLinearRgb` 轉 packed float RGB。 |
| 線性 RAW → 光譜引擎 | ✅ **已接線** | `RenderCoordinator.kt` `renderExport`（`.dng` → `RawLinearInput.loadNative` → `SpectralEngine.openSessionFromLinear`）、`renderPreviewFromFile` | **但只在 `qualityMode` 選了 RAW（或 DNG 路徑）時才會發生**；預設 `QualityMode.AUTO` 是 JPEG（`CameraManager.kt` 預設、`CaptureQualityPolicy.kt` AUTO → `outputFormatLabel="jpeg"`），JPEG 會走 BitmapFactory 8-bit sRGB。 |
| Vulkan 光譜引擎 | ✅ **真實 compute dispatch** | `app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp`（`vkCmdDispatch`＋SPIR-V）、`pipeline/engine.cpp`（`spk_open`/`spk_render`/`spk_reprint`） | `SPK_VULKAN_BACKEND=1`；曝光／顯影耦合／grain／halation／DIR／印相／掃描在此路。 |
| RAW 准入 | ✅ vc37 已落地 | `RawAdmissionPolicy.kt`、`spektrashot_raw_ingress.cpp`（`nativeProbeGeometry`） | LibRaw metadata-only open（不解像素）＋IFD0→SubIFD(330)→Exif 嚴格走訪＋saturating 運算；metadata 失敗即拒絕並保留原片。估算僅 ingress 下界，完整峰值待真機校正。 |
| FAST 路徑 | ⚠️ 只是近似 | `GlesFilmRenderer.kt` | 名字有 GLES，實際是 `Canvas` + `ColorMatrix` 4×5 矩陣插值、8-bit Bitmap；無光譜、無 grain、無 halation。UI 有誠實標示（`FAST 成片` vs `完整光譜高品質（成片）`）。 |
| 即時預覽 | ⚠️ CPU 位圖，非 GPU | `LiveFilmPreview.kt`、`FilmBodyCameraScreen.kt` | CameraX `ImageAnalysis`（RGBA_8888、`KEEP_ONLY_LATEST`、≤640px），每幀用 ColorMatrix 轉 bitmap；有 Applied／NativeOnly／Failed 型別化判定。不是 R5 要求的 CameraEffect／SurfaceProcessor GPU shader。 |
| 類 Google 相機設計（HDR+／多幀融合／ZSL） | ❌ **完全沒有實作** | 全 Kotlin 搜尋 burst／bracket／stack／align／ZSL／denoise 無結果 | 拍照是單張：`DngCaptureSession.kt`（Camera2 `ImageReader(RAW_SENSOR)`＋`TEMPLATE_STILL_CAPTURE`＋`DngCreator`）。無曝光包圍、無多幀對齊／融合、無夜景、無超解析。 |
| as-shot 白平衡／CCM | ❌ 未接 | `spektrashot_raw_ingress.cpp`、`DngCaptureSession.kt` | LibRaw `use_camera_wb` 未設（預設 0 → 用日光 pre_mul）；沒有把 `CaptureResult` 的 color correction gains／CCM 餵進去，室內與膚色色偏風險。 |
| 降噪 | ❌ 未啟用 | `spektrashot_raw_ingress.cpp` | 無 wavelet／多幀降噪。 |
| 鏡頭校正／熱像素 | ❌ 未做 | 無對應程式碼 | 無 lens shading／distortion／DNG opcode 套用、無 hot pixel map。 |
| 方向（flip） | ❌ 未套用 | `RawLinearInput.kt`（`orientation` 有存）、`spektrashot_raw_ingress.cpp`（`user_flip=0`） | `orientation` 全 render 路徑沒有消費端；DNG 輸出有轉向風險；`openDefects` 也把 flip 列為未完成。 |
| Ultra HDR | ⚠️ 只有 request flag | `CaptureQualityPolicy.kt` | `OUTPUT_FORMAT_JPEG_ULTRA_HDR` 只是標記，沒有實際 HDR 管線。 |
| 測試現況 | 166 個測試檔（JVM 為主） | `app/src/test`、`app/src/androidTest` | instrumented 未在 hosted CI 跑（需真機）。 |

**結論一句話**：解拜爾矩陣（LibRaw AHD）與 Vulkan 光譜顯影是真的、也接進了 RAW 的預覽與匯出路徑；但它是**單張 RAW → 光譜底片模擬**，不是現代手機的計算攝影管線。「像 Google 相機的 HDR+／多幀融合」目前是 0，只有一個 Ultra HDR 的請求旗標；要不要放進 v1 是產品決策。

---

## 3. 前端：以「可以拿去賣的產品」為標準的缺口

現有基礎：Jetpack Compose Material 3、4 個 CameraSkin、Film Body 機身外殼、Film Roll 工作流（拍攝→收卷→批次顯影→Contact Sheet→單格再編輯）、暗房三頁（FILM／PRINT／DETAIL）、機械回饋震動（`MechanicalFeedback.kt`）、自適應寬度策略、型別化誠實標示。

| 面向 | 缺口 | 證據／量化 |
| --- | --- | --- |
| 首次啟動 | 沒有 onboarding／歡迎頁／品牌開場 | 無對應畫面 |
| 權限流程 | 只有一顆「授予相機權限」按鈕，沒有教學、拒絕後的引導、永久拒絕的設定頁出口 | `FilmBodyCameraScreen.kt:356` |
| 設定頁 | 沒有；只有 Diagnostics（匯出 JSON） | 無 SettingsScreen |
| 國際化 | `ui/` 約 **470 條硬編碼中文**，`strings.xml` 只有 18 條；沒有英文 | grep 計數 |
| 主題 | 只有 `darkColorScheme`，無 light theme、無 design token／字型系統（用 M3 預設） | `SpektraShotTheme.kt` |
| 螢幕方向 | manifest 鎖 `portrait`；平板／橫向未支援 | `AndroidManifest.xml` |
| 空狀態 | 無底片卷／無照片／未顯影等空狀態只有文字，缺插圖與引導動作 | UI 檔案 |
| 匯出後體驗 | 成片寫入 MediaStore 後沒有「檢視／分享」出口；`ACTION_SEND` 只用於診斷 JSON 與效能日誌 | `MainActivity.kt` |
| 即時預覽表現 | 位圖 640px 路徑，非 GPU shader，觀景窗質感與流暢度不像可販售相機 | 見 §2 |
| 回顧縮圖 | `reviewThumb` 全尺寸 `BitmapFactory.decodeFile`，50MP 單張 >200MB，OOM 風險，與 D1 記憶體修正衝突 | `FilmBodyCameraScreen.kt:583` |
| 無障礙 | 沒有 semantics／contentDescription 盤點與 TalkBack 測試 | 未見 |
| 動效／圖示 | 只有 8 個 vector drawable；無動效設計、無 splash、無品牌音效 | `res/drawable*` |
| 發佈準備 | 無 production signing、無 Play listing、無隱私政策頁、無截圖／商店素材、無付款 | `build.gradle.kts`：`SIGNING_PENDING` |

---

## 4. 開源專案：已採用／可參考／建議試用

> 授權提醒：本 App 的整合發行受 GPL-3.0-or-later 義務約束（見 `THIRD_PARTY_NOTICES.md`）；任何新引入的程式碼或資產，都要先核對授權並更新 `THIRD_PARTY_NOTICES.md`。不要整包搬運大型模組。

### 4.1 已採用（不需再評估）

| 專案 | 連結 | 現況用途 |
| --- | --- | --- |
| LibRaw 0.22.3 | https://github.com/LibRaw/LibRaw | 已 vendored 在 `third_party/libraw/`；DNG unpack＋demosaic＋metadata-only probe |
| SpektraLab / SpektraLab-Android | https://github.com/JamesQiu2005/SpektraLab ／ https://github.com/SAINTTaiYi/SpektraLab-Android | 光譜引擎、Vulkan compute、JNI |
| PhotonCamera | https://github.com/bjzhou/PhotonCamera | 已列在 `THIRD_PARTY_NOTICES.md`；目前是**參考**對象，特別是 `raw/RawPreviewDemosaicGl.kt`（preview 尺寸 RAW→RGBA16F）、`camera/CameraDiscovery.kt`、`camera/PreviewMeteringMapper.kt`、`lut/LutRenderer.kt`、`raw/RawDemosaicProcessor.kt` |
| libjpeg-turbo、Volk | 見 `THIRD_PARTY_NOTICES.md` | 匯出編碼、Vulkan meta-loader |

### 4.2 建議試用／參考的候選（給 DOTS 評估）

| 專案 | 連結 | 用途 | 為何合適 | 注意 |
| --- | --- | --- | --- | --- |
| Android CameraX samples | https://github.com/android/camera-samples | CameraX Advanced／Extensions 範例 | 官方 `SurfaceProcessor`／`CameraEffect`／Extension 的正確寫法，最適合補 R5 GPU 預覽 | Apache-2.0；只取模式，不整包引入 |
| CameraX SurfaceProcessor 文件 | https://developer.android.com/media/camera/camerax/transform-output | 即時預覽改 GPU shader 的 API | 先把 640px CPU 位圖預覽換成 GPU 路徑 | 需確認裝置 CameraX 版本與 `CameraEffect` 支援 |
| Open Camera | https://sourceforge.net/p/opencamera/code/ | 成熟相機 App 的手動控制、對焦／曝光 UI、設定頁資訊架構 | 補「像相機」的 UX 與設定頁 | GPL-3.0；只參考 UX，若複製程式碼需確認授權義務 |
| Now in Android | https://github.com/android/nowinandroid | 官方級設計系統、模組化、Baseline Profiles、UI 測試 | 補 design token、無障礙、截圖測試、效能 | Apache-2.0；大型範本，挑模式用 |
| Coil | https://github.com/coil-kt/coil | 圖片載入與取樣縮圖 | 直接解 `reviewThumb` OOM、Contact Sheet 縮圖 | Apache-2.0；Compose 整合成熟 |
| Lottie for Android | https://github.com/airbnb/lottie-android | 品牌開場、顯影進度、快門微動效 | 賣相與質感 | Apache-2.0；注意動效不要過度 |
| Material Symbols／material-icons-extended | https://fonts.google.com/icons ／ https://developer.android.com/jetpack/androidx/releases/compose-material | 補齊設定、分享、狀態圖示 | 現有圖示只有 8 個 | Apache-2.0 |
| Noto Sans TC ／ Inter | https://fonts.google.com | 中文與數字品牌字體 | 賣相；目前用系統 generic family | OFL；先檢查 APK 體積與字重 |
| Roborazzi ／ Paparazzi | https://github.com/takahirom/roborazzi ／ https://github.com/cashapp/paparazzi | Compose 截圖回歸測試 | 前端改版可驗收、防回歸 | Apache-2.0 |
| Baseline Profiles | https://developer.android.com/topic/performance/baselineprofiles | 冷啟動與首次拍攝加速 | 效能賣相 | 需整合進 build |
| AndroidX Graphics Core／AGSL `RuntimeShader` | https://developer.android.com/reference/android/graphics/RuntimeShader | Android 13+ GPU shader LUT | 備選：若 SurfaceProcessor 成本太高，可先在 API 33+ 用 AGSL 做即時 LUT 預覽 | 平台內建，但要處理 API 33 以下 fallback |
| android-gpuimage | https://github.com/cats-oss/android-gpuimage | GLES shader LUT／濾鏡管線參考 | GPU 預覽的另一條實作參考 | Apache-2.0；年久，建議只讀架構 |
| OpenCV Android | https://github.com/opencv/opencv | 多幀對齊、特徵比對、影像融合 | 若 Phase 3 要做 HDR+／多幀融合，先在 JVM／native 快速驗證 | Apache-2.0；體積大，不建議直接整包進 APK |

---

## 5. 可優化的元件／內容清單（建議給 DOTS 逐項回應）

| ID | 類別 | 可優化點 | 證據 | 建議動作 | 優先 |
| --- | --- | --- | --- | --- | --- |
| DOTS-01 | 相機 | 方向 flip 未套用（前／後鏡頭、DNG 輸出轉向風險） | `RawLinearInput.orientation` 無消費端；`openDefects` | 在 RAW ingress／render／匯出路徑套用 orientation，並補相機翻轉狀態恢復 | P0 |
| DOTS-02 | 相機 | GPU 即時預覽（SurfaceProcessor／CameraEffect）缺 | `LiveFilmPreview.kt` | 以 CameraX `SurfaceProcessor`＋GPU LUT shader 取代 640px CPU bitmap | P0 |
| DOTS-03 | 相機 | 預設 `AUTO` 是 JPEG，RAW 線性管線只有選 RAW 才走 | `CameraManager.kt:133`、`CaptureQualityPolicy.kt` | 決定產品預設：Film Roll 拍攝是否一律 DNG／RAW＋JPEG；在 UI 明確標示 | P0（產品決策） |
| DOTS-04 | 相機 | 回顧縮圖全尺寸解碼 OOM 風險 | `FilmBodyCameraScreen.kt:583` | 改取樣縮圖（inSampleSize）或 Coil；限制 54dp 目標尺寸 | P1 |
| DOTS-05 | 相機 | R5 鏡頭判定：physical readback／epoch gating／logical children 焦距／畫幅比率 | `openDefects` | 依 #43 規格補齊；沒有讀回不可宣稱鏡頭 | P1 |
| DOTS-06 | UI | R5 body defaults 真 geometry／aspect／focal／CropSpec；stock／roll guard；darkroom header 重疊與重複 ISO | `openDefects`、issue #43 | 修 layout 與狀態守衛；補視覺回歸測試 | P1 |
| DOTS-07 | 畫質 | as-shot WB／CCM 未接 | `DngCaptureSession.kt`、`spektrashot_raw_ingress.cpp` | 從 `CaptureResult` 取 color correction gains、CCM、色溫，餵 LibRaw 或做後置色矩陣 | P1 |
| DOTS-08 | 畫質 | 無降噪 | `spektrashot_raw_ingress.cpp` | 先在 LibRaw 開溫和降噪／自訂 wavelet；保留原始 DNG 以支援重印 | P2 |
| DOTS-09 | 畫質 | 無鏡頭 shading／distortion／熱像素校正 | 無程式碼 | 讀 DNG opcode／CaptureResult 靜態校正，或提供裝置 profile | P2 |
| DOTS-10 | 畫質 | RAW 准入峰值只算 ingress，未校正真機 12MP／50MP 峰值 | `RawAdmissionPolicy.kt`、vc37 | 真機量測 P50/P95/RSS，校正 reservation 與 release 時序 | P1 |
| DOTS-11 | UI | 國際化：470 條硬編碼中文字串、無英文 | grep 計數、`strings.xml` 18 條 | 全部抽到 `strings.xml`，補 `values-en`；先做核心畫面 | P1 |
| DOTS-12 | UI | 無 onboarding、權限教學、拒絕引導 | 無畫面 | 首次啟動 3 頁＋權限說明＋設定頁跳轉 | P1 |
| DOTS-13 | UI | 無設定頁（畫質預設、儲存、語言、關於、授權、診斷） | 無 Screen | 建 Settings 頁；Diagnostics 收進去 | P1 |
| DOTS-14 | UI | 空狀態與錯誤復原（無卷、無照片、顯影失敗、空間不足） | UI 檔案 | 每個空狀態給插圖／文案／主要動作；錯誤可重試 | P1 |
| DOTS-15 | UI | 成片匯出後沒有分享／檢視出口 | `MainActivity.kt` 只有診斷分享 | 加 `ACTION_SEND`（image/jpeg）、分享 sheet、完成提示 | P1 |
| DOTS-16 | UI | 無障礙：缺 semantics／contentDescription／TalkBack 流程 | 未見 | 關鍵元件加 semantics，補 Compose UI 測試與截圖測試 | P1 |
| DOTS-17 | 設計 | Design tokens、字型系統、light theme、splash、品牌動效 | `SpektraShotTheme.kt` | 建 token 與 typography scale；決定是否只做深色；加 splash 與 Lottie 微動效 | P2 |
| DOTS-18 | 測試 | instrumented／真機 E2E 未跑；166 測試多為 JVM | CI／`openDefects` | 建真機驗收 checklist；在 X200 Pro／MIAD01 跑 instrumented；把結果貼回 issue | P0 |
| DOTS-19 | 畫質 | 類 Google 相機：HDR+／多幀融合／ZSL／夜景 | 全無實作 | 先做技術 spike（RAW burst＋對齊＋融合）再決定是否進 v1 | P2（決策） |
| DOTS-20 | 發佈 | 無 production signing、Play listing、隱私政策 | `build.gradle.kts` | Phase 4 再處理；先準備 signed release 與商店素材 | P2 |

---

## 6. 落差評估與分階段路線圖

**主觀估計（不是精確量測）**：以「可以拿去賣」為標準，整體約完成 **40%**：
- 技術骨架／光譜核心：約 70%
- 前端賣相：約 35–40%
- 上游畫質（WB／CCM／降噪／鏡頭校正）：約 20–30%
- 實機驗證：0%（全部 `DEVICE_PENDING`）
- 發佈準備：約 10%（無 signing／Play／隱私政策）

目前定位更接近「內部示範／Engineering Preview」，不是可定價的 v1。

### Phase 0 — 真機止血（1–2 週）
- 真機跑 X200 Pro／MIAD01 的 DNG：preview＋export、50MP 記憶體峰值、Vulkan 首次／預熱。
- 修 orientation flip（DOTS-01）、`reviewThumb` OOM（DOTS-04）、R5 layout 缺口（DOTS-06）。
- **驗收**：12MP 與 50MP DNG 真機預覽＋匯出成功、方向正確、無 OOM；留下 P50/P95/RSS 實測數據貼回 #43。

### Phase 1 — 畫質可信與預覽升級（2–4 週）
- as-shot WB／CCM（DOTS-07）、降噪開關（DOTS-08）、鏡頭校正（DOTS-09）。
- GPU 即時預覽（DOTS-02）：SurfaceProcessor／CameraEffect＋LUT shader。
- 預設品質策略決策（DOTS-03）。
- **驗收**：灰階／彩色靶 ΔE 報告；真機預覽 ≥30fps；預覽與成片色彩一致性報告；README 更新為真機已驗。

### Phase 2 — 前端賣相（2–3 週）
- i18n（DOTS-11）、onboarding＋權限（DOTS-12）、設定頁（DOTS-13）、空狀態（DOTS-14）、分享成片（DOTS-15）、無障礙（DOTS-16）。
- Design tokens／字型／動效（DOTS-17）、截圖測試進 CI。
- **驗收**：核心 5 條使用路徑可走通、TalkBack 可讀關鍵元件、無硬編碼字串、UI 截圖測試進 CI。

### Phase 3 — 計算攝影（決策題，4–8 週起）
- ZSL ring buffer＋RAW burst、曝光包圍、對齊與多幀融合、夜景／超解析（DOTS-19）。
- 這是另一個量級的工程，且會動到光譜引擎的輸入；建議先做技術 spike，決定是否放進 v1 或留 v1.2。
- **驗收**：低光實拍對比、手持成功率統計。

### Phase 4 — 發佈（1–2 週）
- Production signing、Play listing、截圖、隱私政策（全離線、無網路）、beta track（DOTS-20）。
- **驗收**：可安裝的 signed release 上內部測試軌道。

---

## 7. 給 DOTS 的具體問題（請回覆時逐項回答）

1. 在 §5 的 20 項裡，你會先做哪 3 項？為什麼？有沒有你認為被低估的項目？
2. §4.2 的候選開源專案，哪些應該「真的試用」，哪些只適合「讀參考」？有沒有我們漏掉、更適合的專案？
3. 即時預覽要從 640px CPU bitmap 換成 GPU：SurfaceProcessor／CameraEffect、AGSL RuntimeShader、還是 android-gpuimage 路線，哪個在目前 Compose＋CameraX 架構下最穩？
4. 預設畫質：Film Roll 拍攝應否一律 DNG（RAW），還是保留 JPEG 預設？成本（儲存、速度）與畫質怎麼取捨？
5. 「類 Google 相機」的多幀 HDR+ 與 SpektraLab 光譜引擎的接法：應該在 RAW 進引擎前做多幀融合，還是引擎輸出後做？哪個風險較低？
6. 有沒有哪一項「其實已經做了」或「文件說做了但程式碼沒有」的判斷需要更正？請直接指出檔案與行號，我會再核對。

---

## 8. 附錄：關鍵檔案地圖與查證方式

**RAW／光譜管線**
- `app/src/main/cpp/spektrashot_raw_ingress.cpp` — LibRaw ingress、demosaic、metadata probe
- `app/src/main/java/com/spektrashoot/app/render/RawLinearInput.kt` — RAW 資料類、JNI
- `app/src/main/java/com/spektrashoot/app/render/RawAdmissionPolicy.kt` — vc37 准入
- `app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt` — 預覽／匯出編排、RAW 路由
- `app/src/main/java/com/spektrashoot/app/render/SpectralEngine.kt`、`SpectralSession.kt`
- `app/src/main/java/com/spektrashoot/app/render/GlesFilmRenderer.kt` — FAST ColorMatrix
- `app/src/main/java/com/spektrashoot/app/render/LiveFilmPreview.kt` — 即時預覽（CPU）
- `app/src/main/java/com/spektrashoot/app/camera/DngCaptureSession.kt` — 單張 RAW_SENSOR／DngCreator
- `app/src/main/java/com/spektrashoot/app/camera/CaptureQualityPolicy.kt` — 品質模式決策
- `app/src/main/cpp/spektralab/pipeline/engine.cpp`、`pipeline.cpp`、`gpu/vulkan_gpu.cpp`

**前端主要檔案**
- `app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt`
- `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt`
- `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt`
- `app/src/main/java/com/spektrashoot/app/ui/SpektraShotTheme.kt`
- `app/src/main/java/com/spektrashoot/app/ui/CameraRoute.kt`
- `app/src/main/AndroidManifest.xml`、`app/src/main/res/values/strings.xml`

**本次查證指令（可重跑）**
```sh
# 解拜耳真的存在
grep -n "libraw_dcraw_process\|user_flip\|output_color" app/src/main/cpp/spektrashot_raw_ingress.cpp
# 多幀／計算攝影是否有實作（無結果 = 沒有）
grep -rniE "burst|bracket|stack|align|zsl|denoise" app/src/main/java/com/spektrashoot/app --include=*.kt
# 硬編碼中文數量 vs strings.xml
grep -rhoE '"[^"]*[\u4e00-\u9fff][^"]*"' app/src/main/java/com/spektrashoot/app/ui --include=*.kt | wc -l
grep -c "<string" app/src/main/res/values/strings.xml
# 預設品質模式
grep -n "qualityMode" app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt
```

---

**文件結束。** 本文件由唯讀審查產生，僅供 ChatGPT DOTS 閱讀與回覆，不代表任何已派工或已完成的工作。
