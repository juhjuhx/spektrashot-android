# R9.5 — PR #21 最終資料一致性修復（T-01 / T-02）

> MISSION=SPEKTRASHOT_R95_PR21_INTEGRATION_CORRECTION
> 基線：PR #21 HEAD `2ccfcf059db13e469e09b9bf4d3a0a17bda2916b`
> （ChatGPT 第三次審查 REQUEST_CHANGES，確認 B-01..B-05 有進展、
> Room Schema / Emulator Migration / Pending Capture 架構應保留）。
> 本輪**只**修兩個新發現的資料一致性問題，不擴大範圍。

## T-01 完整凍結快門配方（F-21-06）— FIXED

### 缺陷
`MainActivity` 已在 shutter onClick 建立 Capture Context，但 Context 只有
`recipeSignature`（識別字串）；`SpektraShotViewModel.captureWithFilmRollMode`
仍在 CameraX `onSuccess` **之後**讀 `val recipe = currentRecipe`，且
`FilmRollRepository.addPhotoToRoll` 用 live `FilmRecipe.toJsonString()` 產生
Photo / Frame / RecipeSnapshot 三處的 JSON。使用者在快門到回呼間切換配方或
修改色調/曲線參數，該次曝光會寫入**新**配方。

### 修復
- `CaptureContextPolicy.Context` 新增 `recipeSnapshotJson: String`：
  `beginShutterCapture()` 在 shutter onClick 當下呼叫
  `currentRecipe.toJsonString()` 產生**不可變 JSON 字串**（不是淺層 copy()，
  後續 UI 改 live recipe / 集合 / 控制點都不會改到 String）。
- 同一份 Context 攜帶：mode / rollId / photoId / recipeSignature /
  **完整 recipeSnapshotJson** / cameraId / lensId / capturedAtMs。
- `processCapturedFile`（SingleShot 顯影）與 `captureWithFilmRollMode`
  改用 `FilmRecipe.fromJsonString(frozen.recipeSnapshotJson)`，**不再讀 live
  currentRecipe**。
- `FilmRollUseCase.captureWithoutDevelopment` 新增 `frozenRecipeJson`；
  `FilmRollRepository.addPhotoToRoll` 新增同名參數，**優先**以凍結 JSON
  寫入 Photo.recipeSnapshotJson / Frame.recipeSnapshotJson /
  RecipeSnapshotEntity.recipeJson，recipeId 也由凍結 JSON 解析
  （`JSONObject.optString`），不再從 live 物件重新序列化。
- 非快門路徑（相簿匯入 `recordPhoto`）不傳 `frozenRecipeJson`，維持既有行為。

### 測試（生產呼叫鏈狀態傳遞，非只測 freeze 回傳值）
`ShutterRecipeFreezeChainTest`（7 tests）以 `ShutterCaptureChain` 模擬
`shutter onClick → [CameraX 延遲回呼，期間 UI 改配方] → onSuccess(frozen)
→ Frame Commit`：
1. 快門配方 A → 回呼前切 B → DB 仍寫 A。
2. 同一 recipeId 改 grain / postPrintTone → 舊曝光保留原 JSON。
3. FilmRoll 快門 → 回呼前切 SingleShot → 仍按 FilmRoll 提交。
4. 兩次並行拍攝各有不同 Recipe Snapshot、不互相污染。
5. freeze 存的是完整 JSON 而非只有 signature；6. 深層值不受 live 變動影響；
7. commitDecision 仍用凍結卷/模式。

## T-02 所有 Frame Commit 失敗都必須安全保留原圖（F-21-07）— FIXED

### 缺陷
- `captureWithoutDevelopment` 的 `repository.canExpose()` 第二道閘門
  在**持久化之前**直接 `return`，可能留下只有 cache 的原圖。
- 交易內 Rejected / SQLite rollback 後雖已有永久原圖，卻未必有完整
  Pending 恢復資訊。
- 責任分散在 ViewModel 第一道閘門與 UseCase 第二道閘門，容易漏。

### 修復：統一流徑 + 單一持久化入口
不變式 **CAPTURED → DURABLE_ORIGINAL → ROOM_COMMIT / RECOVERABLE_PENDING**。
`FilmRollUseCase.captureWithoutDevelopment` 成為單一擁有者：
1. **先**持久化原圖（唯一 `persistAsset` 入口，`DurableAssetStore` 既有
   不覆寫/驗證/原子發布政策），記錄 `durableOriginal`。
2. 所有閘門／Commit 之後的任一拒絕都走同一個 `recover(reason, durable)`：
   - 第一階段容量閘門（`CaptureContextPolicy.commitDecision`，凍結卷）；
   - 第二階段 `canExpose()`；
   - 交易內 Rejected（容量競爭 / ABORT）；
   - Roll 封存/移除（`TARGET_ROLL_NOT_FOUND` / `...FULL...`）；
   - SQLite Constraint / rollback / 其他例外（沿用 `durableOriginal`，
     **不重新複製第二份**）；
   - process death（持久化後、Commit 前）由 Orphan 對帳 + Pending 記錄覆蓋。
3. `persistPendingCapture(..., alreadyDurable)`：若原圖已持久
   （`DurableAssetStore.isValidDurableAsset`），直接以該檔建立恢復記錄，
   **不無條件複製第二份**；否則才搬到 pending_captures。
4. Metadata（`CapturePersistencePolicy.metadata`）至少含：Photo ID、
   原目標卷、配方快照識別 + 完整 JSON、原圖路徑、檔案長度、失敗原因、
   恢復狀態 `RECOVERABLE_PENDING`、`MARK_ONLY_NO_DELETE`、
   claimable / reassociateable / exportable。
5. **不自動改投其他卷、不刪除未關聯原圖、持久化失敗不謊報已保存**
   （`CaptureOutcome` 明確帶 failureReason）。
6. ViewModel 移除自己那道會漏持久化的第一閘門，改把完整 `captureContext`
   傳給 UseCase；所有恢復由單一入口負責。

新增 `CapturePersistencePolicy`（純 Kotlin 決策表）：happyPathOrder /
onReject（各 Stage）/ onProcessDeath / onMetadataFailure / onDurableFailure /
resolveConcurrentLastFrame / metadata。

### 測試
- `CapturePersistenceInvariantTest`（13 tests）：覆蓋所有拒絕階段、
  already-durable 不二次複製、metadata 必備欄位、process death、
  metadata 寫入失敗、持久化失敗不謊報、任何階段不換卷/不刪除、
  並行最後一格只有一筆 Commit。
- `LastFrameConcurrencyIntegrationTest`（3 tests）以**真實
  AtomicFrameCommitter** + 序列化/rollback 的 fake Room sink：
  A 卷只剩一格、8-thread-style 兩個並行快門 → 只有一筆 Commit 成功、
  第二張不進 B、永久原圖仍在、Pending/Orphan 可發現、清除 Cache 後仍存在、
  Photo ID / Frame Number / 檔案不重複、Room rollback 後原圖可恢復且
  交易列全 rollback。

## 驗證證據（實際執行）
| 階段 | 結果 |
| --- | --- |
| RED | `compileDebugUnitTestKotlin` BUILD FAILED（CapturePersistencePolicy / recipeSnapshotJson 不存在）|
| GREEN（專注） | T-01/T-02 + 既有 Context/Pending 類別全綠；期間修正 1 個測試對 rollback 行為的錯誤預期（production 依 C1-S1 轉 Rejected，非 throw）|
| Full JVM | **447 tests / 0 failures / 0 errors / 0 skipped**（425 基線 + 22 新）|
| Full Gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon --max-workers=2` → BUILD SUCCESSFUL；Lint 0 errors；APK + Native CMake |
| Android Instrumentation | 見本輪回報（Emulator 可用時執行）|

## 保留（依 ChatGPT 裁決）
- v1→v2→v3 Room Schema / Migration 結構、3 份 schema JSON、Emulator
  Migration 測試全部保留，未改動。
- 425 項 JVM 測試基線全部保留並通過。
- Pending Capture 架構保留，僅**強化**為所有拒絕的單一恢復入口。

## 誠實邊界
- PR #21 **仍不自行合併**，交 ChatGPT 最後聚焦審查。
- `MIGRATION_VERIFIED` 為上一輪 Emulator 等級證據；X200 Pro / MIAD01
  實機仍 `DEVICE_PENDING`，效能 `PERF_UNMEASURED`。
- K-03 workflow scope 仍 BLOCKED，未碰 `ci.yml`；canonical 2 個未提交檔
  原樣保留；0 deletions；無 Force Push / 無 secret / 未升版。
