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

**每個里程碑的權威驗證**：本機 7 門 ci-local.sh 全部 PASS → merge → `git ls-remote origin main`
且「main tree == PR tree」。GitHub Actions 工作流 `404744943` 持續 `disabled_manually`，不觸發 hosted CI。

**推送後必須核對沒有誤刪**：`python scripts/ghx_tree_diff.py <old> <new>`
確認 `REMOVED` 為 0 或都是有意刪除；曾用副檔名過度過濾誤刪 12 檔，
**不要只用副檔名判斷要不要提交**。

- 不要 Force Push。
- 不要刪除已交付的 R7 APK。

### Local-only CI（本機 CI，受限沙箱）

GitHub Actions 工作流 `404744943` 已 `disabled_manually`（Hosted 配額耗盡）。不得嘗試觸發或偽造 Hosted CI PASS。
權威驗證改為本機 `scripts/ci-local.sh`（7 門：NDK、Room、APK、JVM、Lint、Tooling、Native），需全部 PASS 方可合併。

執行方式（必須先建置 APK）：

```sh
# 編譯 APK（Debug / InternalQA / Release 皆需）
./gradlew :app:assembleDebug :app:assembleInternalQa :app:assembleRelease --no-daemon

# 執行 7 門本機 CI（QA APK 需預先建置）
CI_LOCAL_PYTHON=/d/666/SpectraShot/agent-runtime/pyshim bash scripts/ci-local.sh
```

不得將 `BUILD_PENDING` 標為已建置；只有實際 `BUILD SUCCESSFUL` 才算過。

---

## 7. 敏感資料

**絕不提交：**
- `local.properties`
- `*.jks` / `*.keystore` / `keystore.properties`
- GitHub Token / API Key
- 使用者照片
- Hindsight / 任何本地資料庫

Token 存放於 `gh` keyring（`gh auth login --web` 寫入 `~/.config/gh/hosts.yml` 或 OS 密鑰櫃）；`ghx.sh` 僅在記憶中取用（`gh auth token`），不持久化到檔案。舊的明文檔 `/d/666/.spektrashot/gh_token` 已撤銷（`.disabled-revoked-20261127`），不得再使用。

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
4. 已推送、本機 ci-local.sh 7 門全部 PASS、merge 進 main 且 main tree == PR tree
5. 使用者能實際在 App 裡走到那條路徑（實機部分標 `DEVICE_PENDING`）

只有 (5) 成立時，才可以說「使用者已可使用」。
