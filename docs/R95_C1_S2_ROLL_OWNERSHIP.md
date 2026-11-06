# R9.5-C1-S2 — 錯卷修復與資料生命週期（F-02 / F-04 + 完整性）

> 對應 2026-11-06 R94 稽核 §2 F-02 / F-04、§5 T-02，以及本輪使用者執行令
> 「C1-S2」。狀態標記遵循 AGENTS.md §2（不捏造）；每個「已修復」都對應
> 實際檔案變更與實際 Gradle 輸出。基線 = merged main `8e0194671458…`
> （PR #20，ChatGPT CODE APPROVED，main CI 42220398754 SUCCESS）。

## 1. 修復內容

### F-02 瀏覽卷不得改寫拍攝卷
| 舊行為 | 修復 |
| --- | --- |
| `openRoll(rollId)` 無條件 `activeRollId = rollId` | 改為**純讀取**：只設 `viewingRollId` + 更新詳情，不碰 `activeRollId` |
| `FilmRollScreen.LaunchedEffect(rollId)` 每次進 Roll Detail 觸發 openRoll | 仍呼叫純讀版；UI 新增明確「設為拍攝中」按鈕（僅非拍攝卷顯示），並顯示「拍攝中」標記 |
| `refreshRolls()` 在 `activeRollId == null` 時 `firstOrNull()` 自動挑卷 | 移除自動挑卷；沒有明確卷就維持 null，由 UI 明確提示 |
| `switchCaptureMode(FilmRoll)` 無卷時自動 `firstOrNull()` | 移除；切模式不選卷 |
| `closeRollScreens()` 不還原 | 改呼叫 `viewModel.onCloseRollScreens()` 清瀏覽態、保留拍攝卷 |
| restore 降回 SingleShot 時 `activeRollId = firstOrNull()` | 改為 `null`，誠實降回單張、不靜默換卷 |

新增 `ActiveRollPolicy`（純 Kotlin）：`onViewRoll` / `onSelectForCapture` /
`onCloseRollScreens` / `resolveCaptureRollId` / `resolveImportRollId` /
`restoreCaptureRoll` / `isSelectable`。唯一能改 `activeRollId` 的進入點是
`selectRollForCapture(rollId)`（明確使用者動作，讀 Room 驗證可曝光後才設定並 persist）。

### F-04 單張匯入／轉卷遵守明確 rollId
- `FilmRollUseCase.recordPhoto(photo, rollId)` 新增**必要** rollId 參數；null 一律
  拒絕寫入（不再走 `ensureActiveRoll()` 的 `firstOrNull()` 隱性選卷）。
- `recordPhotoToRoll` 明確傳入 `activeRollId`；未設卷時給明確錯誤訊息。
- `ActiveRollPolicy.resolveImportRollId`：跨卷匯入必須帶明確目標卷，沒有就拒絕，
  不得退而加入 activeRollId。

### Recipe Snapshot 歷史資料完整性（Room schema v2→v3）
- 缺陷：`RecipeSnapshotEntity` 以 `recipeId` 為唯一主鍵 + `REPLACE` 寫入 →
  同一配方跨卷／跨幀使用時後寫的列覆寫前一列，歷史配方失真。
- 修復：改以一格曝光一筆、由**全域唯一 photoId** 推導的 `snapshotId` 為主鍵
  （`RecipeSnapshotKeyPolicy.snapshotId(photoId)`）；`insertRecipeSnapshot` /
  `upsertRecipeSnapshot` 改 **ABORT**。photoId 由單調序號 / UUID 產生，
  即使同一毫秒、同一卷、同一配方的 8 個併發快門也不碰撞 → 不破壞 C1-S1 並發保證。
- **Migration**：`FilmRollDatabase` v2 → v3，`MIGRATION_2_3` 建新表 →
  以 `legacySnapshotId(recipeId, rollId, capturedAt)` 逐列搬移（保留
  recipeJson / rollId / capturedAt，不丟資料）→ drop 舊表 → rename → 建 rollId index。
  `INSERT OR IGNORE` 保證冪等；命名空間 `snap_legacy_` 與 production `snap_photo_`
  不重疊。`addMigrations(MIGRATION_1_2, MIGRATION_2_3)`（v1→v2→v3 路徑保留）。
- **Schema 一致性**：entity 宣告 `@Entity(indices = [Index("rollId")])`，
  Migration 建立同名 `index_recipe_snapshots_rollId`；若兩邊不一致，Room 會在
  實機 open 時拋 `Migration didn't properly handle`。KAPT 生成的
  `FilmRollDatabase_Impl` 已驗證 index 出現在預期 schema 中。
- 升級測試：`RecipeSnapshotMigrationConsistencyTest`（JVM，驗證 SQL 與 Kotlin
  legacy id 逐字一致）；`RecipeSnapshotSchemaContractTest`（JVM，靜態綁定
  entity index / migration index / version / 兩條 migration 註冊，防止這類
  不一致靜默回歸）；`RecipeSnapshotMigrationInstrumentedTest`（實機，
  隔離 DB 手動建 v2 schema 塞兩筆跨卷快照 → 跑 MIGRATION_2_3 → 驗證兩列保留、
  recipeJson 不失真、snapshotId 唯一）。後者 **RUN_PENDING**（無實機）。

### Coroutine Cancellation
- 缺陷：`AtomicFrameCommitter.commit()` 的 `catch (e: Exception)` 會吞掉
  `CancellationException`（Exception 子類別），把協程取消偽裝成
  `FrameCommitResult.Rejected`「正常返回」，破壞 structured concurrency。
- 修復：在 catch-all 之前加 `catch (e: CancellationException) { throw e }`；
  正常閘門拒絕仍是 Rejected 值（窄修復，有回歸測試）。

### Orphan Reconciliation（process-death 對帳）
- 新增 `OrphanAssetPolicy`（純 Kotlin）：掃描合法持久根目錄、比對 Room
  referenced paths；**無 Room row 的持久原圖只寫 marker，絕不刪除、不更動
  原檔位元組**。marker 含 path / size / reason / `recoverable` /
  `reassociateable` / `exportable`。
- 對帳**冪等**（已標記不重複寫）；一旦 referencedPaths 補上該路徑（Room 補登），
  下次對帳**清除 marker**（可恢復、可重新關聯）。
- 新增 `OrphanAssetReconciler`（Android 端，讀 getExternalFilesDir(PICTURES)
  與 app filesDir 兩個根、讀 Room 全部 PhotoEntity URI），由 ViewModel init
  在 IO 觸發一次；失敗不影響拍攝、不刪任何檔。
- 誠實邊界：**不做自動補登**（需決定寫入哪卷哪格，屬使用者決策），只保證
  「不丟資料 + 可發現 + 可恢復」。自動補登屬後續切片。

## 2. 驗證證據

| 階段 | 結果 |
| --- | --- |
| RED | `compileDebugUnitTestKotlin` BUILD FAILED（ActiveRollPolicy / RecipeSnapshotKeyPolicy / OrphanAssetPolicy / snapshotId 皆 Unresolved） |
| GREEN（專注） | 4 新測試類別 30 tests / 0 failures（過程中修正 1 個測試 fixture 缺 rolls 的錯誤，非政策錯誤） |
| Migration 一致性 | `RecipeSnapshotMigrationConsistencyTest` 4/4 PASS（SQL 與 Kotlin legacy id 逐字一致）；`RecipeSnapshotSchemaContractTest` 6/6 PASS（entity/migration index + version 靜態契約） |
| Full Suite | `:app:testDebugUnitTest` → **378 tests / 0 failures / 0 errors / 0 skipped**（338 基線 + 40 新） |
| androidTest 編譯 | `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL（含 migration instrumented test） |
| Full Gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon --max-workers=2` → BUILD SUCCESSFUL；Lint 0 errors；APK + Native CMake 通過 |

測試類別：
- `ActiveRollOwnershipTest`（13）：A 卷拍攝→查看 B→返回仍拍 A、明確選 B 才改、
  跨卷匯入指定卷、多卷不串卷、重啟／卷滿不錯選、SingleShot 隔離。
- `RecipeSnapshotIntegrityTest`（8）：跨卷／跨幀／同毫秒併發 snapshot 不碰撞、
  歷史 recipeJson 各自保留、legacy id 穩定且命名空間分離。
- `FrameCommitCancellationTest`（3）：CancellationException 原樣傳播、正常閘門
  拒絕仍為 Rejected。
- `OrphanReconciliationTest`（6）：孤兒只標記不刪除、冪等、可恢復清標記、
  marker 含可恢復中繼資料、多根掃描、排除 partial/marker。
- `RecipeSnapshotMigrationConsistencyTest`（4）：SQL ↔ Kotlin 一致性。
- `RecipeSnapshotSchemaContractTest`（6）：entity index / migration index / version /
  兩條 migration 註冊的靜態契約（修復一處真實 schema-validation mismatch）。
- `FrameCommitAtomicityTest`（6，C1-S1 回歸）：snapshotId 改動後仍全綠。

## 3. 誠實邊界
- **Room schema 變更（v2→v3）**：已提供 Migration + JVM 一致性測試 +
  instrumented 升級測試原始碼，但後者 **RUN_PENDING**（無 X200 Pro / MIAD01
  實機，CI 只跑 JVM + assemble）。真機升級驗證仍未執行。
- **孤兒檔自動補登未實作**；本切片只保證不刪除 + 可標記 / 可恢復 / 可匯出。
- `DEVICE_PENDING` / `PERF_UNMEASURED`：未量測任何效能，未宣稱提升。
- C2（F-03 Contact Sheet / F-05 JNI）、C3（相機）、C4（暗房）不在本切片。
- K-03（ci.yml workflow scope）仍 BLOCKED，未碰 ci.yml。
- 原 canonical 工作樹 2 個未提交檔原樣保留；Single Writer 只動
  FilmRollRepository / FilmRollDao / Room schema / ViewModel / FilmRollScreen /
  MainActivity；未碰 app/build.gradle.kts、cpp/、gradle/libs.versions.toml。

## 4. 高風險提示（交 ChatGPT 審查）
本 PR 含 **Room schema v2→v3 Migration**、原圖生命週期對帳、以及 ViewModel
擁有權語意變更 → 屬高風險，依 R9.5 規則**先交 ChatGPT 獨立審查再 merge**，
本 Agent 不自行合併。
