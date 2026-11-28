# SpektraShot R9.7 — 回歸證據包（V6 P0/P1 切片完成後）

本檔案記錄 **單一 source SHA** 上實際執行過的每一項驗證，以及可重現的指令與日誌路徑。
所有數字都是本次執行實測結果，不是沿用舊值。

---

## 1. Source identity

| 項目 | 值 |
|---|---|
| Repository | `juhjuhx/spektrashot-android` |
| Branch | `feat/r9-7-integration-recovery` |
| PR | #31 |
| Source SHA | `72b1ce1f7901c9c0ed97fb4540a43674f2f7cd8a` |
| Worktree | `D:/666/spektrashot-canonical/integration-new` |
| Base (main) | `8e019467145844dc226699c2748bb3a4ead34100` |
| versionName / versionCode | `R9.4.0-alpha` / `14` |

本輪提交鏈（由舊到新）：

```
9514183  V6 基線
9ec121d  R97-P0-01 + R97-P0-03  匯出來源完整性 + 成品身份驗證
7143a4f  狀態同步
eb7ec11  R97-P0-02              metadata 佔位回收
705db05  R97-P1-01              Contact Sheet 單一真相來源
2d3b54a  狀態同步
c97408b  R97-P1-03              metadata 嚴格型別驗證
de9b649  狀態同步
2b75621  R97-P1-02              JPEG 內容完整性
6c5a608  R97-P0-04              故障注入回歸
72b1ce1  狀態同步（本證據包對應 HEAD）
```

---

## 2. JVM 單元測試

| 欄位 | 值 |
|---|---|
| Command | `./gradlew :app:testDebugUnitTest --no-daemon` |
| Exit code | `0` |
| tests | **689** |
| failures | 0 |
| errors | 0 |
| skipped | 0 |
| Log | `/d/666/.spektrashot/logs/R97-QA-01-full-gate.log` |

本輪新增的測試類（合計 **92** 條，數字取自 `app/build/test-results/testDebugUnitTest/*.xml`）：

| 測試類 | 條數 | 對應缺陷 |
|---|---|---|
| `FilmRollExportSourceTest` | 12 | 已顯影照片不得退回 RAW 原圖 |
| `ExportIdentityPolicyTest` | 13 | 匯出成品身份驗證 |
| `PendingMetadataPublicationTest` | 9 | 崩潰佔位永久墓碑 |
| `ContactSheetResultConsistencyTest` | 9 | Contact Sheet 結果雙來源 |
| `MetadataValidationStrictTest` | 19 | metadata 型別與範圍 |
| `JpegIntegrityTest` | 14 | 截斷 JPEG 被當成完成 |
| `ExportFaultInjectionTest` | 16 | 並發／崩潰／外部移動的組合 |

**更正說明**：上述幾個 commit message 內的條數（例如「10」「14」「18」）
是我在提交時憑印象寫的，與實際 XML 不符。commit 已推送且不得 force push，
故在此以實測值為準 —— 以本表與 `test-results` XML 為唯一可信來源。

---

## 3. Lint

| 欄位 | 值 |
|---|---|
| Command | `./gradlew :app:lintDebug --no-daemon` |
| Exit code | `0` |
| Result | PASS（無新增 error） |

---

## 4. Native（C++ / CMake）

| 欄位 | 值 |
|---|---|
| Command | `./gradlew :app:externalNativeBuildDebug --no-daemon` |
| Exit code | `0` |
| Result | BUILD SUCCESSFUL |
| 產物 | `lib/arm64-v8a/libspektrafilm_engine.so`（4,742,104 bytes） |
| APK 內 native 庫總數 | 4 |

---

## 5. Emulator Instrumentation（Android 14 / API 34）

| 欄位 | 值 |
|---|---|
| Device | `emulator-5554`，`sdk_gphone64_x86_64`，API 34，1080×1920 |
| AVD | `spektra_r95_test` |
| Install | `adb install -r -t app-debug.apk` + `app-debug-androidTest.apk` |
| Command | `adb shell am instrument -w -r com.spektrashoot.app.debug.test/androidx.test.runner.AndroidJUnitRunner` |
| Result | **OK (26 tests)** |
| Log | `/d/666/.spektrashot/logs/R97-QA-instrument.log` |

**注意（重要）**：`./gradlew :app:connectedDebugAndroidTest` 在本機無法 attach
（回報 `Starting 0 tests` / `failed to attach`），這是 Gradle runner 與此
emulator 的連線問題，**不是測試失敗**。手動 `am instrument` 是已驗證可用的路徑，
CI 若要用 instrumentation 必須採用同樣的手動呼叫方式。

其中 `PendingMetadataAndroidInstrumentedTest` 的 14 條在真實 API 34 檔案系統上
驗證了 metadata 發布：`Files.createLink` 被 SELinux 拒絕（EACCES）時，
獨佔建立 + 原子改名的回退路徑確實可用。

---

## 6. APK

| 欄位 | 值 |
|---|---|
| Path | `app/build/outputs/apk/debug/app-debug.apk` |
| SHA-256 | `71c954f6e649ed198e85e91a33c924dce7e51e50023a773311402153613430b4` |
| Size | 85,534,749 bytes |
| Signing | debug key，`C=US, O=Android, CN=Android Debug` |
| Cert SHA-256 | `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | **INTERNAL_TEST_ONLY** |

APK 未提交進版本庫（86MB，AGENTS.md 禁止）。

---

## 7. 本輪修復的缺陷與根因

### R97-P0-01 — 已顯影照片退回 RAW 原圖
`selectExportSource` 在 `processedAssetUri` 缺失時回傳 `originalAssetUri`，
於是 DNG 位元組被寫成 `.jpg`。任何信任副檔名的工具都會誤讀。
現在只接受「終態已顯影 + processed 資產 + JPEG 家族副檔名」，
原圖匯出改為獨立的明確操作（`ExportSourceKind`）。

### R97-P0-03 — 匯出成品身份未驗證
檔名是確定性的 `<rollId>_frame_<n>.jpg`，使用者換掉該檔或寫入中斷，
系統仍宣告「第 n 格已匯出」。現在以 sidecar 驗證 rollId / frameNumber /
來源身份 / 位元組長度 / JPEG 結構，不符則 fail closed，不覆寫使用者檔案。
sidecar 升級到 v2 並記錄 `outputByteLength`，v1 仍可驗證。

### R97-P0-02 — 崩潰佔位變成永久墓碑
`publishByExclusiveCreateThenRename` 在 claim 與 rename 之間死亡會留下 0-byte
檔案，而 `writeMetadataSafely` 的 `exists()` 快速防護讓它永久阻擋重試。
該張照片永遠停在 `DURABLE_UNINDEXED`，Orphan 對帳也掃不到。
現在以 `placeDisposition()` 區分 FREE / OCCUPIED / STALE_PLACEHOLDER，
只有「0-byte 且超過 60 秒」才視為崩潰殘留並接管。

### R97-P1-01 — Contact Sheet 結果雙來源
重試分支寫入**合併後**狀態，卻用**本輪** `allSuccess` 決定回傳值。
「本輪全成功 + 舊頁仍失敗」會回報 `success=true` 而 `overallStatus="partial"`。
現在 `deriveExportResult()` 是唯一建構結果的路徑，兩分支共用。

### R97-P1-03 — metadata 型別驗證過寬
只檢查欄位存在且非 null。`sizeBytes:-1` 讓任何長度都算足夠；
`sizeBytes:"abc"` 被 `optLong` 轉成 0；`photoId:123` 變成字串 "123"。
現在要求明確型別與範圍（`[0, 512MB]`），並回報具體 `Reason`。

### R97-P1-02 — 截斷 JPEG 被當成完成
只驗證檔頭 FF D8 FF。斷電／滿盤／process 被殺會留下開頭正確、內容殘缺的檔案，
它通過驗證、計入成功，而且因為系統認為已完成，永遠不會重試。
現在同時要求 SOI 與 EOI，只讀頭 3 bytes 與尾 4KB。

### 順帶修正：我自己寫的不穩定測試
`JniTransactionLockTest.cancellation inside transaction releases lock` 原本靠
`Thread.sleep(100)` 等背景執行緒取鎖，單獨跑 3/3 過、全量跑失敗。
改為 CountDownLatch 明確同步，並斷言中斷後鎖確實已釋放。

---

## 8. 尚未完成 / 外部阻塞

| 項目 | 狀態 | 說明 |
|---|---|---|
| R97-CI-01 GitHub Actions | **EXTERNAL** | 所有 run 在 job 開始前即失敗，annotation 為帳務／額度問題。非 workflow 缺陷。 |
| R97-CI-02 Instrumentation CI job | **BLOCKED** | 需要 `workflow` OAuth scope（目前 token 僅 `gist/read:org/repo`），且需先解決帳務。 |
| R97-OCR-01/02 OpenCodeReview | **NOT_STARTED** | 需先確認本機是否安裝 `ocr` CLI 及可處理私有碼的 provider。 |
| R97-LB-01 實機驗收 | **EXTERNAL** | 無 X200 Pro / MIAD01 實機。 |
| TASK 08 Vulkan 效能 | **DEVICE_PENDING** | 無實機無法量測，不得宣稱任何百分比。 |
| Level B 驗收 | **DEVICE_PENDING** | 同上。 |

---

## 9. 結論

在 source SHA `72b1ce1` 上：

- JVM 689/689 通過
- Lint 通過
- Native CMake 通過
- Emulator instrumentation 26/26 通過
- APK 可建置、可簽章、可安裝

因此狀態為 **R9.7_ENGINEERING_PREVIEW_VERIFIED_ON_EMULATOR**，
並同時保持 **DEVICE_ACCEPTANCE_PENDING** 與 **VULKAN_PERF_UNMEASURED**。

不對外宣稱 Production Ready。尚未取得 ChatGPT CODE APPROVED，未執行 merge。
