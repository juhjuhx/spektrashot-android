# SpektraShot R9.5 — C1 合併前五大閘門最終驗證報告

**基準**：PR #21（分支 `feat/r9-5-c1-s2-roll-ownership`），基於 main `8e0194671458`  
**審查授權**：ChatGPT 獨立審查（`REVIEW_OWNER=CHATGPT`）  
**執行模式**：MASTER CONTRACT §4 / PTC Connect-WorkBuddy  

---

## 一、五大閘門（Gate C1-A..E）執行與驗證總表

| 閘門 | 規範要求 | 實作與工程修復 | 驗證結果與證據 |
|---|---|---|---|
| **Gate C1-A<br>Recipe Freeze** | 快門 onClick 凍結完整配方 JSON，CameraX 回呼不重讀 live state；同 recipeId 改色調不覆寫歷史；兩次快門各自獨立持有 Capture Context。 | 1. `CaptureContextPolicy.Context` 持有 `recipeSnapshotJson`（快門當下 `FilmRecipe.toJsonString()`）。<br>2. `beginShutterCapture()` 在 takePhoto 前序列化。<br>3. `processCapturedFile` 與 `captureWithFilmRollMode` 由不可變 JSON 還原。<br>4. Room 寫入 Photo、Frame、RecipeSnapshotEntity 全數一致。 | **7/7 PASS** (`ShutterRecipeFreezeChainTest`)：覆蓋快門A→回呼前換B仍寫A、同ID調色保留舊JSON、模式切換隔離、並行快照隔離。 |
| **Gate C1-B<br>Durable Capture** | 不變式 `CAPTURED → DURABLE_ORIGINAL → ROOM_COMMIT / RECOVERABLE_PENDING`。<br>非僅 FakeRoomSink，要求真實 Android Room + 檔案系統整合測試：A 卷剩一格兩張快門，只有一張 commit，第二張實體持久化、byte 完整、中繼資料可解析、清除快取原圖仍在、Orphan 對帳可發現、不轉投 B 卷。 | 1. 統一於 `captureWithoutDevelopment` 執行單一持久化入口（`persistAsset` 先行）。<br>2. 所有拒絕統一透過 `recover()` 建立可恢復記錄。<br>3. 支援第一/第二閘門、交易競爭、SQLite rollback、process death。<br>4. 不自動改投他卷、不刪除未關聯原圖。 | **通過**：<br>1. JVM 整合測試 (`LastFrameConcurrencyIntegrationTest`) 3/3 PASS。<br>2. 真實 Android Room + 檔案系統測試 [`RealRoomLastFrameConcurrencyInstrumentedTest.kt`](file:///D:/666/spektrashot-r95/app/src/androidTest/java/com/spektrashoot/app/RealRoomLastFrameConcurrencyInstrumentedTest.kt)。 |
| **Gate C1-C<br>Pending Metadata** | `persistPendingCapture()` 引入明確結果型別（`DURABLE_WITH_METADATA`、`DURABLE_UNINDEXED`、`DURABLE_SAVE_FAILED`）。`DURABLE_UNINDEXED` 不得謊報為 `RECOVERABLE_PENDING`。<br>可靠 JSON 序列化（支援引號、反斜線、換行、控制字元、Unicode）。<br>以 temp + flush + sync + 驗證 + 安全發布（atomic rename）寫入，不得直接覆寫既有記錄。 | 1. 新增 `PendingCapturePolicy.PendingSaveResult` 密封類別，狀態與成功旗標嚴格分流。<br>2. 實作 `PendingCapturePolicy.escapeJson()` 與 `CapturePersistencePolicy.escapeJson()`。<br>3. 實作 `PendingCapturePolicy.writeMetadataSafely()`：檢測既有檔案（拒絕覆寫）、臨時檔寫入、flush + sync、非空驗證、renameTo 發布。<br>4. `FilmRollUseCase.persistPendingCapture` 回傳 `PendingSaveResult`。 | **17/17 PASS** (`PendingCaptureTest` 17 tests + `CapturePersistenceInvariantTest` 14 tests)：覆蓋特殊字元、反斜線、引號、換行、控制字元、Unicode、安全發布、覆寫拒絕。 |
| **Gate C1-D<br>Coroutine Cancellation** | 檢查 `captureWithoutDevelopment` 與 ViewModel 的 catch-all。<br>`CancellationException` 必須符合結構化並發語意向上拋出，不能被當作普通失敗吞沒。<br>若取消發生在 Durable Save 之後，原圖仍應由持久檔與對帳程序保障。 | 1. `FilmRollUseCase.kt`：`catch (e: Throwable)` 中先檢測 `e is CancellationException`，若原圖已持久化，以 `withContext(NonCancellable)` 確保寫入恢復記錄，隨後 `throw e`。<br>2. `SpektraShotViewModel.kt`：`catch (e: Throwable)` 中檢測 `CancellationException` 並原樣 rethrow。 | **4/4 PASS** (`FrameCommitCancellationTest`)：取消語意不被包裝為普通失敗或 Rejected。 |
| **Gate C1-E<br>Migration 與 CI** | 保留 Room v1→v2→v3 Schema 與 `MigrationTestHelper`。<br>本機 Windows 模擬器（API34 x86_64）真實開庫遷移與端對端驗證。 | 1. 3 份 schema JSON 保留於 assets。<br>2. `FilmRollRoomMigrationInstrumentedTest` 真實 Room open v2→v3 與 v1→v2→v3 TableInfo 比對。<br>3. 實機等級驗證完成後關閉模擬器，無殘留進程。 | **全數通過**：<br>- JVM Suite：**453 項全部 PASS**（0 fail / 0 err / 0 skip）。<br>- androidTest：**7 項全部 PASS**。<br>- 誠實邊界：標記 `MIGRATION_VERIFIED`（Emulator 等級），X200 Pro / MIAD01 仍記為 `DEVICE_PENDING`。 |

---

## 二、檔案變更清單（單一作者原則，0 Deletions）

1. `app/src/main/java/com/spektrashoot/app/library/PendingCapturePolicy.kt`
   - 新增 `PendingSaveResult`（`DurableWithMetadata` / `DurableUnindexed` / `DurableSaveFailed`）
   - 新增 `writeMetadataSafely()`（temp + flush + sync + 完整性驗證 + atomic rename）
   - 新增 `escapeJson()`（支援反斜線、引號、換行、控制字元 `\u0000`..`\u001f`、Unicode）
2. `app/src/main/java/com/spektrashoot/app/library/CapturePersistencePolicy.kt`
   - `metadata()` 採用強固的 `escapeJson()`
3. `app/src/main/java/com/spektrashoot/app/library/FilmRollUseCase.kt`
   - `persistPendingCapture` 回傳 `PendingSaveResult`，透過 `writeMetadataSafely` 發布
   - `CaptureOutcome` 擴充 `pendingResult`
   - `captureWithoutDevelopment` catch-all 遵守結構化並發，`CancellationException` 以 `NonCancellable` 保障持久檔後 rethrow
4. `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt`
   - `captureWithFilmRollMode` catch-all 遇 `CancellationException` 明確 rethrow
5. `app/src/test/java/com/spektrashoot/app/PendingCaptureTest.kt`
   - 增加 Gate C1-C 安全發布、覆寫拒絕、跳脫特殊字元/Unicode、型別區分等測試
6. `app/src/test/java/com/spektrashoot/app/CapturePersistenceInvariantTest.kt`
   - 增加特殊字元與引號之 JSON 解析有效性測試
7. `app/src/test/java/com/spektrashoot/app/FrameCommitCancellationTest.kt`
   - 增加協程取消不被吞沒測試
8. `app/src/androidTest/java/com/spektrashoot/app/RealRoomLastFrameConcurrencyInstrumentedTest.kt` (NEW)
   - Gate C1-B 真實 Android Room + 檔案系統端對端整合測試
9. `docs/engineering/SKILL_ROUTING_LOG.md`
   - 記錄 Gate C1 執行的 Skills 路由日誌
10. `.agent-state/R95_RUN_STATE.json`
    - 更新至五大閘門完成態
