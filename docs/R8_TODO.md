# R8 TODO — 歷史任務矩陣

目前任務是 [#43 R2](FILM_BODY_R2.md)：先查該版回執；兩機驗收及私有發布仍需獨立證據。

最後更新：2026-11-04（R8 M0–M5 全數合併 main，CI GREEN）

狀態定義：
- `CI_GREEN` — 已 commit / push / PR / CI SUCCESS / merge 進 main，且有對應程式碼與測試
- `DEVICE_PENDING` — 需 X200 Pro 實機
- `NOT_STARTED` — 明確未做（下一版 Backlog）
- `BLOCKED` — 有明確外部阻塞原因

> **本檔已是 R8 結案視圖。** 每個里程碑的「使用者能走到」路徑見
> `docs/PRODUCT_SPEC.md` §2；驗證證據見 `docs/R8_FINAL_REPORT.md`。
> 一般環境（`danger-full-access` / CI）可完整執行
> `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon`，
> 不再需要以 `scripts/kotlin_check.py` 代替建置。

---

## R8.0 / M0 — 審查與 P0 修正 — CI_GREEN

| ID | 任務 | 狀態 | 驗證 |
| --- | --- | --- | --- |
| T-0.1 | MediaStore 假成功 | CI_GREEN | `saveFileToMediaStore()` 型別 + CI |
| T-0.2 | README / 授權修正 | CI_GREEN | `README.md`、`THIRD_PARTY_NOTICES.md` 人工核對 |
| T-0.3 | Reprint 失效接 Native `out_json` | CI_GREEN | Native setParamsWithInvalidation |
| T-0.4 | Source cache 位元組預算 | CI_GREEN | `trimSourceCache()` |
| T-0.5 | Recipe 改名同步 | CI_GREEN | `RecipeRepository.rename()` |
| T-0.6 | 匯出像素預算 | CI_GREEN | `decodeForExport` |
| T-0.7 | KAPT 崩潰根因（Room 2.6.1→2.8.5）+ 39 編譯錯誤 + 3 lint | CI_GREEN | PR #2 run 41793417114 |
| T-0.8 | 完整審查報告 14 findings | CI_GREEN | `docs/R8_REVIEW_FINDINGS.md` |
| T-0.9 | 跨電腦文件收束 | CI_GREEN | `docs/START_HERE.md` 等（見文件地圖） |
| T-0.10 | 推送 GitHub + main CI | CI_GREEN | main push 41794899104 SUCCESS |

---

## R8.1 — Film Roll — CI_GREEN

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-1.1 | Room schema v2（film_rolls / photos / roll_frames / recipe_snapshots / contact_sheets） | CI_GREEN |
| T-1.2 | DAO（含原子 reserveNextFrame、commitDevelopedFrame withTransaction） | CI_GREEN |
| T-1.3 | DB 單例 + MIGRATION_1_2 + FK 索引 | CI_GREEN |
| T-1.4 | Repository + UseCase（captureWithoutDevelopment） | CI_GREEN |
| T-1.5 | 135 / 120 定量預設與生命週期狀態機 | CI_GREEN |
| T-1.6 | Roll 列表 / 建立 / 改名 / 詳情 / Frame 畫廊 / 封面 / 空狀態 | CI_GREEN |
| T-1.7 | 拍攝後加入 Frame（不逐張顯影） | CI_GREEN |
| T-1.8 | 原圖持久化（CaptureAssetPolicy，不依賴 cacheDir） | CI_GREEN |

**接受標準已達成**：建立 Roll → 指定 Film Stock → 拍攝 → 回到 Roll 看到 Frame → 整卷可瀏覽。

---

## R8.2 — Contact Sheet + 批次顯影 — CI_GREEN

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-2.1 | 縮圖合成器（格線、標題、缺格、Frame 號、兩段式解碼） | CI_GREEN |
| T-2.2 | 匯出流程（對齊 Frame 順序、content:// 落地） | CI_GREEN |
| T-2.3 | 不同張數 / 缺失照片 / 不同比例 / 手機與平板 | CI_GREEN |
| T-2.4 | Contact Sheet 畫面與導航 | CI_GREEN |
| T-2.5 | 不重跑光譜顯影（只做排版） | CI_GREEN |
| T-2.6 | WorkManager 整卷批次顯影（KEEP、逐格 renderExportAwait、原子提交） | CI_GREEN |
| T-2.7 | FAST 誠實降級 + PARTIALLY_DEVELOPED / ERROR 狀態 | CI_GREEN |
| T-2.8 | DevelopmentActionBar（使用者觸發、進度、取消、品質提示） | CI_GREEN |
| T-2.9 | RenderCoordinator.shutdown() + worker try/finally | CI_GREEN |

---

## R8.3 — Film Format / Film Edge / Date Imprint — CI_GREEN（設定 UI 部分）

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-3.1 | `FilmRecipe` schema v3 欄位 | CI_GREEN |
| T-3.2 | 非破壞式 `OutputComposition` 合成器 | CI_GREEN |
| T-3.3 | 接進匯出路徑（composeFileInPlace / BatchDev developFrame） | CI_GREEN |
| T-3.4 | Half Frame / 35mm / 645 / 6x6 / 6x7 裁切比例 | CI_GREEN |
| T-3.5 | 完整設定 UI（進階版型編輯器） | NOT_STARTED（下版） |

**設計約束已遵守**：片邊與日期不放進 Vulkan 光譜核心（見 `ADR/ADR-001`）。

---

## R8.4 — RAW / DNG — CI_GREEN（實機 DEVICE_PENDING）

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-4.1 | 能力偵測（RAW_SENSOR / 尺寸 / RAW+JPEG） | CI_GREEN |
| T-4.2 | Camera2 RAW_SENSOR → DngCreator（含 CaptureResult） | CI_GREEN |
| T-4.3 | byte-order-aware DNG 標頭驗證與管線階段分類 | CI_GREEN |
| T-4.4 | CameraManager.captureRawDng 完整接線（unbind/rebind 不黑畫面） | CI_GREEN |
| T-4.5 | QualityModeChip 品質模式 UI | CI_GREEN |
| T-4.6 | 實機 RAW 能力探測 / DNG 色彩 / RAW+JPEG 同步擷取 | DEVICE_PENDING |
| T-4.7 | 線性 Sensor RAW → 自訂 ISP 接 SpektraLab | DEVICE_PENDING / NOT_STARTED |

**硬性規則已遵守**：`DngCaptureSession` 寫檔前硬檢查 `image.format == RAW_SENSOR`，
不支援時誠實退回 JPEG(max) + downgradeReason，`DEVICE_PENDING` 不冒充 DNG。

---

## R8.5 — Adaptive UI / CameraSkins / Multi-Lens — CI_GREEN

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-5.1 | Tablet 並排暗房（600dp、60/40） | CI_GREEN |
| T-5.2 | Landscape / Foldable / 字級縮放 | CI_GREEN |
| T-5.3 | Film Roll 響應式版型 | CI_GREEN |
| T-5.4 | 4 個原創 Skin（Material 3 / SLR / 旁軸 / 拍立得）共用同一引擎 | CI_GREEN |
| T-5.5 | Multi-Lens 掃描 / ZoomStopRow / CameraCatalog 誠實性修復 | CI_GREEN |

**約束已遵守**：Skin 只負責呈現，不複製第二套相機或光譜引擎；未引入 Three.js。

---

## R8.6 — Native Performance / 整合

| ID | 任務 | 狀態 | 備註 |
| --- | --- | --- | --- |
| T-6.1 | Session 範圍 result 路由、匯出記憶體策略、cache trim | CI_GREEN | |
| T-6.2 | BatchDev 資源釋放 / 原子提交 | CI_GREEN | |
| T-6.3 | 診斷 JSON 匯出（改 org.json） | NOT_STARTED | R8-F14，DeviceBenchmark 未接進路徑 |
| T-6.4 | Vulkan buffer 重用量測 | DEVICE_PENDING | |
| T-6.5 | JNI 全域 result slot 並行硬化 | UNRESOLVED（刻意） | R8-F10，單 executor 序列化已安全 |
| T-6.6 | 實測效能數字 | DEVICE_PENDING | 不得捏造 |

---

## 測試

| ID | 任務 | 狀態 |
| --- | --- | --- |
| T-7.1 | JVM：`RawInputModule` 標頭驗證（II/MM） | CI_GREEN（9 tests） |
| T-7.2 | JVM：CaptureAssetPolicy / CaptureQualityPolicy / DevelopmentStatusPolicy / CameraCatalog / AdaptiveLayoutPolicy / CameraSkinCatalog | CI_GREEN |
| T-7.3 | JVM 總計 | CI_GREEN（74 tests / 0 failures / 0 errors） |
| T-7.4 | Instrumentation：拍攝 → 存檔 → MediaStore | NOT_STARTED |
| T-7.5 | Instrumentation：Roll → Frame → 批次顯影 | NOT_STARTED |
| T-7.6 | OutputComposition / ContactSheetCompositor 純 Bitmap 測試 | NOT_STARTED（需 Robolectric） |

---

## 推送與 CI（現在的做法）

一般環境直接用 `git`：

```sh
git add <files>
git commit -m "..."
git push origin feat/r8-batch-development
# 開 PR（bare feature push 不觸發 CI）→ CI GREEN → merge main
```

受限沙箱才使用 `bash scripts/ghx.sh push`（GitHub Git Data / Contents API）。
**注意**：`.github/workflows/ci.yml` 只在 `push:[main]` / `pull_request:[main]` 觸發；
OAuth token 缺 `workflow` scope 時不能經 API 改 workflow，改用 GitHub 網頁 UI。

合併後驗證：`git ls-remote origin main` 與「main tree == PR tree」為權威證據。

---

## 下一個動作的起點

1. **DEVICE_PENDING**（最高價值）：X200 Pro 實機跑 R8.2 整卷流程、RAW/DNG、多鏡頭、Adaptive。
2. **Instrumentation / E2E**：補 T-7.4 / T-7.5，讓實機行為有自動化證據。
3. **線性 RAW ISP**：T-4.7，需先確認 HAL 行為，不冒充。
4. 詳 `docs/ROADMAP.md`「下一版 Backlog」與 `.agent-state/RUN_STATE.json` 的 `nextExactAction`。
