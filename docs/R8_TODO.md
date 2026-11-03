# R8 TODO — 可直接執行的任務矩陣

狀態定義：
- `CODE_DONE` — 程式已寫入並通過型別檢查，但未建置、未在裝置上跑過
- `BUILD_PENDING` — 需要一次真正的 Gradle 建置才能確認
- `DEVICE_PENDING` — 需要 X200 Pro 實機
- `NOT_STARTED`
- `BLOCKED` — 有明確外部阻塞原因

> 本環境 `./gradlew` 無法執行（沙箱 `CreatePipe error=5`，見 `docs/BUILDING.md` §7）。
> 因此所有 `CODE_DONE` 都以 `scripts/kotlin_check.py` 的型別檢查作為當輪 gate，
> 真正的 `assembleDebug` 需要在一般機器或 CI 上完成。

---

## R8.0 — 審查與 P0 修正

| ID | 任務 | 狀態 | 檔案 | 驗證 |
| --- | --- | --- | --- | --- |
| T-0.1 | MediaStore 假成功 | CODE_DONE | `ui/SpektraShotViewModel.kt` | 型別檢查 |
| T-0.2 | README / 授權修正 | CODE_DONE | `README.md`, `THIRD_PARTY_NOTICES.md` | 人工核對 |
| T-0.3 | Reprint 失效接 Native | CODE_DONE | `cpp/.../spektralab_jni.cpp`, `render/SpectralSession.kt`, `render/RenderCoordinator.kt` | 型別檢查 + DEVICE_PENDING |
| T-0.4 | Source cache 位元組預算 | CODE_DONE | `render/RenderCoordinator.kt` | 型別檢查 |
| T-0.5 | Recipe 改名同步 | CODE_DONE | `model/RecipeRepository.kt` | 型別檢查 |
| T-0.6 | 匯出像素預算 | CODE_DONE | `render/RenderCoordinator.kt` | 型別檢查 + DEVICE_PENDING |
| T-0.7 | kapt / composeOptions 建置接線 | BUILD_PENDING | `app/build.gradle.kts`, `gradle/libs.versions.toml` | **需要 CI** |
| T-0.8 | 完整審查報告 | CODE_DONE | `docs/R8_REVIEW_FINDINGS.md` | 人工核對 |
| T-0.9 | 跨電腦文件收束 | CODE_DONE | `docs/*`, `AGENTS.md`, `.agent-state/RUN_STATE.json` | 人工核對 |
| T-0.10 | 推送 GitHub | BLOCKED | — | 見下方「推送」 |

---

## R8.1 — Film Roll

已完成（資料層）：

| ID | 任務 | 狀態 | 檔案 |
| --- | --- | --- | --- |
| T-1.1 | Room schema v2（`film_rolls` / `photos` / `roll_frames` / `recipe_snapshots` / `contact_sheets`） | CODE_DONE | `library/FilmRollEntity.kt` |
| T-1.2 | DAO | CODE_DONE | `library/FilmRollDao.kt` |
| T-1.3 | DB 單例 + MIGRATION_1_2 + FK 索引 | CODE_DONE | `library/FilmRollDatabase.kt` |
| T-1.4 | Repository（含 coroutine 包裝） | CODE_DONE | `library/FilmRollRepository.kt` |
| T-1.5 | 配方快照與 Frame 關聯 | CODE_DONE | `library/FilmRollRepository.kt` |

**尚未完成（下一個動作的起點）：**

| ID | 任務 | 狀態 | 備註 |
| --- | --- | --- | --- |
| T-1.6 | Roll 列表畫面 | NOT_STARTED | 需接入 Home 導航 |
| T-1.7 | 建立 / 改名 Roll 對話框 | NOT_STARTED | Repository 已就緒 |
| T-1.8 | Roll 詳情與 Frame 畫廊 | NOT_STARTED | 用 Coil 讀縮圖 |
| T-1.9 | 拍攝完成後自動加入 Frame | NOT_STARTED | 接 `processCapturedFile` |
| T-1.10 | Roll 封面 | NOT_STARTED | 第一張成片 |
| T-1.11 | 空狀態 | NOT_STARTED | |

**接受標準**：建立 Roll → 指定 Film Stock → 拍攝 → 回到 Roll 看到 Frame → 整卷可瀏覽。

---

## R8.2 — Contact Sheet

| ID | 任務 | 狀態 | 檔案 |
| --- | --- | --- | --- |
| T-2.1 | 縮圖合成器（格線、標題列、缺格、Frame 號、兩段式解碼） | CODE_DONE | `library/ContactSheetCompositor.kt` |
| T-2.2 | 匯出流程（對齊 Roll 的 Frame 順序、`content://` 落地） | CODE_DONE | `library/ContactSheetRepository.kt` |
| T-2.3 | 不同張數 / 缺失照片 / 不同比例 | CODE_DONE | `ContactSheetConfig.columns/rows` |
| T-2.4 | 手機與平板版型 | NOT_STARTED | 依賴 T-5.x |
| T-2.5 | Contact Sheet 畫面 | NOT_STARTED | 需接入導航 |
| T-2.6 | 不重跑光譜顯影（只做排版） | CODE_DONE | 設計上已分離 |

**接受標準**：從 Roll 產生一張含底片名、卷名、日期、Frame 號的 JPEG，缺格有明確標示。

---

## R8.3 — Film Format / Film Edge / Date Imprint

| ID | 任務 | 狀態 | 檔案 |
| --- | --- | --- | --- |
| T-3.1 | `FilmRecipe` 新增邊框 / 片邊 / 日期 / Frame 號欄位，schema v3 | CODE_DONE | `model/FilmRecipe.kt` |
| T-3.2 | 非破壞式輸出合成器 | CODE_DONE | `finish/OutputComposition.kt` |
| T-3.3 | 接進匯出路徑 | NOT_STARTED | `RenderCoordinator.renderExport` |
| T-3.4 | Half Frame / 645 / 6x6 / 6x7 裁切比例 | CODE_DONE | `OutputComposition.presetForRecipe` |
| T-3.5 | 設定 UI | NOT_STARTED | |

**設計約束**：片邊與日期**不得**放進 Vulkan 光譜核心。
理由：它們不是光學現象；放進去會讓每次改邊框都觸發全光譜重算，
且邊框會參與 halo/grain 計算並汙染 reprint 指紋。

---

## R8.4 — RAW / DNG

| ID | 任務 | 狀態 | 檔案 |
| --- | --- | --- | --- |
| T-4.1 | 能力偵測（RAW_SENSOR / 尺寸 / RAW+JPEG） | CODE_DONE | `camera/RawCaptureCapabilities.kt` |
| T-4.2 | Camera2 RAW_SENSOR → DngCreator（含 CaptureResult） | CODE_DONE | `camera/DngCaptureSession.kt` |
| T-4.3 | DNG 標頭驗證與管線階段分類 | CODE_DONE | `camera/RawInputModule.kt` |
| T-4.4 | 實機能力探測 | DEVICE_PENDING | |
| T-4.5 | RAW 經 SpektraLab 的線性輸入 | NOT_STARTED | 需實機確認 HAL 行為 |
| T-4.6 | RAW+JPEG 模式 UI | NOT_STARTED | |

**硬性規則**：不得把 JPEG 重新包裝成 RAW。`DngCaptureSession` 會在寫檔前
硬檢查 `image.format == ImageFormat.RAW_SENSOR`，不符即 `Failure`。

---

## R8.5 — Adaptive UI / CameraSkins

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-5.1 | Tablet 並排暗房 | NOT_STARTED |
| T-5.2 | Landscape 版型 | NOT_STARTED |
| T-5.3 | Foldable | NOT_STARTED |
| T-5.4 | 字體縮放極端值 | NOT_STARTED |
| T-5.5 | Film Roll Grid（響應式欄數） | NOT_STARTED |
| T-5.6 | 原創機械 SLR skin | NOT_STARTED |
| T-5.7 | 原創旁軸 skin | NOT_STARTED |
| T-5.8 | 原創拍立得 skin | NOT_STARTED |
| T-5.9 | 現代 Material 3 skin（預設） | 部分存在 |

**約束**：Skin 只負責操作與呈現，不得複製第二套相機或光譜引擎。

---

## R8.6 — Native Performance / 整合

| ID | 任務 | 狀態 | 備註 |
| --- | --- | --- | --- |
| T-6.1 | Session 範圍的 render result 路由 | CODE_DONE | |
| T-6.2 | 診斷 JSON 匯出（改用 org.json） | NOT_STARTED | R8-F14 |
| T-6.3 | Vulkan buffer 重用量測 | DEVICE_PENDING | |
| T-6.4 | 大圖記憶體策略 | CODE_DONE | `decodeForExport` |
| T-6.5 | JNI 全域 result slot 並行硬化 | UNRESOLVED（刻意） | R8-F10 |
| T-6.6 | 實測效能數字 | DEVICE_PENDING | 不得捏造 |

---

## 測試

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-7.1 | JVM：`RawInputModule` 標頭驗證 | NOT_STARTED |
| T-7.2 | JVM：`OutputComposition` 比例與邊框 | NOT_STARTED（需 Robolectric） |
| T-7.3 | JVM：`ContactSheetCompositor` 缺格 | NOT_STARTED（需 Robolectric） |
| T-7.4 | Instrumentation：拍攝 → 存檔 → MediaStore | NOT_STARTED |
| T-7.5 | Instrumentation：Roll 建立 → Frame 加入 | NOT_STARTED |

---

## 推送

本環境 `git` 子行程與 `curl` 全被封鎖。使用：

```sh
bash scripts/ghx.sh auth     # 一次性，token 存 /d/666/.spektrashot/gh_token
bash scripts/ghx.sh status
bash scripts/ghx.sh push
```

推送後用 `python scripts/ghx_tree_diff.py <old> <new>` 核對差異，
確認沒有誤刪既有檔案。
