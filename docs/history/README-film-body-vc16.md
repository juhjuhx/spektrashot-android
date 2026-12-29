# SpektraShot Android — Film Body R2 · Internal QA

**試拍版 `R9.9.2-rc-film-mech`（16）**：原創 135 旁軸機身、機械回饋與真實相機操作順序；可直接選 CameraX 可用倍率、區分系統選鏡與裁切；可查單張、明確歸卷、備份原片並另卷還原。沒有保證開放額外鏡頭，X200 Pro／MIAD01 實拍未驗。**下載：[GitHub Releases](https://github.com/juhjuhx/spektrashot-android/releases)**（Pre-release，需 GitHub 帳號），只裝與 `SHA256SUMS` 相符的 `SpektraShot-internalQa.apk`（`com.spektrashoot.app.internalqa`，可與正式版並存）。不要用舊 Release、unsigned 或 debug 替代，不卸載現有資料。[操作、限制及復原](docs/FILM_BODY_R2.md) · [工單狀態](https://github.com/juhjuhx/spektrashot-android/issues/43)

### 歷史基線 · R9.8 Engineering Preview

完全離線運行的 Android 底片模擬相機與暗房工作流。R9.8 是 SpektraLab 光譜顯影引擎與 Camera2/CameraX 相機層的完整整合版本。

## Film Body · #43 候選（非發行版）

從相機左上選卷或新建 → 在畫框外調 EV → 拍攝 → 點快門左側讀回已寫入的上一格。可另從卷盒開啟接觸印樣，逐版選格到暗房。打開 B 卷不會自動改拍 B 卷。畫框只作構圖參考；實拍邊界與品質需逐裝置確認。**下方舊里程碑不代表此版通過驗收。**

- [設計、來源與 X200 Pro / MIAD01 驗收表](docs/FILM_BODY.md) · [歸檔索引與復原](docs/FILM_BODY_ARCHIVE.md) · [交接](docs/HANDOFF.md) · [開源致謝](THIRD_PARTY_NOTICES.md)
- JDK 17、Android SDK 36、NDK 29.0.14206865、CMake 3.22.1。從 [#43](https://github.com/juhjuhx/spektrashot-android/issues/43) 回執指定的 source SHA 建置：`bash scripts/film-body-check.sh :app:assembleInternalQa`，輸出 `app/build/outputs/apk/internalQa/`。只供內測，請勿替換正式版或清除資料。

## 專案狀態

- **版本：R9.8.0-rc（versionCode 14，COMMERCIAL_RC）**；產品身份唯一來源為 `version.properties`，UI 關於頁讀取 `PackageManager.versionName`
- 主線 baseline：`juhjuhx/spektrashot-android` main `8e019467145844dc226699c2748bb3a4ead34100`
- 平台：Android (minSdk 30, targetSdk 36)
- UI：Jetpack Compose (Material 3) + 自適應版型
- 相機：CameraX + Camera2 Interop + 多鏡頭目錄（RAW/DNG 能力閘門、手動 ISO／快門／焦距）
- 渲染：SpektraLab C++20 (Vulkan Compute) 與 FAST ColorMatrix 後備，JNI Session-Busy-Guard 寶絡鎖 (R97-03)
- 建置：Gradle + AGP 8.13.2 + Kotlin 2.3.0 + Room 2.8.5 (KAPT)
- **審查錨點（review anchor）：`e54d7ed0f12b406eeee0b2b513af9917e5b5d342`** — 這是閘門認證、APK 與對應源碼所依據的產品源碼 SHA。分支 tip 可因文件提交而前進；錨點不動。已驗證 `git diff e54d7ed..HEAD -- app/src/main app/src/main/cpp app/build.gradle.kts gradle/ version.properties app/src/main/assets` 為空，即後續提交只有文件與狀態。
- **簽章路徑已實跑**（不只驗證「缺金鑰會拒絕」）：以一次性測試金鑰 `CN=THROWAWAY TEST KEY - NOT PRODUCTION` 對交付包內的未簽章 RC 執行 `sign.sh` → exit 0、`verify.sh` → `SIGNED`、以正式 applicationId `com.spektrashoot.app` 安裝成功並啟動至 `FRAME_RECEIVED`。金鑰與產物已銷毀。詳見 `docs/release/V21_DELIVERY_ACCEPTANCE.md`。生產金鑰仍不存在，`SIGNING_PENDING` 不變。
- 驗證（已實際執行，非 UP-TO-DATE）：JVM **1124/1124 PASS** / 0 failures / 0 errors / 0 skipped（110 個測試類別）；Lint PASS；Native CMake BUILD SUCCESSFUL（4/4 symbols，20,700,752 B）；`assembleDebug` + `assembleRelease` PASS。Gate 收據：`.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json`（sourceSha `e54d7ed`）
- APK 簽章政策：debug APK 必須簽章且驗證通過（INTERNAL_TEST_ONLY）；release APK 目前**未簽章**（`SIGNING_PENDING`，缺生產金鑰），閘門只把它當「非必簽」處理，不會把未簽章的 RC 當成可交付成品
- Instrumentation（emulator-5554 API 34）：135 tests / **134 PASS / 0 FAILURE / 1 SKIPPED**。剩下的 1 個 skip 是 `ProcessDeathWriterInstrumentedTest#acquirePublishLockThenDieOwningIt`，它在合併套件中必然 skip，因為 phase 1 本身就是要**刻意殺掉進程**；該 phase 以獨立進程執行，見 `scripts/process-death-acceptance.sh`。**Skipped 不計為 PASS。**
- Process-death 驗收（2026-11-25 實際執行）：phase 1 進程在持有 publish lock 時被殺，phase 2 由**全新進程**驗證 OS 已回收鎖 → `OK (6 tests)`。證據：`artifacts/test-evidence/process-death-20261125/`。這證明的是 emulator 上的 OS 鎖回收行為，**不**證明實機行為。
- 實機驗收：`DEVICE_PENDING`（需 X200 Pro / MIAD01；Vulkan 效能 `VULKAN=UNMEASURED`；ART OOM `IMPLEMENTED_UNVERIFIED`）
- 最終狀態：`.agent-state/R95_RUN_STATE.json`；交接文件：`docs/START_HERE.md`

## R9.5–R9.8 已完成功能

### R9.5-C1：照片與膠卷可靠性 (F-01, F-02, F-04)
- AtomicFrameCommitter + RoomFrameCommitSink：一次成功曝光只產生一筆 Photo、Frame；Frame Number 不重複；exposedCount 與實際格數一致；並發快門不覆寫已有幀；支援錯誤恢復與孤兒檔對帳；原始照片不可刪除或覆寫。
- 錯誤選卷修復：瀏覽與設為拍攝中卷分離；匯入照片路徑不再忽略指定卷；瀏覽 B 卷不改變正在拍攝的 A 卷。

### R9.7-C2：Contact Sheet 與批次沖印 (F-03, F-05)
- 135 36 格、半格 72 格、120 12 格完整輸出；支援多頁 Contact Sheet (planPages 基於 max effective frameNumber)。
- 多卷批次開發正確排程；JNI 全域結果不得交錯 (g_result_session 所有權 + mutex)。
- 每張成片都能保存、重開、再次調整；WorkManager 被中斷後可安全續跑 (.partial→rename 原子寫入 + sidecar JSON)。

### C3：相機功能
- AF／AE／EV 真實套用結果；連續 Zoom／鏡頭選擇；Logical／Physical Camera 辨識；Camera2 RAW／DNG；OEM Extensions 能力探測（不將 OEM 不公開功能標成已支援）。
- ManualStartValuePolicy (MEASURED / DEFAULT / CAPABILITY_FLOOR 起點來源透明)；ControlStatus.INCONCLUSIVE（非失敗）；鏡頭切換時 status 設為 UNSUPPORTED；ShutterSliderScale 對數 1/3 止。
- PreviewManualPolicy：長時間曝光不套用到預覽，但焦點套用；布局：preview heightIn(min=200.dp) + scrollable controls + pinned shutter。

### C4：SpektraLab 與暗房
- ExportSessionPolicy：decide() 前取得 real existingSessionActive 狀態，active session 時倍增預算需求；FAST fallback degradation note。
- NativePoolTrimPolicy + SpectralEngine.trimIdleMemory：記憶體壓力 CRITICAL→trim(0)，WARN→trim(32MB)，NORMAL→無 session 時 trim；與 spk_session_release 的 trim_pool(0) 互補不重複。
- CopyScratchGuard：session-scoped px_copy/copy_tmp 向量複用，counters 追蹤 reused/fallback（無效能宣稱，僅驗證正確性）。
- MemoryBudgetController.effectiveCeilingBytes() 公開；canAllocateNativeBuffer(bytes) = canAllocateBitmap(bytes * 2)。

### V15：Export Memory Admission + C3/C4 Lifecycle
- V15-P1-01：RenderCoordinator.renderExport() 將 existingSessionActive 從 hardcoded `false` 改為讀取 persistentSession 狀態 (val session = persistentSession; session != null && !session.isClosed)。
- V15-P1-02：ExportSessionPolicyTest.aHugeImageIsRefusedEvenWhenTheBudgetSaysYes 邏輯修正。
- V15-P1-03：雙重解碼確認為順次（非同時持有兩個大 bitmap），無需變更。
- V15-P2-04：Native Pool Trim 真實效果驗證 — spk_session_release 僅在 sessions.empty() 時 trim_pool(0)，spk_trim_pool 隨時可呼叫 keep_bytes，兩者互補。
- V15-C3-05：ManualControlLifecycleAcceptanceTest 13 tests；bindCapabilitiesInternal 切換到不支援相機時 status=UNSUPPORTED。

### V16：工程完成與品質
- V16-04：build.gradle.kts gitHeadSha() worktree-aware 修正（支援 .git 檔案的 linked worktree，讀取實際 .git/worktrees 目錄下 HEAD）；GitHeadReader.kt + 6 測試。
- V16-03：scripts/ci-local.sh 本地 CI 閘門（重現完整建置閘）。
- V16-05〜V16-08：Native/JNI/記憶體回歸、Android Instrumentation、APK 建置/安裝/啟動驗證（emulator-5554）。

## 授權

SpektraShot 整合了多個上游開源元件，其授權並非全部為 Apache-2.0：

| 元件 | 授權 | 角色 |
|------|------|------|
| SpektraShot App 架構與 Compose UI | Apache-2.0 | 應用程式層 |
| SpektraLab C++20 引擎 | GPL-3.0-or-later | 光譜顯影、印相模擬 |
| SpektraLab Android JNI Bridge | GPL-3.0-or-later | Android Vulkan 驅動相容性與 JNI |
| Spektrafilm Spectral Profiles | CC BY-SA 4.0 | 底片與相紙光譜資料 |
| libjpeg-turbo | IJG / Modified BSD / zlib | 4:4:4 JPEG 編碼 |
| Volk (Vulkan Meta-Loader) | MIT | Vulkan 載入器 |

由於編譯後的 APK 內嵌 SpektraLab C++ 引擎 (libspektrafilm_engine.so)，散發的二進位 APK 依 **GNU General Public License v3.0 or later (GPL-3.0-or-later)** 發布。完整原始碼與建置說明已在本倉庫中提供。

詳細第三方授權請參見 `THIRD_PARTY_NOTICES.md`。

## 建置

```bash
# 確保已安裝 JDK 17、Android SDK、NDK 29、CMake 3.22.1
export ANDROID_SDK_ROOT="$HOME/Library/Android/sdk"   # macOS 範例
# 或 Windows: set ANDROID_SDK_ROOT=%LOCALAPPDATA%\Android\Sdk

# 本地 CI 閘門（重現 ./gradlew :app:testDebugUnitTest :app:lintDebug :app:externalNativeBuildDebug :app:assembleDebug --no-daemon）
./scripts/ci-local.sh

# 或直接執行
./gradlew :app:testDebugUnitTest :app:lintDebug :app:externalNativeBuildDebug :app:assembleDebug --no-daemon
```

完整環境需求、Bootstrap 與疑難排解見 `docs/BUILDING.md`。

不得將 SDK/NDK 絕對路徑寫死於倉庫中。本機特有的路徑僅作為範例。

## 開發路線圖

詳見 `docs/ROADMAP.md`。R9.5–R9.8 里程碑包括：Film Roll 交易原子性、Contact Sheet 多頁、JNI Session 所有權、Camera 手動曝光/對焦/鏡頭切換、Export 記憶體准許、Native Buffer Reuse、git SHA worktree 相容性。

## PR 狀態 (GitHub)

| PR | 基底 | 狀態 | 審查 |
|----|------|------|------|
| #31 | main | FROZEN / draft | 等待 ChatGPT CODE APPROVED |
| #32 | feat/r9-7-integration-recovery | OPEN / draft / MERGEABLE | 等待 ChatGPT CODE APPROVED |
| #34 | feat/r9-8-manual-camera | OPEN / draft / MERGEABLE | V17 engineering preview evidence attached; awaiting ChatGPT CODE APPROVED |

合併順序（獲得 CODE_APPROVED 與使用者授權後）：#31 → #32 → #34。**不得自行合併、Force Push、或自審批准。**

## V17 Engineering Preview (2026-11-16)

- **V17-01**: GitHeadReader worktree commondir resolution — handles linked git worktrees correctly
- **V17-02**: ci-local.sh local CI hardening — reproduces full CI gate locally (JVM 1066/1066, Lint, Native, APK)
- **V17-03**: APK Release Candidate — assembleRelease, debug keystore signed (INTERNAL_TEST_ONLY), full Build Receipt
- **V17-04**: APK Acceptance on Emulator — app launches, MainActivity displayed in 5.088s, screenshots captured
- **V17-05**: OpenCodeReview — PR #34 updated with V17 evidence, ChatGPT CODE APPROVED review requested

Artifacts: \`.agent-state/artifacts/ci-local/\` (ci-receipt, build-receipt, smoke-test-report)

> **Warning — V17 gate receipts are invalid evidence.** V18 recovery found that the `ci-local.sh` used to produce them could not fail correctly. It ran zero JVM tests (Gradle `UP-TO-DATE`), verified zero Room schemas (wrong path and JSON keys), and signed a release APK from a stale build. The "JVM 1066/1066 PASS" above was parsed from stale XML. Keep those receipts as history; do not cite them. The receipt of record is the tracked file `.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json` (currently sourceSha `e54d7ed`, JVM 1124/1124). Per-run receipts are gitignored and only a passing run overwrites the record, so a red gate can never replace the last green one.

## V18 Autonomous Release Hardening (2026-11-17)

Recovery-first takeover. Seven defects were found **in the gate script itself**, each fixed with an executed reproduction:

| ID | Defect | Impact |
|----|--------|--------|
| V18-FIX-01 | `WorktreeGitHeadTest` hardcoded a frozen SHA | a genuinely failing test was never observed |
| V18-FIX-02 | `run_gate` could not record a failing gate under `set -euo pipefail` | red gates produced no receipt and no failure count |
| V18-FIX-03 | Room schema gate used a nonexistent path and JSON keys | always passed while verifying nothing |
| V18-FIX-04 | JVM gate ran `:app:testDebugUnitTest` (UP-TO-DATE) | **zero tests executed**; count came from stale XML |
| V18-FIX-05 | `ROOT_DIR` not exported into `bash -c` gates | gate silently evaluated `/app/schemas` |
| V18-FIX-06 | gate ran only `assembleDebug` | release APK in the receipt was hours stale |
| V18-FIX-07 | no cross-check between gate exit codes and published summaries | receipt could claim PASS on unverified evidence |

After hardening, `bash scripts/ci-local.sh` passes with **1124 JVM tests actually executed**, Room schemas genuinely asserted, both APK variants rebuilt in-run, and the debug APK signature-verified (the release APK is unsigned under `SIGNING_PENDING`, so it is verified for presence/size only — the gate never reports an unsigned RC as signature-verified).

- **V18-05 / V18-15** — stacked-PR audit: `git cherry` shows **zero** patch-equivalent commits on legacy PRs #21–#30 (19/9/2/17/18/19/35/10 unique commits respectively). They are **not** merged and must **not** be merged mechanically. See `docs/V18/V18_PR_REVIEW_MATRIX.md`.
- **V18-10** — OpenCodeReview: `ocr` v1.13.10 present, but no LLM endpoint configured (`OCR_LLM_URL`/`OCR_TOKEN`/`OCR_MODEL` unset). Status is **SELF_REVIEW_ONLY**; no CODE_APPROVED issued. See `docs/V18/V18_OPENCODEREVIEW.json`.
- **V18-12** — seven delivery artifacts under `docs/V18/`; APKs archived to `D:/666/SpectraShot/artifacts/apk/` with `APK_MANIFEST.json`.

State files: `.agent-state/V18_RECOVERY_RECEIPT.json`, `V18_TASK_LEDGER.json`, `V18_HANDOFF.json`, `V18_CHECKPOINT.json`.

## V19 Native Concurrency, Camera E2E & Release Acceptance (2026-11-17)

V19 pushed on the same gate rather than adding features, and the gate paid for itself again: **four more defects were in the build and the script**, not in the app.

| ID | Defect | Why it had stayed hidden |
|----|--------|--------------------------|
| V19-01 | `EngineDoubleClose` racing test asserted on scheduler timing | the assertion needed the opener thread to win a 20 ms race; forcing `sleep(0)` showed `opened=0 refused=12` with **no** native fault in logcat |
| V19-05 | gate accepted an absent native library, hardcoded APK `overall="PASS"`, and aborted under `set -e` before writing any receipt | a receipt could read ALL GATES PASSED with no native library and no signature check |
| V19-06a | `BuildConfig.GIT_SHA` was **empty in both APKs** | `gitHeadSha()` read refs from the worktree gitdir, but linked worktrees keep refs in the **commondir** — same defect V17-01 fixed in `GitHeadReader` |
| V19-06b | `assembleRelease` emitted `app-release-unsigned.apk` | the documented debug-keystore signing had always been done **by hand outside Gradle**, so a clean checkout could never reproduce it |
| V19-07 | `PublishOwnershipPolicyTest` bet on filesystem timestamp granularity | `fileKey()` returns null on NTFS; the fallback uses creationTime with ~15 ms granularity, so recreate-within-a-tick was indistinguishable (~1 run in 10) |

Every fix is backed by an executed reproduction, and the negative-path suite (`scripts/ci-local-negative-test.sh`, 9 cases) now proves the gate **can** go red — a receipt set containing only green runs cannot show that.

**V19 gate of record** — `.agent-state/artifacts/ci-local/ci-receipt-20261117-185630.json`, sourceSha `552e3a2`:

| Gate | Result |
|------|--------|
| JVM | 1124 tests, 0 failed, 0 errors, 0 skipped |
| Lint | PASS |
| Native | PASS, 20,700,752 B, 4/4 symbols |
| debug APK | `10ab09a2…` 90,013,993 B, signature verified |
| release APK | `2ecaff99…` 66,431,349 B, signature verified |

Both APKs now embed their own source commit, and `:app:assembleRelease` is bit-reproducible at a fixed HEAD (rebuilding produced the identical SHA-256).

- **V19-03** — real end-to-end run on the emulator: capture → `RENDER_SUCCEEDED (FAST, 10ms)` → darkroom → export `928x696` → `SAVE_SUCCEEDED`, with the exported JPEG pulled and byte-verified (SOI/EOI, decodes 464x696). Evidence in `D:/666/SpectraShot/artifacts/v19/`.
- **V19-04** — Gradle printed "Finished 142 tests"; the JUnit XML contains **135** testcases. The XML is authoritative, and the discrepancy is recorded rather than smoothed.

State files: `.agent-state/V19_CHECKPOINT.json`, `V19_TASK_LEDGER.json`, `V19_HANDOFF.json`, plan at `docs/superpowers/plans/2026-11-17-v19-acceptance.md`.

> **What V19 does not establish.** No independent code review (`SELF_REVIEW_ONLY` — `ocr` has no LLM endpoint). No physical device, so Camera2 RAW/DNG, OEM extension probing, real AF/AE/EV application and Vulkan performance remain unverified. GitHub Actions never ran (billing). 7 instrumentation tests skip by design and are not counted as passing.

## 外部閘門 (凍結)

| 閘門 | 狀態 |
|------|------|
| GitHub CI | BLOCKED_BILLING（Actions 權限未處理，零步驟執行） |
| 實機驗收 (X200 Pro / MIAD01) | DEVICE_PENDING |
| ART OOM 協議 | IMPLEMENTED_UNVERIFIED（模擬器紅證，實機綠不足） |
| Vulkan 效能 | VULKAN=UNMEASURED |
| PR 合併 | NOT_AUTHORIZED |

## 跨電腦交接

新電腦重建開發環境請參見 `docs/BUILDING.md` 與 `docs/START_HERE.md`。最新工作狀態請參見 `.agent-state/R95_RUN_STATE.json`。D:/666 工作區收束請參見 `/d/666/SektraShot/rollback/ROLLBACK_MAP.md`。
