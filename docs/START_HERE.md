# START HERE

> 最新交接請先讀 [HANDOFF 首節](HANDOFF.md) 與 [AGENTS.md](../AGENTS.md)。以下舊版流程及里程碑以各自記錄日期為準。

## 2026-12-29 現況（R5 CAMERA-FIRST＋D1 RAW 收斂 · vc37 RAW admission v2 · Issue #43）

- 唯一權威回執在 GitHub Issue #43；本節僅摘要，數字與 SHA 以 #43 各 slice 留言為準。
- 產品版本：`R9.9.2-rc-film-mech` vc36 已發 QA；`vc37`（RAW admission v2）為本切片。套件 `com.spektrashoot.app.internalqa`（INTERNAL_TEST_ONLY、`CN=Android Debug` QA 簽章、arm64-v8a）。
- 已合併 main（依序）：vc28 A1/A2 回歸＋版本守門＋manifest 同 run 綁定（PR #58）→ vc29 B1 真 LibRaw 解拜耳＋JNI 接線（PR #59）→ vc30 C1 同 session 即時底片預覽＋共用 CropSpec（PR #61）→ vc31 D1 記憶體/路由誠實回報＋冷熱 benchmark harness（PR #62）→ vc32 品牌圖示 PR #60 併入＋交接更新（PR #63）→ vc33 R5 CAMERA-FIRST C1a1/C1a2 主介面＋鏡頭路由（PR #64）→ vc34 R5 C1b 即時預覽 typed verdict＋有界交付（PR #65）→ vc35 D1 RAW 准入/所有權＋ProPhoto 主色矩陣（PR #66，merge `a68db0a2591d44c9bc43457dc73496fd9660e565`）。
- 最新工單：Owner R5（CAMERA-FIRST R5）契約**不追蹤於 main**（`.ptc/packets/camera-first-r5/r1/` 只在控制分支）；請以 commit `0b2c3caa8ea48b7a48b78fdba158c02dcc794837` 為準：`https://github.com/juhjuhx/spektrashot-android/tree/0b2c3caa8ea48b7a48b78fdba158c02dcc794837/.ptc/packets/camera-first-r5/r1`。已 vendor 且附出處：`ui/components/CameraFirstChromeR5.kt`（payload/CameraFirstChromeR5.kt）、`camera/R5LensRoutePolicy.kt`（payload/R5LensRoutePolicy.kt＋0.08 浮點邊界容差修正）、`test/.../camera/R5LensRoutePolicyTest.kt`（checks/R5LensRoutePolicyTest.kt）。
- 已完成（Owner 8182382461 項目）：vc34 typed `LiveFrameVerdict`（Applied/NativeOnly/Failed）＋`LiveDeliveryGate` 有界 UI 交付＋世代鍵（filmGeneration/bindEpoch/rotation/cropToken）失效；vc35 `RawLinearInput` 單次消費 handle（`shared_ptr`/`takeRawEntry`/立即 `libraw_close`）＋try/finally、解碼前記憶體准入（`RawAdmissionPolicy`，20 B/px、可取消）、FAST 退路重用 bounded RAW 不重載、ProPhoto D50→sRGB 主色矩陣＋OETF、instrumented fixture 修正。
- 未結：真機 `X200 Pro / MIAD01` 全部 **DEVICE_PENDING**（`adb devices` 空）—— `checks/DEVICE-QA.md`、instrumented 套件（R5 journey、`RawLinearInputInstrumentedTest`、`D1PerformanceBenchmarkInstrumentedTest`）、實際 DNG/p50/p95/RSS 數字；不得以 emulator 冒充、未實測不報百分比/TPS。
- 建置環境：`JAVA_HOME=C:/Program Files/Java/jdk-17.0.2`、`ANDROID_HOME=C:/Users/USER/AppData/Local/Android/Sdk`、NDK r28.2.13676358；本機只跑 targeted tests / compile，完整七關由 GitHub Actions 於同 SHA 執行。
- 已知本機雜訊：repo root 的 `RELEASE_MANIFEST.json` / `INTERNAL_QA_MANIFEST.json` 仍是 vc17 舊檔，單跑 `:app:testDebugUnitTest` 會有 2 個 `ReleaseManifestTest` 失敗；CI 會在 JVM gate 前以同 run receipt 重生 manifest（同 SHA 綁定），發版以 Release 資產內 manifest 為準。
- 工作樹：`D:/666/SpectraShot/repo/`；C 槽清理回執見 #43 `issuecomment-8176776093`（實際釋放 3,520,118,784 bytes）。


這是 SpektraShot 專案的第一個閱讀入口。
不論你是新機器上的人，還是剛接手的新 Agent，**先讀這一頁**，
再依下面的順序展開。不要一開始就讀完整個 repo。

---

## 你在做什麼

SpektraShot 是一個 Android 相機 App，把「底片攝影」的完整物理流程
數位化：整卷拍攝 → 光譜底片顯影 → 沖印放大 → 接觸印相 → 成品。
核心運算在 SpektraLab（C++20 / Vulkan Compute），Android 端用
Kotlin + Jetpack Compose Material 3 + CameraX。

目前版本：**R9.8 Engineering Preview（V14–V19，feat/r9-8-c4-engineering）**。
R7 Functional Alpha 是已核對的基線；R8 全工程交付（M0–M5）已合併 main；R9.5/R9.7/R9.8 累積 C1/C2/C3/C4 核心修復與進階功能。

---

## 五分鐘上手

1. **確認你在哪個 commit**
   ```sh
   git log -1 --oneline
   ```
   對照 `.agent-state/RUN_STATE.json` 的 `currentHeadSha` 與 `milestone`。
   遠端 `main` 是唯一權威；`feat/r8-batch-development` 是工作分支。

2. **讀目前的執行狀態**
   `.agent-state/RUN_STATE.json` —— 機器可讀，包含里程碑狀態、
   驗證結果、已知問題與 `nextAction` / `nextExactAction`。

3. **讀你手上任務的上下文**（只讀相關那一節，不要全文掃描）
   - 產品要做什麼 → `docs/PRODUCT_SPEC.md`
   - 程式怎麼組成 → `docs/ARCHITECTURE.md`
   - 有哪些缺陷與進度 → `docs/R8_REVIEW_FINDINGS.md` (R8), `OPEN_DEFECTS.md` (R9.7/R9.8)
   - 任務矩陣 → `docs/R8_TODO.md` (R8), `MERGE_MATRIX.md` (R9 merge order), `V18_CHECKPOINT.json` (V18 tasks)
   - 版本與下一版 Backlog → `docs/ROADMAP.md`
   - 建置環境 → `docs/BUILDING.md`
   - 上一位 Agent 交接到哪 → `docs/HANDOFF.md` (R8), `V17_CHECKPOINT.json` (V17), `V18_CHECKPOINT.json` (V18)
   - 最終交付狀態（MISSION 格式）→ `docs/R8_FINAL_REPORT.md` (R8), `docs/R9_7_ENGINEERING_PREVIEW.md` (R9.7), V18 final report
   - 重要取捨 → `docs/ADR/README.md`

4. **動手前先跑檢查**（一般機器 / CI 環境）
   ```sh
   ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
   ```
   看到 `BUILD SUCCESSFUL`、測試 0 failures、Lint 0 errors 再開始改。
   `scripts/kotlin_check.py` 是受限沙箱無法啟動 Gradle 時的**輔助**型別檢查，
   不是 APK 成功的證據。

---

## 文件地圖

| 檔案 | 什麼時候讀 |
| --- | --- |
| `AGENTS.md` | 你要在這個 repo 裡工作時——行為準則與邊界 |
| `README.md` | 想了解產品功能與授權 |
| `.agent-state/R95_RUN_STATE.json` | 每次開始工作前 (R9 狀態) |
| `docs/PRODUCT_SPEC.md` | 產品功能的唯一權威入口（取代舊版 R7/R8 規格） |
| `docs/ARCHITECTURE.md` | 要改資料流、渲染、儲存或相機結構（取代舊版 R6 架構） |
| `MERGE_MATRIX.md` | R9 PR 合併順序與衝突區 |
| `OPEN_DEFECTS.md` | R9.7/R9.8 開放缺陷列表 (P0/P1/P2/BLOCK) |
| `.agent-state/V18_RECOVERY_RECEIPT.json` | 接手時先讀——Git 狀態、7 個 gate 缺陷、工具鏈事實 |
| `.agent-state/V18_HANDOFF.json` | 上一位 Agent 交接到哪、下一步確切動作 |
| `.agent-state/V18_TASK_LEDGER.json` | V18 任務帳本（CODE_DONE / CODE_VERIFIED / DEVICE_PENDING 分級） |
| `.agent-state/V18_CHECKPOINT.json` | V18 任務進度與下一步 |
| `docs/V18/` | 七份 V18 交付件（工程報告、build receipt、APK 驗收、OCR、PR 矩陣、worktree manifest、handoff） |
| `.agent-state/V19_HANDOFF.json` | **接手時最先讀**——目前 HEAD、gate 收據、7 個開放缺口、可用的指令與環境陷阱 |
| `.agent-state/V19_CHECKPOINT.json` | V19 任務進度與下一步 |
| `.agent-state/V19_TASK_LEDGER.json` | V19 任務帳本（12 項，CODE_VERIFIED / DEVICE_PENDING / SELF_REVIEW_ONLY 分級） |
| `docs/superpowers/plans/2026-11-17-v19-acceptance.md` | V19 驗收計畫與限制 |
| `docs/R8_TODO.md` | R8 任務矩陣 (歷史) |
| `docs/R8_REVIEW_FINDINGS.md` | R8 缺陷分析 (歷史) |
| `docs/R8_FINAL_REPORT.md` | R8 結案狀態 (歷史) |
| `docs/ROADMAP.md` | 版本歷程與下一版 Backlog |
| `docs/BUILDING.md` | 建置失敗、換機器、設定環境 |
| `docs/HANDOFF.md` | R8 交接摘要 (歷史) |
| `docs/SKILLS_ROUTER.md` | 有哪些 Skills、何時載入、何時不用 |
| `THIRD_PARTY_NOTICES.md`（根目錄） | 授權與上游來源（GPL-3.0 / CC BY-SA 4.0 義務） |
| `docs/ADR/` | 六份架構決策記錄 |
| `docs/archive/` | 過期版本文件（保留歷史，不是現行事實） |
| `docs/RENDERER_COMPARISON.md`、`RENDERING_PIPELINE.md`、`RESEARCH_LEDGER.md` | 仍含獨有技術資訊的研究文件，**不要刪** |

---

## 三條不能違反的規則

1. **不要捏造狀態。** 沒建置過就寫 `BUILD_PENDING`，
   沒實機就寫 `DEVICE_PENDING`，沒跑 OCR 就寫 `NOT_RUN`、
   不可用 Skill 標 `UNAVAILABLE`。文件裡的每個「完成」都要有對應的
   檔案、commit 或指令輸出。

2. **不要在沒有證據時宣稱效能提升。** 效能數字只能來自實測，
   而且要說明量測條件。

3. **不要為了架構漂亮而重寫。** R7 的 Persistent Session、
   Reprint、Source Cache、Backend Policy 是有效資產。
   R8 是加法，不是推倒重建。

---

## 常見誤判

### 「Gradle 壞了」

先看 `docs/BUILDING.md` §7。若錯誤是
`CreatePipe error=5` 或 `cannot create standard input pipe`，
那是**某些受限 Agent 沙箱**的環境限制，不是專案問題；
在一般開發機、CI runner 或 danger-full-access 環境不會發生。
本專案 2026-11-04 已在一般環境完整跑過
`testDebugUnitTest` + `lintDebug` + `assembleDebug`（含 Native CMake），
並在 GitHub Actions 上逐里程碑驗證通過。

### 「Room 的 DAO 找不到實作」

檢查 `app/build.gradle.kts` 是否有 `id("org.jetbrains.kotlin.kapt")`
與 `kapt(libs.androidx.room.compiler)`，且 Room 版本為 **2.8.5**。
Room 2.6.1 與 Kotlin 2.3.0 不相容（metadata 2.3.0 > 2.0.0），
會在 `kaptDebugKotlin` 崩潰，見 `docs/HANDOFF.md` §0。

### 「改了配方名字但重開又變回去」

見 `docs/R8_REVIEW_FINDINGS.md` 的 R8-F05：
`RecipeRepository.rename()` 必須同時更新外層 `name` 與 `recipeJson` 內的
`recipeName`。

### 「feature 分支 push 了但 CI 沒跑」

`.github/workflows/ci.yml` 只在 `push: [main]` / `pull_request: [main]`
觸發。推到 `feat/*` **不會**觸發 CI，必須開 PR 才會跑。

---

## GitHub 存取

**一般機器（首選）**：標準 `git` HTTPS/SSH 即可，無需特殊工具。

```sh
git clone https://github.com/juhjuhx/spektrashot-android.git
git checkout -b feat/my-change
# ... 修改 ...
git push -u origin feat/my-change
# 開 PR → CI → merge
```

**受限沙箱（git/curl 子行程被封鎖時）**：repo 內建的推送工具

```sh
bash scripts/ghx.sh auth     # 一次性：把 token 存到工作區外
bash scripts/ghx.sh status   # 確認身分與遠端 HEAD
bash scripts/ghx.sh push     # 以 GitHub Git Data / Contents API 推送
```

Token 存放於工作區外的本機檔案（chmod 600），**不在 repo 內**，
重開 session 不需重新登入。**絕不**把 token 字面值寫進文件、commit 或對話。
注意：OAuth App token 若缺 `workflow` scope，無法修改
`.github/workflows/*.yml`；這種情況請用 GitHub 網頁 UI 編輯 workflow。

---

## 現在該做什麼

看 `.agent-state/R95_RUN_STATE.json` 的 `nextExactAction`（R9 狀態）。
看 `V19_CHECKPOINT.json` 的 `nextExactAction`（V19 當前任務）。
如果那裡已過期，看 `MERGE_MATRIX.md` 第一個未完成且無阻塞依賴的 PR，
以及 `docs/ROADMAP.md` 的「下一版 Backlog」。
