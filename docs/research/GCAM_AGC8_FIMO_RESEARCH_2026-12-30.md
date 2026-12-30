# GCam AGC 8.4／FIMO 3.14.3 逆向與周邊開源專案調查（2026-12-30）

> 範圍：本文件只做研究與建議，不改產品程式碼。  
> 基底：`origin/main` = `1f64c1f`（PR #87 `R5 B01` 已合併）。  
> 方法：Craft Anything Deep（archive / APK / Flutter snapshot / DEX 字串）+ 官方程式碼與規格閱讀 + GitHub 專案實查。  
> 輸入（SHA-256 已核對）：
> - `AGC.8.zip` — `0205d233897c484d841be066ed40e9e991d735277ef674179d89ddb8e95efe83`（2,454,764 B；579 entries）
> - `老火鸡.zip` — `499b10e2c0af32472f60160ceb54d1ae9be403a740ca18f7007d65f8dbc8fb5c`（2,938 B；8 entries，只有目錄骨架）
> - `FIMO+-+Analog+Camera_3.14.3_APKPure.apk` — `da900678e2b374e1ed86b9234a81f9e9025550e286a5e44738c589cb1ed667eb`（102,982,558 B）

---

## 0. 摘要（TL;DR）

1. **FIMO 3.14.3** 是 Flutter + `otaliastudios` CameraView(Camera2) + OrangeFilter SDK 4.5 的閉源底片相機。它的「底片包」是**每卷一個自包含 bundle**：`data` metadata（name/ISO/material/color/vendor/place/year/scenes/desc）＋加密的 OrangeFilter 效果 zip（`*LUT.png`、`FilmGrains2.0` 兩張 noise PNG、`aberration.oflua`、`Vignette.oflua`、`TimeStamp.oflua`、frame overlay），另有 `pre_take`／`realtime` 輕量預覽包。**可借鏡「bundle + 場景標籤 + 預覽/成品分流」的產品結構**；所有效果資產皆加密（`__OF_ENCRYPT_INFO__=1`），不可也不應複製。
2. **AGC 8.4** 不是 APK，而是 GCam mod 的**設定／日誌／噪聲模型資料包**。`.agc` 內含 70 個風格（21,844 條字串），本質是對 ~259 個 libpatcher 參數（147 個會隨風格變動）做 key-value 覆寫：`cf1..cf6`、`cg1..cg10`、`contrast_1/2/3a/3b/black`、`saturation/2/3`、`clarity`、`dehazed_expo`、`lighting`、`white_level`、`hdr_effect_intensity`、`hdr_range_minus/plus`、`luma_*`／`spatial_*`／`temporal_*`（Sabre 各層降噪）、`raw_sharpen_a/b`、`sharpness_*`、`sabre_*`、`vignette*`、`noise_model_key`、`lut_intensity`、`tone_curve_preset` 等。**可借「宣告式參數拓撲 + 命名」與風格分類，不可學 memory patch**。
3. **AGC 日誌**（513 個 `log_YYYYMMDD.txt`）證實一條現實中的 HDR+ 管線：15 幀 RAW10 4000×3000、HDR+ model `redfin`（5042/5069 次）、`Merge Method 3`（spatial RGB + Sabre，4979/5069）、LEVEL_3、DCI-P3。這為 SpektraShot 的 **R6 多幀 RAW** 提供可量化的設計參考。
4. **AGC 噪聲模型**（6 個 `.c` 檔）就是 DNG `NoiseProfile` 形式的 S/O 模型：`S(plane,sens)=max(0, A·sens+B)`、`O(plane,sens)=max(0, C·sens²+D·max(1,sens/800)²)`，逐 R/Gr/Gb/B 通道。可作為 SpektraShot **RAW 噪聲模型／降噪** 的起點。
5. **同源開源生態（Spektrafilm Android 系）已經非常熱鬧**：`thetechgeekko/Spektrafilm-android` 是本家（98★, GPL-3.0）；衍生／同源專案包括 `Photo-All-Android`（384★：400+ `.cube` LUT 匯入、LUT 編輯器/示波器/參考圖擬合/`.cube` 匯出、預設 QR 分享、16-bit 編修、底片資料庫/暗房志）、`negs`（213★：GPU 引擎對齊 64-bit 參考）、`Rawr`（84★：多幀 RAW burst、DNG gain map、Ultra HDR、DenoiseProfile）、`Argentroom`（125 presets、Fast/Exact、16-bit PNG/TIFF/32F TIFF、Ultra HDR Android 14+、SHA-256 匯出日誌）、`FILCamera`（裝置端預覽 LUT、校準白平衡）、`Kiro`（GPU vs CPU LUT DI 測試）、`lumen-camera`（Apache-2.0，HDR+ burst 重實作）。**這些是我們最快的借鏡來源，尤其 Photo-All 的 LUT 工作流與 Argentroom 的輸出格式。**
6. **PhotonCamera**（Apache-2.0）是跨架構最豐富的獨立參考：`CubeLutParser`/`LutConverter`/`BakedLutExporter`/`FilmSimulationLutGenerator`（把 Spektrafilm 引擎烘成 LUT）、JSONC `RawTuningConfiguration`（`common` → 鏡頭/感光元件尺寸分組覆寫，未知欄位忽略、回退）、`RawLumaDenoiseCurve`、`RawZslFrameCache`、`RawColorGainmap`（RAW 產生 ISO 21496-1 gain map）、`MotionPhotoWriter`、`tools/photon_denoise`（噪聲傳播參考實作）。
7. **SpektraShot 現況**（`1f64c1f`）：已有完整光譜顯影（`params.hpp`~98 個 schema 欄位）、`PostPrintTone`（曝光/亮度/對比/高光/陰影/白場/黑場/飽和/自然飽和/色溫/色調/主曲線/RGB 曲線）、`OutputComposition`（畫幅、邊框、日期印字、片邊、格號）、Ultra HDR JPEG（CameraX capability-gated）、DNG RAW（LibRaw）、B01 雙原檔。**沒有的**：`.cube` LUT 匯入與即時 LUT、鏡頭暗角/橫向色散（僅 `view_process.cpp:79-80` 有內部 view JSON vignette，未進 recipe）、RAW 噪聲模型/降噪/多幀、16-bit/浮點匯出（目前固定 `.jpg`）、使用者 preset/recipe 匯入匯出、film pack/metadata 擴充、DNG 路徑的 Ultra HDR gain map。
8. **建議優先序（R6）**：P0 = **3D LUT 匯入 + 強度 + 預覽/輸出**、**RAW 噪聲模型 + 3 幀合併 spike**；P1 = **鏡頭暗角 + 橫向色散**、**16-bit TIFF/PNG 匯出**、**Look preset 匯入匯出**、**Film metadata/場景標籤**；P2 = **RAW→Ultra HDR companion**、**Motion Photo**、**DCP/雙光源白平衡**、**GPU/CPU 對齊與效能門檻**。詳見 §7。

---

## 1. 研究方法與可重現性

- **工作目錄**：`C:/Users/USER/.mirasim/assistants/_work/gcam-deep-2/`（含三分輸入的副本、解包目錄、`agc/` 摘要與 `ca-project/`）。
- **Craft Anything**：`ca-project` 內有 `brief.md`、`plan.md`、`findings.md`（`fnd_1`–`fnd_5`）、`handoff.md`。本輪使用的工具：`core_archive_show`（zip 清單）、`android_package_show`／`android_flutter_identify`／`android_dart_snapshot_show`／`android_classes_find`（FIMO APK 結構），以及 `core_evidence_show` 交叉核對。核心證據 id：
  - `ev_039e323268d08d569cf2939a485dc4c34cd46bd1cf978934b224796d57da750b`（FIMO package show）
  - `ev_3b23d263be0d9220addb5e4cc2aadf22c76b6759d26ea06393852a62f071aa77`（Flutter identify）
  - `ev_6a1f20d95fc9ea4ef12732fb6a3112d06647e7986549d82873a4b447bfcdfba8`（Dart snapshot）
  - `ev_85f2fc70...`（DEX 類別搜尋）
  - `ev_c00263ef23f310d561696a613af614f57c8602cfcec3f062c336392cfda1e11b`（AGC.8 archive show）
- **靜態分析**：`.agc` XML 字串表以 Python 解析；log 以正則抽取 ShotParams 事件；噪聲模型直接讀 `.c`；FIMO 用 `zipfile` 列舉 assets（本機無 `unzip`）。
- **外部查證**：GitHub API（repo metadata／README／原始碼樹／個別檔案內容）與上列官網／原始碼；未執行第三方 App，未下載或使用任何閉源資產。
- **隱私**：日誌只取參數、機型與統計；**不**把任何帳號、UID、序號或逐張照片資訊寫入報告或 GitHub。原始的 `.agc`／log／配置檔不進 repo。

---

## 2. AGC 8.4 逆向發現

### 2.1 封裝與內容

`AGC.8.zip`（579 entries；573 個文字檔）：

| 類別 | 數量與內容 |
|---|---|
| `.agc` 設定 | 1 個 1.46 MB XML；21,844 個 string entry；70 個風格（每個風格再分 4 個子槽 `_pN_0..3`） |
| 自訂庫 hook | 7 個社群 lib（zx AR 庫 Arcide_2022-02-17、zx 青色銜分細節庫、zx 富士專用、zx 光之叙事、zx 多巴青橙、zx 春秋雙橙、zx 富士青橙） |
| 噪聲模型 | 6 個 `.c`：`Mi10Ultra_IMX586_4`、`Mi10U_IMX350_3`、`Mi10U_new_IMX586_4`、`Mi10U_OV48C_0`、`S5K2L7_2`、`S5K3T2_1` |
| 日誌 | 513 個 `log_YYYYMMDD.txt`（2023-09-08 ～ 2025-04-28，15.96 MB）；5 鏡頭 `_NM/_AWB/_CCT/_RawFormat` dump |
| 其他 | `Patch_0.txt`（實際 libpatcher 記憶體 patch 值）、裝置資訊 |

> `老火鸡.zip` 只剩空目錄：`推荐配置文件`、`换库党配置文件`（一般機型庫／聯發科獵戶座兼容庫）、`谷歌相机安装包`（v1 穩定版／v4 多鏡頭常駐取景器）。它是**Distribution 目錄結構**樣本，沒有可分析的內容；可作為「配置／安裝包／相容庫分層」的參考，不涉及程式碼。

### 2.2 70 個風格＝對 259 個 libpatcher 參數的覆寫

- 去掉 profile／frame 後綴後有 **259 個非自訂 key**，其中 **147 個**在風格之間有變動。
- 參數家族（節錄）：
  - 色彩：`cf1`–`cf6`（6 通道 color correction）、`cg1`–`cg10`（gain groups）、`chroma_a/b`、`color_space`、`saturation`/`saturation_2`/`saturation_3`、`ton_col_sat_par_1/2`、`tone_curve_preset`
  - 對比/曝光：`contrast_1`、`contrast_2`、`contrast_3a/3b`、`contrast_black`、`exposition`、`dehazed_expo`、`dehazed_regulator_2`、`lighting`、`shadow_compensation`、`shadow_tuning`、`white_level`
  - HDR/色調：`hdr_effect_intensity`、`hdr_overall_lightness`、`hdr_range_limit_1`、`hdr_range_minus`、`hdr_range_plus`、`hdr_ratio_limit_override`、`hdr_sabre_calc_val_1/2`、`hdrmodel`、`highlight_fix_2/3`、`highlight_recovery`
  - 降噪/銳化：`denoise`、`noise_reduction_sabre`、`noise_reduction_adjust_1/2`、`luma_a/b/dh*/dl*/dm*/dms`（逐級 Sabre 空間/時間降噪）、`luma_noise`、`spatial_a/b/denoise_micro_1/3`、`temporal_a/b/binning/radius`、`raw_sharpen_a/b`、`sharpness_a/b`、`sharp_big/depth_1/2/gain/gain_macro/macro/mini/shasta_motion/sharpening_edge`、`smoothing1/2/new/sabre`、`zipper_2/3`
  - Sabre/合併：`Sabre`、`Sabre_1/2`、`sabre_burst_merge_1`、`sabre_contrast`、`sabre_contrast_sharp`、`sabre_denoise_control`、`sabre_level_new_l2/l3/l7`、`sabre_raw2yuv`、`sabre_sharp_0/2/3`、`sabre_texture_tuning`、`shastafactor`、`shastaforce`、`savannah_merge`
  - 其他：`clarity`、`vignette`/`vignette_c`、`lut_intensity`、`lutnoisefix`、`robustness`、`resamplmethod`、`shot_noise_factor`、`noise_model_key`、`bayer_noise_model_halide_1/2/3`、`volume_processing`

具體風格例子（非預設值節錄，數值來自 `.agc`）：

| 風格 | 代表參數 |
|---|---|
| 富士模式 | `cf1=1.30, cf2=1.10`、`contrast_2=0.48`、`contrast_black=3.25`、`saturation=0.8125`、`clarity=10`、`dehazed_expo=0.4375`、`white_level=0.043` |
| 德味大師 | `contrast_2=0.55`、`contrast_black=1.0625`、`saturation=-1.1875`、`saturation_3=1.25`、`hdr_range_minus=0.5`、`hdr_range_plus=-5.0`、`hdr_effect_intensity=0.96875`、`lighting=1.25`、`clarity=0.25`、`chroma_b=0.75` |
| 夜景壓光 | `hdr_range_minus=-3.0`、`hdr_range_plus=7.0`、`contrast_black=1.125`、`saturation=1.125`、`dehazed_expo=1.5` |
| 極致青橙 | `cf2=1.30, cf3=-0.23, cf4=0.55, cf6=-0.40`、`saturation=1.5`、`clarity=10` |
| 黑白人文 | `cf1=1.12, cf2=0.95`、`contrast_black=1.5`、`saturation=Off` |

風格清單（70）：標準模式、夜景壓光、夜景壓光+暗減、夜視儀、徠卡柔和/靈動/鮮艷、黑白人文、復古膠片、自然人像、酷灰質感、電影叙事、印象懷舊、極致青橙、哈蘇自然、富士模式、谷歌色彩/柔和、明亮 HDR、生動創意、經典復刻、金屬質感、糖果人像、普羅維亞、CCD 相機、暗調負片、柯達多彩、日光膠片、經典艷麗/青橙/紀事、德味大師、田園人文/自然、冷德大師、復式褪色/反轉、卡色系（6）、青色餾分（4）、春秋（2）、光之叙事、叙事人像·色、富士質變（3）、不士·青橙、磨砂·富士·人系、乾巴（2）、自然/鮮明/鮮艷（emoji 版）、超級夜景、極致壓光、夜景高動態、加暗/提亮變體、人像等。

**Insight**：AGC 的風格本質是「**小量語意參數 × 大量底層 ISP 參數**」的映射。SpektraShot 已有 `PostPrintTone`（顯示域後處理）與 `FilmRecipe`（拍攝域欄位），缺的是一個**具名 LookPreset** 層：把「風格」存成 declarative JSON（recipe overrides + print/postPrint 參數），而不是每個風格都重做一份 profile。這可同時服務 LUT、預設分享與 AGC 風格的遷移。

### 2.3 日誌：真實 HDR+ 管線

- 裝置 `Mi 10 Ultra`（代號 `cas`，Android 13 SDK 33，qcom，12 個 camera id，interfaces `raven/taimen/walleye`）。
- HDR+ model：`redfin` 5042、`oriole` 1421、`coral` 875、`flame` 228、`raven` 4（部分 log 多張，統計重疊）。
- `Merge Method 3`（spatial RGB + Sabre）出現 4979／5069；`frameCount=15`；RAW10 4000×3000；`LEVEL_3`；`DCI-P3=true`；載入 `CRshapreV15.so`。
- 典型 `ShotParams` 流程（log 抽取）：`startShotCaptureInternal` → `new ShotParams` → `setup` → `createAeShotParams` → `portraitRelighting` → `profile` → `DCI-P3` → `flash` → `tempBinning` → `wbSource` → `sabre` → `DevSettings(merge, wienerForce, sabreAllowed, Shasta, spatialRgbForce)` → `getImageFormat` → `Merge Method` → `Allow Sabre` → `Spatial RGB` → `shasta` → `shastaZSL` → `ShotParams_shasta_force_set` → `setShasta rawFormat=RAW10(37)` → `finalize`。
- `Patch_0.txt`（live libpatcher）：`luma_noise=0.75`、`saturation_3=1.0`、`shastaforce=1`、`shastafactor=30`、`appdigainset=1`、`contrast_2=0.52`、`lighting=1.125`、`hdr_range_minus=-0.50`、`hdr_range_plus=7.5`、`hdr_effect_intensity=0.96875`、`contrast_black=1.75`、`white_level=0.04`、`cg6=0.00`。

**Insight**：AGC 的「日誌＋patch」文化證明**每個風格/裝置的參數可以被離線記錄、重放與比對**。SpektraShot 可以學「可重現的 tuning config」：CaptureTuning JSON（裝置/鏡頭分組、版本、fallback），而不是 runtime memory patch。

### 2.4 噪聲模型（DNG NoiseProfile 形式）

6 個 `.c` 產生器解出同一結構：對 `plane ∈ {R, Gr, Gb, B}`、`sens` 為模擬增益：

```
S(plane, sens) = max(0, A[plane] * sens + B[plane])
O(plane, sens) = max(0, C[plane] * sens^2 + D[plane] * max(1, sens / 800)^2)
```

（不同感光元件各有自己的 A/B/C/D 常數；`sens` 在低增益時以 800 為基準正規化。）

**Insight**：這正好對應 Android DNG `NoiseProfile`（`S`/`O` 兩係數、逐通道）。SpektraShot 的 LibRaw RAW 路徑可先從 DNG tag 讀 NoiseProfile，缺值時再以裝置噪聲模型補；並用「暗幀 + 均勻灰場」驗證。PhotonCamera 的 `tools/photon_denoise/noise_model.py` 提供另一套可執行的噪聲傳播規格（128-bin 功率譜、可分離濾波、金字塔），可作測試 oracle。

---

## 3. FIMO 3.14.3 逆向發現

### 3.1 技術堆疊

- `com.fimo.camera` versionCode `32165`／versionName `3.14.3`；minSdk 21、targetSdk 30；6 個 dex、25,306 個類別；arm64-v8a native：`libapp.so`（Flutter snapshot 501ef5cb…）、`libflutter.so`、`liborangefilterjni.so`（9.8 MB）、`libvenusjni`／`libvenus2jni`。
- Flutter Dart URI：`package:fimo_flutter/{home, video_filter_task_executor, video_filter_channel, platform_log_channel…}`、`package:skymedia_plugin`（`sky_effect`, `sky_clip`, `sky_encoding`）。
- 相機：`otaliastudios` CameraView（Camera2 封裝）；`RenderPictureServiceImpl` 提供 `render` / `renderToFile` / `makeNegative` / `makeVideoNegative` / `storePhoto`；DEX 有 `GrainFilter.java`、`cameraview_filter_grain`。
- 特效引擎：**OrangeFilter SDK 4.5**（`com.orangefilter.OrangeFilter`），Lua 腳本加密（`__OF_ENCRYPT_INFO__=1`、`effectconfig.conf` 二進位）；`of/uiinfo.conf` 的 `effectType_2_3` / `effectType_3_2` 陣列宣告效果鏈（`isFollowTimeSwitch`、`OFFileName`）。

### 3.2 底片包（film pack）結構

`assets/static/film/` 下 8 卷：`fimoAesthetic400`、`Business400`、`EK80`、`IFPAN100`、`Joey100T`、`LMcolor100`、`XRed50`、`Yummy100`。每卷：

```
<film>/
  data                 # metadata JSON：name, price, number, material, ISO, color, colorTpt,
                       #   picture, vendor, place, year, desc, animatic, cover, scene
                       #   例：Yummy100 → Food | Still Life | Indoors
                       #       EK80     → Bright Light | Toys | High-contrast | Architecture
  preview/topPoster.webp
  of/uiinfo.conf        # effect chain (2:3 / 3:2)
  of/<Film>.zip         # encrypted OrangeFilter effect bundle:
                        #   <Film>LUT.png（例 Yummy100LUT.png 343,672 B）
                        #   aberration/aberration.oflua
                        #   FilmGrains2.0/{FilmGrains2.0.oflua, noise.png 198 KB, noise2.png 226 KB}
                        #   Vignette/Vignette.oflua
                        #   vignettefilter/vignettefilter.oflua
                        #   TimeEffect_2_3.zip（TTF 字型 + TimeStamp.oflua）
                        #   Frame_2_3.zip（片框 overlay）
```

其他素材：`negative/BW.zip` + `Color.zip`（負片）、`pre_take/pt_*.zip`、`realtime/rl_*.zip`、`render/OCrop.zip`、SVGA 動畫、`face_model/*.vnmodel`。

### 3.3 可借鏡 vs 不可做

**可借鏡（架構與產品層）**

- 每卷底片自帶 metadata 與 `scenes` 標籤 → 選卷時可做情境推薦、搜尋與捆綁。
- 每卷一個 bundle（metadata + 效果 + preview）→ 可設計 SpektraShot 的**可安裝 film pack**：`manifest.json`（schema/版本/作者/授權/SHA-256）＋ profile JSON／LUT／（可選）grain 貼圖；全部離線、可驗證、可移除。
- 預覽資產（`preview`／`pre_take`／`realtime`）與最終渲染資產分開 → 對應 SpektraShot 的快速預覽 vs 全光譜輸出。
- 效果鏈順序（LUT → grain → aberration → vignette → timestamp/frame）可作為 R6 GPU pass 的參考順序；但 SpektraShot 已有物理 grain/halation/overscan，應以「物理優先、Look LUT 後綴」為原則。

**不可做**

- 不複製／不解密 FIMO 的 `.oflua`、LUT PNG、noise PNG、字型或 frame 資產；FIMO 是專有軟體，OrangeFilter 資產加密。
- 不把 FIMO 的商標／底片名稱當成 SpektraShot 內建資產；「Kodak/Fujifilm/CineStill」等名稱只能用於描述相容性（nominative fair use）。

---

## 4. 周邊開源專案調查（原始碼／README 實查）

### 4.1 同源 Spektrafilm Android 生態（最直接可比較）

| 專案 | 星數／授權（2026-12-30 GitHub API） | 實查到的特色（與 SpektraShot 對照） |
|---|---:|---|
| `thetechgeekko/Spektrafilm-android` | 98★ / GPL-3.0 | 本家；native C++ + Vulkan；8 種語言；v1.0 |
| `YZH2006517/Photo-All-Android` | 384★ / NOASSERTION（README 標 CC BY-NC 4.0） | **400+ 創意 LUT，支援 `.cube / .zip` 批次匯入**，收藏/改名；**LUT 編輯器**（節點調色、波形/向量/RGB 示波器、色彩管理、參考圖擬合、`.cube` 匯出）；**預設存檔 + 3D 預設二維碼分享/掃碼匯入**；16-bit 修圖（曲線/HSL/色輪/顆粒）；22 內建底片 + 11 傳奇配方 + 9 紙；400+ LUT；底片資料庫（暗盒/ISO/類型/沖洗/平衡/來歷/年份）；RAW 多焦段對齊合成；4 種閃光模式；3D 照片書/邊框/拼圖 |
| `zy839971925-zyy/Argentroom` | 12★ / GPL-3.0 | **125 presets、125 film profiles、13 print media**；Fast/Exact 雙路徑；匯出 JPEG (含 UHDR Android 14+)、8-bit PNG、**16-bit PNG/TIFF、32F TIFF、scene-linear 32F TIFF**；MediaStore pending 等到 SHA-256 驗證成功，中斷可恢復/移除；`docs/FILM_LAB_VALIDATION.md` 量化驗證（色相偏移等） |
| `adityawarmanfw/rawr` | 84★ / GPL-3.0 | 多幀 RAW burst（`BurstLimits`、`FrozenBurst`、`RawBurstUpload`、`BurstJob`）；`DngGainMapOpcode`、`UltraHdrParams`、`GainMapFitStage`；`DenoiseProfile`；`WhiteBalanceMath`；`metadata/`（CameraMetadataReader）；native 架構文件 |
| `c52e/filcamera` | 9★ / GPL-3.0 | **裝置端生成預覽 LUT**（`PreviewLutStore.kt`、`lut3d_cache`、`tc_lut_cache`）；`CalibratedWhiteBalance`／`CameraWhiteBalanceCalibration`；DNG 匯入預覽；非破壞暗房；HEIC/DNG/JPG；4 語言 |
| `w3274344689-create/Kiro` | 2★ / MIT | Vue/AGSL？README：Vulkan/GLES/AGSL；`tests/gpu_vulkan_lut_di.cpp`（GPU vs CPU LUT DI 對測）、`desktop_preview_host.cpp`、`raw_metadata_link.cpp` |
| `jeshiomurmu/lumen-camera` | 4★ / Apache-2.0 | **HDR+ burst pipeline re-implementation**（Hasinoff et al.）、夜空疊圖、16-bit DNG、Log/HDR/ProRes 錄影、AI 降噪/變焦；Android+iOS 共用 C++ core |
| `noahhaasis/negs` | 213★ / GPL-3.0 | 用 `spektrafilm-rs` GPU 引擎；聲稱 GPU 與 64-bit 參考渲染足夠一致、預設 GPU 匯出；Apple RAW + 實驗室邊框 |
| `ngocthanhgl/film-camera` | 3★ / GPL-3.0 | 「Built for vivo X series」；三攝、光譜底片模擬（另一條垂直整合路線） |

### 4.2 通用專案

| 專案 | 星數／授權 | 與 SpektraShot 的關聯 |
|---|---:|---|
| `bjzhou/PhotonCamera` | Apache-2.0 | 最豐富的獨立 Android 相機參考；LUT 系統、RAW tuning JSONC、多幀/ZSL、RAW gain map、Motion Photo；**已把 Spektrafilm 引擎接成 LUT 庫**（見 §4.3） |
| `andreavolpato/agx-emulsion`（spektrafilm） | 2853★ / GPL-3.0 | SpektraShot 引擎上游；halation、stochastic grain、pre-flashing、masking/direct inhibitor couplers；vkdt Vulkan / ART LUT bridge / OFX / Rust 埠 |
| `darktable-org/darktable` | 13880★ / GPL-3.0 | DCP 雙光源、highlight reconstruction、raw denoise 參考 |
| `Beep6581/RawTherapee` | 4367★ / GPL-3.0 | 同上（DCP、demosaic、wavelet） |
| `hanatos/vkdt` | 657★ / BSD-2-Clause | 光譜/膠片 Vulkan 管線效能參考（上游已在 SpektraShot 的 `RENDERER_COMPARISON.md` 評估） |
| `google/libultrahdr` | 367★ / API 回報 NOASSERTION（Google 官方；程式碼庫） | Gain map 編碼/解碼參考（ISO 21496-1；SDR base + gain map + metadata） |
| `GrapheneOS/Camera` | 1477★ / MIT | CameraX 最小可用相機參考（隱私/QR）；與本輪優化關聯低 |
| `halide/Halide` | MIT | HDR+ 論文的 DSL 實作參考；SpektraShot 已有 C++/Vulkan，不需要採納 |
| Filmulator | 784★ / NOASSERTION | 底片顯影擴散模型（local contrast / tone compress）；與 SpektraShot 物理模型重疊，列為觀察 |

### 4.3 PhotonCamera 具體可抄的架構（Apache-2.0）

- **LUT 子系統**：
  - `lut/CubeLutParser.kt`（5,996 B）：串流解析 `.cube`（`TITLE`、`LUT_3D_SIZE`、`DOMAIN_MIN/MAX`），避免 OOM。
  - `lut/LutConverter.kt`（25,176 B）：`.cube` → **PLUT v3/v4** 二進位；Hald PNG（level 8）；DCP→LUT。
  - `lut/BakedLutExporter.kt`：recipe 烘出 `.cube`；`UNWRAPPED_CLUT_SIZE=33`、`HALD_LEVEL=8`。
  - `lut/FilmSimulationLutGenerator.kt`：把 **Spektrafilm/Fotufilm 引擎**的 pointwise sRGB 映射烘進 LUT 庫（直接可用作 RAW 渲染引擎）。
- **RAW 調參**：`data/RawTuningConfiguration.kt`（26,555 B）JSONC，`common` → `lenses`（camera id／感光元件面積分組 `small <40mm²`、`medium 40–90`、`large ≥90`）逐級覆寫；匯入/匯出保留註解；未知欄位忽略；缺/錯/超界回退；`format: photon_raw_tuning`, `version: 1`；欄位如 `hdr_plus_frame_count`、`raw_noise_profile_id`、`raw_max_noise_reduction`、`imaging.denoise.*.sabre_luma{snr:{strength[5]}}`；`raw_adaptive_exposure_mode`（`GOOGLE_LTM`/`HDRNet`/`QUALCOMM_ADRC`/`OFF`）與 `imaging.exposure_metering`（中央、點測、高光、臉部權重等）。文件：`docs/photon-core-imaging-tuning.md`。
- **多幀/降噪**：`camera/RawZslFrameCache.kt`（ZSL RAW 保留，200ms、幀數/位元組預算）；`data/RawLumaDenoiseCurve.kt`（SNR 5/20/40 五級曲線）；`tools/photon_denoise/{noise_model.py,strength_map.py,model_error.py,validate_*.py}`（功率譜傳播可執行規格）；`docs/photon-multiscale-denoise.md`。
- **RAW→HDR**：`hdr/RawColorGainmap.kt`（14,518 B）：RAW 直接產生 Ultra HDR gain map；ISO 21496-1 `COLOR_OFFSET=1/64`、`MIN/MAX_RESIDUAL_EV=-2..4`、`FIT_SIZE=64`、SDR/HDR 配對。
- **Motion Photo**：`livephoto/MotionPhotoWriter.kt`（14,660 B）：JPEG+MP4 Motion Photo 1.0 與小米/三星/Pixel XMP `GCamera:MicroVideo` 變體。

### 4.4 論文／規格（背景）

- HDR+（Sharlet et al., SIGGRAPH Asia 2016）：固定曝光 RAW Bayer burst、FFT 對齊、hybrid 2D/3D Wiener 去噪/合併、Halide、Camera2、4 秒/12MP。
- Night Sight（Murthy et al., TOG 2019）：motion metering（估運動→選幀數/曝光）、高噪聲穩健對齊、學習式 AWB、illusionistic tone mapping、0.3 lux 手持。
- Android Ultra HDR（ISO 21496-1）：gain-map JPEG 容器、向後相容 SDR、encode/decode 生命週期。

---

## 5. SpektraShot 現況盤點（1f64c1f）

### 5.1 已有的能力

- **光譜引擎**：`app/src/main/cpp/spektralab/core/params.hpp` 定義 ~98 個使用者可調 schema 欄位（`SHOOT`：曝光、片幅、鏡頭模糊、halation、grain、DIR couplers、density gamma、色域、geometry、scene latitude、overscan、date imprint、camera filter 等；`PRINT`：print exposure、M/Y shift、preflash、glare、scanner、contrast mask、digital intermediate…）。`params.cpp` 有 schema rows。
- **後處理**：`app/src/main/java/com/spektrashoot/app/finish/PostPrintTone.kt`（曝光/亮度/對比/高光/陰影/白場/黑場/飽和/自然飽和/色溫/色調/主曲線/R/G/B 曲線；顯示域非破壞，含 LUT 快取與 `applyToPixels`）。
- **合成**：`OutputComposition.kt`（FilmFormatPreset 裁切、邊框 none/white/black/film-grain、日期印字、片邊、格號；無裝飾時零成本路徑）。
- **Recipe**：`model/FilmRecipe.kt`（`SCHEMA_VERSION=6`；recipeId/name/engineType/engineVersion/filmProfileId/paperProfileId/filmFormat/filmExposureEV/pushPullStops/densityCurveGamma/printExposure/M/Y filter shift/preflash/grain/halation/glare/dirCouplers/renderQuality/outputColorSpace/filmEdge/dateImprint/dateFormat/borderStyle/borderWidthPx/frameNumberOverlay/iso/shutterSpeed/outputAspectRatio/postPrintToneJson）。
- **底片目錄**：`model/FilmStockCatalogue.kt`：`FilmStock(id, displayName, category, boxIso, profileAsset, profileVersion, defaultPrintMedium, supportedPapers, defaultFilmFormat, engineCompatibility, availableEffects, licence, description, fastMatrix)`；`PaperProfile` 10 種紙；34 個 profile JSON 在 `app/src/main/assets/resources/profiles/`。
- **RAW**：`render/RawLinearInput.kt`（LibRaw 0.22.3、Bayer、black/white、ProPhoto linear、DNG orientation flip、SHA-256、`wbSource` as_shot/fallback_daylight、`calibrationStatus=UNSUPPORTED_UNKNOWN`）；`RawColorConvert.kt`（ProPhoto→XYZ D50→Bradford D65→linear sRGB；FAST 用；SPECTRAL 走 native ProPhoto）。
- **Ultra HDR**：`camera/OutputFormatPolicy.kt`（OUTPUT_FORMAT_JPEG_ULTRA_HDR=1 capability-gated；真 RAW 路徑不套 UHDR；`CaptureQualityPolicy.kt`）。
- **B01（已合併）**：dual-original lifecycle — durable RAW + optional native JPEG companion；`RollTransfer` v2、`FilmRollUseCase`、`FilmRollRepository`、`DurableAssetStore`、`PendingCapturePolicy`、`PairOriginalLifecycleTest` 等。
- **預覽**：`render/LiveFilmPreview.kt`、`GlesFilmRenderer.kt`、`SpectralSession`、`RenderCoordinator` 等。

### 5.2 缺口確認（grep 與檔案閱讀）

| 能力 | 現況 | 證據 |
|---|---|---|
| `.cube`/Hald/XMP LUT 匯入 | **無** | `grep -rn "cube\|LUT_3D\|Hald" app/src/main/java` 無 parser；只有 `assets/resources/print_luts.json`、`neutral_print_filters.json` 與 native `print_lut.cpp` |
| 匯出格式 | **只有 `.jpg`**（`ExportRequest` 的 `displayName` 固定 `.jpg`；`ExportStatePolicy` 也以 `.jpg` 命名） | `finish/ExportRequest.kt:47`、`library/ExportStatePolicy.kt:43` |
| 鏡頭暗角（recipe 層） | **無**；只有 `view_process.cpp:79-80` 從 view JSON 讀 `vignette.amount/midpoint` | `pipeline/view_process.cpp:79-80`；`params.hpp` 無 vignette 欄位 |
| 橫向色散/aberration | **無** | `params.hpp`、`params.cpp` grep 無 chromatic/aberr |
| RAW 噪聲模型/降噪 | **無**（RawLinearInput 僅 LibRaw 解馬賽克/線性化） | `RawLinearInput.kt`、`RawColorConvert.kt` |
| 多幀 RAW 合併 | **無** | 無 burst/ZSL frame 代碼；`CameraManager`／`DngCaptureSession` 為單張 |
| RAW→UHDR gain map | **無**（UHDR 只走 CameraX JPEG） | `OutputFormatPolicy.kt`；`RawJpegRoutePolicy.kt` |
| 使用者 preset / recipe 匯入匯出 | **無**（recipe 只存本地 JSON） | `FilmRecipe.kt`（toJsonString/fromJsonString）；無 import/export UI |
| Film metadata / 場景標籤 | **部分**（`description`、`boxIso`、`category`、`licence`；無 vendor/year/material/scenes/tags） | `FilmStockCatalogue.kt:31-50` |
| Film pack 安裝 | **無**（profiles 固定於 assets） | `assets/resources/profiles_manifest.json` |
| Motion Photo | **無** | repo grep |
| 16-bit/float 匯出 | **無** | 匯出固定 JPEG |
| GPU/CPU 精度對測（LUT DI） | 有 `SpectralSelfTest` 等，但無 GPU vs CPU LUT DI 專門 gate | `render/SpectralSelfTest.kt` |

---

## 6. 對 SpektraShot 的優化建議（按價值/成本/風險）

> 所有項目都不改動其他 session 的 R5-r3 分支；以下只是 R6 候選，實作時各自開 worktree／PR。

### P0 — 高價值、低～中風險

#### R6-01 3D LUT 匯入 + 強度 + 預覽/輸出（Look LUT）
- **做什麼**：新增 `.cube` 匯入（`LUT_3D_SIZE` 17/33/65、`DOMAIN_MIN/MAX`、可選 `TITLE`），驗證後存 App 私有目錄；在 `PostPrintTone` 之後（或 `OutputComposition` 之前）加一個 GPU LUT pass（GLES/Vulkan 皆需），強度 0..1 滑桿；預覽與匯出同源；也可從既有 LUT 匯出 `.cube`。支援 `.zip` 批次匯入（安全解壓、限制大小/檔案數、防 zip-slip）。
- **為什麼**：Photo-All 已有 400+ LUT 與 `.cube/.zip` 匯入；PhotonCamera 有完整 `.cube`→PLUT/Hald 管線；FIMO 每卷自帶 LUT。這是「像 FIMO 一樣可玩」與「像 AGC 一樣風格多」的最短路徑。也可把 SpektraShot 高成本 film stock 烘成 LUT 作 picker/contact sheet 快速预览（注意：LUT 只能近似 pointwise 色彩，halation/grain 等空間效果仍需 full render）。
- **參考**：PhotonCamera `CubeLutParser.kt`／`LutConverter.kt`／`BakedLutExporter.kt`／`FilmSimulationLutGenerator.kt`（Apache-2.0，若複用需保留 NOTICE）；Photo-All 功能清單；FILCamera `PreviewLutStore.kt`。
- **驗收**：單元測試（解析、拒絕壞檔、強度 0 = identity、強度 1 = 參考 golden、邊界 clamp）、instrumented 測試（預覽/匯出同像素）、效能測試（預覽 < 1 幀預算）。不影響無 LUT 的既有 golden。

#### R6-02 RAW 噪聲模型 + 單幀降噪；3 幀合併 spike
- **做什麼**：
  1. `CaptureTuning` JSON（見 R6-08）加入 `noise_profile_id` 與每感光元件 S/O 係數（DNG NoiseProfile 形式）；先用 AGC noise model 當格式樣本，但執行時以 DNG tag／暗幀校正為準。
  2. 實作單幀 RAW 降噪（亮度/色度曲線，參考 PhotonCamera `RawLumaDenoiseCurve` 與 `tools/photon_denoise` 的功率譜傳播），只作用於 RAW 線性域，不破壞現有 SPECTRAL 輸出。
  3. **Spike**：Camera2 RAW burst/ZSL 可行性；先 3 幀 median/對齊合併，再評估是否到 8–15 幀（HDR+ 級別）。以暗場 / 高 ISO 場景量測 SNR、細節保留與執行時間。
- **為什麼**：SpektraShot 目前 RAW 是單張，弱光噪點是最大畫質瓶頸；AGC 日誌顯示 15 幀 Merge Method 3；PhotonCamera 與 Rawr 都有可讀實作；HDR+ 論文有清楚演算法。
- **風險**：高。需實機（DEVICE_PENDING）；RAM/耗電/熱；不同廠牌 RAW 格式差異；必須有 fallback 到單張。
- **驗收**：JVM 測試（噪聲模型 S/O、曲線單調、邊界）；native 單元測試（合成暗場 PSNR/SNR）；實機度量（3 幀合併 vs 單張，低光 SNR + 細節）；CI 只跑 JVM/native 合成測，實機另列 receipt。

### P1 — 中價值、低～中風險

#### R6-03 鏡頭暗角 + 橫向色散（Shoot 層）
- `FilmRecipe` 新增（schema v7）：`vignetteActive`, `vignetteAmount`, `vignetteMidpoint`, `chromaticAberrationActive`, `chromaticAberrationAmount`（預設 off/0，additive 向下相容）；`params.hpp` schema 同步加欄位；GPU/native 在 film exposure 前做徑向 cos⁴/多項式暗角與逐通道徑向縮放 CA；預覽與輸出同源。
- 參考：FIMO `Vignette.oflua` + `aberration.oflua`；Photo-All CCD 風格明列「紫邊」；SpektraShot `view_process.cpp` 已有 view-only vignette 可重用數學。
- 驗收：參數 0 = 無操作；單元測試半徑/邊界；golden 圖像；schema 舊 recipe 反序列化相容。

#### R6-04 16-bit / 無損匯出（TIFF/PNG）
- 在現有 JPEG 之外加入 **16-bit PNG / TIFF**（可選含 ICC/EXIF、含/不含 OutputComposition），並考慮 **scene-linear 32F TIFF**（暗房母片）。
- 參考：Argentroom（16-bit PNG/TIFF、32F TIFF、scene-linear 32F TIFF、UHDR Android 14+、SHA-256 驗證日誌）；Photo-All 16-bit 修圖。
- 驗收：native/JVM 測試（位深、像素值、ICC 保留）、MediaStore 寫入成功/取消/中斷恢復、檔案大小上限。需注意 Android Bitmap 的 16-bit 支援限制（可能需要 libtiff/自寫 PNG chunk 或 native 路徑）。

#### R6-05 LookPreset 庫 + 匯入匯出（含 AGC 風格遷移）
- 定義 `LookPreset` JSON（version、名稱、描述、base film/paper、PostPrintTone overrides、LUT id/強度、grain/halation overrides）；內建 8–12 個策展 preset（參考 AGC 風格與 Argentroom 125 presets 的分類），支援匯入/匯出/分享（先檔案，QR 後續）。
- 參考：Argentroom `presets.json` + 125 presets；Photo-All 3D 預設 QR 分享/掃碼；AGC 70 風格的參數拓撲與命名（不照抄裝置記憶體 patch）。
- 驗收：schema 驗證、未知欄位回退、越界 clamp、舊 recipe 相容、preset 套用可逆。

#### R6-06 Film metadata / 場景標籤 + 可安裝 film pack
- 在 `FilmStock` 增 additive metadata（vendor/year/material/process/scenes/tags/aliases）；picker 可依場景/標籤篩選。
- 自訂 film pack：`.zip`（`manifest.json` + profile JSON + 可選 `.cube` LUT + 可選 grain 貼圖），manifest 含 schema/版本/作者/授權/SHA-256；匯入時驗證/簽章/大小限制/zip-slip 防護；可停用/移除。不提供任何 FIMO 解密資產。
- 參考：FIMO `data` 欄位與 bundle 結構；Photo-All 底片資料庫（暗盒/ISO/類型/沖洗/平衡/來歷/年份）；Argentroom films/papers 文件。
- 驗收：JVM 測試（manifest 驗證、缺檔、壞 hash、重複 id、升級）；既有 `profiles_manifest.json` 相容。

### P2 — 進階 / 後續

#### R6-07 RAW→Ultra HDR companion（接 B01）
- 在 B01 的 RAW+JPEG companion 基礎上：對 RAW 路徑產生 SDR base + gain map（ISO 21496-1，1/64 offset，±EV 殘差），寫成 Ultra HDR JPEG companion（或 DNG gain map opcode）；Android 14+ 驗證。
- 參考：PhotonCamera `RawColorGainmap.kt`；Rawr `DngGainMapOpcode`／`GainMapFitStage`／`UltraHdrParams`；`google/libultrahdr`；本 repo `docs/R9_3_ULTRA_HDR.md`。
- 驗收：JVM/native 測試 gain map 數學（round-trip）、Android 14 實機 playback、非 HDR 檢視器顯示正確 SDR base。

#### R6-08 CaptureTuning JSON（裝置/鏡頭分組）
- 借 PhotonCamera JSONC 模式：`format: spektrashot_capture_tuning`, `version: 1`；`common` → `lenses[cameraId]` / `sensor_size_group` 覆寫；支援註解（若用 JSONC parser）、未知欄位忽略、缺/錯/越界回退；匯入/匯出；欄位含 frame count、noise profile id、denoise/sharpen 曲線、曝光測光權重。是 R6-02 的基礎，也是安全的 AGC 風格「調參」替代方案。
- 驗收：解析/回退/匯入匯出單元測試；與內建設定 deterministic。

#### R6-09 GPU/CPU 對齊與效能 gate
- 參考 Kiro `gpu_vulkan_lut_di.cpp` 與 Negs 的「GPU 對 64-bit 參考」做法：建立 LUT DI/關鍵 shader 的 GPU vs CPU parity 測試與效能基準（CI 用合成小圖，實機另收）。
- 驗收：DI 誤差容限；效能不回歸；納入 release gate。

#### R6-10 白平衡/DCP/高光重建
- 目前 `RawLinearInput` 只有 as_shot/fallback_daylight；研究 DCP 雙光源與高光重建（darktable/RawTherapee 參考）；先列 spike，不急著進 R6。

#### R6-11 Motion Photo
- 參考 PhotonCamera `MotionPhotoWriter`；在有 RAW+JPEG companion 後，可做「快門前後短片 + JPEG」；列為差異化 backlog。

---

## 7. 優先順序與依賴

```
R6-08 CaptureTuning JSON ──> R6-02 RAW noise model/denoise ──> R6-02b 3-frame merge spike
R6-01 3D LUT import ──> R6-05 LookPreset ──> R6-06 Film metadata/pack
R6-03 vignette/CA（獨立，可並行）
R6-04 16-bit export（獨立，可並行）
R6-07 RAW→UHDR companion（依賴 B01 已完成 + PhotonCamera 參考）
R6-09 parity/perf gate（可先做，服務所有 GPU 改動）
```

**建議第一批（R6-0）**：R6-01、R6-03、R6-04、R6-05、R6-08、R6-09（低風險、可在 CI/JVM 大量覆蓋）；R6-02 先做噪聲模型 + 單幀降噪並規劃 spike；R6-07 等 B01 實機驗收後再開。

---

## 8. 授權與合規

| 來源 | 授權 | 可用方式 |
|---|---|---|
| FIMO 3.14.3 | 專有 | 僅逆向觀察架構；**不**複製/解密任何程式或資產 |
| AGC 8.4 社群包 | 未明示（社群散布） | 蒸餾參數拓撲與統計；**不**把原始 `.agc`/log/噪聲檔上傳 repo（含裝置/環境資訊） |
| PhotonCamera | Apache-2.0 | 與 GPL-3.0 相容；若直接複用代碼需保留 NOTICE、標註修改；較佳為參考後重寫 |
| agx-emulsion / spektrafilm | GPL-3.0 | 上游；改動需回饋，遵守 GPL |
| Spektrafilm-android / Argentroom / Rawr / FILCamera / negs | GPL-3.0 | 可參考；若複用代碼整個衍生作品需 GPL-3.0 + 署名 |
| Photo-All-Android | GitHub API 回報 NOASSERTION；README 標 CC BY-NC 4.0 | **不可**複用代碼/資產（非商業限制）；僅作功能研究 |
| Kiro | MIT | 可複用（保留版權） |
| lumen-camera | Apache-2.0 | 可參考（NOTICE） |
| libultrahdr | 官方 Google 專案（API 回報 NOASSERTION；使用前確認 LICENSE） | 參考規格，必要時連結/獨立實作 |
| vkdt | BSD-2-Clause | 可參考/連結 |
| darktable / RawTherapee | GPL-3.0 | 可參考；連結需遵守 GPL |

> 所有第三方底片商標（Kodak、Fujifilm、CineStill…）僅用於描述模擬對象，SpektraShot 不宣稱關聯或授權。

---

## 9. 給 ChatGPT／Reviewer 的審查問題

1. R6-01 的 LUT 位置：放在 `PostPrintTone` 之後還是 `OutputComposition` 之前？是否應讓 LUT 與 `PostPrintTone` 可交換順序（預設後者）？
2. R6-02 的 RAW 路徑：SpektraShot 目前 LibRaw→ProPhoto→（FAST/SPECTRAL）；噪聲模型與多幀合併應在 LibRaw 之前（Bayer 域）還是之後（ProPhoto 線性域）？建議 Bayer 域。
3. R6-04 的 16-bit 匯出：Android 端 `Bitmap` 無 16-bit PNG；走 native libtiff/自寫 PNG 是否可接受？是否先支援 8-bit 無損 PNG 再上 16-bit？
4. R6-05 的 preset schema 是否要與 `FilmRecipe` 共用欄位或獨立 `LookPreset`？是否納入既有 `SCHEMA_VERSION` 演進？
5. R6-06 的 film pack 是否要加密簽章？是否只支援本地（離線）檔案，不做線上商店？
6. AGC 風格遷移是否需要我們先產出一份「AGC 70 風格 → SpektraShot 可表達參數」對照表，再決定哪些可 1:1、哪些超出 photochemical 模型（如 ISP sharpening/Shasta）？
7. 本報告是否漏了 R5-r3 正在進行的 C01／B02 會碰到的檔案，避免未來 R6 PR 衝突？

---

## 10. 附錄：來源清單

**輸入檔**
- `AGC.8.zip`（SHA-256 `0205d233…efe83`）：579 entries；1 個 `.agc`（70 風格）、6 noise models、513 logs、Patch_0、7 自訂庫 hook。
- `老火鸡.zip`（`499b10e2…b5c`）：8 entries，空目錄（配置／相容庫／v1、v4 安裝包分層樣本）。
- `FIMO+-+Analog+Camera_3.14.3_APKPure.apk`（`da900678…67eb`）：102,982,558 B；6 dex / 25,306 classes；8 film bundles；OrangeFilter 4.5。

**本機證據**
- `_work/gcam-deep-2/ca-project/investigation/{brief,plan,findings,handoff}.md`
- `_work/gcam-deep-2/agc/`（擷取的 `.agc` 文字與 log 摘要；不含原始 log）
- `_work/gcam-deep-2/peers/`（本次查閱的 README 存檔，僅供內部比對）

**外部來源（查閱日 2026-12-30）**
- GitHub repos：`juhjuhx/spektrashot-android`、`thetechgeekko/Spektrafilm-android`、`YZH2006517/Photo-All-Android`、`zy839971925-zyy/Argentroom`、`adityawarmanfw/rawr`、`c52e/filcamera`、`w3274344689-create/Kiro`、`jeshiomurmu/lumen-camera`、`noahhaasis/negs`、`ngocthanhgl/film-camera`、`bjzhou/PhotonCamera`、`andreavolpato/agx-emulsion`、`darktable-org/darktable`、`Beep6581/RawTherapee`、`hanatos/vkdt`、`google/libultrahdr`、`GrapheneOS/Camera`、`halide/Halide`、`CarVac/filmulator-gui`、`JamesQiu2005/SpektraLab`。
- 規格／論文：HDR+ (SIGGRAPH Asia 2016)、Night Sight (TOG 2019)、Android Ultra HDR / ISO 21496-1、Android Motion Photo 1.0。
- 本 repo：`docs/RENDERER_COMPARISON.md`、`docs/R9_3_ULTRA_HDR.md`、`docs/ROADMAP.md`、`docs/RENDERING_PIPELINE.md`。
