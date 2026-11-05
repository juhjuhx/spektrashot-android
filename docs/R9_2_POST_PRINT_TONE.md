# R9.2-A — 非破壞式 Post-Print Tone Pipeline（第一切片）

**Branch:** `feat/r9-2-post-print-tone`（由 `a6a73c0` R9.1-alpha HEAD 建立）
**Status:** CODE_DONE / 本機 CI-equivalent GREEN（clean build 59 tasks）/ **PR #14 CI `41992485275` SUCCESS（16/16 steps）** / DEVICE_PENDING
**APK:** `dist/SpektraShot-R9.2-alpha-debug.apk` · 84,396,017 bytes ·
SHA-256 `9823517373c19f9f2f91b22269e26ad1f3a8a2f17a4188182dae074b02a37535`
（版本化新產物；與 R9.1-alpha 本機 `44ad5eae…`、R9.1 Runner `6a940359…`、R7 `062f6ccd…` 皆不同，絕不混同）
**Runner APK SHA-256:** `4fd0d2e28d6e76f3e8cd1c1742202316e71bc30fb4d1d3f93375801cc209578b`
（PR #14 job log `sha256sum`；與本機不同為正常）
**PR:** https://github.com/juhjuhx/spektrashot-android/pull/14 （OPEN / CI-GREEN；合併順序見 §協調）

## 協調說明

main 仍在 `31b6c2b3d`，因為另一 agent 的 R9.1 draft PR #12 與本專案的 R9.1 PR #13 （CI-green、保持 open）尚待 owner/ChatGPT 選定權威分支。本分支以 `a6a73c0`（R9.1-alpha head）為基底，因此 PR #14 的 diff 目前包含整個 R9.1+R9.2 堆疊；CI 建置的是 head tree，驗證結果不受合併順序影響。**不 unilateral merge**：待 PR #13 先進 main，PR #14 的 diff 會自動縮小為單純 R9.2 切片，再合併即可。
**日期:** 2026-11-05

---

## 1. 這一片解決什麼（使用者可操作的結果）

在暗房裡多出一個「色調」分頁，提供 11 個即時 slider（曝光 / 亮度 / 對比 /
高光 / 陰影 / 白場 / 黑場 / 飽和度 / 自然飽和 / 色溫 / 色調）+ 4 個主色調曲線
預設（線性 / 柔和 S / 強 S / 褪色）+「重置色調」。

**最重要的是：拖動亮度不會重新跑 SPECTRAL/Vulkan。**
R7 以來每次改配方都走 `reprocessCurrentPhoto()` → `renderPreviewFromFile()`，
對 50MP 來源會造成明顯 lag。R9.2 把「已完成光譜顯影的 sRGB 成片」快取成
`basePreviewBitmap`，slider 只對這張圖做顯示域運算，Native 負片與印相 Session
完全不動。這正是 m06518 §R9.2 要求的「避免 Brightness-only 變動重算完整 Negative」。

## 2. 三層成像模型（刻意分離，不混合 Native 模型）

| 層 | 內容 | 執行位置 | 變更時 |
| --- | --- | --- | --- |
| Film | 曝光 / Push-Pull / DIR / 乳劑色彩密度 | SpektraLab Vulkan（光譜顯影） | 重算負片 |
| Print | 相紙 / 放大機曝光 / 濾色 / Preflash | Native `spk_reprint()` | 重用負片 |
| **Post-Print** | 亮度/對比/高光/陰影/曲線/飽和/色溫 | **純 Kotlin sRGB 顯示域**（本切片） | **只重算快取 Bitmap** |

`PostPrintTone` 不呼叫 `spk_set_params()`、不進 `toSpektraLabParamsJson()`、
不列入 `imagingFingerprint()` / `filmFingerprint()`。`PostPrintToneRecipeTest`
以 3 個測試鎖住這個不變式（亮度改變 fingerprint 不變；底片曝光改變則確實變）。

## 3. 變更檔案

| 檔案 | 變更 |
| --- | --- |
| `app/src/main/java/com/spektrashoot/app/finish/PostPrintTone.kt` | 新增：純 Kotlin data class + `toJsonString`/`fromJsonString`（org.json only） |
| `app/src/main/java/com/spektrashoot/app/finish/PostPrintTonePolicy.kt`（同檔） | 新增：clamp / isNeutral / 256 級單調 LUT / `applyToPixels`（條帶就緒的純運算） |
| `app/src/main/java/com/spektrashoot/app/finish/PostPrintToneRenderer.kt` | 新增：Android Bitmap 轉接，4M 像素/條帶，HARDWARE bitmap 安全降級 |
| `app/src/main/java/com/spektrashoot/app/model/FilmRecipe.kt` | 新增 `postPrintToneJson`；SCHEMA_VERSION 5→6；toJson/fromJson 向後相容 |
| `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt` | `postPrintTone` 狀態、`basePreviewBitmap`、`toneGeneration` 合併過時請求、`updatePostPrintTone()`、`setNativePreview()`；`composeFileInPlace` 合併成單次解碼→色調→合成→單次編碼；開啟卷內格/載入配方/重置時還原色調 |
| `app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt` | 第 3 分頁「色調」+ 11 slider + 4 曲線預設 + 重置 |
| `app/src/main/java/com/spektrashoot/app/library/BatchDevelopmentCoordinator.kt` | 整卷批次顯影沿用 Recipe Snapshot 的色調（合成後、單次 JPEG 編碼前套用） |
| `app/src/test/java/com/spektrashoot/app/PostPrintTonePolicyTest.kt` | 新增 17 個 JVM 測試 |
| `app/src/test/java/com/spektrashoot/app/PostPrintToneRecipeTest.kt` | 新增 6 個資料正確性測試 |
| `app/build.gradle.kts` | versionCode 10 / versionName `R9.2.0-alpha` |

## 4. TDD 證據（test-driven-development Iron Law）

- **RED**：`./gradlew :app:testDebugUnitTest --tests '*PostPrintTonePolicyTest' --no-daemon`
  → `e: ...:3:36 Unresolved reference 'PostPrintTone'.` / `Unresolved reference 'PostPrintTonePolicy'.`
  （BUILD FAILED，原因正確：尚無 production code）。
- **GREEN**：實作後同指令 BUILD SUCCESSFUL 54s，17/17。
- **對照**：`clampToneBoundsEveryParameter`、`positiveBrightnessLiftsMidGrayAndDoesNotWrapWhite`、
  `saturationMinusOneProducesGray` 等驗證運算真相表；`identityCurveLutIsMonotoneIdentity`
  保證曲線不造成亮度反轉。

## 5. 本機驗證（真 Gradle，非靜態檢查）

- `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --no-daemon --stacktrace` → BUILD SUCCESSFUL。
- `./gradlew :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace`
  → BUILD SUCCESSFUL；**199 JVM tests / 0 failures / 0 errors / 0 skipped**（22 classes）；
  Lint 0 errors（84 Warning / 2 Hint）。
- `:app:clean` 獨立 invocation（避免 R9-12 的 `Unable to make progress running work` 死鎖），
  接著 `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`，含 Native CMake arm64-v8a。
- 版本化 APK `dist/SpektraShot-R9.2-alpha-debug.apk`（SHA-256 見 §8 / RUN_STATE）。

## 6. 誠實邊界（DEVICE_PENDING / NOT_DONE）

- **未在 vivo X200 Pro / MOONDROP MIAD01 實機驗證**：slider 體感延遲、
  50MP 條帶處理的實際峰值記憶體、Vulkan reprint 與色調層的交互都標 `DEVICE_PENDING`。
- **未捏造任何效能提升比例**：只記錄機制（不再重跑 SPECTRAL），沒有「快 X%」數字。
- **RGB 分離曲線 / 局部遮罩（Radial/Linear/Luminance/Color Range/Dodge-Burn）尚未做**，
  屬 m06518 §R9.2 後續切片；本切片只交 Master Tone Curve。
- **Before/After**、配方持久化、全尺寸匯出、重開續編：前兩者沿用既有機制；
  全尺寸匯出與重開續編由本切片接通（色調存進 Recipe Snapshot）。
- **不與第二套 Native 光譜模型混合**：上游 `thetechgeekko/Spektrafilm-android` 的
  ToneCurve 只作概念參考（GPL-3.0，見 `docs/R9_UPSTREAM_LEDGER.md` D 段 DEFER），
  本檔為原創純 Kotlin 實作。

## 7. 與 R9.1 的銜接

- 分支直接由 `feat/r9-1-film-roll-camera` @ `a6a73c0` 建立，
  避開 PR #12（另一 agent 的 draft）與 PR #13（CI-green、保持 open）的合併依賴。
- `FilmRecipe.SCHEMA_VERSION` 5→6；`fromJsonString()` 對舊配方回 `postPrintToneJson=""`
  → 中性色調，既有 R8/R9.1 配方與 Frame Snapshot 全部可續用。
- 「選一格進暗房 → 調亮度 → 儲存 → 重新開啟繼續編輯」路徑由
  `openFrameInDarkroom()` 還原 `recipe.postPrintToneJson` 與 `persistFrameSaveBack()`
  寫回原卷共同保證。

## 8. 下一動作

R9.2 剩餘切片（依 `docs/R9_IMPLEMENTATION_PLAN.md` DAG）：
- R9.2-B：渲染效能（slider 合併已做；GPU upload/readback 計時、固定 benchmark fixture、
  50MP+ 吸收 SpektraLab-Android band fixes 待評估）。
- R9.2-C：快門體驗（立即觸覺/視覺回饋、capture state 與 save state 分離、
  `CAPTURE_MODE_MINIMIZE_LATENCY`、capture queue 上限與 backpressure、失敗不消耗容量）。
- R9.2-GATE：`SpektraShot-R9.2-alpha-debug.apk` 最終版 + CI GREEN + 完整驗收表。
