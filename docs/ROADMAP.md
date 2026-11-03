# Roadmap — SpektraShot Android

最後更新：R8 開發中（R8.0 審查與 P0 修正完成）

狀態標記：`CODE_DONE` / `BUILD_PENDING` / `DEVICE_PENDING` / `NOT_STARTED` / `BLOCKED`

---

## R7 Functional Alpha — 已交付

- [x] R7.1 FilmRecipe ↔ Native 參數映射（Film Exposure / Push-Pull、Film Format、
      Grain、Halation、DIR、M/Y、Preflash）
- [x] R7.2 光譜顯影暗房：PaperCatalogue、Print 參數、Direct Scan
- [x] R7.3 Native Session 重用、`spk_reprint` JNI、Reprint 不重跑 Full Render
- [x] R7.4 FILM / PRINT / DETAIL 三頁控制、Before/After、Render route 徽章
- [x] R7.5 Recipe 持久化（schemaVersion 2）、DeviceCapabilityProfile /
      RenderBackendPolicy、SPECTRAL_FULL 4:4:4 JPEG + ICC/EXIF + MediaStore
- [ ] R7 APK 實機 smoke test — `DEVICE_PENDING`

交付物：
- main `8f36a4a30d3dd2dd413885f942d53f5ad728e9d2`
- APK commit `cea60d2`
- APK SHA-256 `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358`
- CI run [41556719918](https://github.com/juhjuhx/spektrashot-android/actions/runs/41556719918) SUCCESS

---

## R8 — 進行中

### R8.0 審查與 P0 修正 — CODE_DONE

- [x] 獨立審查，14 條 finding（P0 2 / P1 7 / P2 5）
- [x] MediaStore 假成功修正
- [x] README / 授權修正（GPL-3.0-or-later + CC BY-SA 4.0）
- [x] Reprint 失效資訊接 Native `spk_set_params` out_json
- [x] Source cache 位元組預算
- [x] Recipe 改名同步內部名稱
- [x] 匯出像素預算
- [x] 建置接線（kapt / composeOptions）— `BUILD_PENDING`
- [ ] 完整的 `assembleDebug` — `BLOCKED`（本環境 `CreatePipe error=5`）

### R8.1 Film Roll — 資料層 CODE_DONE，UI NOT_STARTED

- [x] Room schema v2、DAO、DB 單例、Migration、FK 索引
- [x] Repository（roll / photo / frame / snapshot）
- [ ] Roll 列表、建立、改名、詳情、Frame 畫廊、封面、空狀態
- [ ] 拍攝後自動加入 Frame

### R8.2 Contact Sheet — 合成器 CODE_DONE，UI NOT_STARTED

- [x] 縮圖合成器（格線、標題、缺格、Frame 號、兩段式解碼）
- [x] 匯出流程（Frame 對齊、`content://` 落地）
- [ ] Contact Sheet 畫面與平板版型

### R8.3 Film Format / Edge / Date Imprint — 核心 CODE_DONE，接線 NOT_STARTED

- [x] `FilmRecipe` schema v3 欄位
- [x] `OutputComposition` 非破壞式合成
- [ ] 接進匯出路徑
- [ ] 設定 UI

### R8.4 RAW / DNG — CODE_DONE，實機 DEVICE_PENDING

- [x] 能力偵測
- [x] Camera2 RAW_SENSOR → DngCreator（含 CaptureResult）
- [x] DNG 標頭驗證與管線分類
- [ ] 實機 RAW 能力探測
- [ ] RAW 線性輸入接 SpektraLab
- [ ] RAW+JPEG UI

### R8.5 Adaptive UI / CameraSkins — NOT_STARTED

- [ ] Tablet 並排暗房
- [ ] Landscape / Foldable / 字體縮放
- [ ] Film Roll 響應式格線
- [ ] 三個原創 Skin（SLR / 旁軸 / 拍立得）

### R8.6 Native Performance — PARTIAL

- [x] Session 範圍 result 路由
- [x] 匯出記憶體策略
- [x] Source cache trim
- [ ] 診斷 JSON 匯出（org.json）
- [ ] Vulkan buffer 重用量測 — `DEVICE_PENDING`
- [ ] 實測效能 — `DEVICE_PENDING`
- [ ] JNI 全域 result slot 並行硬化（刻意延後，見 R8-F10）

---

## R9 及以後（構想，未承諾）

- 局部遮罩 / dodge & burn（進階暗房）
- 配方分享與匯入（本地檔案，非雲端）
- 多卷批次沖印佇列
- 底片掃描模式（把實體負片數位化後再顯影）

---

## 已知技術債

| 項目 | 影響 | 處置 |
| --- | --- | --- |
| `grainScale` 無 Native 對應 | UI 不提供該滑桿 | 等 Native 支援再開放 |
| JNI 全域 result slot | 平行渲染會互相覆蓋 | 由單一 `renderExecutor` 序列化；改 ABI 延後 |
| `RecipeRepository` 用 SharedPreferences | 配方多時效能下降 | 逐步遷移到 Room |
| `DeviceBenchmark` 依賴 gson | R7 無此依賴 | 改用 `org.json`（R8-F14） |
