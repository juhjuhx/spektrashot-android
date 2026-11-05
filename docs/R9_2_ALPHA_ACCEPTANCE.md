# R9.2-alpha — 完整驗收與交付表

**MISSION:** SPEKTRASHOT_R9_FULL_COMPLETION（階段 R9.2）
**Branch:** `feat/r9-2-post-print-tone`（由 R9.1-alpha `a6a73c0` 建立）
**日期:** 2026-11-05
**狀態:** CODE_DONE / **PR #14 CI `42001814324` SUCCESS（job `127158636568`, 16/16 steps）** / DEVICE_PENDING
**Runner APK SHA-256（最終 gate）:** `d9bfac7f3d1ad7de47f612ab7f5486a365431f534f2aea0e17dd5637ccfb6886`
**PR:** https://github.com/juhjuhx/spektrashot-android/pull/14 （OPEN / CI-GREEN / 不 unilateral merge）

---

## 1. 版本化 APK

`dist/SpektraShot-R9.2-alpha-debug.apk`（全新 clean build，不是重新命名舊檔）：

| 欄位 | 值 |
| --- | --- |
| versionCode / versionName | 12 / `R9.2.0-alpha` |
| 大小 / SHA-256 | **84,428,785 bytes** / `8bba879d17f734096b6a28a2c0eaf7d4bffbdf7fe4bec55367b1bdf1f77d4794` |
| Native | `:app:configureCMakeDebug[arm64-v8a]` + `buildCMakeDebug[arm64-v8a]`，`lib/arm64-v8a/libspektrafilm_engine.so` 已打包 |
| CI | PR #14（JVM Tests / Lint / Native CMake / Assemble / SHA-256 / Upload 全 success） |

### SHA 隔離表（全部為不同真實產物，絕不混同）

| 產物 | versionCode | SHA-256 | 說明 |
| --- | --- | --- | --- |
| R9.2-A 本機 | 10 | `9823517373c19f9f2f91b22269e26ad1f3a8a2f17a4188182dae074b02a37535` | 84,396,017 B |
| R9.2-A Runner（PR #14 第一次） | 10 | `4fd0d2e28d6e76f3e8cd1c1742202316e71bc30fb4d1d3f93375801cc209578b` | CI |
| R9.2-C 本機 | 11 | `7c740c11f231a8f9282b0488022d4fe9536470711a3743497d849abf9f922fbc` | 84,412,401 B |
| R9.2-C Runner（PR #14 第二次） | 11 | `80de748beba8c53e5190ba29f070644c3e88db724dd852174a69d6f2652a2910` | CI |
| **R9.2-GATE 本機（最終）** | **12** | **`8bba879d17f734096b6a28a2c0eaf7d4bffbdf7fe4bec55367b1bdf1f77d4794`** | **84,428,785 B，現行 dist/ 檔** |
| R9.1-alpha 本機 / Runner | 9 | `44ad5eae…` / `6a940359…` | 前一里程碑 |
| R7 Functional Alpha（唯一基線 APK） | 1 | `062f6ccd696480c581a8b5790556012e62dde3a94e632cd9fb87a270318ca358` | 不覆蓋 |

Runner 與本機 SHA 不同為正常（不同簽章/時間/環境）；每次 clean build 也因
versionCode / 時間不同而產生新 SHA —— 三者都是真實建置，不是舊檔改名。

## 2. 功能對照（使用者可操作，不是 DAO/佔位）

| 功能 | 切片 | 證據 |
| --- | --- | --- |
| 暗房「色調」分頁：11 slider + 4 曲線預設 + 重置 | R9.2-A | `PostPrintTab` / `DarkroomScreen.kt`；17 policy tests |
| **拖亮度不重跑 SPECTRAL/Vulkan** | R9.2-A | `basePreviewBitmap` + `toneGeneration`；`PostPrintToneRecipeTest` 3 個 fingerprint 不變式 |
| 色調存進 Recipe / Frame Snapshot，重開格繼續編輯 | R9.2-A | `FilmRecipe.postPrintToneJson` schema 5→6；`openFrameInDarkroom()` 還原 |
| 單張匯出與整卷批次共用同一色調、單次解碼/編碼 | R9.2-A | `composeFileInPlace` / `BatchDevelopmentCoordinator.needsComposition` |
| 快門立即觸覺 + 變色回饋，不再被 SPECTRAL 鎖住 | R9.2-C | `LocalHapticFeedback` + `CaptureQueuePolicy.Feedback` |
| 連續快門不再被 600ms debounce 默默丟掉 | R9.2-C | `CaptureQueuePolicy.admit` backpressure + 明確錯誤 |
| 同毫秒連拍檔名 / Photo ID 不碰撞、`.dng` 保留 | R9.2-C | 200 檔名 + 10,000 ID 唯一性測試 |
| 固定 benchmark fixture + 誠實 p50/p95 | R9.2-B | `RenderBenchmarkFixture` 12 tests；opt-in `bench_*` 階段計時 |
| 擷取狀態與存檔/顯影狀態分離 | R9.2-C | 名額在檔案寫入時釋放，不等 Room Commit / Vulkan |

## 3. 三層成像模型（未混合 Native 模型）

Film（SpektraLab Vulkan 光譜顯影）→ Print（`spk_reprint()`）→
**Post-Print（本輪新增純 Kotlin sRGB 顯示域）**。色調不進 `spk_set_params()`、
不列入 `imagingFingerprint()` / `filmFingerprint()`。

上游 `thetechgeekko/Spektrafilm-android` 的 ToneCurve 僅作概念參考，
GPL-3.0 → `docs/R9_UPSTREAM_LEDGER.md` D 段 DEFER，**沒有複製任何上游程式碼**，
也沒有引入第二套 Native 光譜引擎。

## 4. 測試與品質閘門

- TDD Iron Law：每個切片都先看到 RED（`Unresolved reference 'PostPrintTone'` /
  `'CaptureQueuePolicy'` / `'RenderBenchmarkFixture'`）才寫 production code。
- **223 JVM tests / 0 failures / 0 errors / 0 skipped**（24 classes）。
- Lint 0 errors（84 Warning / 2 Hint，皆既有或無害）。
- `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL（androidTest 仍 RUN_PENDING）。
- `:app:clean` 獨立 invocation → `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
  BUILD SUCCESSFUL，59 tasks 全 executed，含 Native CMake。

## 5. 誠實標記（DEVICE_PENDING / NOT_DONE）

- **DEVICE_PENDING**：X200 Pro / MIAD01 未接上。slider 體感延遲、50MP 條帶峰值
  記憶體、Vulkan reprint 與色調層交互、觸覺回饋、連拍節奏、實機 p50/p95 皆未量測。
- **沒有捏造任何「提升 X%」**：只交機制（不再重跑 SPECTRAL、擷取狀態分離）
  與可重現的量測方法，效能數字留給實機。
- **未做**：RGB 分離曲線、局部遮罩（Radial/Linear/Luminance/Color Range/
  Dodge-Burn）、ZSL、HAL multi-frame、Burst/機械過片動畫（`Advance.MANUAL` 已預留）、
  50MP+ SpektraLab-Android band fixes 吸收、VMA/libyuv（未量測不導入）。
- **androidTest RUN_PENDING**：`FilmRollJourneyInstrumentedTest` 已編譯但未跑
  （無 emulator/實機）；CI 只跑 JVM + Lint + Native + Assemble。

## 6. 上游整合（R9.2 範圍）

| 上游 | 狀態 | 用途 |
| --- | --- | --- |
| google/jetpack-camera-app | R9.1 已 INTEGRATE（概念） | FocusMetering / ZoomState / latency 觀念 |
| android/camera-samples | R9.1 已 INTEGRATE（概念） | EV / 曝光控制 |
| GrapheneOS/Camera | R9.1 已 INTEGRATE（概念） | Durable Save → Frame Commit 順序 |
| thetechgeekko/Spektrafilm-android | **DEFER**（GPL-3.0） | 只讀 ToneCurve 概念，未複製 |
| SAINTTaiYi/SpektraLab-Android v1.5.0e | **DEFER / UNVERIFIED** | Vulkan band dispatch / 50-77MP 待 R9.3 評估 |

## 7. 協調與合併順序

main 仍在 `31b6c2b3d`：parallel owner 的 R9.1 draft PR #12 與本專案 R9.1 PR #13
（CI-green）主題重疊，兩者保持 OPEN、不 unilateral merge，由 owner/ChatGPT 選權威分支。
本分支以 R9.1-alpha head 為基底，因此 **PR #14 的 diff 目前包含整個 R9.1+R9.2 堆疊**；
CI 建置 head tree，驗證有效。待 PR #13 先進 main，PR #14 diff 會自動縮小為單純 R9.2
切片再合併。`ci.yml` 不推送（gho_ token 缺 workflow scope；一次性重新授權 m04701 已提出）。

## 8. 下一動作（R9.3）

依 `docs/R9_IMPLEMENTATION_PLAN.md` DAG：Camera2 RAW_SENSOR / CameraX RAW+JPEG /
DngCreator 深整合、OEM HDR+Night Extensions 評估、SENSOR_PIXEL_MODE / 最大解析度、
條件式 multi-frame（NR / HDR bracketing / super-resolution），每項都以
Per-device CameraCharacteristics + 實際 CaptureResult 為準，不假設 OEM 私有演算法可呼叫；
重型 multi-frame 不得阻塞一般拍攝。最終 `MISSION=SPEKTRASHOT_R9_FULL_COMPLETION` §16 報告。
