# AGENTS.md — SpektraShot Android

本檔定義在這個 repo 內工作的 Agent 的行為準則。
它不是建議，是邊界。違反這些邊界會讓後續接手的人無法判斷哪些是真實狀態。

---

## 1. 專案身份

- 名稱：SpektraShot Android
- Repo：`https://github.com/juhjuhx/spektrashot-android`（PRIVATE）
- 主分支：`main`
- 技術棧：Kotlin + Jetpack Compose Material 3 + CameraX/Camera2 Interop +
  JNI + SpektraLab（C++20 / Vulkan Compute）
- 定位：local-first 的數位底片相機。**不加伺服器、不加登入、不加雲端同步、不加遠端渲染。**

---

## 2. 三個不可違反的狀態規則

### 2.1 不捏造

任何「完成 / PASS / 已修復」都必須對應下列之一：
- 一個實際存在的檔案變更
- 一次實際執行的指令與其輸出
- 一次 CI run 的連結

無法驗證的一律標成：

| 標記 | 意義 |
| --- | --- |
| `CODE_DONE` | 程式已寫入並通過型別檢查，未建置、未實跑 |
| `BUILD_PENDING` | 需要一次真正的 Gradle 建置 |
| `DEVICE_PENDING` | 需要 X200 Pro 實機 |
| `NOT_RUN` | 該工具在本環境無法執行 |
| `BLOCKED` | 有明確外部阻塞，須寫出原因 |

**`CODE_DONE` ≠ 可用。** 不要把它寫成「R8.1 已完成」。

### 2.2 不捏造效能

效能數字只能來自實測，且必須附量測條件（機型、解析度、冷/熱、tier）。
沒有 `DEVICE_PENDING` 轉綠之前，任何「加速 N%」都不得寫進文件或回報。

### 2.3 不為架構漂亮而重寫

R7 已交付且有效的資產必須保留：
- Persistent SpectralSession（每張照片一個 session）
- `spk_reprint()` 負片重用
- `PhotoResult.sourceKey` 作為來源識別
- `RenderBackendPolicy` / `DeviceCapabilityProfile`
- FAST 回退路徑

R8 是**加法**。新模組不得繞過上述機制另開一套。

---

## 3. 架構邊界

```
UI / CameraSkin
    ↓
ViewModel / Use Cases
    ├── FilmRollRepository   (Room)
    ├── RecipeRepository     (SharedPreferences → 逐步遷移)
    ├── ContactSheetRepository
    └── RenderCoordinator
            ├── FAST Backend
            └── SpectralSession
                    └── JNI → SpektraLab → Vulkan
```

**硬性規則：**

1. **Film Roll、Contact Sheet、UI 層不得直接操作 JNI 全域 result slot。**
   所有光譜渲染必須經過 `RenderCoordinator`。

2. **`RenderCoordinator` 是唯一的渲染排程持有者。**
   它在單一 `renderExecutor` 上序列化所有 Native 交易。
   任何平行批次渲染會互相覆蓋全域 result slot（R8-F10）。

3. **片邊、日期、邊框屬於 Output Composition，不屬於 Vulkan 光譜核心。**
   它們不是光學現象。放進 kernel 會讓每次改邊框都觸發全光譜重算、
   讓邊框參與 halo/grain 計算、並汙染 reprint 指紋。

4. **不得把 JPEG 當 RAW 用。**
   `DngCaptureSession` 寫檔前硬檢查 `image.format == ImageFormat.RAW_SENSOR`。

5. **Skin 只負責操作與呈現。** 不得複製第二套相機或光譜引擎。

---

## 4. 資料與儲存

- 大量照片資料放 Room，**不得**塞進 SharedPreferences 的單一 JSON 陣列。
- 原圖與成片放持久化位置（MediaStore / `getExternalFilesDir`），
  **不得**依賴隨時會被系統清除的 `cacheDir`。
- Room schema 變更必須寫 migration 並保留既有資料。
- 每次 `FilmRecipe` 結構變更都要升 `SCHEMA_VERSION` 並在
  `fromJsonString()` 給預設值，確保舊配方可載入。

---

## 5. 改動流程

每個功能切片：

```
Inspect → Implement → Build → Focused Test → Commit
```

一般環境 / CI（**權威驗證**）：

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
```

`BUILD SUCCESSFUL` + 測試 0 failures + Lint 0 errors 才算過。
只有在受限沙箱（無法啟動 Gradle daemon）才退化為
`python scripts/kotlin_check.py` + `python scripts/bracecheck.py` 做輔助型別檢查；
**型別檢查 PASS ≠ APK 建置成功**，抓不到資源合併與 manifest 問題，
這種情況的項目必須留在 `BUILD_PENDING`，不得標成已建置。

### 檔案寫入唯一性

同一時間，下列檔案只能有一個寫入者：
- `app/build.gradle.kts`、`gradle/libs.versions.toml`
- `ui/MainActivity.kt`
- Room schema 相關檔案
- `cpp/` 下任何檔案

---

## 6. Git / GitHub

**一般環境（首選）**：`git` HTTPS/SSH 直接可用。

```sh
git add <files> && git commit -m "..."
git push origin feat/<name>
# 開 PR → CI GREEN → merge main（bare feature push 不會觸發 CI）
```

**受限沙箱（git/curl 子行程被封鎖時）**：`bash scripts/ghx.sh push`
走 GitHub Git Data / Contents API，不需 git 子行程。

**每個里程碑的權威驗證**：PR CI SUCCESS → merge → `git ls-remote origin main`
且「main tree == PR tree」。OAuth token 若缺 `workflow` scope 無法修改
`.github/workflows/*.yml`，改用 GitHub 網頁 UI 編輯。

**推送後必須核對沒有誤刪**：`python scripts/ghx_tree_diff.py <old> <new>`
確認 `REMOVED` 為 0 或都是有意刪除；曾用副檔名過度過濾誤刪 12 檔，
**不要只用副檔名判斷要不要提交**。

- 不要 Force Push。
- 不要刪除已交付的 R7 APK。

---

## 7. 敏感資料

**絕不提交：**
- `local.properties`
- `*.jks` / `*.keystore` / `keystore.properties`
- GitHub Token / API Key
- 使用者照片
- Hindsight / 任何本地資料庫

Token 存放於 `/d/666/.spektrashot/gh_token`（repo 外，chmod 600）。

---

## 8. 文件紀律

| 文件 | 什麼時候更新 |
| --- | --- |
| `.agent-state/RUN_STATE.json` | 每次開始與結束工作 |
| `docs/HANDOFF.md` | 交棒前 |
| `docs/R8_TODO.md` | 任務狀態改變 |
| `docs/R8_REVIEW_FINDINGS.md` | 新發現或修復缺陷 |
| `docs/ROADMAP.md` | 里程碑狀態改變 |
| `docs/ADR/` | 做出重要架構取捨 |

文件之間互相連結要用相對路徑。
過期檔案移到 `docs/archive/`，不要直接刪——但若內容已被正式文件完整吸收，
可以刪除並在 Git 歷史中保留。

---

## 9. 完成一個里程碑的定義

不是「程式寫完」，而是：

1. `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon` → BUILD SUCCESSFUL（受限沙箱才用型別檢查並標 BUILD_PENDING）
2. 對應測試存在且 0 failures（能跑就必須跑）
3. `RUN_STATE.json` 與 `R8_TODO.md` 已更新
4. 已推送、PR CI SUCCESS、merge 進 main 且 main tree == PR tree
5. 使用者能實際在 App 裡走到那條路徑（實機部分標 `DEVICE_PENDING`）

只有 (5) 成立時，才可以說「使用者已可使用」。


---

## 10. R9.7+ DSH Builder Harness / 多模型輪調（2026-11-12）

此章適用於 DSH Web、DSH SDK、OpenCode、Codex、Hermes 或其他經授權的 coding executor。**本章是執行規則；依據與程序見 [docs/agent-harness/ROUTING_AND_MEMORY.md](docs/agent-harness/ROUTING_AND_MEMORY.md)**。\`AGENT.md\` 僅為相容入口，\`AGENTS.md\` 是唯一指令來源。不要將壓縮過的對話摘要當作工程事實。

### 10.1 Builder-only 的權責

- DSH/輪調 LLM 的主要目標：**寫程式、修可重現的 Bug、拆除不必要的耦合、提高單一模組內聚度、執行測試、完成安全的增量提交**。不要因等待 ChatGPT Review 而停止其他獨立開發切片。
- 不建立「審查者 LLM 互相辯論」、「多模型重複審查」、「自己批准自己的 PR」這種內部迴圈。Builder 的自我驗證（RED→GREEN、測試、Lint、Build、Diff 核對）仍是必需工作；外部 GitHub PR Gate 仍保留獨立 CODE_APPROVED 規則。
- 可在同一個已授權的隔離 Worktree 內自行修復、測試、正常 Commit / Push 到現有功能分支；**禁止** Merge、Force Push、刪除原始照片、清理其他 Worktree、弱化 CI、發布 Release、取得或輸出 Token。若變動具有權限、成本或破壞性，遵守更高層的確認規則。
- 不能以「架構優雅」為由同時重寫全部 Kotlin/JNI/Room/Vulkan。每次只完成一個具備可觀測驗收條件的垂直切片；修改功能與保行為重構分開提交。

### 10.2 每次啟動 / 切換模型的強制 Boot Protocol

1. 讀本檔與 [工程路由規格](docs/agent-harness/ROUTING_AND_MEMORY.md)，接著讀 \`docs/ROADMAP.md\`、\`docs/architecture/\`、\`docs/qa/REGRESSION_MATRIX.md\`（存在才讀）。
2. 讀 \`.agent-state/REGRESSION_LEDGER.json\`、\`.agent-state/NEXT_AGENT_HANDOFF.json\`、\`.agent-state/R95_RUN_STATE.json\` 以及 GitHub [Issue #24](https://github.com/juhjuhx/spektrashot-android/issues/24)；若本 Worktree 缺檔，明確標 \`MISSING\`，由 GitHub PR/Issue 重新建立，不得從舊摘要假造。
3. 執行 \`git status --short\`、\`git rev-parse HEAD\`、\`git branch --show-current\`、\`git fetch origin\`（有權限和網路時）；比對 Handoff 的 \`headSha\` 與現行 SHA，不一致先 reconcile。發現 dirty 檔先列出並保留。
4. PR #21/#22/#23/#25 的狀態每輪重新核對，不能把 2026-11-12 的 SHA 當永久真相；Reviewer 提出的阻斷紀錄亦要讀到最新。
5. 選一項當前可執行的 \`nextExactAction\`，鎖定 Worktree、單一寫入者、允許檔案範圍與驗收測試，才開始修改。

### 10.3 模型能力分層與路由

按**實測能力、任務風險、可用上下文、額度/費用與工具能力**選模型；**不按品牌名假設大小**。型號須取自當前 DSH Model Catalog 的真正 \`provider/model/reasoningEffort\`，不得使用示意值執行 API。

| 路由層 | 可派工作的預設邊界 | 執行形式 | 不能做 |
| --- | --- | --- | --- |
| L1 Economy | 明確的小修、測試資料、文件、重複性改動 | One-shot，1 切片 | 未定契約的併發、資料遷移、安全 |
| L2 General | 單一模組 Bug、補回歸、有限範圍重構 | One-shot / 2 輪短週期 | 擅改跨模組公開契約 |
| L3 Strong | 多檔但邊界清楚的修復、UI 接線、JNI/Room 整合切片 | 長週期，逐切片 Checkpoint | 未測直接 Merge / 整體重寫 |
| L4 Architecture | 高風險跨層設計、State/Migration/Native 所有權改造及失敗後根因修正 | 先設計契約，再分批實作 | 直接跳過遷移與故障注入 |

- 僅在有配置、可用、額度充足且 task 符合 capability 時派送；否則升級或記錄 \`ROUTING_BLOCKED\`。
- 單次 One-shot 的契約：一個可重現問題、一個最小修復、一組針對性測試、一份結果；不可讓低級模型自行擴大範圍。
- 長週期：每個 slice 控制在可獨立測試與回退的範圍，完成後保存 Context Checkpoint，**才**切模型／壓縮／開新 Session。
- 單模型連續兩輪 \`NO_PROGRESS\` 或相同 Test Failure，標 \`STALLED\` 並把失敗證據交給更適合的模型；配額用完停該模型並在可信安全邊界切換，禁止盲目反覆重送。

### 10.4 Context / Compaction / 長期記憶

- **磁碟/GitHub 記錄 > Session 歷史 > LLM 摘要**。不可依賴 DSH 自動壓縮保留所有細節。每個有實際成果的 slice 都應先落盤，再啟動模型切換或 \`/compact\`。
- \`Handoff\` 最小欄位：\`taskId\`、\`repo\`、\`branch\`、\`headSha\`、\`worktree\`、\`modelRoute\`、\`goal\`、\`changedFiles\`、\`commandsExecuted\`（含 exit code 與測試數）、\`decisions\`、\`invariants\`、\`openDefects\`、\`blockers\`、\`nextExactAction\`、\`evidenceUrls\`、\`contextVersion\`。
- 完成切片或有可靠 Context Usage 遙測達 70% 時 checkpoint；達 80% 前停止展開新工作並完成交接。沒有可靠遙測時只按 slice 邊界交接，不編 token 比例。
- Git 可追溯的狀態為 \`.agent-state/NEXT_AGENT_HANDOFF.json\` 與缺陷 Ledger；高頻過程記錄存隔離、可清理的本地 Runtime，不提交對話全文、使用者照片、Token。交棒/跨設備才在經審核的功能分支更新 Handoff。
- 新模型必須執行 10.2 Boot Protocol，核對當前 HEAD、受保護檔與待做事項後接手。若上下文摘要和檔案互相矛盾，以當下原始碼、測試、Git 事實為準。
- DSH Web GUI 的 Session 與 SDK Session 是不同運作介面；**不得**假設 \`http://127.0.0.1:50614\` 是免認證遠端指令 API。使用 SDK 時遵守 [SDK 整合契約](docs/agent-harness/DSH_SDK_INTEGRATION.md)，要求顯式 \`DSH_HOME\` 和隔離工作區。

### 10.5 解耦 / 聚合度的變更標準

- 先畫出真正的 imports/callers/data ownership；移除錯誤跨層依賴，避免多個 \`CameraUiState\`、\`CropSpec\`、\`RenderScheduler\` 或重複 Native Result Owner。
- 單一責任與聚合度以**變更原因**衡量；只有共享同一不變式的程式碼才放同模組。UI 不得直接持有 Room/Native raw state；Render 層不得持有 Compose UI；儲存、渲染、控制各自公開小型、可測試的介面。
- 優先用 adapter/interface 隔離 Camera2 HAL、Room、JNI、GPU；避免為抽象而抽象、反射或重度 DI 框架。每個重構需前後一致的可觀測測試和回退點。
- 當前最高優先級：C1 metadata 完整原子發布；C2-B 真正的 JNI 全域交易所有權；C2-A Room v3→v4/整卷持久化；PR #25 真正接入 Material 3 控件；實機 OOM/Vulkan 為未結案量測項目。保留 PR 依賴，不推進未達 Gate 的合併。

### 10.6 驗收、失敗停止與交付

- 進入每輪變更前設定 RED 反例；每個切片做 \`Implement → Focused Test → Lint/Build（可用時）→ Diff → Commit → Checkpoint\`。程式變更不能只靠「Gradle actionable tasks」回報測試數，從 JUnit XML 計算。
- CI 失敗根因未知時標 \`CI_ROOT_CAUSE_UNVERIFIED\`；不可把 \`gh\` token 缺 workflow scope 當作 GitHub Runner billing 的充分證明。
- 最終 Builder 回報只允許 \`IMPLEMENTED_AND_VERIFIED\`、\`IMPLEMENTED_PARTIAL\`、\`BLOCKED_WITH_HANDOFF\`；不能自己給出獨立 \`CODE_APPROVED\`。
- 每次交接固定輸出：\`current SHA → slice changed files → test commands/results → blockers → nextExactAction → model suggestion\`；新的實際缺陷更新 Issue #24 + Ledger。
