# START HERE

這是 SpektraShot 專案的第一個閱讀入口。
不論你是新機器上的人，還是剛接手的新 Agent，**先讀這一頁**，
再依下面的順序展開。不要一開始就讀完整個 repo。

---

## 你在做什麼

SpektraShot 是一個 Android 相機 App，把「底片攝影」的完整物理流程
數位化：拍攝 → 光譜底片顯影 → 沖印放大 → 成品。
核心運算在 SpektraLab（C++20 / Vulkan Compute），Android 端用
Kotlin + Jetpack Compose Material 3。

目前版本：**R8 開發中**（R7 Functional Alpha 已交付）。

---

## 五分鐘上手

1. **確認你在哪個 commit**
   ```sh
   git log -1 --oneline
   ```
   對照 `.agent-state/RUN_STATE.json` 的 `baseline` 與 `milestone`。

2. **讀目前的執行狀態**
   `.agent-state/RUN_STATE.json` —— 機器可讀，包含里程碑狀態、
   驗證結果、已知問題與 `nextAction`。

3. **讀你手上任務的上下文**
   只讀與任務相關的那一節，不要全文掃描：
   - 產品要做什麼 → `docs/PRODUCT_SPEC_R7_R8.md`
   - 程式怎麼組成 → `docs/ARCHITECTURE_R6.md`
   - 有哪些缺陷與進度 → `docs/R8_REVIEW_FINDINGS.md`
   - 任務矩陣 → `docs/R8_TODO.md`
   - 建置環境 → `docs/BUILDING.md`
   - 上一位 Agent 交接到哪 → `docs/HANDOFF.md`

4. **動手前先跑檢查**
   ```sh
   python scripts/kotlin_check.py
   ```
   看到 `RESULT: PASS` 再開始改。改完再跑一次。

---

## 文件地圖

| 檔案 | 什麼時候讀 |
| --- | --- |
| `AGENTS.md` | 你要在這個 repo 裡工作時——行為準則與邊界 |
| `README.md` | 想了解產品功能與授權 |
| `.agent-state/RUN_STATE.json` | 每次開始工作前 |
| `docs/R8_TODO.md` | 決定下一步做什麼 |
| `docs/R8_REVIEW_FINDINGS.md` | 想修 bug 或理解某段程式為何這樣寫 |
| `docs/ARCHITECTURE_R6.md` | 要改資料流、渲染或儲存結構 |
| `docs/BUILDING.md` | 建置失敗、換機器、設定環境 |
| `docs/HANDOFF.md` | 接手他人工作 |
| `docs/RENDERING_PIPELINE.md` | 要動 SpektraLab 管線 |
| `docs/RESEARCH_LEDGER.md` | 想理解底片物理模型的來源與取捨 |

---

## 三條不能違反的規則

1. **不要捏造狀態。** 沒建置過就寫 `BUILD_PENDING`，
   沒實機就寫 `DEVICE_PENDING`，沒跑 OCR 就寫 `NOT_RUN`。
   文件裡的每個「完成」都要有對應的檔案或指令輸出。

2. **不要在沒有證據時宣稱效能提升。** 效能數字只能來自實測，
   而且要說明量測條件。

3. **不要為了架構漂亮而重寫。** R7 的 Persistent Session、
   Reprint、Source Cache、Backend Policy 是有效資產。
   R8 是加法，不是推倒重建。

---

## 常見誤判

### 「Gradle 壞了」

先看 `docs/BUILDING.md` 第 7 節。若錯誤是
`CreatePipe error=5` 或 `cannot create standard input pipe`，
那是**執行環境**限制，不是專案問題。在一般機器上不會發生。
此時改用 `scripts/kotlin_check.py` 驗證。

### 「Room 的 DAO 找不到實作」

檢查 `app/build.gradle.kts` 是否有 `alias(libs.plugins.kotlin.kapt)`。
缺它就會無聲地不生成 `*_Impl` 類別。

### 「改了配方名字但重開又變回去」

見 `docs/R8_REVIEW_FINDINGS.md` 的 R8-F05：
`RecipeRepository.rename()` 必須同時更新外層 `name` 與 `recipeJson` 內的
`recipeName`。

---

## GitHub 存取

若環境中的 `git` / `curl` 被沙箱封鎖（症狀：
`cannot create standard input pipe for remote-https`），
使用 repo 內建的推送工具：

```sh
bash scripts/ghx.sh auth     # 一次性：把 token 存到工作區外
bash scripts/ghx.sh status   # 確認身分與遠端 HEAD
bash scripts/ghx.sh push     # 以 Git Data API 推送，不需 git 子行程
```

Token 存放於 `/d/666/.spektrashot/gh_token`（chmod 600），
不在 repo 內，重開 session 不需重新登入。

---

## 現在該做什麼

看 `.agent-state/RUN_STATE.json` 的 `nextAction`。
如果那裡已過期，看 `docs/R8_TODO.md` 第一個未完成且無阻塞依賴的項目。
