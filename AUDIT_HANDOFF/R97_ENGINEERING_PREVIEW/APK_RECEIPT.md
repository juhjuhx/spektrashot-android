# R97-APK-01 — APK Build Receipt

本檔案記錄一個**特定 source SHA** 上建置出來的 APK 身份。所有數字都是
本次實際建置後量測，不是沿用舊值。

---

## 1. Source identity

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

## 2. APK identity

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

## 4. 驗證結果（同一 source SHA）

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
- `b33270b1…`，84,969,575 bytes —— `clean` 後重建（**本回執採用這個**）

差異來自增量建置殘留的中間產物，不是程式碼不同。回執一律採用
`clean` 重建的結果，因為那才完全由 source SHA 決定。若要重現，
必須用 `./gradlew clean :app:assembleDebug`。

---

## 6. 狀態

- `R9.7_ENGINEERING_PREVIEW_VERIFIED_ON_EMULATOR`
- `DEVICE_ACCEPTANCE_PENDING`（無 X200 Pro / MIAD01 實機）
- `VULKAN_PERF_UNMEASURED`（無實機無法量測，不宣稱任何效能數字）

**不宣稱 Production Ready。** 未取得 ChatGPT CODE APPROVED，未執行 merge。
