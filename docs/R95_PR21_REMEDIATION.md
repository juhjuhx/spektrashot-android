# R9.5 — PR #21 審查修正（ChatGPT REQUEST_CHANGES）

> MISSION=SPEKTRASHOT_R95_PR21_REMEDIATION_AND_C2
> 基線：PR #21 已審查 HEAD `1273c784…`（REQUEST_CHANGES，暫不可合併）。
> 本文件記錄 F-21-01 ~ F-21-05 的修正與**實際執行**的驗證證據。
> 狀態標記遵循 AGENTS.md §2：未實跑的一律 RUN_PENDING / DEVICE_PENDING。

## F-21-01 Contact Sheet 來源卷錯誤 — FIXED
- `SpektraShotViewModel.exportContactSheet(explicitRollId, columns, rows, onDone)`：
  **接收明確 rollId**；卷名、片幅、config、輸出 Metadata 全部由該同一 rollId
  從 `filmRollRepository.getRoll()` 讀取，**完全不碰 activeRollId / currentRoll**。
  卷不存在 → 明確拒絕，不退回其他卷。
- `ContactSheetScreen(rollId)`：把畫面 `rollId` 明確傳入；`LaunchedEffect(rollId)`
  以純讀 `openRoll(rollId)` 載入該卷；photos/roll 再以 `rollId` 過濾（同卷防線），
  避免「A 照片配 B 名稱」。
- 新增 `ContactSheetSourcePolicy`（純 Kotlin）+ `ContactSheetRollOwnershipTest`（7 tests）：
  拍 A、瀏覽 B、輸出 B → 只有 B 資料；B 無 activeRollId 仍可輸出；A 照片不得出現在
  B metadata；未知/缺少 rollId 拒絕；config/metadata 同卷。

## F-21-02 快門目標卷時間點一致性 — FIXED
- 新增 `CaptureContextPolicy`（純 Kotlin）：快門**動作開始當下**把
  (rollId, photoId, recipeSignature, cameraId, lensId) 凍結成不可變 `Context`。
- `captureWithFilmRollMode`：在 `rollScope.launch` **之前**凍結；協程內的
  Durable Save / Frame Commit 一律用 `captureContext.rollId` 與 `captureContext.photoId`，
  不再讀取 live `activeRollId`。
- 提交前以 `commitDecision()` 重新驗證**原目標卷**：已滿 / 不可寫 / 不存在 →
  明確 `CaptureOutcome(null, reason)` 拒絕，**原圖保留**（不刪除、不換卷、不寫新卷），
  可供後續恢復/重新關聯（與 F-21-05 orphan marker 路徑銜接）。
- `recordPhotoToRoll`（匯入/轉卷）同樣在協程外凍結 `frozenRollId`。
- `CaptureContextTest`（7 tests）：快門 A → 寫檔前切 B → 仍提交 A；A 已滿 →
  拒絕且保留原圖；多次快門跨卷切換 → A/B/A 不串卷。

## F-21-03 拍攝與瀏覽計數分離 — FIXED
- `hasResumableRoll()` 只讀 `rollList[activeRollId]`，**不再優先讀 currentRoll**。
- `openRoll()` 改用 `CaptureBrowseStatePolicy.Tracker` 的 generation token：
  只有最新 detail 回呼可寫入 `currentRoll/currentRollPhotos`；過期回呼丟棄。
  `onCloseRollScreens()` 讓在途回呼失效。
- 拍攝成功後的 `rollExposedFrames/rollRemainingFrames` 改由 `activeRollId` 對應的
  Roll 取，不再用瀏覽中的 `currentRoll`；`openRoll` 不再把瀏覽卷格數寫進拍攝計數。
- `CaptureBrowseStatePolicy` + `CaptureBrowseCountTest`（7 tests）：瀏覽 B 不覆蓋 A
  剩餘格、`hasResumableRoll` 不看 currentRoll、A→B 快速切換丟棄舊回呼、返回相機、
  重啟無拍攝卷、卷滿。

## F-21-04 真正的 Room Migration 驗證 — 測試已補，RUNTIME = RUN_PENDING
- 新增 `androidx.room:room-testing`（libs.versions.toml + app/build.gradle.kts，
  **androidTest only**），並寫 `FilmRollRoomMigrationInstrumentedTest`：
  - 以真實 v2 schema 建 DB，塞入 film_rolls / photos / roll_frames /
    contact_sheets / recipe_snapshots（含跨卷配方歷史、非 ASCII `卷A` / emoji
    `卷B📷` / `ph_東京_📷` ID）；
  - `MigrationTestHelper.runMigrationsAndValidate(...)` → **Room 真的 open v3**，
    以 TableInfo 比對所有表/欄位/索引/FK（不一致即失敗）；
  - 驗證升級後資料完整、跨卷 recipeJson 不失真、legacy id 與 Kotlin 政策一致、
    v3 新欄位/`index_recipe_snapshots_rollId` 存在、Photo-Frame-Roll-Sheet 關聯不壞；
  - 另跑 **v1→v2→v3 連續遷移**並再次開庫驗證。
- JVM 可跑部分：`MigrationChainNonAsciiTest`（5 tests）驗證非 ASCII/emoji id 穩定、
  v1→v2→v3 兩條 migration 註冊、legacy/production 命名空間分離；
  既有 `RecipeSnapshotSchemaContractTest` / `RecipeSnapshotMigrationConsistencyTest` 仍綠。
- **RUNTIME 狀態**：本機無 `emulator.exe`、無 system-images、無 AVD、
  `adb devices` 空 → `connectedDebugAndroidTest` **NOT RUN / RUN_PENDING**。
  測試可在具 Emulator 的 CI job 以 `./gradlew :app:connectedDebugAndroidTest` 執行。
  **未實跑前，PR 不宣稱 MIGRATION_VERIFIED。** 既有 `RecipeSnapshotMigrationInstrumentedTest`
  （raw SQL 隔離測試）保留，兩者互補：一個測 SQL、一個測真實 Room 開庫。

## F-21-05 Orphan 小範圍修正 — FIXED（保留 MARK_ONLY_NO_DELETE）
- `OrphanAssetPolicy.markerName()` 改為 `name + absolutePath.hashCode + MARKER_EXT`：
  修復 **Internal/External 兩根目錄同名檔案共用一個 marker** 的真實缺陷
  （第二個會被誤判「已標記」而略過）。由 `OrphanReconciliationEdgeCasesTest` 抓到並修復。
- `markerContent` 補 `fileName` / `detectedAt` / `recoveryHint`
  （`RE_ASSOCIATE_TO_ROLL_OR_EXPORT;DO_NOT_DELETE`），診斷與恢復資訊更完整。
- `OrphanAssetReconciler`：把 `getUnassignedPhotos()`（rollId IS NULL，單張拍攝）
  也加入 referencedPaths；Room 查詢失敗/不完整時**直接跳過對帳**（不刪檔、不寫誤導性
  marker），絕不根據不完整查詢做破壞性清理。
- `OrphanReconciliationEdgeCasesTest`（7 tests）：未分卷 Photo 參照、雙根同名各自
  marker、清一個 marker 不誤清另一個、對帳期間新拍攝不被誤判、不完整查詢 0 刪除、
  marker 診斷資訊、非 ASCII/emoji 檔名無資料損失。

## 驗證證據（實際執行）
| 階段 | 結果 |
| --- | --- |
| RED | `compileDebugUnitTestKotlin` BUILD FAILED（4 個新 Policy/API Unresolved）|
| GREEN（專注） | 4 新類別 + 既有 orphan 類別全綠；期間抓到並修復 1 個真實 marker 同名缺陷 |
| Full Suite | **410 JVM tests / 0 failures / 0 errors / 0 skipped**（378 基線 + 32 新）|
| androidTest 編譯 | `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL（room-testing 解析成功、MigrationTestHelper 測試可編譯）|
| Full Gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon --max-workers=2` → **BUILD SUCCESSFUL 3m59s**；Lint 0 errors；APK + Native CMake arm64-v8a |
| Android Instrumentation | **RUN_PENDING**（無 Emulator / 實機）；見 F-21-04 |

## 誠實邊界 / 交 ChatGPT
- **ROOM_MIGRATION_RUNTIME = RUN_PENDING**：真實 Room 開庫升級測試已寫入且可編譯，
  但本環境無 Emulator/實機，未實跑 → 依執行令「不得假稱完整升級已驗證」。
- 孤兒檔仍**只標記、不自動補登**（自動補登需使用者決定卷/格，deferred）。
- DEVICE_PENDING / PERF_UNMEASURED；未量測效能、未宣稱提升。
- K-03 workflow scope 仍 BLOCKED，未碰 `ci.yml`；canonical 2 個未提交檔原樣保留；
  0 deletions；無 Force Push / 無 secret。
- **PR #21 依裁決仍不自行 Merge**，修正版重新推送後交 ChatGPT 複審。
- C2（Contact Sheet 完整輸出 / JNI 交易 / 多張成片保存）在 PR #21 核准合併後才開始。
