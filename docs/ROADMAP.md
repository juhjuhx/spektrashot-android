# Roadmap — SpektraShot Android

最後更新：2026-11-04（R8 M0–M5 全部合併 main，CI GREEN）

狀態標記：`CODE_DONE` / `CI_GREEN` / `DEVICE_PENDING` / `NOT_STARTED` / `BLOCKED`

> **權威狀態以 `.agent-state/RUN_STATE.json` 與 `docs/R8_FINAL_REPORT.md` 為準。**
> 本頁是版本歷程與下一版 Backlog，不是即時執行看板。

---

## R7 Functional Alpha — 已交付（基線）

- [x] R7.1 FilmRecipe ↔ Native 參數映射（Film Exposure / Push-Pull、Film Format、Grain、Halation、DIR、M/Y、Preflash）
- [x] R7.2 光譜顯影暗房：PaperCatalogue、Print 參數、Direct Scan
- [x] R7.3 Native Session 重用、`spk_reprint` JNI、Reprint 不重跑 Full Render
- [x] R7.4 FILM / PRINT / DETAIL 三頁控制、Before/After、Render route 徽章
- [x] R7.5 Recipe 持久化、DeviceCapabilityProfile / RenderBackendPolicy、SPECTRAL_FULL 4:4:4 JPEG + ICC/EXIF + MediaStore

交付物：
- main `8f36a4a30d3dd2dd413885f942d53f5ad728e9d2`
- APK commit `cea60d2`，APK SHA-256 `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358`
- CI run [41556719918](https://github.com/juhjuhx/spektrashot-android/actions/runs/41556719918) SUCCESS

---

## R8 — 全工程交付（2026-11-04）

每個里程碑皆為：獨立分支 commit → PR → CI 12/12 GREEN → merge 進 main → main push CI GREEN。
main 最終 HEAD `09ef5d92f00185bdf0317ec5c16e739ad9f6b06d`（PR #6 merge commit）。

### R8.0 / M0 — 審查、P0 修正、CI 恢復 — CI_GREEN

- [x] 獨立完整審查，14 條 finding（P0 2 / P1 7 / P2 5）→ `docs/R8_REVIEW_FINDINGS.md`
- [x] P0-A MediaStore 假成功修正（寫入成功後才發布，失敗清理未完成 entry）
- [x] P0-B README / 授權修正（GPL-3.0-or-later + CC BY-SA 4.0 分層說明）
- [x] P1 全數修正（Reprint 失效接 Native out_json、Source cache 位元組預算、Recipe 改名同步、匯出像素預算、DngCreator CaptureResult 等）
- [x] **KAPT 崩潰根因修復**：Room 2.6.1 → 2.8.5（Kotlin 2.3.0 metadata 2.3.0 不相容），並修復 KAPT 崩潰掩蓋的 39 個 compileDebugKotlin 錯誤 + 3 個 lint error
- [x] CI 恢復：PR #2 run 41793417114 SUCCESS + main push 41794899104 SUCCESS
- [x] 跨電腦文件收束（AGENTS.md / START_HERE / PRODUCT_SPEC / ARCHITECTURE / ROADMAP / R8_TODO / HANDOFF / ADR×6 / RUN_STATE）

### R8.1 / M2 — Film Roll（資料層 + UI）— CI_GREEN

- [x] Room schema v2、DAO、DB 單例、MIGRATION_1_2、FK 索引
- [x] 135 / 120 定量底片卷預設（135=36/24、half=72/48；120 6x4.5/6x6/6x7/6x9）
- [x] 完整生命週期 NEW→…→DEVELOPED/PARTIALLY_DEVELOPED/ERROR→ARCHIVED
- [x] Roll List / Create / Rename / Select / Detail / Frame Gallery / Cover / Empty State
- [x] 整卷拍攝（不逐張顯影）+ 使用者手動收卷
- [x] 原始檔持久化（不依賴 cacheDir）

### R8.2 / M1 — 批次光譜顯影 + Contact Sheet — CI_GREEN

- [x] WorkManager 唯一工作（KEEP）、逐格 renderExportAwait、原子 Room 提交、FAST 誠實降級標記、資源釋放、重試／部分完成
- [x] DevelopmentActionBar（收卷 → 整卷顯影 → 進度／取消 → 品質提示），process death 後重新掛進度
- [x] Contact Sheet 縮圖網格、幀號／底片名／卷名／日期、JPEG/PNG 匯出、不重跑完整顯影
- [x] 74 JVM tests（含 DevelopmentStatusPolicy / CaptureAssetPolicy / RawInputModule / CaptureQualityPolicy / CameraCatalog / AdaptiveLayoutPolicy / CameraSkinCatalog 真相表）

### R8.3 — Film Format / Film Edge / Date Imprint — CODE_DONE（已接進匯出路徑）

- [x] `FilmRecipe` schema v3 欄位 + `OutputComposition` 非破壞式合成
- [x] `composeFileInPlace` 接進 save 路徑；BatchDev developFrame 後疊加
- [x] Half Frame / 35mm / 645 / 6x6 / 6x7 裁切比例

### R8.4 / M4 — RAW / DNG — CI_GREEN（實機 DEVICE_PENDING）

- [x] Camera2 RAW_SENSOR 能力閘門、DngCreator（含 CaptureResult）寫真 DNG
- [x] byte-order-aware DNG 標頭驗證與管線階段分類
- [x] CameraManager.captureRawDng() 完整接線（unbind/rebind 不黑畫面）、QualityModeChip
- [x] 線性 RAW 誠實註記 `DEVICE_PENDING`（目前平台 sRGB 解碼，不冒充線性 RAW）
- [ ] 實機 RAW 能力探測 / DNG 色彩 / RAW+JPEG 同步擷取 — `DEVICE_PENDING`

### R8.5 / M3 + M5 — 多鏡頭 + Adaptive UI + CameraSkins — CI_GREEN

- [x] Multi-Lens：Camera2 實體鏡頭掃描、等效焦距、ZoomStopRow 真實鏡頭切換、CameraCatalog 誠實性修復
- [x] Tablet 並排暗房（600dp、60/40）、Landscape / Foldable / 字級縮放
- [x] 4 個原創 CameraSkin（Material 3 / 機械 SLR / 經典旁軸 / 拍立得）共用同一引擎

### R8.6 — Native Performance / 整合 — PARTIAL

- [x] Session 範圍 result 路由、匯出記憶體策略、Source cache trim
- [x] BatchDev RenderCoordinator.shutdown() 資源釋放
- [ ] 診斷 JSON 匯出（改 org.json）— NOT_STARTED（R8-F14，DeviceBenchmark 未接進路徑）
- [ ] Vulkan buffer 重用量測 / 實測效能 — `DEVICE_PENDING`（不得捏造）
- [ ] JNI 全域 result slot 並行硬化 — 刻意延後（單 renderExecutor 序列化已安全，見 R8-F10）

---

## 最終交付（2026-11-04）

- **main HEAD**：`09ef5d92f00185bdf0317ec5c16e739ad9f6b06d`
- **CI**：PR #6 run [41830724114](https://github.com/juhjuhx/spektrashot-android/actions/runs/41830724114) SUCCESS
- **JVM tests**：74 / 0 failures / 0 errors；Lint 0 errors；Native CMake arm64-v8a + assembleDebug OK
- **APK**：詳 `docs/R8_FINAL_REPORT.md`（本機與 Runner 兩種 SHA，絕不混同）
- **詳細 MISSION 狀態**：`docs/R8_FINAL_REPORT.md`

---

## 下一版 Backlog（R9，未承諾）

- X200 Pro 實機驗收：Vulkan 首幀／預熱／Reprint／Full Export／RAW／多鏡頭綁定（`DEVICE_PENDING`）
- Android Instrumentation / E2E Test（拍攝→存檔→MediaStore、Roll→Frame→批次顯影）
- 線性 Sensor RAW → 自訂 ISP 接 SpektraLab（需實機 HAL 行為）
- RAW+JPEG 同步擷取（需 HAL 支援）
- 50MP 以上來源的 Native Stream/Tiling 分塊輸出
- `grainScale` Native 對應完成後開放 UI 滑桿
- `DeviceBenchmark` 去 gson、改 org.json + 診斷 JSON 匯出
- 局部遮罩 / dodge & burn、配方本地匯入、多卷批次佇列、實體負片掃描模式

---

## 已知技術債

| 項目 | 影響 | 處置 |
| --- | --- | --- |
| `grainScale` 無 Native 對應 | UI 不提供該滑桿 | 等 Native 支援再開放 |
| JNI 全域 result slot | 平行渲染會互相覆蓋 | 由單一 `renderExecutor` 序列化；改 ABI 延後（R8-F10） |
| `RecipeRepository` 用 SharedPreferences | 配方多時效能下降 | 逐步遷移到 Room（相容層已保留） |
| `DeviceBenchmark` 依賴 gson | R7 無此依賴 | 改用 `org.json`（R8-F14，未接進路徑故不阻塞） |
| `ksp = "2.3.0-1.0.29"` / ksp alias 未使用 | 版本號不存在 | build.gradle.kts 未引用、Gradle 不解析；下次清潔移除，不為此觸發 CI |
| ci.yml 缺 --stacktrace/--info | 失敗時看不到 Caused by | token 缺 workflow scope，需用戶網頁 UI 編輯或補授 PAT（不阻塞，CI 已綠） |
