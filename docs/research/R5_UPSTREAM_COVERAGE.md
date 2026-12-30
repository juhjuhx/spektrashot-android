# R5 U01 — 上游參數覆蓋矩陣（Upstream Parameter Coverage Matrix）

- **Schema:** `spektrashot.r5-upstream-coverage/v1`
- **Task:** `U01`（產品研發 / developer-z2sztq）
- **Pin:** repo `main` `0c54a65c359c876a5aad035f26b29b292380c4ec`（vc59），worktree `r4-u01`
- **Generated:** 2026-12-30
- **Status:** `DOCS_AND_JVM_TESTS_DONE; NO_ENGINE_CHANGE; LMC_PROFILE_SCHEMA_DOC_ONLY; DEVICE_PENDING`
- **Scope:** 只改 3 個 allowlist 檔（本文件、`R5_UPSTREAM_COVERAGE.json`、`app/src/test/.../model/R5UpstreamCoverageTest.kt`）。未改核心 engine / build / CI / version。
- **Machine JSON:** `docs/research/R5_UPSTREAM_COVERAGE.json`（每個 key 的結構化欄位以 JSON 為準，本 MD 是可讀摘要。）

## 0. 方法

1. 靜態解析 `app/src/main/cpp/spektralab/core/params.cpp` 的 `kFields[]`（99 行）與 `params.hpp` 的 default-constructed `Params` 預設值（無執行 native binary）。
2. 掃描 `app/src/main` 全部 Kotlin/Java/XML 中出現的 native key 字串字面值；只有 `FilmRecipe.toSpektraLabParamsJson()` 參照到其中 26 個，其餘 73 個 app 完全不送。
3. 掃描 `ui/**` 的 25 個 `@Composable` 檔案與 `SpektraShotViewModel` 的間接入口，判定每個 recipe 欄位的 UI 可達性。
4. 以同一個 pin 重數 film/paper/profile 數量，對照舊觀測值；不能重現者標為 UNVERIFIED，不硬湊 denominator。

## 1. 同 pin 計數與 denominator

| 項目 | 舊觀測 | 本 pin 實測 | 備註 |
| --- | ---: | ---: | --- |
| Native schema rows (`kFields[]`) | 99 | **99** | 可重現 |
| 對應到 native 的 app 送出 key | — | **26** | `FilmRecipe.toSpektraLabParamsJson` 實際送出的 key 數 |
| App 完全沒送的 native key | — | **73** | 34 個 app 端有相近替代、39 個 undocumented |
| Recipe JSON keys（含 `schemaVersion`） | 26 | **39** | 舊「26 recipe keys」對不上這層；26 恰為 app 送出的 native key 數 |
| Recipe DTO 欄位 | — | **38** | `FilmRecipe` data class |
| App 目錄 film stocks | 25 licensed film + 2 excluded | **12**（6 負片 / 3 黑白 / 3 反轉） | 舊數字無法重現 |
| App 目錄 papers | 8 | **10** | 舊數字無法重現 |
| Bundled profile JSON assets | — | **34** | 含 13 個不在目錄中的 profile JSON |
| Spektrafilm CC BY-SA 署名 profile | 25 | **17** | `THIRD_PARTY_NOTICES.md` §3 明列 |
| 舊觀測 175 / 121 | 175 / 121 | **UNVERIFIED_NOT_REPRODUCED** | 無同 pin 推導，排除於 denominator |

**Native schema 型別/分層：** float 47、bool 24、str 21、int 7；SHOOT 68、PRINT 31；`live` 8 個（`striped`, `strip_rows`, `strip_budget_bytes`, `print_exposure`, `m_filter_shift`, `y_filter_shift`, `preflash_exposure`, `filter_shift_scale`）。

**Native 驗證規則（params.cpp:358-472）：** 未知 key 直接拒絕；float/int 必須是 number（bool 不會被當 number）、bool 必須 bool、str 必須 string；`has_range` 為閉區間 `[lo, hi]`；枚舉字串四組：

- `camera_filter`: `''`, `w8`, `w11`, `w12`, `w15`, `w21`, `w25`, `w47`, `w58`
- `auto_exposure_method`: `center_weighted`, `average`, `median`, `balanced`, `center`, `protect_highlights`, `protect_shadows`
- `contrast_mask_scheme`: `gaussian`
- `scene_latitude_norm`: `power`, `y`, `max`

## 2. Native schema — 99 rows

分類（`classification`）：

- `app_mapped`（26）：app 有送出（其中 21 個由 recipe 欄位轉換、3 個固定常數、2 個由 `SourceEncoding` 傳入）
- `not_sent_app_side_equivalent_inferred`（34）：app 從未送；app 端有相近的 Kotlin 實作（crop/composition），推測不需要 native 這組欄位 — 尚未明文記載
- `not_sent_undocumented`（39）：app 從未送、無任何註記；全靠 native 預設值

| # | key | type | layer | range | default | live | classification |
| ---: | --- | --- | --- | --- | --- | --- | --- |
| 1 | `film_stock` | str | shoot | — | "kodak_portra_400" |  | app_mapped |
| 2 | `print_stock` | str | print | — | "kodak_portra_endura" |  | app_mapped |
| 3 | `exposure_compensation_ev` | float | shoot | [-8.0, 8.0] | 0.0 |  | app_mapped |
| 4 | `auto_exposure` | bool | shoot | — | true |  | app_mapped |
| 5 | `auto_exposure_method` | str | shoot | — | "center_weighted" |  | not_sent·undocumented |
| 6 | `film_format_mm` | float | shoot | [4.0, 200.0] | 35.0 |  | app_mapped |
| 7 | `lens_blur_um` | float | shoot | [0.0, 200.0] | 0.0 |  | not_sent·undocumented |
| 8 | `halation_active` | bool | shoot | — | true |  | app_mapped |
| 9 | `halation_amount` | float | shoot | [0.0, 4.0] | 1.0 |  | app_mapped |
| 10 | `halation_boost_ev` | float | shoot | [0.0, 8.0] | 0.0 |  | app_mapped |
| 11 | `grain_active` | bool | shoot | — | true |  | app_mapped |
| 12 | `grain_sublayers_active` | bool | shoot | — | true |  | app_mapped |
| 13 | `dir_couplers_active` | bool | shoot | — | true |  | app_mapped |
| 14 | `dir_couplers_amount` | float | shoot | [0.0, 4.0] | 1.0 |  | app_mapped |
| 15 | `density_curve_gamma` | float | shoot | [0.2, 4.0] | 1.0 |  | app_mapped |
| 16 | `input_color_space` | str | shoot | — | "ProPhoto RGB" |  | app_mapped |
| 17 | `input_cctf_decoding` | bool | shoot | — | false |  | app_mapped |
| 18 | `geometry_crop_x` | float | shoot | [0.0, 1.0] | 0.0 |  | not_sent·app-side-equivalent |
| 19 | `geometry_crop_y` | float | shoot | [0.0, 1.0] | 0.0 |  | not_sent·app-side-equivalent |
| 20 | `geometry_crop_w` | float | shoot | [0.0001, 1.0] | 1.0 |  | not_sent·app-side-equivalent |
| 21 | `geometry_crop_h` | float | shoot | [0.0001, 1.0] | 1.0 |  | not_sent·app-side-equivalent |
| 22 | `geometry_rotation_deg` | float | shoot | [-45.0, 45.0] | 0.0 |  | not_sent·app-side-equivalent |
| 23 | `geometry_quarter_turns` | int | shoot | [0.0, 3.0] | 0 |  | not_sent·app-side-equivalent |
| 24 | `geometry_flip_h` | bool | shoot | — | false |  | not_sent·app-side-equivalent |
| 25 | `geometry_flip_v` | bool | shoot | — | false |  | not_sent·app-side-equivalent |
| 26 | `print_exposure` | float | print | [0.05, 20.0] | 1.0 | yes | app_mapped |
| 27 | `m_filter_shift` | float | print | [-1.0, 1.0] | 0.0 | yes | app_mapped |
| 28 | `y_filter_shift` | float | print | [-1.0, 1.0] | 0.0 | yes | app_mapped |
| 29 | `c_filter_neutral` | float | print | [0.0, 200.0] | 0.0 |  | not_sent·undocumented |
| 30 | `m_filter_neutral` | float | print | [0.0, 200.0] | 65.0 |  | not_sent·undocumented |
| 31 | `y_filter_neutral` | float | print | [0.0, 200.0] | 55.0 |  | not_sent·undocumented |
| 32 | `preflash_exposure` | float | print | [0.0, 1.0] | 0.0 | yes | app_mapped |
| 33 | `enlarger_illuminant` | str | print | — | "TH-KG3" |  | not_sent·undocumented |
| 34 | `glare_active` | bool | print | — | true |  | app_mapped |
| 35 | `scanner_white_correction` | bool | print | — | false |  | not_sent·undocumented |
| 36 | `scanner_black_correction` | bool | print | — | false |  | not_sent·undocumented |
| 37 | `scanner_lens_blur` | float | print | [0.0, 20.0] | 0.0 |  | not_sent·undocumented |
| 38 | `output_color_space` | str | print | — | "ProPhoto RGB" |  | app_mapped |
| 39 | `output_cctf_encoding` | bool | print | — | true |  | app_mapped |
| 40 | `scan_film` | bool | print | — | false |  | app_mapped |
| 41 | `extended_dynamic_range` | bool | print | — | false |  | not_sent·undocumented |
| 42 | `striped` | bool | print | — | false | yes | not_sent·undocumented |
| 43 | `strip_rows` | int | print | [0.0, 16384.0] | 0 | yes | not_sent·undocumented |
| 44 | `strip_budget_bytes` | int | print | [0.0, 8000000000.0] | 0 | yes | not_sent·undocumented |
| 45 | `contrast_mask_active` | bool | print | — | false |  | not_sent·undocumented |
| 46 | `contrast_mask_highlights` | float | print | [0.0, 3.0] | 0.0 |  | not_sent·undocumented |
| 47 | `contrast_mask_shadows` | float | print | [0.0, 3.0] | 0.0 |  | not_sent·undocumented |
| 48 | `contrast_mask_core` | float | print | [0.0, 3.0] | 1.0 |  | not_sent·undocumented |
| 49 | `contrast_mask_scale` | float | print | [0.002, 0.12] | 0.03 |  | not_sent·undocumented |
| 50 | `contrast_mask_scheme` | str | print | — | "gaussian" |  | not_sent·undocumented |
| 51 | `scene_latitude_active` | bool | shoot | — | false |  | not_sent·undocumented |
| 52 | `scene_latitude_norm` | str | shoot | — | "power" |  | not_sent·undocumented |
| 53 | `scene_latitude_highlight_knee` | float | shoot | [-24.0, 24.0] | 2.0 |  | not_sent·undocumented |
| 54 | `scene_latitude_highlight_room` | float | shoot | [0.0, 24.0] | 0.0 |  | not_sent·undocumented |
| 55 | `scene_latitude_shadow_knee` | float | shoot | [-24.0, 24.0] | -2.0 |  | not_sent·undocumented |
| 56 | `scene_latitude_shadow_room` | float | shoot | [0.0, 24.0] | 0.0 |  | not_sent·undocumented |
| 57 | `scene_latitude_rolloff` | float | shoot | [1.0, 4.0] | 2.0 |  | not_sent·undocumented |
| 58 | `scene_latitude_max_lift` | float | shoot | [0.25, 12.0] | 4.0 |  | not_sent·undocumented |
| 59 | `halation_scatter_amount` | float | shoot | [0.0, 1.0] | 1.0 |  | app_mapped |
| 60 | `grain_amount` | float | shoot | [0.0, 2.0] | 1.0 |  | app_mapped |
| 61 | `glare_amount` | float | print | [0.0, 30.0] | 1.0 |  | app_mapped |
| 62 | `digital_intermediate` | bool | print | — | false |  | not_sent·undocumented |
| 63 | `digital_intermediate_blue_compensation` | bool | print | — | false |  | not_sent·undocumented |
| 64 | `overscan_active` | bool | shoot | — | false |  | not_sent·app-side-equivalent |
| 65 | `overscan_format` | str | shoot | — | "135" |  | not_sent·app-side-equivalent |
| 66 | `overscan_mode` | str | shoot | — | "strip" |  | not_sent·app-side-equivalent |
| 67 | `overscan_camera_seed` | int | shoot | [0.0, 2147483647.0] | 1 |  | not_sent·app-side-equivalent |
| 68 | `overscan_frame_seed` | int | shoot | [0.0, 2147483647.0] | 1 |  | not_sent·app-side-equivalent |
| 69 | `overscan_fog` | float | shoot | [0.0, 4.0] | 1.0 |  | not_sent·app-side-equivalent |
| 70 | `overscan_leaks` | float | shoot | [0.0, 4.0] | 0.0 |  | not_sent·app-side-equivalent |
| 71 | `overscan_edge_text` | str | shoot | — | "" |  | not_sent·app-side-equivalent |
| 72 | `overscan_f_number` | float | shoot | [0.0, 64.0] | 0.0 |  | not_sent·app-side-equivalent |
| 73 | `overscan_gate` | str | shoot | — | "auto" |  | not_sent·app-side-equivalent |
| 74 | `overscan_holes` | str | shoot | — | "white" |  | not_sent·app-side-equivalent |
| 75 | `date_imprint_active` | bool | shoot | — | false |  | not_sent·app-side-equivalent |
| 76 | `date_imprint_text` | str | shoot | — | "" |  | not_sent·app-side-equivalent |
| 77 | `date_imprint_placement` | str | shoot | — | "frame" |  | not_sent·app-side-equivalent |
| 78 | `date_imprint_ev` | float | shoot | [-2.0, 8.0] | 3.5 |  | not_sent·app-side-equivalent |
| 79 | `date_imprint_style` | str | shoot | — | "lcd" |  | not_sent·app-side-equivalent |
| 80 | `date_imprint_size` | float | shoot | [0.4, 3.0] | 1.0 |  | not_sent·app-side-equivalent |
| 81 | `date_imprint_corner` | str | shoot | — | "br" |  | not_sent·app-side-equivalent |
| 82 | `date_imprint_inset_x` | float | shoot | [0.0, 30.0] | 3.0 |  | not_sent·app-side-equivalent |
| 83 | `date_imprint_inset_y` | float | shoot | [0.0, 30.0] | 2.4 |  | not_sent·app-side-equivalent |
| 84 | `antihalation_removed` | bool | shoot | — | false |  | not_sent·undocumented |
| 85 | `overscan_frame_number` | int | shoot | [0.0, 99.0] | 0 |  | not_sent·app-side-equivalent |
| 86 | `overscan_carrier` | str | shoot | — | "none" |  | not_sent·app-side-equivalent |
| 87 | `overscan_pair` | bool | shoot | — | false |  | not_sent·app-side-equivalent |
| 88 | `date_imprint_text_b` | str | shoot | — | "" |  | not_sent·app-side-equivalent |
| 89 | `date_imprint_data_text` | str | shoot | — | "" |  | not_sent·app-side-equivalent |
| 90 | `scene_latitude_split` | float | shoot | [0.0, 1.0] | 0.0 |  | not_sent·undocumented |
| 91 | `scene_latitude_b_active` | bool | shoot | — | false |  | not_sent·undocumented |
| 92 | `scene_latitude_b_highlight_knee` | float | shoot | [-24.0, 24.0] | 2.0 |  | not_sent·undocumented |
| 93 | `scene_latitude_b_highlight_room` | float | shoot | [0.0, 24.0] | 0.0 |  | not_sent·undocumented |
| 94 | `scene_latitude_b_shadow_knee` | float | shoot | [-24.0, 24.0] | -2.0 |  | not_sent·undocumented |
| 95 | `scene_latitude_b_shadow_room` | float | shoot | [0.0, 24.0] | 0.0 |  | not_sent·undocumented |
| 96 | `filter_shift_scale` | float | print | [1.0, 60.0] | 1.0 | yes | not_sent·undocumented |
| 97 | `camera_filter` | str | shoot | — | "" |  | not_sent·undocumented |
| 98 | `halation_headroom_ev` | float | shoot | [0.0, 8.0] | 4.0 |  | not_sent·undocumented |
| 99 | `preview_long_edge` | int | print | [800.0, 8192.0] | 1600 |  | not_sent·app-side-equivalent |

## 3. App → Native 對應（26 keys，`FilmRecipe.toSpektraLabParamsJson`）

| native key | 來源 | 轉換 / 範圍 | 證據 |
| --- | --- | --- | --- |
| `film_stock` | recipe.`filmProfileId` | direct | FilmRecipe.kt:75 |
| `print_stock` | recipe.`paperProfileId` | if paperProfileId is 'scan_direct' or empty -> stock.defaultPrintMedium ?: 'kodak_portra_endura' | FilmRecipe.kt:76-82 |
| `exposure_compensation_ev` | recipe.`filmExposureEV` | coerceIn(-8f, 8f) | FilmRecipe.kt:84 |
| `auto_exposure` | constant | false (always; camera exposure is applied before ingress) | FilmRecipe.kt:85 |
| `density_curve_gamma` | recipe.`densityCurveGamma + pushPullStops` | (densityCurveGamma + pushPullStops * 0.3f).coerceIn(0.2f, 4f) | FilmRecipe.kt:88-89 |
| `film_format_mm` | recipe.`filmFormatMm` | direct | FilmRecipe.kt:91 |
| `halation_active` | recipe.`halationActive` | direct | FilmRecipe.kt:93 |
| `halation_amount` | recipe.`halationStrength` | coerceIn(0f, 4f) | FilmRecipe.kt:94 |
| `halation_boost_ev` | recipe.`halationBoostEv` | coerceIn(0f, 8f) | FilmRecipe.kt:95 |
| `halation_scatter_amount` | recipe.`halationScatter` | coerceIn(0f, 1f) | FilmRecipe.kt:97 |
| `grain_active` | recipe.`grainActive` | direct | FilmRecipe.kt:99 |
| `grain_amount` | recipe.`grainStrength` | coerceIn(0f, 2f) | FilmRecipe.kt:100 |
| `grain_sublayers_active` | constant | true (always) | FilmRecipe.kt:101 |
| `dir_couplers_active` | recipe.`dirCouplersActive` | direct (app default false overrides native default true) | FilmRecipe.kt:103 |
| `dir_couplers_amount` | recipe.`dirCouplersAmount` | coerceIn(0f, 4f) | FilmRecipe.kt:104 |
| `glare_active` | recipe.`glareActive` | direct | FilmRecipe.kt:106 |
| `glare_amount` | recipe.`glareStrength` | (glareStrength * 2f).coerceIn(0f, 30f) | FilmRecipe.kt:107 |
| `print_exposure` | recipe.`printExposure` | coerceIn(0.05f, 20f) | FilmRecipe.kt:109 |
| `m_filter_shift` | recipe.`mFilterShift` | coerceIn(-1f, 1f) | FilmRecipe.kt:110 |
| `y_filter_shift` | recipe.`yFilterShift` | coerceIn(-1f, 1f) | FilmRecipe.kt:111 |
| `preflash_exposure` | recipe.`preflashExposure` | coerceIn(0f, 1f) | FilmRecipe.kt:113 |
| `input_color_space` | `SourceEncoding.colorSpace` | ingress contract of the session (not a recipe field) | FilmRecipe.kt:117 |
| `input_cctf_decoding` | `SourceEncoding.cctfDecoding` | ingress contract of the session (not a recipe field) | FilmRecipe.kt:118 |
| `output_color_space` | recipe.`outputColorSpace` | direct | FilmRecipe.kt:119 |
| `output_cctf_encoding` | constant | true (always) | FilmRecipe.kt:120 |
| `scan_film` | derived(filmProfileId + paperProfileId) | true iff stock.category == COLOR_REVERSAL || paperProfileId == 'scan_direct' | FilmRecipe.kt:122-127 |

**注意：** native `dir_couplers_active` 預設 `true`，但 app `FilmRecipe.dirCouplersActive` 預設 `false` 且每次都送出，等於由 app 覆寫 native 預設。`auto_exposure` 固定送 `false`；`grain_sublayers_active`、`output_cctf_encoding` 固定送 `true`。

## 4. Native-only（73 keys，app 未送）

### 4.1 App 端有相近替代（34，推論非明文）

| 群組 | keys | 推論 |
| --- | --- | --- |
| `geometry_*`（8） | `geometry_crop_x/y/w/h`, `geometry_rotation_deg`, `geometry_quarter_turns`, `geometry_flip_h/v` | App 端以 Kotlin `CropSpec` / `OutputComposition` 做裁切旋轉，未送 native geometry；native 維持 identity 預設。 |
| `date_imprint_*`（11） | `date_imprint_active/text/placement/ev/style/size/corner/inset_x/inset_y/text_b/data_text` | App 端 `OutputComposition` 用 recipe 的 `dateImprint`/`dateFormat` 在 native render 後合成；native 預設關閉。 |
| `overscan_*`（14） | `overscan_active/format/mode/camera_seed/frame_seed/fog/leaks/edge_text/f_number/gate/holes/frame_number/carrier/pair` | App 端 `OutputComposition` 用 recipe 的 `filmEdge`/`borderStyle`/`frameNumberOverlay` 合成；native 預設關閉。 |
| `preview_long_edge`（1） | `preview_long_edge` | App 自己做 preview 縮放，未送；native 預設 1600。 |

### 4.2 Undocumented（39）— 無 app 引用、native 預設生效

`auto_exposure_method`, `lens_blur_um`, `c_filter_neutral`, `m_filter_neutral`, `y_filter_neutral`, `enlarger_illuminant`, `scanner_white_correction`, `scanner_black_correction`, `scanner_lens_blur`, `extended_dynamic_range`, `striped`, `strip_rows`, `strip_budget_bytes`, `contrast_mask_active`, `contrast_mask_highlights`, `contrast_mask_shadows`, `contrast_mask_core`, `contrast_mask_scale`, `contrast_mask_scheme`, `scene_latitude_active`, `scene_latitude_norm`, `scene_latitude_highlight_knee`, `scene_latitude_highlight_room`, `scene_latitude_shadow_knee`, `scene_latitude_shadow_room`, `scene_latitude_rolloff`, `scene_latitude_max_lift`, `digital_intermediate`, `digital_intermediate_blue_compensation`, `antihalation_removed`, `scene_latitude_split`, `scene_latitude_b_active`, `scene_latitude_b_highlight_knee`, `scene_latitude_b_highlight_room`, `scene_latitude_b_shadow_knee`, `scene_latitude_b_shadow_room`, `filter_shift_scale`, `camera_filter`, `halation_headroom_ev`

其中值得記錄的預設值陷阱：`auto_exposure_method` 預設 `center_weighted`（但 app 固定 `auto_exposure=false`，此值無效）；`contrast_mask_*` 整組預設關閉；`scene_latitude_*` 整組預設關閉；`enlarger_illuminant` 預設 `TH-KG3`；`scanner_white_correction`/`scanner_black_correction` 為 false。

## 5. Recipe JSON 持久化 key（39 = schemaVersion + 38 欄位）

UI 可達 **24** 個欄位、UI 不可達 **14** 個欄位。

`order` 是 `FilmRecipe.toJsonString()` 原始碼中 `obj.put(...)` 的宣告順序；`org.json.JSONObject` 以 HashMap 順序序列化，落盤文字 key 順序不穩定，往返契約是 39 個 key 的集合（由 `R5UpstreamCoverageTest` 驗證）。

| # | JSON key | 型別 | 預設 | UI 可達 | native 目標 | 作用 | 備註 |
| ---: | --- | --- | --- | --- | --- | --- | --- |
| 1 | `schemaVersion` | int | 6 (SCHEMA_VERSION) | 否 | — | version | Written first by toJsonString (FilmRecipe.kt:137); read leniently by fromJsonString (old v1 rows have no schemaVersion). Bump on new fields (FilmRecipe.kt:15-16). |
| 2 | `recipeId` | string | "recipe_<currentTimeMillis>" | 否 | — | metadata | Identifier assigned when a recipe is saved (VM:884-885). |
| 3 | `recipeName` | string | "Untitled" | 是 | — | metadata | Legacy alias: fromJsonString also accepts old key 'name' (FilmRecipe.kt:249). |
| 4 | `engineType` | string enum FAST|SPECTRAL | SPECTRAL | 否 | — | engine_dispatch | Selects FAST colour-matrix path vs native SPECTRAL path; not a native param key. |
| 5 | `engineVersion` | string | "1.0.0" | 否 | — | metadata | No UI control. |
| 6 | `filmProfileId` | string | "kodak_portra_400" | 是 | `film_stock`, `scan_film` | engine | Native film_stock; also selects scan_film for COLOR_REVERSAL. |
| 7 | `paperProfileId` | string | "kodak_portra_endura" | 是 | `print_stock`, `scan_film` | engine | Native print_stock; 'scan_direct' (or empty) falls back to stock.defaultPrintMedium. |
| 8 | `filmFormat` | string | "35mm" | 是 | — | format | Format label only; numeric value sent via filmFormatMm. |
| 9 | `filmFormatMm` | number | 35.0 | 是 | `film_format_mm` | engine | half 17.5 / 35mm 35 / 645 56 / 6x6 56 / 6x7 70 (FilmRecipe.kt:325-331). |
| 10 | `filmExposureEV` | number | 0.0 | 是 | `exposure_compensation_ev` | engine | Clamped to [-8, 8] before send. |
| 11 | `pushPullStops` | number | 0.0 | 是 | `density_curve_gamma` | engine | No own native key; folded into density_curve_gamma = densityCurveGamma + pushPullStops*0.3. |
| 12 | `densityCurveGamma` | number | 1.0 | 是 | `density_curve_gamma` | engine | Combined with pushPullStops then clamped [0.2, 4]. |
| 13 | `printExposure` | number | 1.0 | 是 | `print_exposure` | engine | Clamped [0.05, 20]. |
| 14 | `mFilterShift` | number | 0.0 | 是 | `m_filter_shift` | engine | Clamped [-1, 1]. |
| 15 | `yFilterShift` | number | 0.0 | 是 | `y_filter_shift` | engine | Clamped [-1, 1]. |
| 16 | `preflashExposure` | number | 0.0 | 是 | `preflash_exposure` | engine | Clamped [0, 1]. |
| 17 | `grainActive` | boolean | true | 是 | `grain_active` | engine |  |
| 18 | `grainStrength` | number | 0.8 | 是 | `grain_amount` | engine | Clamped [0, 2] when sent. |
| 19 | `grainScale` | number | 1.0 | 否 | — | engine_unused | Persisted and in imagingFingerprint(); no UI control and no native mapping at this pin. |
| 20 | `halationActive` | boolean | true | 是 | `halation_active` | engine |  |
| 21 | `halationStrength` | number | 1.0 | 是 | `halation_amount` | engine | Clamped [0, 4]. |
| 22 | `halationBoostEv` | number | 1.5 | 是 | `halation_boost_ev` | engine | Clamped [0, 8]. |
| 23 | `halationScatter` | number | 0.5 | 是 | `halation_scatter_amount` | engine | Clamped [0, 1]. |
| 24 | `glareActive` | boolean | true | 是 | `glare_active` | engine |  |
| 25 | `glareStrength` | number | 1.0 | 是 | `glare_amount` | engine | Sent as glareStrength*2 clamped [0, 30]. |
| 26 | `dirCouplersActive` | boolean | false | 是 | `dir_couplers_active` | engine | App default false differs from native default true; app always sends its value. |
| 27 | `dirCouplersAmount` | number | 0.5 | 是 | `dir_couplers_amount` | engine | Clamped [0, 4]. |
| 28 | `renderQuality` | string | "full" | 否 | — | metadata | No UI control; not sent to native. |
| 29 | `outputColorSpace` | string | "sRGB" | 否 | `output_color_space` | engine | Native default is 'ProPhoto RGB'; app sends 'sRGB' default. |
| 30 | `filmEdge` | boolean | false | 否 | — | composition | R8.3 output composition, applied after native render in Kotlin; no UI control found. |
| 31 | `dateImprint` | boolean | false | 否 | — | composition | R8.3 output composition. |
| 32 | `dateFormat` | string | "yyyy-MM-dd" | 否 | — | composition | R8.3 output composition. |
| 33 | `borderStyle` | string | "none" | 否 | — | composition | Values: none / white / black / film-grain. |
| 34 | `borderWidthPx` | int | 0 | 否 | — | composition | No UI control. |
| 35 | `frameNumberOverlay` | boolean | false | 否 | — | composition |  |
| 36 | `iso` | int | 400 | 否 | — | metadata | R8.4 exposure metadata. |
| 37 | `shutterSpeed` | string | "1/125" | 否 | — | metadata | R8.4 exposure metadata. |
| 38 | `outputAspectRatio` | string | "stock" | 是 | — | composition | R9.1 crop/aspect (app-side), no native key. |
| 39 | `postPrintToneJson` | string (opaque JSON) | "" | 是 | — | display_tone | R9.2 display-domain tone; excluded from native render and from base recipe digest (SavedExportRef/PreviewProvenance). |

**UI 可達面（摘要）：**

- 直接控制（`DarkroomScreen.kt`）：filmExposureEV :364-367、pushPullStops :371-374、densityCurveGamma :378-381、filmFormat/filmFormatMm :393-395、dirCouplersActive :411-412、dirCouplersAmount :417-420、paperProfileId :448-449、printExposure :464-467、mFilterShift :473-476、yFilterShift :480-483、preflashExposure :487-490、glareActive :494-495、glareStrength :500-503、grainActive :517-518、grainStrength :523-526、halationActive :532-533、halationStrength :538-541、halationBoostEv :545-548、halationScatter :552-555；`MainActivity.kt` legacy darkroom 亦重複其中數項。
- 間接控制：`filmProfileId` ← `selectFilmStock`（DarkroomScreen.kt:885、MainActivity.kt:834、VM:944-951）；`outputAspectRatio` ← `AspectRatioPicker`（FilmBodyCameraScreen.kt:722 → VM:1142）；`postPrintToneJson` ← DarkroomScreen.kt:576 tone panel → VM:1171；`recipeName` ← 儲存配方對話框 DarkroomScreen.kt:244-262（VM:884-885）。
- **UI 不可達（14）：** `recipeId`, `engineType`, `engineVersion`, `grainScale`, `renderQuality`, `outputColorSpace`, `filmEdge`, `dateImprint`, `dateFormat`, `borderStyle`, `borderWidthPx`, `frameNumberOverlay`, `iso`, `shutterSpeed`。其中 `filmEdge`/`dateImprint`/`dateFormat`/`borderStyle`/`borderWidthPx`/`frameNumberOverlay` 仍會被 `OutputComposition.kt:95-99` 與 `BatchDevelopmentCoordinator.kt:428-429` 消費；`grainScale`/`renderQuality` 在現版 pin 沒有 native 對應。

**舊格式 migration（`FilmRecipe.fromJsonString`, FilmRecipe.kt:240-289）：** 舊 `name` 可作為 `recipeName` 的 alias；缺少 `filmProfileId` 等欄位時用預設（kodak_portra_400 的 default）；`schemaVersion` 舊值未強制升級；`outputAspectRatio` 舊配方 fallback `stock`；`postPrintToneJson` 舊配方 fallback `""`。新欄位必須 bump `SCHEMA_VERSION`（現為 6，FilmRecipe.kt:238）並保持向後相容。

## 6. 目錄與素材（同 pin 重數）

- **Film stocks（12）：** `kodak_portra_400`, `kodak_gold_200`, `kodak_ektar_100`, `fujifilm_c200`, `fujifilm_pro_400h`, `kodak_portra_160`, `ilford_hp5_plus_400`, `kodak_tri_x_400`, `kodak_tmax_100`, `kodak_ektachrome_100`, `fujifilm_velvia_100`, `fujifilm_provia_100f`
- **Papers（10）：** `kodak_portra_endura`, `kodak_endura_premier`, `kodak_supra_endura`, `kodak_ultra_endura`, `kodak_ektacolor_edge`, `fujifilm_crystal_archive_typeii`, `ilford_multigrade_iv_rc`, `kodak_2383`, `kodak_2393`, `scan_direct`
- **Bundled profile JSON（34）：** `cinestill_800t`, `fujifilm_c200`, `fujifilm_crystal_archive_typeii`, `fujifilm_neopan_acros_100_ii`, `fujifilm_pro_400h`, `fujifilm_provia_100f`, `fujifilm_velvia_100`, `fujifilm_xtra_400`, `ilford_hp5_plus_400`, `ilford_multigrade_iv_rc`, `kodak_2383`, `kodak_2393`, `kodak_ektachrome_100`, `kodak_ektacolor_edge`, `kodak_ektar_100`, `kodak_endura_premier`, `kodak_gold_200`, `kodak_kodachrome_64`, `kodak_portra_160`, `kodak_portra_400`, `kodak_portra_800`, `kodak_portra_800_push1`, `kodak_portra_800_push2`, `kodak_portra_endura`, `kodak_supra_endura`, `kodak_tmax_100`, `kodak_tri_x_400`, `kodak_ultra_endura`, `kodak_ultramax_400`, `kodak_verita_200d`, `kodak_vision3_200t`, `kodak_vision3_250d`, `kodak_vision3_500t`, `kodak_vision3_50d`
- **不在目錄中的 profile JSON（13）：** `cinestill_800t`, `fujifilm_neopan_acros_100_ii`, `fujifilm_xtra_400`, `kodak_kodachrome_64`, `kodak_portra_800`, `kodak_portra_800_push1`, `kodak_portra_800_push2`, `kodak_ultramax_400`, `kodak_verita_200d`, `kodak_vision3_200t`, `kodak_vision3_250d`, `kodak_vision3_500t`, `kodak_vision3_50d`
- `FilmStock.licence` 全部沿用預設 `"CC BY-SA 4.0 (spektrafilm)"`（0 個 explicit override）。
- 上游 pin（`THIRD_PARTY_NOTICES.md`）：SpektraLab core `445e314e…` GPL-3.0-or-later；SpektraLab-Android `43ac3414…` GPL-3.0-or-later；spektrafilm `3bb2c2d2…` CC BY-SA 4.0（17 個 profile 署名）；darktable-spektrafilm `b15cfe18…` GPL-3.0-or-later（reference）；PhotonCamera `aa9d8a26…` Apache-2.0（reference）。APK 整體 GPL-3.0-or-later。

## 7. LMC per-lens profile schema（`spektrashot.lmc-profile/v0-draft`，文件 + fixture，未實作）

> 這一節只是 schema 與合成 fixture；本 slice 沒有任何程式讀它，也沒有加入任何色矩陣/校準數值。

**範圍規則：**
- One profile is keyed by device model + cameraId + physicalCameraId + sensor mode (resolution/CFA/exposure regime). Never a universal or device-agnostic colour matrix.
- Every field is tri-state: KNOWN (measured value + receipt), UNKNOWN (explicit null + reason), or NOT_APPLICABLE. No silent defaults for calibration values.
- White balance and CCM flags record whether the camera pipeline (Camera2/CameraX/RAW metadata) already applied WB/CCM. If already_applied is true, the app/engine must not apply the same step twice (no double CCM).
- Calibration requires original RAW/DNG frames of a colour chart under a recorded illuminant (and the chart's reference values); without that evidence the profile is UNKNOWN and must not be used.
- A profile is a new asset: adding one requires a FilmRecipe schema bump + backward-compatible reader + licence check (see schema_change_policy).
- No proprietary assets, no commercial film emulation files; profile licence must be recorded (SPDX id or explicit 'proprietary-not-distributed').

**欄位樹：**

| 區塊 | 欄位 |
| --- | --- |
| `schema` | string, exactly 'spektrashot.lmc-profile/v0-draft' |
| `profileId` | string, stable id (e.g. 'x200pro__cam0__physical0__mode_full') |
| `device` | `manufacturer`: string; `model`: string; `soc`: string|UNKNOWN; `androidApiLevel`: int |
| `camera` | `cameraId`: string (Camera2 camera id, e.g. '0'); `physicalCameraId`: string|UNKNOWN (Camera2 physical id for logical multi-camera); `lensFacing`: FRONT|BACK|EXTERNAL|UNKNOWN; `focalLengthMm`: number|UNKNOWN; `apertureF`: number|UNKNOWN; `sensorMode`: {'pixelArrayWidth': 'int|UNKNOWN', 'pixelArrayHeight': 'int|UNKNOWN', 'cfa': 'RGGB|BGGR|GRBG|GBRG|MONO|UNKNOWN', 'pixelPitchUm': 'number|UNKNOWN', 'blackLevel': 'int|UNKNOWN', 'whiteLevel': 'int|UNKNOWN'} |
| `calibration` | `version`: string (semver or date tag); `status`: UNKNOWN|MEASURED|VERIFIED; `measuredAt`: ISO-8601 date|UNKNOWN; `operator`: string|UNKNOWN; `illuminant`: {'type': 'D55|D65|A|TL84|OTHER|UNKNOWN', 'cctK': 'number|UNKNOWN', 'receipt': 'string|UNKNOWN'}; `chart`: {'name': 'string|UNKNOWN', 'serial': 'string|UNKNOWN', 'referenceSource': 'string|UNKNOWN'}; `sourceFrames`: [{'file': 'relative path or opaque id', 'sha256': 'hex', 'exposureEv': 'number', 'iso': 'int'}]; `receipts`: array of strings (measured evidence ids; empty => UNKNOWN) |
| `raw_provenance` | `source`: RAW_DNG|RAW_SENSOR|JPEG|UNKNOWN; `linearization`: {'appliedBy': 'LibRaw|Camera2|CameraX|NONE|UNKNOWN', 'cctfDecoding': 'boolean|UNKNOWN', 'colorSpace': 'ProPhoto RGB|sRGB|UNKNOWN'}; `colorFilterArrangement`: string|UNKNOWN |
| `white_balance` | `already_applied`: boolean|UNKNOWN (true => do not re-apply); `source`: CAMERA_METADATA|CALIBRATION|NONE|UNKNOWN; `gains`: {'r': 'number|UNKNOWN', 'g': 'number|UNKNOWN', 'b': 'number|UNKNOWN'}; `asShotCctK`: number|UNKNOWN |
| `color_matrix` | `already_applied`: boolean|UNKNOWN (true => do not apply again; no double CCM); `source`: CAMERA_METADATA|CALIBRATION|IDENTITY|UNKNOWN; `spaceFrom`: string|UNKNOWN; `spaceTo`: string|UNKNOWN; `matrix3x3`: array[9] of numbers | null (null => not calibrated; do NOT substitute a universal matrix); `appliedAt`: INGRESS_ONLY|NONE|UNKNOWN |
| `noise` | `enabled_default`: false (must be explicitly enabled only after calibration); `needs_calibration`: true; `iso`: int|UNKNOWN; `estimatedNoiseStrength`: number in [0,1]|UNKNOWN; `lumaStrength`: number in [0,1]|UNKNOWN; `chromaStrength`: number in [0,1]|UNKNOWN; `sensorNoiseModel`: {'S': 'number >= 0|UNKNOWN', 'O': 'number >= 0|UNKNOWN'} |
| `licence` | `spdx`: string|UNKNOWN; `source`: string|UNKNOWN; `notes`: string |
| `confidence` | VERIFIED|MEASURED|UNKNOWN |

**Fixture（合成、全部 UNKNOWN、`matrix3x3: null`、`noise.enabled_default: false`）：**

```json
{
  "schema": "spektrashot.lmc-profile/v0-draft",
  "profileId": "example__cam0__physical0__mode_full",
  "status_note": "SYNTHETIC FIXTURE ONLY — placeholders marked UNKNOWN; never applied by any code at this pin.",
  "device": {
    "manufacturer": "UNKNOWN",
    "model": "UNKNOWN",
    "soc": "UNKNOWN",
    "androidApiLevel": 0
  },
  "camera": {
    "cameraId": "0",
    "physicalCameraId": "UNKNOWN",
    "lensFacing": "BACK",
    "focalLengthMm": "UNKNOWN",
    "apertureF": "UNKNOWN",
    "sensorMode": {
      "pixelArrayWidth": 0,
      "pixelArrayHeight": 0,
      "cfa": "UNKNOWN",
      "pixelPitchUm": "UNKNOWN",
      "blackLevel": "UNKNOWN",
      "whiteLevel": "UNKNOWN"
    }
  },
  "calibration": {
    "version": "0.0.0-fixture",
    "status": "UNKNOWN",
    "measuredAt": "UNKNOWN",
    "operator": "UNKNOWN",
    "illuminant": {
      "type": "UNKNOWN",
      "cctK": "UNKNOWN",
      "receipt": "UNKNOWN"
    },
    "chart": {
      "name": "UNKNOWN",
      "serial": "UNKNOWN",
      "referenceSource": "UNKNOWN"
    },
    "sourceFrames": [],
    "receipts": []
  },
  "raw_provenance": {
    "source": "UNKNOWN",
    "linearization": {
      "appliedBy": "UNKNOWN",
      "cctfDecoding": "UNKNOWN",
      "colorSpace": "UNKNOWN"
    },
    "colorFilterArrangement": "UNKNOWN"
  },
  "white_balance": {
    "already_applied": "UNKNOWN",
    "source": "UNKNOWN",
    "gains": {
      "r": "UNKNOWN",
      "g": "UNKNOWN",
      "b": "UNKNOWN"
    },
    "asShotCctK": "UNKNOWN"
  },
  "color_matrix": {
    "already_applied": "UNKNOWN",
    "source": "UNKNOWN",
    "spaceFrom": "UNKNOWN",
    "spaceTo": "UNKNOWN",
    "matrix3x3": null,
    "appliedAt": "UNKNOWN"
  },
  "noise": {
    "enabled_default": false,
    "needs_calibration": true,
    "iso": "UNKNOWN",
    "estimatedNoiseStrength": "UNKNOWN",
    "lumaStrength": "UNKNOWN",
    "chromaStrength": "UNKNOWN",
    "sensorNoiseModel": {
      "S": "UNKNOWN",
      "O": "UNKNOWN"
    }
  },
  "licence": {
    "spdx": "UNKNOWN",
    "source": "UNKNOWN",
    "notes": "fixture"
  },
  "confidence": "UNKNOWN"
}
```

**關鍵約束：** 一個 profile 綁 device + cameraId + physicalCameraId + sensor mode；禁止萬用矩陣；`white_balance.already_applied` / `color_matrix.already_applied` 為 true 時不得二次套用（no double CCM）；校準需原圖（RAW/DNG）+ 色卡 + 記錄 illuminant 的 receipts，缺證據即 UNKNOWN 且不得套用。

## 8. 降噪政策（預設 OFF）

- 預設：**OFF**（不改任何既有預設路徑）。
- 之後若要開：逐 lens profile + ISO opt-in，且只在校準證據存在時；`estimatedNoiseStrength` 限 [0,1]，luma / chroma 分開且有界；先以 fixture 比較細節/噪聲再上真機。
- 感光元件噪聲與物理底片顆粒分離：film grain 留在 native negative development 域（`grain_active`/`grain_amount`），sensor noise 不得烘進 negative 域或重複計算。
- 裝置驗證：**DEVICE_PENDING**（X200 Pro / MIAD01 未接入）。

## 9. Schema 變更與 licence 檢查政策

- 新增 persisted 欄位 → bump `SCHEMA_VERSION`（現 6）+ `fromJsonString` 補向後相容預設。
- 新 profile/asset 需 licence check：SPDX、provenance 記入 `THIRD_PARTY_NOTICES.md` / SBOM；NC/專有素材未經 owner 書面同意不得加入。
- 本 slice 不改 core engine、不改 app 行為、不新增 native key。

## 10. 驗證與限制

- 已驗：`docs/research/R5_UPSTREAM_COVERAGE.json` 可 parse；99 native names 唯一、型別/分層合法；26 個 mapped key 全部存在於 native schema；39 個 recipe JSON key 集合與 `FilmRecipe.toJsonString()` 輸出一致（`order` 1..39 是原始碼 `obj.put(...)` 宣告順序；`org.json.JSONObject` 以 HashMap 序列化，落盤文字 key 順序不穩定）；`R5UpstreamCoverageTest` JVM 測試（見 CI／本地 targeted gradle 收據）。
- 未驗 / DEVICE_PENDING：沒有 X200 Pro / MIAD01、沒有校準原圖、沒有 native binary 執行、沒有上游網路抓取（上游 pin 取自 repo 的 `THIRD_PARTY_NOTICES.md`）。
- 舊觀測 25 films + 2 excluded / 8 papers / 175 / 121 無法由同 pin 重現，已標 UNVERIFIED 並非本矩陣 denominator。
