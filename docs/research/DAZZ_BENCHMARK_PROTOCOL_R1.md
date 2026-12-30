# DAZZ 基準測試協定 R1（Benchmark Protocol）

> 對應工單：https://github.com/juhjuhx/spektrashot-android/issues/90（D00-DAZZ，D4 速度與記憶體實驗）
> 研究分支：`docs/dazz-clean-room-r2`（docs-only，基於最新 main）
> 現狀：**D4 為 NOT_EXECUTED**（無 X200 Pro / MIAD01 實機，無已安裝 App，無足夠樣本）。本文件僅定義待裝置與 App 到位後執行的可重複基準測試協定；不以 iOS/Android 硬體差異當引擎速度證據，不猜測 Dazz 不可見內部 stage。**樣本身分**：Owner 交付樣本為 OMO Rolls（`com.camerafilm.lofiretro`），非官方 Dazz（`com.dazz.cam.vintage.camera`）；官方 Dazz 本體仍 `APK_BYTES_PENDING`。本協定中「Dazz」一詞指「官方 Dazz 或同類對照樣本」，實際執行時以 `platform` 欄位明示所測對象，不得以 OMO Rolls 量測冒充官方 Dazz。

---

## 1. 目的
以可控變數、可重複步驟、明確資料欄位，量測「快預覽」與「完整輸出」的實際延遲及記憶體，並與 SpektraShot 在同一裝置、同一解析度、同一輸出格式、同一素材下的現有 PerfLog/RenderBenchmarkFixture 逐段計時對照。Dazz 不可見內部 stage 不做推測，只記錄可觀測端點（tap → 首張可見 preview / capture result / 可開啟 durable export / 換卷生效 / 連拍）。

---

## 2. 自有測試圖（Fixtures）

所有測試圖為自攝或合成，具合法再利用權；公開報告僅使用合成圖、匿名統計或示意圖，不使用使用者照片。

| 代號 | 內容 | 用途 |
|------|------|------|
| FIX-NEUTRAL | 中性灰階（18% 灰卡） | 基準曝光、均值/變異參照 |
| FIX-CHART | 色卡與膚色（MacBeth 式色塊、膚色條） | 色偏、色再現 |
| FIX-EXPO | 曝光階梯（-4EV … +4EV，1EV 階） | 暗部/高光 roll-off、動態範圍 |
| FIX-HIGHLIGHT | 黑背景上的小亮點（極高對比） | 高光 roll-off、暈暈(halo)種子 |
| FIX-FLAT | 平坦灰（均勻中灰） | 顆粒（grain）空間分佈、PSD 基準 |
| FIX-EDGE | 斜邊（銳利黑白過渡） | 銳化、邊緣行為、邊緣 halo |
| FIX-BACKLIGHT | 逆光（強光源在鏡頭外/邊緣） | 鏡頭眩光/halation 表現 |
| FIX-NIGHT | 夜景（低光暗場＋點狀光源） | 暗部雜訊、顆粒亮度相依性、長曝行為 |

所有圖相同來源檔、相同光源/ISO/曝光/鏡頭/尺寸；能匯入同張則先匯入，純相機比較另分組。

---

## 3. 執行步驟與控制變數

### 3.1 環境控制（必須固定）
- 裝置：X200 Pro（優先）/MIAD01，與 SpektraShot 對照用同一實體裝置。
- 系統：同一 OS 版本、同一電池電量區間（建議 ≥ 80%）、同一溫度（室溫，避免熱節流）、飛行模式（關閉網路干擾，若 App 需網路則固定 Wi-Fi）。
- 解析度與輸出格式：與 SpektraShot 對照組完全一致（同像素、同 JPEG/HEIF/RAW 設定、同品質檔）。
- App 設定：所測 App（官方 Dazz 或同類對照樣本）風格與參數鎖定（同一風格、同一 ISO/快門/EV/WB、同一輸出比例）；SpektraShot 使用對應 recipe。
- 冷/熱：冷啟動（裝置重開或 App 完全終結後首次）與暖啟動（App 已在背景/最近使用）分開記錄。

### 3.2 重複次數
- 每條件至少 **5 次**（測量 tap→preview / tap→capture / tap→export）。
- 含隨機顆粒的輸出（grain/halation 隨機種子）：每條件至少 **10 張**，取統計（中位數、p50/p95）。
- 連拍：5 張 / 20 張兩組，記錄每張間隔與總耗時。

### 3.3 觀測端點（僅記錄可觀測者）
1. App 首次載入／冷啟動到可互動。
2. 選卷／換卷 → 生效（預覽更新）。
3. tap → 首張可見 preview（快預覽出圖）。
4. tap → capture result（快門到結果可見）。
5. tap → 可開啟 durable export（成品進相簿/可開啟）。
6. 連拍 5 張 / 20 張的總耗時與 per-frame 間隔。
7. 背景恢復（App 切回前景後恢復取景）。

---

## 4. 量測與資料欄位

每次測量記錄一列，欄位如下：

| 欄位 | 說明 | 範例 |
|------|------|------|
| `run_id` | 執行編號（日期+序號） | `20261230-01` |
| `platform` | `dazz_official` / `owner_sample_omo` / `spektrashot` | `spektrashot` |
| `device` | 機型 | `X200 Pro` |
| `os_version` | OS 版本 | `Android 15` |
| `mode` | `cold` / `warm` | `cold` |
| `resolution` | 輸出解析度 | `4000x3000` |
| `format` | 輸出格式 | `JPEG Q90` |
| `fixture` | 測試圖代號 | `FIX-EXPO` |
| `style` | 風格/recipe | `default` |
| `tap_to_preview_ms` | tap → 首張可見 preview | `240` |
| `tap_to_capture_ms` | tap → capture result 可見 | `610` |
| `tap_to_export_ms` | tap → 可開啟 durable export | `1420` |
| `switch_roll_ms` | 換卷 → 生效 | `380` |
| `burst5_total_ms` / `burst5_per_frame_ms` | 連拍 5 張總耗時／每幀間隔 | `3100` / `620` |
| `burst20_total_ms` | 連拍 20 張總耗時 | `12400` |
| `peak_mem_mb` | 峰值記憶體（可用時） | `420` |
| `thermal_state` | 熱狀態（可用時） | `nominal` |
| `output_size_bytes` | 輸出檔大小 | `2850000` |
| `output_format` | 實際輸出格式（JPEG/HEIF/RAW） | `JPEG` |
| `icc_exif` | ICC/EXIF 是否保留 | `yes` |
| `grain_psd` | 顆粒 PSD（匿名統計） | `n/a` |
| `halo_radius_px` | halo 半徑（若可量測） | `n/a` |
| `center_edge_diff` | 中心/邊緣差異 | `n/a` |
| `notes` | 異常、付費牆提示、崩潰 | `none` |

p50/p95 於每條件（≥5 次；含隨機顆粒者 ≥10 張）彙整；SpektraShot 對照組用同欄位，以現有 `PerfLog`/`RenderBenchmarkFixture` 逐段計時填入。

---

## 5. 分平台與冷/熱

- **冷啟動（cold）**：裝置重開或 App 完全終結後第一次執行；記錄首次載入與首張 preview。
- **暖啟動（warm）**：App 已在背景或最近使用；記錄預覽恢復與連拍。
- 分平台報告時，iOS 與 Android 分開呈現，**不合併比較引擎速度**（硬體與 CameraX/iOS AVFoundation 差異不可當作引擎優劣證據）。
- 每條件同時跑所測 App（`dazz_official` 或 `owner_sample_omo`，二者分開記錄、不得合併）與 SpektraShot（同裝置、同素材、同設定），以 Δ（差異）呈現，避免絕對數字受裝置差異干擾。

---

## 6. 合規與 NOT_EXECUTED 處理

- 無足夠樣本（裝置、App、測試圖）即標記 `NOT_EXECUTED`，不填數字、不謊稱已完成、不作產品 gate FAIL。
- 測試圖與原始量測資料保留本地獨立資料夾，不上公開 repo／雲端掃描服務；清理自己已確認可重建的暫存，不觸碰 Owner 原件。
- 不繞過付費功能；若某環節觸及付費牆，記錄為「付費牆提示」而非繞過。

---

## 7. 對應 SpektraShot 對照
SpektraShot 端使用現有 `PerfLog` / `RenderBenchmarkFixture` 在同一裝置、同一解析度與輸出格式下逐段計時（preview render、capture、encode、durable export），填入相同資料欄位，與所測 App 做 Δ 比較。本協定不修改 SpektraShot 產品程式碼，不阻塞 R5/R6 施工。
