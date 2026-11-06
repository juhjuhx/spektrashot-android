# R9.5 — PR #21 第二輪審查修正（B-01..B-05）

> MISSION=SPEKTRASHOT_R95_PR21_FINAL_CORRECTION
> 基線：PR #21 HEAD `25d0de98…`（ChatGPT REQUEST_CHANGES）。
> 本文件記錄五項阻擋缺陷的修正與**實際執行**的驗證。
> 狀態標記遵循 AGENTS.md §2：未實跑一律 RUN_PENDING / MIGRATION_RUNTIME_PENDING。

## B-01 修正必然失敗的 Migration 測試 — FIXED
- 移除 `FilmRollRoomMigrationInstrumentedTest.kt:139` 的錯誤斷言
  `assertEquals(1, COUNT(*) FROM recipe_snapshots WHERE 0)`（`WHERE 0` 永遠是 0）。
- 改為**真正驗證 schema**：`sqlite_master` 確認表存在、`PRAGMA table_info`
  逐欄比對 `snapshotId / recipeId / rollId / recipeJson / capturedAt`、
  `sqlite_master` 確認 `index_recipe_snapshots_rollId` 索引存在。
- v1→v2→v3 鏈誠實預期 `COUNT(*) == 0`（舊 DB 沒有配方快照列），不假裝測到資料。

## B-02 讓 MigrationTestHelper 真正可以執行 — 配置完成；RUNTIME 見下
- `FilmRollDatabase`：`exportSchema = false` → **`true`**。
- `app/build.gradle.kts`：KAPT `room.schemaLocation = "$projectDir/schemas"`；
  `androidTest` sourceSets `assets.srcDirs("schemas")`。
  Room 2.8.5 `MigrationTestHelper` 從 assets
  `com.spektrashoot.app.library.FilmRollDatabase/{version}.json` 載入 schema。
- **真實歷史 schema 重建**（不是拿 v3 冒充）：
  - `3.json`：KAPT 依目前 Entity 自動匯出的真實 v3（`snapshotId` PK、rollId index）。
  - `2.json`：以 Git 歷史（main baseline `80ee9c5` 的 Entity + MIGRATION_1_2）
    重建 — 18 欄 `film_rolls`、photos/roll_frames/contact_sheets，
    **`recipe_snapshots` 以 `recipeId` 為 PK、無 `snapshotId`、無 rollId index**。
  - `1.json`：v2 去掉 `recipe_snapshots` / `contact_sheets` 兩表，並移除
    MIGRATION_1_2 才補上的 photos/roll_frames FK index（v1 沒有這些索引）。
  - 三者 `formatVersion=1`、合法 32-hex `identityHash`、`setupQueries` 完整。
- 測試改為 **`helper.createDatabase(DB_NAME, 1/2)`**（由匯出的舊版 JSON
  建立真正的舊版 DB），不再手寫 CREATE TABLE；`seedV2` 只塞資料。
- `MigrationTestHelper(Instrumentation, FilmRollDatabase::class.java)` 已設定。

## B-03 統一 SQLite 與 Kotlin Unicode ID 政策 — FIXED
- 缺陷：`MIGRATION_2_3` 的 SQL `LENGTH(TEXT)` 算 **Unicode code points**，
  舊 Kotlin `String.length` 算 **UTF-16 code units**；`卷B📷` → SQL 3 / Kotlin 4
  → 升級後 snapshotId 與 Kotlin 預期不同。
- 修復：`RecipeSnapshotKeyPolicy.sqliteLength(s) = s.codePointCount(0, s.length)`，
  `legacySnapshotId` 的兩個長度前綴改用它；SQL 維持 `LENGTH(...)` 不變。
  命名空間前綴 `snap_legacy_` 不變（v3 未發布、無已部署資料需回溯相容）。
- `isLegalId()` 拒絕含 U+0000 的 ID（SQLite LENGTH 會在 NUL 截斷，會再次分歧）。
- `RecipeSnapshotMigrationConsistencyTest`（8 tests）實測 ASCII / 繁中 / 日文 /
  emoji / 混合 / null rollId，並明 asserting `卷B📷` 的 SQL 3 vs UTF-16 4；
  `MigrationChainNonAsciiTest` 同步更新。

## B-04 快門按下時即凍結 Capture Context — FIXED
- 真正呼叫鏈：`CameraScreen shutter onClick` → `CameraManager.takePhoto` →
  `onSuccess` → `processCapturedFile` → Frame Commit。
- `MainActivity` 在 **onClick 當下**呼叫 `viewModel.beginShutterCapture(cameraManager)`，
  凍結 `captureMode / rollId / photoId / recipeSignature / cameraId / lensId /
  capturedAtMs` 成不可變 `CaptureContextPolicy.Context`，並把同一份 context
  原封不動傳入 `onSuccess` → `processCapturedFile(..., frozen)`。
- `processCapturedFile` 以 `frozen.isFilmRoll` 決定流程，**不再讀 live captureMode**；
  `captureWithFilmRollMode` 完全不重讀 activeRollId / recipe / cameraId；
  `recordPhotoToRoll` 改用凍結的 mode / rollId（非快門來源才退回 live 狀態）。
- `CaptureContextPolicy` 增加 `Mode`（FILM_ROLL / SINGLE_SHOT），
  `commitDecision` 對非 FilmRoll context 明確拒絕 Frame Commit。
- `CaptureContextTest`（7 tests）：按快門 A → 尚未 onSuccess → 切 B → 仍提交 A；
  FilmRoll → 切 SingleShot → 不得錯走 SingleShot 流程；A 已滿/封存/消失拒絕保留原圖；
  A/B/A 多次快門不串卷。

## B-05 拒絕 Frame Commit 時仍須永久保存原圖 — FIXED
- 新增 `PendingCapturePolicy`（純 Kotlin）+ `PendingCapturePolicy.PENDING_SUBDIR`
  = `SpektraShot/pending_captures`。
- `DurableAssetStore.save()` 新增 `targetDirOverride`（預設 null → **既有 originals
  行為與全部既有測試完全不變**）；Pending Capture 用它指到專屬持久目錄，
  仍套用同一套「不覆寫 / 長度驗證 / 原子發布 / 內部 filesDir 備援」政策。
- `FilmRollUseCase.persistPendingCapture()`：Frame Commit 被拒絕前先把 cacheDir
  原圖搬到持久區，寫 `.pending.json` metadata（frozen context + 原因 +
  `claimable / reassociateable / exportable` + `MARK_ONLY_NO_DELETE`）。
- `OrphanAssetReconciler.persistentRoots()` 納入 pending 目錄；
  `OrphanAssetPolicy.isCandidate` 納入 `_pending.` 原圖、排除 metadata。
- **不自動改投他卷**（commitDecision 只回原卷）、**不自動刪除未關聯原圖**。
- `PendingCaptureTest`（8 tests，使用真實 DurableAssetStore）：
  拒絕時原圖在持久區且位元組完整、不覆寫既有檔、孤兒對帳可發現、
  cache 清除後仍存在、metadata 認領/匯出資訊、暫存清除、不自動改投。

## 驗證證據（實際執行）
| 階段 | 結果 |
| --- | --- |
| Focused | B-01/B-03/B-04/B-05 專注類別 27 tests / 0 failures（期間修正 1 個 Windows 路徑測試斷言） |
| Full JVM | **421 tests / 0 failures / 0 errors / 0 skipped** |
| androidTest compile | `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL（MigrationTestHelper + 3 份 schema asset） |
| Full Gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon --max-workers=2` → **BUILD SUCCESSFUL 1m38s**；Lint 0 errors；APK + Native CMake；**425 JVM tests / 0 failures / 0 errors** |
| Emulator（本輪實跑） | 官方 `sdkmanager` 安裝 emulator 37.2.13 + API34 google_apis x86_64 image；`HyperVisorPresent: True`；建立並開機 AVD `spektra_r95_test`（修正 `-partition-size` 2048→1536）→ **`./gradlew :app:connectedDebugAndroidTest` 全數 6 tests / 0 failures / 0 errors BUILD SUCCESSFUL**。測試後以 `adb emu kill` + `kill-server` 關閉，無殘留 process。 |
| 真實缺陷攔截 | 第一次實跑 `migrate1to2to3` 拋 `Migration didn't properly handle: contact_sheets`（MIGRATION_1_2 建立 `index_contact_sheets_rollId` 但 Entity 未宣告）→ 為 `ContactSheetEntity` 補 `Index("rollId")`、同步 v2/v3 schema JSON → 重跑 3/3 PASS；補 `MigrationSchemaIndexContractTest` 防止再犯。 |

## ROOM_MIGRATION_RUNTIME = VERIFIED（本輪實機等級證據）
- 3 個 `FilmRollRoomMigrationInstrumentedTest`：v2→v3 開庫 + 資料/非ASCII/emoji/
  跨卷歷史保留、v1→v2→v3 連續遷移、Photo-Frame-Roll-Sheet 關聯不壞。
- 另 3 個（`FilmRollJourneyInstrumentedTest` ×2、`RecipeSnapshotMigrationInstrumentedTest` ×1）亦通過。
- **共 6 androidTest / 0 failures / 0 errors**，於本地 Windows Emulator 實際執行。
- 注意：這是 **Emulator** 驗證，不等於 X200 Pro / MIAD01 實機驗收（仍 DEVICE_PENDING）。

## 誠實邊界
- **ROOM_MIGRATION_RUNTIME**：見本輪回報；若 Emulator 開機 + `connectedDebugAndroidTest`
  實跑成功才算 MIGRATION_VERIFIED，否則標 `MIGRATION_RUNTIME_PENDING`。
- 不繞過 K-03：`.github/workflows/ci.yml` 未碰（token 缺 workflow scope）。
- canonical 2 個未提交檔原樣保留；0 deletions；無 Force Push / 無 secret。
- PR #21 **不自行 merge**，修正版交 ChatGPT 第三次審查。
- C2 在 PR #21 核准合併後才開始。
