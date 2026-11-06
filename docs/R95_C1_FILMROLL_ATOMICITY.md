# R9.5-C1 — Film Roll 交易原子性與並發幀號修復（F-01）

> 對應 2026-11-06 `SPEKTRASHOT_R94_INDEPENDENT_FORENSIC_AUDIT.md` §2 F-01、
> §5 T-01。狀態標記遵循 `AGENTS.md` §2（不捏造）：每一個「已修復」都對應
> 實際檔案變更與實際執行的 Gradle 輸出。

## 1. 缺陷（原始碼確認，CODE_LEVEL → 本輪執行期驗證）

| 項目 | 舊行為（origin/main `80ee9c5`） | 風險 |
| --- | --- | --- |
| 交易邊界 | `addPhotoToRoll` 4 個獨立 suspend DAO 呼叫，無 `withTransaction` | process death 落在中間 → 半成品列 |
| 格號 | `reserveNextFrame` 交易外 read-modify-write (`max(frameNumber)+1`) | 併發快門讀到同一格號 |
| 衝突策略 | `insertPhoto` / `insertFrame` 用 `OnConflictStrategy.REPLACE` | 第二張 REPLACE 覆寫第一張幀列 → 照片失去幀關聯、留孤兒原檔 |
| 計數 | `incrementExposedCount` 無條件 `+1` | `exposedCount` 與實際幀數漂移 |
| Photo ID | `photoId = "capture_${System.currentTimeMillis()}"` | 同毫秒兩次快門 id 相同 → 連 PhotoEntity 一起被 REPLACE |
| 成功判定 | 呼叫端以「沒擲例外」當成功 | Rejected 被誤報成功 |

## 2. 修復（本輪）

- 新增 `AtomicFrameCommitter.kt`（純 Kotlin，無 Android 依賴）+ `FrameCommitSink` 窄埠：
  一次曝光的所有動作收進**單一交易** `inTransaction { }`：
  讀卷 → (交易內) 由實際 `roll_frames` 算格號 → 寫 Photo → 寫 Frame → 重算計數
  → 寫第一格封面 → 寫 Recipe 快照。任一失敗即 rollback（all-or-nothing）。
- `RoomFrameCommitSink.kt`：production adapter，`RoomDatabase.withTransaction` 序列化，
  `SQLiteConstraintException`（ABORT）轉 `FrameConflictException`。
- `FilmRollDao.kt`：`insertPhoto` / `insertFrame` 改 **ABORT**；新增
  `getFrameNumbersByRoll`、`recalculateRollCounts`（由 `COUNT(*)` 重算
  exposedCount / remainingCount）、`setCoverIfBlank`、`upsertRecipeSnapshot`。
- `FilmRollRepository.addPhotoToRoll`：改為委派 committer 並回傳
  `FrameCommitResult.Committed(frameNumber)` / `Rejected(reason)`；`frameNumber`
  參數廢棄（交易內決定），舊 `reserveNextFrame` 標為 LEGACY 且不再被曝光路徑呼叫。
- `FilmRollUseCase`：`captureWithoutDevelopment` 與 `recordPhoto` 移除交易外預約，
  明確判定 `Committed` / `Rejected`；`captureWithoutDevelopment` 新增 `photoId`
  參數（預設 UUID 後備），取代毫秒 id。
- `SpektraShotViewModel`：把 `CaptureQueuePolicy.photoId(..., sequence)` 真正傳入
  （稽核指出原本算出卻 UNUSED）。

## 3. 驗證證據

| 階段 | 指令 / 結果 |
| --- | --- |
| Baseline | `git ls-remote origin main` = `80ee9c5…`；`:app:testDebugUnitTest` → 332 tests / 0 failures |
| RED | `:app:compileDebugUnitTestKotlin` → `BUILD FAILED`，30× `Unresolved reference` (新 API 不存在) |
| GREEN | `FrameCommitAtomicityTest` → 6 tests / 0 failures / 0 errors / 0 skipped |
| Mutation check | 暫時移除交易序列化/rollback 並還原 REPLACE → **3/6 tests FAIL**（證明測試真的抓得到 F-01，而非只測新 API）；檔案已還原 |
| Full Gate | `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:compileDebugAndroidTestKotlin --no-daemon` → **BUILD SUCCESSFUL in 2m32s**；338 tests / 0 failures / 0 errors / 0 skipped；Lint 0 errors；Native CMake arm64-v8a 通過；APK 產出 |

測試內容（`FrameCommitAtomicityTest`，8 執行緒 `CountDownLatch`，共用同一毫秒戳）：
1. 併發 8 次 → 8 個相異 frameNumber、8 Photo、8 Frame、`exposedCount == 8`。
2. 容量 3 + 併發 8 → 只 3 格、其餘明確 Rejected、格號不超過 capacity、計數不漂移。
3. 重複 photoId → ABORT 拒絕，既有幀列 / URI 不被覆寫，`exposedCount` 不變。
4. 交易中途衝突 → Photo / Frame / 快照 / 計數全部 rollback，卷仍為 NEW。
5. 卷不存在 / FULL → Rejected 且不碰儲存。
6. 單調序號 photoId 同毫秒不碰撞、不退化为毫秒戳。

## 4. 誠實邊界（`DEVICE_PENDING` / `RUN_PENDING`）

- JVM test 的 in-memory sink 建模 Room `withTransaction` 的序列化 + rollback；
  **Room 本身的交易序列化**由 instrumented test（無實機，RUN_PENDING）與
  code review 保證，不由本 JVM test 證明。
- 原圖永久檔在交易失敗後仍保留（不刪除、不覆寫），但**孤兒檔對帳／補登**
  尚未實作，屬 C1 下一切片（T-01 (e)）。
- F-02 / F-04 錯誤選卷、F-03 Contact Sheet 截斷、F-05 跨卷 JNI 序列化、
  F-06 鏡頭診斷 read-back 不在本切片，見 `.agent-state/R95_RUN_STATE.json` 的
  `deferredToLaterSlices` 與 `nextExactAction`。
- 本環境無 X200 Pro / MIAD01 實機，所有 HAL / FS / 像素 / 效能結論仍為
  `DEVICE_PENDING` / `PERF_UNMEASURED`；未量測不得宣稱任何效能提升百分比。

## 5. Single Writer / 敏感資料

本切片只由單一 Agent 修改 `FilmRollRepository` / `FilmRollDao` / Room schema；
未碰 `app/build.gradle.kts`、`MainActivity.kt`、`cpp/`、`.github/workflows/ci.yml`、
`gradle/libs.versions.toml`。未提交任何 Token、Keystore、照片或使用者本機設定；
Canonical 工作區的 2 個未提交檔原樣保留。無 Force Push。
