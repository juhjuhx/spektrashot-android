# R9.2-C — 快門體驗與連拍基礎（擷取狀態與顯影狀態分離）

**Branch:** `feat/r9-2-post-print-tone`（承接 R9.2-A commit `3d13c5f`）
**Status:** CODE_DONE / 本機 CI-equivalent GREEN / **PR #14 CI `41997544148` SUCCESS（job `127144318874`, 16/16 steps）** / DEVICE_PENDING
**Runner APK SHA-256:** `80de748beba8c53e5190ba29f070644c3e88db724dd852174a69d6f2652a2910`
（PR #14 head `9c394ca` job log `sha256sum`；與本機 `7c740c11...` 不同為正常）
**日期:** 2026-11-05

---

## 1. 這一片解決什麼（使用者可操作的結果）

| 之前（實際缺陷） | 之後（R9.2-C） |
| --- | --- |
| `CameraManager.takePhoto` 以 600ms `SHUTTER_DEBOUNCE_MS` **默默 return**，連續點擊被丟掉且使用者不知道 | 明確的擷取佇列 backpressure（`MAX_PENDING=3`），超過才回報「快門過於頻繁」，不再靜默丟事件 |
| 快門按鈕被 `viewModel.isProcessing`（SPECTRAL 顯影旗標）鎖住，GPU 慢就按不了 | 擷取回饋狀態（`CaptureQueuePolicy.Feedback`）與顯影/存檔狀態分離；按下立即觸覺 + 變色回饋 |
| 檔名只用 `System.currentTimeMillis()`，同一毫秒連拍會互相覆蓋 | `CaptureQueuePolicy.fileName(prefix, stamp, sequence, ext)` 加單調序號；`.dng` 副檔名不被改成 `.jpg` |
| Photo ID 只用時間戳 | `CaptureQueuePolicy.photoId(...)` 獨立命名空間 + 單調序號，10,000 次不碰撞（有 JVM 測試） |
| 失敗仍可能感覺像成功 | 狀態機 `IDLE → PRESSED → SAVING → COMMITTED / FAILED`；失敗由 ViewModel 明確 `notifyCaptureFailed()`，且 Frame Reservation 未 Commit 就不消耗容量 |

**關鍵分離**：擷取名額在「CameraX 檔案寫入完成」時就釋放，不等 SPECTRAL 顯影、不等 Room Frame Commit。
因此「拍照 → 檔案存好 → 立刻再按下一張」是可行的，UI 不會等待完整光譜運算。

## 2. 誠實邊界（刻意不做）

- **未實作 ZSL / HAL multi-frame / 機械過片動畫**：`Advance.MANUAL`、Burst、ZSL 留給後續切片；
  本片只建立可驗證的 queue / feedback / 唯一命名基礎。
- **不捏造「快門延遲降低 X%」**：沒有實機量測就不寫數字。`CAPTURE_MODE_MINIMIZE_LATENCY`
  早已是 AUTO 的既有決策，本片沒有改變它。
- **不平行 Native render**：JNI global Result Slot 共用，擷取佇列只排 CameraX 檔案寫入，
  不排 Vulkan 工作（符合 m06518 §R9.2 的硬性限制）。
- **不碰既有使用者照片 / Room 資料**：只改新拍攝的檔案命名與回饋狀態。

## 3. 變更檔案

| 檔案 | 變更 |
| --- | --- |
| `app/src/main/java/com/spektrashoot/app/camera/CaptureQueuePolicy.kt` | 新增：純 Kotlin 政策（admit / fileName / photoId / Feedback / isBusy / Advance） |
| `app/src/test/java/com/spektrashoot/app/CaptureQueuePolicyTest.kt` | 新增 12 個 JVM 測試 |
| `app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt` | 移除 600ms debounce；新增 `pendingCaptures` / `captureSequence` / `captureFeedback` / `onCaptureFeedbackChanged` / `notifyCaptureCommitted()` / `notifyCaptureFailed()` / `releaseCaptureSlot()`；`takePhoto` 與 `captureRawDng` 所有終端路徑都釋放名額；JPEG 與 DNG 檔名都帶序號 |
| `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt` | `LocalHapticFeedback` + `HapticFeedbackType.LongPress`；快門不再被 `isProcessing` 禁用；以 `captureFeedback` 驅動變色/進度；DisposableEffect 同時還原兩個 callback |
| `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt` | `captureIdSequence`；兩處 `photoId` 改用政策；SingleShot 預覽成功/失敗與 FilmRoll Frame Commit 成功/失敗分別呼叫 `notifyCaptureCommitted/Failed` |
| `app/build.gradle.kts` | versionCode 11 / versionName `R9.2.1-alpha` |

## 4. TDD 證據

- **RED**：`./gradlew :app:testDebugUnitTest --tests '*CaptureQueuePolicyTest' --no-daemon`
  → `e: ...CaptureQueuePolicyTest.kt:3:36 Unresolved reference 'CaptureQueuePolicy'.`（BUILD FAILED，原因正確）。
- **GREEN**：同指令 BUILD SUCCESSFUL 36s，12/12。
- 重點測試：`admitAcceptsUpToMaxPending`、`rejectedAdmissionCarriesReasonAndDoesNotGrowQueue`、
  `fileNameIsUniqueEvenWithIdenticalTimestamp`（200 個同毫秒檔名全唯一）、
  `photoIdNeverCollidesAcrossTenThousandSequences`、`feedbackTransitionsAreHonestAndTerminal`、
  `failedCaptureDoesNotConsumeFrameCapacity`。

## 5. 本機驗證（真 Gradle）

- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --tests '*CaptureQueuePolicyTest' --no-daemon --stacktrace` → BUILD SUCCESSFUL 50s。
- `./gradlew :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace`
  → BUILD SUCCESSFUL；**211 JVM tests / 0 failures / 0 errors / 0 skipped**（23 classes）；
  Lint 0 errors（84 Warning / 2 Hint）。
- `:app:clean` 獨立 invocation → `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
  含 Native CMake arm64-v8a；版本化 APK 見 §7。

## 6. 與既有檔案的相容性

- `SHUTTER_DEBOUNCE_MS` 常數移除後，`lastShutterMs` 欄位一併刪除，無殘留引用。
- `captureRawDng` 的 4 個終端路徑（能力不足 / unbind timeout / 成功 / 失敗）
  都經由 `takePhoto` 包裝的 `onSuccess`/`onError`，名額必定釋放。
- 既有 `SpektraShotViewModel.isProcessing` 仍用於 SingleShot 預覽的進度顯示，
  只是不再禁用快門按鈕 —— 兩個狀態各司其職。

## 7. 版本化 APK 與交付

`dist/SpektraShot-R9.2-alpha-debug.apk` 現在是**本分支最新**的 R9.2 產物
（versionCode 11 / `R9.2.1-alpha`，全新 clean build 3m18s / 59 tasks，
**84,412,401 bytes / SHA-256 `7c740c11f231a8f9282b0488022d4fe9536470711a3743497d849abf9f922fbc`**），
不是把舊檔改名冒充；`lib/arm64-v8a/libspektrafilm_engine.so` 已驗證打包。

**SHA 隔離表（皆為不同真實產物，絕不混同）：**

| 產物 | versionCode | SHA-256 | 說明 |
| --- | --- | --- | --- |
| R9.2-A 本機（commit `3d13c5f`） | 10 | `9823517373c19f9f2f91b22269e26ad1f3a8a2f17a4188182dae074b02a37535` | 歷史切片 A 產物，84,396,017 bytes |
| R9.2-A Runner（PR #14） | 10 | `4fd0d2e28d6e76f3e8cd1c1742202316e71bc30fb4d1d3f93375801cc209578b` | CI 產物（不同 signer/time/env） |
| **R9.2-C 本機（本切片，最新）** | **11** | **`7c740c11f231a8f9282b0488022d4fe9536470711a3743497d849abf9f922fbc`** | **84,412,401 bytes，現行 dist/ 檔** |
| R9.1-alpha 本機 | 9 | `44ad5eae41817ecd403f86133bc88df33d7492e08f547343bd0dad204e37fe92` | 前一里程碑 |
| R9.1 Runner（PR #13） | 9 | `6a94035948f975b063aac36292b32b8fec3f5ad31266bc12b45fd50106170ecf` | CI 產物 |
| R7 Functional Alpha | 1 | `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358` | 唯一原始基線 APK |

Runner 與本機 SHA 不同為正常（不同簽章/時間/環境）；本機兩次 clean build 也因
versionCode 與時間不同而產生不同 SHA，兩者都是真實建置。

## 8. 下一動作

R9.2 剩 `R9.2-B`（固定 benchmark fixture + GPU/CPU 計時，opt-in、不捏造數字）
與 `R9.2-GATE`（最終 APK / CI / 完整驗收表），之後進 R9.3（RAW/computational）。
所有 DEVICE_PENDING 項目（X200 Pro / MIAD01 實機快門延遲、連拍體感、觸覺回饋）
維持誠實標記。
