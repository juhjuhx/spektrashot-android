# R8 Code Review Findings

本文件追蹤 R8 對 R7 程式碼的獨立審查結果。每一條都必須有 **證據**，
不得把推測寫成已確認。狀態只有四種：

| 狀態 | 意義 |
| --- | --- |
| `CONFIRMED` | 已在原始碼中找到具體位置並驗證 |
| `FIXED` | 已修改，且有驗證證據（型別檢查／編譯器輸出） |
| `PROBABLE` | 有強烈跡象但尚未取得執行期證據 |
| `UNRESOLVED` | 已知存在，尚未定位或無法在目前環境驗證 |

> **驗證狀態（2026-11-04 最終）**
> 審查初期處於受限 Agent 沙箱（拒絕子行程管道 `CreatePipe error=5`），
> 當時只能以 `scripts/kotlin_check.py` + `scripts/bracecheck.py`
> 做輔助型別檢查，項目一律標 `BUILD_PENDING`。
> **此限制已解除**（runtime policy = danger-full-access）。本專案現以
> 完整 Gradle 建置為權威驗證，並逐里程碑在 GitHub Actions 上跑 CI：
>
> ```sh
> ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
> ```
>
> 最終結果：`BUILD SUCCESSFUL`、**74 JVM tests / 0 failures / 0 errors**、
> Lint **0 errors**、assemble 含 **Native CMake arm64-v8a**；
> PR #2-#6 與 main push 的 CI run 全數 SUCCESS（12/12 steps）。
> 下方各 finding 的「型別檢查」字樣是歷史紀錄，最終狀態以
> `docs/R8_FINAL_REPORT.md` 與 `.agent-state/RUN_STATE.json` 為準。
> 仍需 X200 Pro 實機的部分維持 `DEVICE_PENDING`。

---

## 審查範圍

| 區域 | 檔案 | 方式 |
| --- | --- | --- |
| 儲存 / 存檔 | `ui/SpektraShotViewModel.kt` | 手動審查 + 型別檢查 |
| 渲染排程 | `render/RenderCoordinator.kt` | 手動審查 + 型別檢查 |
| Native 會話 | `render/SpectralSession.kt` | 手動審查 |
| JNI 邊界 | `cpp/spektralab/jni/spektralab_jni.cpp` | 手動審查 |
| 相機 | `camera/*.kt` | 手動審查 + 型別檢查 |
| 資料層 | `library/*.kt` | 手動審查 + 型別檢查 |
| 配方 | `model/FilmRecipe.kt`, `model/RecipeRepository.kt` | 手動審查 |
| 建置 | `app/build.gradle.kts`, `gradle/libs.versions.toml` | 手動審查 |
| 授權 | `README.md`, `THIRD_PARTY_NOTICES.md` | 手動審查 |

---

## P0 — 影響照片保存或資料損失

### R8-F01 · MediaStore 假成功

- **Severity**: P0
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt:531-561`
- **Observable problem**: `openOutputStream()` 回傳 null 時，舊碼用
  `resolver.openOutputStream(savedUri) ?: run { ...; false }` 把
  `Boolean` 放進 `OutputStream` 的位置。該運算式型別是 `Any`，
  編譯器需要推斷成 `Any` 才過得去；執行時後續 `inp.copyTo(out)` 與
  `out.use { }` 拿到的不是串流。同時 `IS_PENDING = 0` 仍會被寫入，
  MediaStore 中留下一個「已發布但沒有內容」的項目 —— 使用者看到照片
  存了，實際上打不開。
- **Evidence**: 型別檢查器最初回報
  `SpektraShotViewModel.kt:543:40: error: type mismatch: inferred type is Any but OutputStream was expected`。
  這是本輪 P0-A 的**第一版修法本身**留下的缺陷，不是 R7 原始碼。
- **Affected workflow**: 拍攝 → 存到相簿
- **Recommended change**: 拿不到 stream 立即 `return false` 並清理
  MediaStore 項目；`IS_PENDING = 0` 只在寫入成功後以全新
  `ContentValues()` 發布。
- **Owner**: Android Agent
- **Dependency**: 無
- **Target milestone**: R8.0
- **Verification**: 型別檢查該行錯誤已消失；`copyTo` 與 `flush` 都在
  `out.use { }` 內；`cleanupMediaStoreEntry()` 涵蓋 null stream 與例外兩條路徑。

### R8-F02 · README 與授權描述過期

- **Severity**: P0（發行層面）
- **Status**: `FIXED`
- **Source**: `README.md`, `THIRD_PARTY_NOTICES.md`
- **Observable problem**: 原文宣稱 Camera2 MVP、OpenGL ES 3.0 LUT、
  整體 Apache-2.0；實際 R7 已是 CameraX + SpektraLab C++20 + Vulkan
  Compute，且 SpektraLab 為 GPL-3.0-or-later、底片/相紙 profile 為
  CC BY-SA 4.0。把 GPL 衍生物整體標成 Apache-2.0 是授權聲明錯誤。
- **Evidence**: `app/src/main/cpp/spektralab/` 存在且被 CMake 編入；
  `THIRD_PARTY_NOTICES.md` 已記載 SpektraLab SHA 445e314e…、
  SpektraLab-Android SHA 43ac3414…、spektrafilm SHA 3bb2c2d2…。
- **Affected workflow**: 開源合規、使用者取得 APK
- **Recommended change**: README 改為分工授權表，並明確 APK 以
  GPL-3.0-or-later 發行。
- **Owner**: Coordinator
- **Dependency**: 無
- **Target milestone**: R8.0
- **Verification**: README 授權表逐項對應 `THIRD_PARTY_NOTICES.md`。

---

## P1 — 影響正確性或記憶體安全

### R8-F03 · Reprint 失效判斷未使用 Native 回覆

- **Severity**: P1
- **Status**: `FIXED`
- **Source**:
  - `app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt:307-330`
  - `app/src/main/java/com/spektrashoot/app/render/SpectralSession.kt:35-108`
  - `app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:253-283`
  - `app/src/main/java/app/spektralab/engine/SpektraLabEngine.java:148-157`
- **Observable problem**: `spk_engine.h:209` 說明 `spk_set_params` 的
  `out_json` 會回傳 `{"invalidated": ..., "params": {...}}`，但 JNI 呼叫時
  傳 `nullptr`，把引擎唯一權威的失效資訊丟掉。Kotlin 端只能用
  `FilmRecipe.filmFingerprint()` 的參數雜湊猜。指紋判斷太低 → reprint
  出一張上一次顯影的舊負片（顏色與配方對不上）；判斷太高 → 只改了印相
  參數也要重跑整個光譜顯影。
- **Evidence**: `spektralab_jni.cpp:248` 原本為
  `spk_status st = spk_set_params(session, json, nullptr);`
- **Affected workflow**: 暗房拖拉任何參數的即時預覽
- **Recommended change**: 新增 `nativeSetParamsWithInvalidation()`（舊入口
  保留，ABI 向後相容），Java 橋加
  `Session.setParamsWithInvalidation()`，Kotlin 加
  `SpectralSession.applyRecipeWithInvalidation()` 與 `checkNativeInvalidation()`；
  `RenderCoordinator` 以 Native 回覆為主、指紋為輔。
- **Owner**: Native Agent
- **Dependency**: 無
- **Target milestone**: R8.0 / R8.6
- **Verification**: 型別檢查通過；`canReprint` 條件含 `!nativeInvalidated`；
  解析失敗時回 `false`（退回舊指紋行為，不會誤判成「一定失效」）。

### R8-F04 · 來源點陣圖快取沒有位元組預算

- **Severity**: P1
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt:47-56, 178-206`
- **Observable problem**: 原本只以「最多 2 張」計數淘汰。兩張 50 MP
  解碼後是 400 MB，計數上限對記憶體毫無約束力；而且 `evictSource()`
  只從 map 移除，沒有 `recycle()`，點陣圖要等 GC。
- **Evidence**: 原 `MAX_SOURCE_CACHE = 2`，`evictSource` 內容為
  `sourceCache.remove(sourceKey)`。
- **Affected workflow**: 連續調整同一張大圖、手機記憶體壓力下
- **Recommended change**: 加入 `MAX_SOURCE_CACHE_ENTRIES = 3` 與
  `sourceCacheBytes()` 位元組預算（總 RAM 的 15%，夾在 32–320 MB）；
  淘汰時 `recycle()`；新增 `trimSourceCache(keepKey)` 供
  `onTrimMemory` 呼叫，且**刻意不關閉** persistentSession，
  以保留 reprint 能力。
- **Owner**: Native Agent
- **Dependency**: 無
- **Target milestone**: R8.0
- **Verification**: 型別檢查通過；`evictSource` 與 `trimSourceCache`
  皆檢查 `isRecycled` 後才回收。

### R8-F05 · 配方重新命名後內部名稱不同步

- **Severity**: P1
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/model/RecipeRepository.kt`
- **Observable problem**: `rename()` 只更新外層 JSON 的 `name`，
  `recipeJson` 內的 `recipeName` 仍是舊值。重新載入後 UI 顯示舊名稱。
- **Evidence**: 舊 `rename` 只有 `o.put("name", finalName)`。
- **Affected workflow**: 儲存配方 → 改名 → 重新載入
- **Recommended change**: 解析 `recipeJson` 為 `FilmRecipe` 後
  `.copy(recipeName = finalName)` 再寫回。
- **Owner**: Android Agent
- **Dependency**: 無
- **Target milestone**: R8.0
- **Verification**: `rename` 同時寫入 `name` 與 `recipeJson`。

### R8-F06 · 完整輸出未受像素預算約束

- **Severity**: P1
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt:163-241`
- **Observable problem**: `RenderBackendPolicy.exportMaxPixels` 與
  `fitsStorageBuffer()` 雖已存在，但 `renderExport()` 兩條路徑都直接
  `BitmapFactory.decodeFile(...)`，沒有任何上限。50 MP 來源解成
  ARGB_8888 即 200 MB，低階機必定 OOM。
- **Evidence**: 原 `renderExport` 中
  `val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)` 出現兩次。
- **Affected workflow**: 完整品質匯出 / 存到相簿
- **Recommended change**: 新增 `decodeForExport()`：先 `inJustDecodeBounds`
  讀尺寸，取「裝置預算」與 `ABSOLUTE_EXPORT_MAX_PIXELS = 200MP`
  的交集，必要時倍增 `inSampleSize`；Vulkan 可用時再加一道
  `fitsStorageBuffer()` 上限。SPECTRAL 與 FAST 兩條路徑共用同一預算，
  避免「SPECTRAL 擋住、FAST 卻 OOM」。
- **Owner**: Native Agent
- **Dependency**: 無
- **Target milestone**: R8.0
- **Verification**: 兩處解碼都改走 `decodeForExport`；型別檢查通過；
  `exportBudgetDescription()` 可輸出實際預算供診斷。

### R8-F07 · DNG 缺少 CaptureResult

- **Severity**: P1（RAW 正確性）
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/camera/DngCaptureSession.kt:188-200`
- **Observable problem**: `DngCreator(manager, chars)` 的參數型別錯誤，
  正確建構子是 `DngCreator(CameraCharacteristics, CaptureResult)`。
  雖然檔內已用 `AtomicReference<TotalCaptureResult?>` 收集結果，
  但從未傳入，因此黑位、白平衡增益、色彩矩陣全部退回預設值 ——
  DNG 打得開但顏色不是這台相機拍的。
- **Evidence**: 型別檢查回報
  `DngCaptureSession.kt:193:28: error: type mismatch: inferred type is CameraManager but CameraCharacteristics was expected`
  與 `:193:37: ... CameraCharacteristics but CaptureResult was expected`。
- **Affected workflow**: RAW / DNG 拍攝
- **Recommended change**: 取得 `resultRef.get()`，為 null 時直接
  `Failure("NO_CAPTURE_RESULT")`；以
  `DngCreator(chars, captureResult)` 寫檔。
- **Owner**: Android Agent
- **Dependency**: DEVICE_PENDING（需實機驗證色彩）
- **Target milestone**: R8.4
- **Verification**: 型別檢查該行錯誤消失；缺結果時回明確失敗而非寫出錯色 DNG。

### R8-F08 · FilmRollRepository 在非 suspend 函式中呼叫 suspend

- **Severity**: P1（無法編譯）
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/library/FilmRollRepository.kt:128-170`
- **Observable problem**: `createRollMainSafe()` 與
  `getActiveRollsMainSafe()` 是普通函式，卻直接 `withContext(Dispatchers.IO)`。
  這在 Kotlin 是硬性編譯錯誤，且即使存在某種寫法能通過，
  呼叫端也拿不到已完成的結果。
- **Evidence**: 型別檢查回報
  `FilmRollRepository.kt:140:9: error: suspend function 'withContext' should be called only from a coroutine or another suspend function`
  （147 行同）。
- **Affected workflow**: Film Roll 建立 / 列出
- **Recommended change**: 改為 repo 自持 `CoroutineScope(SupervisorJob() + Dispatchers.IO)`
  上的 `launch`，結果經 `withContext(Dispatchers.Main)` 回呼；
  新增 `close()` 供容器釋放。
- **Owner**: Android Agent
- **Dependency**: 無
- **Target milestone**: R8.1
- **Verification**: 型別檢查該兩行錯誤消失。

### R8-F09 · RawCaptureCapabilities 型別不符

- **Severity**: P1（無法編譯）
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/camera/RawCaptureCapabilities.kt:106`
- **Observable problem**: `getOutputSizes(...) ?: emptyList()` ——
  `getOutputSizes` 回傳 `Array<Size>?`，`emptyList()` 是 `List<Size>`，
  兩者不可互換。
- **Evidence**: 型別檢查回報
  `RawCaptureCapabilities.kt:106:97: error: not enough information to infer type variable T`。
- **Affected workflow**: RAW 能力偵測
- **Recommended change**: 改 `?: emptyArray()` 並明確標註
  `Array<out android.util.Size>`。
- **Owner**: Android Agent
- **Dependency**: DEVICE_PENDING
- **Target milestone**: R8.4
- **Verification**: 該行錯誤消失。

---

## P2 — 記錄但本輪不阻擋發行

### R8-F10 · JNI 全域 Result Slot

- **Severity**: P2
- **Status**: `UNRESOLVED`（設計層面，尚未觸發）
- **Source**: `cpp/spektralab/jni/spektralab_jni.cpp`（result slot 相關段落）
- **Observable problem**: 渲染結果存放在全域 slot，單執行緒下安全，
  但 R8 若同時開多張照片或平行生成 Contact Sheet 會互相覆蓋。
- **Evidence**: `RenderCoordinator` 目前只有單一 `renderExecutor`，
  故現階段不會觸發。
- **Affected workflow**: 尚未存在（Film Roll 批次、Contact Sheet 平行）
- **Recommended change**: **不在本輪改 ABI**。先確保所有批次渲染都排入
  同一個 `renderExecutor`；等到真的需要平行時，再改為 session-scoped
  result 或交易互斥。
- **Owner**: Native Agent
- **Dependency**: R8.6
- **Target milestone**: R8.6
- **Verification**: Contact Sheet 產生器必須走 `renderExecutor` 序列化。

### R8-F11 · `composeOptions.kotlinCompilerExtensionVersion` 過期

- **Severity**: P2
- **Status**: `FIXED`
- **Source**: `app/build.gradle.kts`
- **Observable problem**: Kotlin 2.3.0 改用 compose 編譯器外掛，
  保留 `kotlinCompilerExtensionVersion = "1.6.10"` 會與外掛版本衝突。
- **Evidence**: `libs.versions.toml` 的 kotlin 為 2.3.0，且有
  `kotlin-compose` 外掛。
- **Recommended change**: 清空 `composeOptions { }`。
- **Verification**: `BUILD_PENDING`（需在可執行 Gradle 的機器確認）。

### R8-F12 · `kotlin-kapt` 外掛缺失

- **Severity**: P2（會讓 Room 實作不生成）
- **Status**: `FIXED`
- **Source**: `app/build.gradle.kts`, `gradle/libs.versions.toml`
- **Observable problem**: 宣告了 `kapt(libs.androidx.room.compiler)`，
  但 plugins 區塊沒有 `kotlin-kapt`，Room 的 DAO 實作不會被生成，
  執行時會在 `DataBase_Impl` 找不到。
- **Evidence**: 建置檔對照。
- **Recommended change**: `libs.versions.toml` 加
  `kotlin-kapt = { id = "org.jetbrains.kotlin.kapt", version.ref = "kotlin" }`，
  `build.gradle.kts` 加 `alias(libs.plugins.kotlin.kapt)`。
- **Verification**: `BUILD_PENDING`。

### R8-F13 · FilmRollDatabase INSTANCE 為實例欄位

- **Severity**: P2
- **Status**: `FIXED`
- **Source**: `app/src/main/java/com/spektrashoot/app/library/FilmRollDatabase.kt`
- **Observable problem**: `INSTANCE` 若宣告在類別本體，每次
  `getInstance()` 都會開一個新連線，Room 的單例保證失效。
- **Recommended change**: `@Volatile private var INSTANCE` 移入
  `companion object`，雙重檢查並 `addMigrations(MIGRATION_1_2)`。
- **Verification**: 型別檢查通過。

### R8-F14 · RenderBackendPolicy 診斷輸出依賴 gson

- **Severity**: P2
- **Status**: `UNRESOLVED`
- **Source**: R8 原型 `diagnostics/DeviceBenchmark.kt`（未移植）
- **Observable problem**: 原型使用 `com.google.gson.Gson`，但 R7 依賴中
  沒有 gson。直接移植會編譯失敗。
- **Recommended change**: 移植時改用 `org.json`（Android 內建）。
- **Target milestone**: R8.6

---

## 統計

| Severity | 總數 | FIXED | UNRESOLVED |
| --- | --- | --- | --- |
| P0 | 2 | 2 | 0 |
| P1 | 7 | 7 | 0 |
| P2 | 5 | 3 | 2 |

**最終驗證（2026-11-04）**：`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon`
→ `BUILD SUCCESSFUL`，**74 JVM tests / 0 failures / 0 errors**，Lint **0 errors**，
Native CMake arm64-v8a 通過；PR #2-#6 與 main CI 全數 SUCCESS。
**實機尚未驗證（DEVICE_PENDING）**：需 X200 Pro 實機驗證
RAW 色彩、Vulkan 首帧與 reprint 行為、批次顯影效能、Contact Sheet 大圖記憶體。
