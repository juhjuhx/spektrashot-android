# SpektraShot R9.1–R9.3 Handoff

**交棒時間：** 2026-11-05 19:12 (+08:00)
**Mission：** `MISSION=SPEKTRASHOT_R9_FULL_COMPLETION` — **DELIVERED**
**Baseline main：** `31b6c2b3d9e89ae7d0420dfba5f431768639f744`（CI `41874808913` SUCCESS，98 JVM tests；main 刻意未動）
**Branch：** `feat/r9-3-raw-computational`（HEAD `1f8dab9385504dcd48d06b3dcecc49c8ea358e20`，已 push）
**Current milestone：** R9.1 / R9.2 / R9.3 全數交付；262 JVM tests / 0 failures / Lint 0 / Native CMake / 三個版本化 APK；PR #13/#14/#15 全部 CI GREEN 且保持 OPEN 待 owner 合併。完整最終報告：`docs/R9_FINAL_REPORT.md`

## 0. 這個任務在做什麼（30 秒版）

使用者在 vivo X200 Pro / MOONDROP MIAD01 實機操作發現「介面有功能但相機流程走不通」。本輪**不以報告或新 DAO/ViewModel 當成果**，而是修好三個 P0 真缺陷，讓使用者能操作完整相機：建立底片卷 → 拍攝 → 重開 App 原圖還在 → 收卷 → 沖印 → 點一格進暗房 → 匯出。之後依 DAG 做 P1（對焦/連續 Zoom/EV/畫幅）→ Diagnostics 事件 → R9.1-alpha APK → R9.2 Post-Print Tone/效能/快門 → R9.3 RAW/計算攝影。

## 1. 先讀哪裡（新 Agent / 新電腦）

1. `docs/START_HERE.md`（環境與建置）
2. `AGENTS.md`
3. `.agent-state/R9_RUN_STATE.json`（機器可讀狀態）
4. `docs/R9_IMPLEMENTATION_PLAN.md`（R9.1→R9.3 DAG、File Owner、驗收、T1–T6 slices）
5. `docs/R9_UPSTREAM_LEDGER.md`（開源上游 selective-port 決策）
6. 本檔（`docs/R9_HANDOFF.md`）

不要重讀整份對話歷史；不要重做已完成模組；不要重新跑不受影響的全測試。

## 0.1 R9.1 實際交付（本輪）

| Slice | 成果 | 證據 |
|---|---|---|
| P0-02 DurableAssetStore | cacheDir 永不標記永久成功；durable save 成功後才 Frame Commit | `52d7acec` / 11 tests |
| P0-01 Film Roll ↔ Camera | Single Shot/Film Roll 切換、135 36 / 120 6x6 12 可選、activeRollId 持久化、重啟恢復、SingleShot 不污染卷、多卷不寫錯卷 | `81e1c962` / 11 tests + 2 instrumented |
| P0-03 Roll Frame → Darkroom | onOpenFrame 真載入原圖+Recipe Snapshot，成片存回原卷 | `895d0dbc` / 11 tests |
| P1 AF/Zoom/EV | CameraX 1.6.2 真實能力探測、AF Future 結果、連續 zoom/pinch、EV 範圍/步階 | `a84db42` / 17 tests / CI 41976593939 GREEN |
| ASPECT 實際畫幅 | 4:3/3:2/1:1/16:9/stock 真 crop、Recipe schema 5、CameraX 原生 hint | `c795d35` / 19 tests |
| DIAG-11 操作事件 | opt-in 128 筆 ring、無 PII/路徑/token、logState 集中掛點、診斷 JSON | 9 tests / 176 總 |

**PR #13** = feat/r9-1-film-roll-camera → main，CI 全綠至 a84db42；DIAG-11+ASPECT+版本號 + gate 文件一次性推送後更新。
**平行工作：** owner draft PR #12 仍存在；PR #13 保持 OPEN 不合併（不覆寫他人分支）。

## 0.2 最終狀態（精確）

| 里程碑 | APK / 版本 | HEAD | PR / CI |
| --- | --- | --- | --- |
| R9.1-alpha | `dist/SpektraShot-R9.1-alpha-debug.apk` 84,346,865 B `44ad5eae…` / v9 | `a6a73c0` | PR #13 · `41984814654` SUCCESS |
| R9.2-alpha | `dist/SpektraShot-R9.2-alpha-debug.apk` 84,428,785 B `8bba879d…` / v12 | `90a3287` | PR #14 · `42001814324` SUCCESS |
| R9.3-alpha | `dist/SpektraShot-R9.3-alpha-debug.apk` 84,477,937 B `ac631cc6…` / v13 | `1f8dab9` | PR #15 · `42006342018` / `42011479058` / `42014896534` / `42016294036` SUCCESS |

- R9.1：P0-01/02/03 + P1 AF/Zoom/EV + ASPECT + DIAG-11 + GATE。
- R9.2：Post-Print Tone（11 參數+曲線）/ 快門佇列+觸覺回饋 / 固定 benchmark fixture / GATE。
- R9.3：HighResCapabilityPolicy / MAXIMUM_RESOLUTION DNG 驗證 / 能力閘門 Ultra HDR JPEG / GATE。
- **下一步（owner）**：獨立審查 PR #12/#13/#14/#15，選定 R9.1 權威分支，依序合併 R9.1→R9.2→R9.3；於 X200 Pro + MIAD01 安裝 R9.3 APK 跑 `docs/R9_3_ALPHA_ACCEPTANCE.md` §7 驗收腳本；再進 R9.4 backlog（multi-frame NR/HDR/SR、RAW+JPEG HAL、50MP tiling）。
- **DEVICE_PENDING**：無實機 HAL 證據，max-res DNG / Ultra HDR 皆 fail-closed / 誠實降級；androidTest RUN_PENDING。


## 2. 三個已確認 P0 缺陷（原始碼證據）

| ID | 檔案 | 缺陷 | 修法 |
| --- | --- | --- | --- |
| P0-02 | `app/src/main/java/com/spektrashoot/app/library/FilmRollUseCase.kt:64-88` `persistAsset()` | 外部 Pictures 目錄 null / copy 失敗 / 長度不符 / catch 全部 **回傳 cacheDir 來源**；`captureWithoutDevelopment()`(:247) 與 `recordPhoto()`(:169) 把這個 cache 路徑當「永久成功」寫入 Room → 清 cache 後整卷原圖消失 | `DurableAssetStore`：`Success(durableFile)` / `Failure(reason, recoverableSource)`；**durable save 成功後才 Frame Commit**；失敗明確錯誤、保留可重試來源、不刪使用者既有資料 |
| P0-01 | `app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt:919` `switchCaptureMode()` | **零 UI 呼叫者**；`captureMode`(:120) 每次重開 App 重置 SingleShot；`createRoll()`(:807) 容量寫死 36 無 135/120 選擇；SingleShot 路徑 `recordPhotoToRoll()`(:399) 錯把單張加入作用中底片卷 | 相機頁 Single Shot/Film Roll 切換 + 卷名/剩餘格數；`activeRollId`+`captureMode` 存 SharedPreferences 重啟恢復；CreateRollDialog 可選 135 36 / 120 6×6 12；RollDetail「繼續拍攝」；SingleShot 與卷隔離 |
| P0-03 | `app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt:293-300` | `RollDetailScreen.onOpenFrame` 是字串 TODO（「暗房接駁待 R8.5 完成」） | `FrameToDarkroom`：PhotoEntity → PhotoResult（驗證 durable 路徑 + `FilmRecipe.fromJsonString(recipeSnapshotJson)`）→ 真 Darkroom；存回原卷用既有 `FilmRollRepository.commitDevelopedFrame()`（`database.withTransaction`） |

**R9.1 完成定義（必須滿足才能宣稱 Film Roll done）：** 建立 135 36 格 → 拍 3 張 → 重新開 App → 原卷及 3 張原圖存在 → 回卷繼續拍攝 → 收卷 → 選配方沖印 → 查看成片 → 點開一格進暗房。無實機時所有 workspace 可做的 code/build/test 都要完成，實機驗收標 DEVICE_PENDING。

## 3. 環境（本機已驗證可用）

- 工作目錄 `D:\666\spektrashot-canonical`（git 可用，danger-full-access）
- build：`export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"; export ANDROID_HOME="/c/Users/USER/AppData/Local/Android/Sdk"; export ANDROID_SDK_ROOT="$ANDROID_HOME"` → `./gradlew` 可用（NDK 29 / CMake 3.22.1 / arm64-v8a）
- push：`git push "https://x-access-token:$(cat /d/666/.spektrashot/gh_token)@github.com/juhjuhx/spektrashot-android.git" HEAD:refs/heads/<branch>`
- **bare feature push 不觸發 CI**（ci.yml 只 `push:[main]` / `pull_request:[main]`）→ 必開 PR
- `git commit -F <file>`（`git commit -m` 含反引號會被 bash 指令替換）
- EOL 稽核：`diff <(git diff --cached --numstat) <(git diff --cached --ignore-cr-at-eol --numstat)`
- `:app:clean` 必須獨立 Gradle invocation（與 test/lint/assemble 合一會 deadlock）
- token 為 `gho_` OAuth，scopes `gist, read:org, repo`，**無 workflow** → `.github/workflows/ci.yml` 無法推送（404）；一次性官方重新授權請求已提出（m04701），不阻塞

## 4. 本輪已保留的未提交檔（勿覆寫 / 勿推送 workflow）

`.github/workflows/ci.yml`（本機 --stacktrace --info 版）、`docs/R9_30_PERF_OPT_IN.md`、`.agent-state/R9_RUN_STATE.json`、`SPEKTRASHOT_R8_建制報告.md` 已備份到 `/d/666/backup-r9/r9-full-completion-start/`。**推送時排除 ci.yml 與建制報告、排除任何密鑰字面值**。

## 5. Skills（每切片 2–4 個）

using-superpowers（路由）→ writing-plans（DAG，已產出 plan）→ executing-plans（inline FAST lane + SDD ledger `.superpowers/sdd/R9_IMPLEMENTATION_PLAN/progress.md`）→ test-driven-development（RED→GREEN，Iron Law）→ systematic-debugging（僅真失敗時）→ finishing-a-development-branch（PR 時）。深度獨立 Code Review 交給 ChatGPT 收到 GitHub Commit 後處理。

## 6. 下一個精確動作

1. 完成 R9-01：`docs/R9_HANDOFF.md`（本檔）＋ SDD ledger；收集唯讀 subagent 的 `docs/R9_UPSTREAM_LEDGER.md`。
2. Slice T1（P0-02）：寫 `app/src/test/java/com/spektrashoot/app/DurableAssetStoreTest.kt` → 跑 `./gradlew :app:testDebugUnitTest --tests '*DurableAssetStoreTest'` **看 RED** → 實作 `app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt` → GREEN → 重構 `FilmRollUseCase` 兩個呼叫點（abort-on-Failure）→ 全 JVM suite → commit。
3. 然後依 `docs/R9_IMPLEMENTATION_PLAN.md` DAG：T2 (P0-01) → T3 (P0-03) → T4–T6 (P1/DIAG) → R9.1-GATE（PR/CI/APK）。

## 7. 誠實性規則

- 不把 cacheDir 檔案標成永久成功；不把不存在/不完整的 Asset URI 寫入 Room。
- 不假裝 SPECTRAL_FULL；不把 JPEG 當線性 RAW；不假裝 OEM 私有演算法可呼叫。
- 不捏造效能提升 %、不捏造實機驗證、不把舊 APK 改名充新版。
- 每個完成狀態都要有真實 Gradle/CI 證據；DEVICE_PENDING 就是 DEVICE_PENDING。

取代關係：本檔取代 R8 `docs/HANDOFF.md` 的 R9 章節（R8 結案資料仍見 `docs/R8_FINAL_REPORT.md`）。R9 Fast Engineering 時期（PR #8–#11）已全數合併 main，历史見 git log 與 `docs/CHANGELOG.md`。
