# R97-APK-01 — APK Build Receipt

本檔案記錄一個**特定 source SHA** 上建置出來的 APK 身份。所有數字都是
本次實際建置後量測，不是沿用舊值。

> 這份回執已被 R97-QA-01 / QA-02 之後的 source 取代。
> 現行回執見 §7（source SHA `efe2bff`）；§1–§6 保留為 `7794fff` 的歷史記錄。

---

## 1. Source identity（7794fff，歷史）

| 項目 | 值 |
|---|---|
| Repository | `juhjuhx/spektrashot-android` |
| Branch | `feat/r9-7-integration-recovery` |
| PR | #31 |
| Source SHA | `7794fff7b06c3a31969fa60efb8b840cf1ede3cd` |
| Worktree | `D:/666/spektrashot-canonical/integration-new` |
| Build command | `./gradlew clean :app:assembleDebug --no-daemon` |
| Build exit | `0`（BUILD SUCCESSFUL in 6m 41s） |
| Log | `/d/666/.spektrashot/logs/R97-APK-01-build.log` |

---

## 2. APK identity（7794fff，歷史）

| 欄位 | 值 |
|---|---|
| Path（建置輸出） | `app/build/outputs/apk/debug/app-debug.apk` |
| Path（版本化留存） | `AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/artifacts/R9.7-7794fff/app-debug-7794fff.apk` |
| SHA-256 | `b33270b14354478bad296e0f00356ae0d2190b32eafa0e839d93ffa53c75548b` |
| Size | 84,969,575 bytes |
| Package | `com.spektrashoot.app.debug` |
| versionName | `R9.4.0-alpha` |
| versionCode | `14` |
| minSdk / targetSdk / compileSdk | 30 / 36 / 36 |
| Signing | debug key，`C=US, O=Android, CN=Android Debug` |
| Cert SHA-256 | `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | **INTERNAL_TEST_ONLY** |

APK 本身不進版本庫（`.gitignore:11` 的 `*.apk`，且 85MB 不適合入庫）。
本檔案與 `EVIDENCE_BUNDLE_V6.md` 是它的身份憑證。

---

## 3. Native libraries

APK 內含 4 個 `.so`，全部 `arm64-v8a`：

| Library | Bytes |
|---|---|
| `libspektrafilm_engine.so` | 4,742,104 |
| `libimage_processing_util_jni.so` | 32,528 |
| `libandroidx.graphics.path.so` | 10,096 |
| `libsurface_util_jni.so` | 4,896 |

`libspektrafilm_engine.so` 是本專案的 SpektraLab C++ 引擎，由
`:app:externalNativeBuildDebug` 從 `app/src/main/cpp` 建出。

---

## 4. 驗證結果（7794fff，歷史）

| Gate | 結果 | 證據 |
|---|---|---|
| JVM 單元測試 | **705 / 705 PASS**（0 failures / 0 errors / 0 skipped） | `R97-OCR-02-gate.log` |
| Lint | PASS | 同上 |
| Native CMake | PASS | 同上 |
| assembleDebug | PASS | `R97-APK-01-build.log` |
| Emulator Instrumentation | **OK (26 tests)** | `R97-APK-01-instrument.log` |

Instrumentation 在 API 34 emulator（`emulator-5554`，`sdk_gphone64_x86_64`，
1080×1920）上，以**這個 APK** 安裝後執行：

```
adb install -r -t app-debug.apk
adb install -r -t app-debug-androidTest.apk
adb shell am force-stop com.spektrashoot.app.debug
adb shell am instrument -w -r \
  com.spektrashoot.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

`./gradlew :app:connectedDebugAndroidTest` 在本機無法 attach，屬 Gradle runner
與此 emulator 的連線問題，不是測試失敗；手動 `am instrument` 是已驗證路徑。

---

## 5. 建置差異說明

同一 source SHA 曾產生兩個不同大小的 APK：

- `70840fe2…`，85,536,789 bytes —— 增量建置
- `b33270b1…`，84,969,575 bytes —— `clean` 後重建（§2 採用這個）

差異來自增量建置殘留的中間產物，不是程式碼不同。回執一律採用
`clean` 重建的結果，因為那才完全由 source SHA 決定。若要重現，
必須用 `./gradlew clean :app:assembleDebug`。

---

## 6. 狀態（7794fff）

- `R9.7_ENGINEERING_PREVIEW_VERIFIED_ON_EMULATOR`
- `DEVICE_ACCEPTANCE_PENDING`（無 X200 Pro / MIAD01 實機）
- `VULKAN_PERF_UNMEASURED`（無實機無法量測，不宣稱任何效能數字）

**不宣稱 Production Ready。** 未取得 ChatGPT CODE APPROVED，未執行 merge。

---

## 7. 現行回執 — source SHA `efe2bff`

R97-QA-01（發布所有權協定）與 R97-QA-02（實機產品回歸）之後重新建置。

### 7.1 Source identity

| 項目 | 值 |
|---|---|
| Branch | `feat/r9-7-integration-recovery` |
| PR | #31 |
| Source SHA | `efe2bff9986c80c062e84cbb0564b4138b8a528d` |
| Worktree | `D:/666/spektrashot-canonical/integration-new` |
| Build command | `./gradlew clean :app:assembleDebug --no-daemon` |
| Build exit | `0`（BUILD SUCCESSFUL in 2m 27s，44 tasks all executed） |
| Log | `/d/666/.spektrashot/logs/R97-QA-02-cleanbuild.log` |

### 7.2 APK identity

| 欄位 | 值 |
|---|---|
| Path（建置輸出） | `app/build/outputs/apk/debug/app-debug.apk` |
| Path（版本化留存） | `AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/artifacts/R9.7-efe2bff/app-debug-efe2bff.apk` |
| SHA-256 | `e0b672143f67e214672efdaa080a9dea3fa30cedac106831e5409304d7ee5cbb` |
| Size | 84,969,575 bytes |
| Package | `com.spektrashoot.app.debug` |
| versionName | `R9.4.0-alpha` |
| versionCode | `14` |
| minSdk / targetSdk / compileSdk | 30 / 36 / 36 |
| Signing | debug key，`C=US, O=Android, CN=Android Debug` |
| Cert SHA-256 | `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | **INTERNAL_TEST_ONLY** |

Native libraries 與 §3 相同（4 個 arm64-v8a `.so`，
`libspektrafilm_engine.so` 4,742,104 bytes）。

大小與 `7794fff` 完全相同（84,969,575 bytes）而 SHA-256 不同 ——
本輪改動全在測試碼（`ProductRegressionInstrumentedTest.kt` 為 androidTest，
`PublishOwnershipPolicyTest.kt` 為 test）與 `PendingCapturePolicy.kt` 的
內部邏輯，未改變 `:app:assembleDebug` 的輸入集合，因此大小重合；
內容仍不同，故 SHA-256 不同。

### 7.3 驗證結果（同一 source SHA）

| Gate | 結果 | 證據 |
|---|---|---|
| JVM 單元測試 | **717 / 717 PASS**（0 failures / 0 errors / 0 skipped） | `R97-QA-02-gate.log` |
| Lint | PASS | 同上 |
| assembleDebug | PASS | `R97-QA-02-cleanbuild.log` |
| assembleDebugAndroidTest | PASS | `R97-QA-02-gate.log` |
| Emulator Instrumentation | **OK (34 tests)** | `R97-QA-02-clean-instrument.log` |

34 = 既有 26 條 + 新增 `ProductRegressionInstrumentedTest` 8 條。
Instrumentation 以**這個 APK** 安裝後執行，`am force-stop` 後重跑，
在同一份 clean 產物上得到 `OK (34 tests)`。

### 7.4 狀態

- `R9.7_ENGINEERING_PREVIEW_VERIFIED_ON_EMULATOR`
- `DEVICE_ACCEPTANCE_PENDING`（無 X200 Pro / MIAD01 實機）
- `VULKAN_PERF_UNMEASURED`（無實機無法量測，不宣稱任何效能數字）

**不宣稱 Production Ready。** 未取得 ChatGPT CODE APPROVED，未執行 merge。
