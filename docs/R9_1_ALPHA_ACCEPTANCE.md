# SpektraShot R9.1-alpha — 交付與驗收

**Status:** CODE_DONE / CI_VERIFIED / DEVICE_PENDING
**Mission:** `MISSION=SPEKTRASHOT_R9_FULL_COMPLETION` · Phase R9.1
**Baseline main:** `31b6c2b3d9e89ae7d0420dfba5f431768639f744` (CI `41874808913` SUCCESS, 98 JVM tests)
**Feature branch:** `feat/r9-1-film-roll-camera`
**PR:** [#13](https://github.com/juhjuhx/spektrashot-android/pull/13) → main · **CI run `41984814654` SUCCESS** (job `127102968253`, 12/12 steps; head `a6a73c0`) — kept OPEN; see §協調
**Version:** `versionCode = 9` · `versionName = "R9.1.0-alpha"`

## 1. 版本化 APK（fresh clean build，非重新命名舊檔）

| 欄位 | 值 |
|---|---|
| Path | `dist/SpektraShot-R9.1-alpha-debug.apk` |
| Size | 84,346,865 bytes |
| SHA-256 | `44ad5eae41817ecd403f86133bc88df33d7492e08f547343bd0dad204e37fe92` |
| Build | `:app:clean` (獨立 invocation) → `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon --stacktrace`, BUILD SUCCESSFUL 5m11s, 59 tasks all executed |
| Native | CMake arm64-v8a；APK 內確認 `lib/arm64-v8a/libspektrafilm_engine.so` 等 4 個 .so 已打包（**打包驗證，非實機正確性證明**） |
| JVM tests | 176 / 0 failures / 0 errors / 0 skipped (20 classes) |
| Lint | 0 errors (83 Warning / 2 Hint) |
| Runner APK | SHA-256 `6a94035948f975b063aac36292b32b8fec3f5ad31266bc12b45fd50106170ecf`（job log `sha256sum`）；與本機不同為正常 |

> 與 R7 `062f6ccd…`、R8 `e2ca2da4…`、R9-20 `819e6fef…`、R9-30 `ca55ad5c…` 皆不同，絕不混同。

## 2. R9.1 功能變更（使用者可操作，非佔位）

| 功能 | 行為 | 證據 |
|---|---|---|
| FILM_ROLL_CAPTURE | 相機頁 Single Shot / Film Roll 模式切換；建立 135 36 格 / 120 6x6 12 格（9 種 preset）；卷名+剩餘格數 banner；「繼續拍攝」入口；重啟 App 由 SharedPreferences + Room 驗證後恢復上一卷；SingleShot 不再誤加卷；多卷時快門寫入選定卷 | `FilmRollModePolicyTest` 11 + instrumented 2 |
| DURABLE_STORAGE | `DurableAssetStore`：外部 Pictures 目錄持久化、長度驗證、非 cache 才標成功；失敗回明確錯誤且保留可重試來源，Frame 未 Commit、容量未消耗；durable save 成功後才寫 Room | `DurableAssetStoreTest` 11 |
| ROLL_FRAME_DARKROOM | Roll Detail 點一格 → 讀真原圖 + Recipe Snapshot → 真 Darkroom → 編輯/預覽/匯出 → 成片存回原卷（`commitDevelopedFrame` withTransaction）；重新開啟同格續編 | `FrameDarkroomPolicyTest` 11 |
| FOCUS | `isFocusMeteringSupported` 探測 + `startFocusAndMetering` Future 收集 SUCCESS/FAILURE/CANCELLED；不支援誠實標示 | `CameraControlPolicyTest` |
| CONTINUOUS_ZOOM | 真實 `ZoomState` min/max、pinch-to-zoom、連續 slider、0.5/1/2/3x 僅捷徑；邏輯鏡優先、綁定失敗退回 | `CameraControlPolicyTest` |
| CAPTURE_EV | 真實 `ExposureState` 範圍/步階 EV slider、目前 EV 顯示、不支援標 AE 自動 | `CameraControlPolicyTest` |
| ASPECT_RATIO | 4:3 / 3:2 / 1:1 / 16:9 / 原始；4:3+16:9 走 CameraX 原生 hint，3:2+1:1 走可重現中心裁切；選擇寫入 `FilmRecipe.outputAspectRatio`（schema 5）並進 Recipe Snapshot；預覽外框與輸出比例一致；單張與整卷批次皆生效 | `AspectRatioPolicyTest` 12 + `AspectRatioCompositionTest` 7 |
| DIAGNOSTICS_JSON | `OperationTrace` opt-in 128 筆事件 ring（鏡頭綁定/對焦/曝光/快門/持久化/卷/Frame/顯影/匯出）；去識別化（無路徑/token/PII）；寫入 `DeviceDiagnostics.collect` 的 `operationTrace`；Diagnostics 第二個 opt-in 開關；相機頁既有「複製/匯出 JSON」 | `OperationTraceTest` 9 |

## 3. 上游整合（selective port，無整套 Fork、無第二套 Native）

- **CONCEPT PORT（無程式碼複製）**
  - GrapheneOS/Camera `ImageSaver.kt` (MIT) → durable save → verify → Frame Commit ordering（`DurableAssetStore`）
  - google/jetpack-camera-app `FocusMetering.kt` / `ZoomStateManager.kt` (Apache-2.0) → AF Future 結果、連續 zoom
  - android/camera-samples `CameraXExposureController.kt` → EV range/step
- **DEFER / REJECT**：thetechgeekko/Spektrafilm-android (GPL-3.0 copyleft，且為不同光譜引擎 → 不混)、SpektraLab-Android v1.5.0e 的 Vulkan band dispatch（R9.2 再評估）、OEM Extensions、VMA/libyuv（未量測不引入）
- 完整決策見 `docs/R9_UPSTREAM_LEDGER.md`（238 行，含 LICENSE/版本/已讀檔案/Honesty Notes）

## 4. 裝置驗收（DEVICE_PENDING — 需 X200 Pro / MIAD01）

無實機，以下為**待執行腳本**，不得預先標記通過：

```bash
# 安裝本版
adb install -r dist/SpektraShot-R9.1-alpha-debug.apk

# R9.1 第一完成條件（人工）
# 1. 建立 135 36 格卷 → 拍 3 張
# 2. -force-stop 後重開 App → 原卷 + 3 張原圖仍在（外部 Pictures，非 cache）
# 3. 回卷繼續拍攝 → 收卷 → 選配方整卷 SPECTRAL 沖印
# 4. 查看成片 → 點開一格進暗房 → 調整/匯出 → 成片存回原卷
# 5. 另建 120 6x6 12 格卷重複；切 1:1 / 3:2 確認輸出 JPEG 真的該比例
# 6. 設定頁開「操作事件追蹤」→ 操作後「複製 JSON」確認 operationTrace 有事件鏈且無路徑/token

# Instrumentation（需連線裝置/emulator）
./gradlew :app:connectedDebugAndroidTest
```

已知不支援／待實機判定：X200 Pro/MIAD01 實體鏡頭 ID 與綁定行為、CameraX 1.6.2 CameraPipe 在各 OEM 的 RAW/DNG rebind、OEM HDR/Night、50MP+ 高解析、ZSL。

## 5. 協調（重要）

owner 另有一條 **draft PR #12**（`feat/r9-1-camera-roll-durable-darkroom`，34 commits）處理相同 R9.1 P0 主題。**PR #13 保持 OPEN、CI-GREEN、不合併**，避免覆寫他人分支；由 owner / ChatGPT 獨立審查決定權威分支。無 force push、PR #12 未被更動。

## 6. 技術債（誠實）

- `.github/workflows/ci.yml` 本機有 `--stacktrace --info` 但未推送（gho_ token 缺 workflow scope；一次性重新授權請求 m04701 已提出，非阻塞）。
- 平行 PR #12 合併時可能產生語意衝突；需 owner 裁決。
- 實機 AF 成功率 / render latency / 50MP 記憶體行為尚未量測，不捏造數字。
