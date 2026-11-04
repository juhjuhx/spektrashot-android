# SpektraShot Android — R8 Full Engineering

完全離線運行的 Android 底片模擬相機與暗房工作流。

## 專案狀態

- **版本：R8.0.0（versionCode 8）** — 2026-11-04 完整工程交付，main `09ef5d92`
- 平台：Android (minSdk 30, targetSdk 36)
- UI：Jetpack Compose (Material 3) + 自適應版型 + 4 組 CameraSkins
- 相機：CameraX + Camera2 Interop + 多鏡頭目錄（RAW/DNG 能力閘門）
- 渲染：SpektraLab C++20 (Vulkan Compute) 與 FAST ColorMatrix 後備
- 建置：Gradle + AGP 8.13.2 + Kotlin 2.3.0 + Room 2.8.5 (KAPT)
- 驗證：74 JVM tests / 0 failures、Lint 0 errors、Native CMake、CI 全綠
- 實機驗收：`DEVICE_PENDING`（需 X200 Pro）
- 完整交接：`docs/START_HERE.md`；最終狀態：`docs/R8_FINAL_REPORT.md`

## 已完成功能 (R7)

1. FilmRecipe 與 Native 光譜參數整合（曝光、Push/Pull、Gamma、Halation、Grain、DIR、Preflash）
2. 底片、相紙、曝光、顯影、Grain、Halation、DIR、印相濾色與 Preflash 全部控制
3. Persistent SpectralSession、JNI Reprint、Negative Reuse
4. Material 3 FILM／PRINT／DETAIL 暗房，Before/After、渲染狀態與配方控制
5. 本地 Film Recipes、DeviceCapabilityProfile、RenderBackendPolicy、SPECTRAL_FULL JPEG 與 MediaStore
6. MediaStore 儲存可靠性修正 (P0-A)：寫入成功後才發布，失敗清理未完成項目
7. Film Roll (R8.1)：135/120 定量底片卷（36/24/72/48、15/16/12/10/8 格）、
   Room 持久化、狀態機（NEW→…→DEVELOPED）、整卷拍攝不逐張顯影
8. 批次顯影：WorkManager 佇列、進度、取消、重試、process-death 恢復、
   Room 原子提交、FAST 回退誠實標記
9. Contact Sheet (R8.2)：縮圖網格、底片與幀號碼、匯出 JPEG/PNG，不重跑完整顯影
10. Film Format / Film Edge / Date Imprint (R8.3)：輸出後疊加管線，不修改 Vulkan 光譜核心
11. RAW / DNG (R8.4)：Camera2 RAW_SENSOR 能力閘門、DngCreator、unbind/rebind
    不黑畫面、持久化 DNG；線性 RAW ISP / RAW+JPEG 同步擷取為 `DEVICE_PENDING`
12. 多鏡頭：CameraCapabilityScanner / CameraCatalog / ZoomStopRow（相對主鏡倍率）
13. Adaptive UI + CameraSkins (R8.5)：600dp 並排暗房、4 組原創外觀共用狀態

> 每個功能的程式碼、測試與 CI 證據見 `docs/R8_FINAL_REPORT.md` 與
> `docs/ROADMAP.md`。「完成」指已合併 main 且 CI 綠；實機行為仍標 `DEVICE_PENDING`。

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

./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
```

完整環境需求、Bootstrap 與疑難排解見 `docs/BUILDING.md`。

不得將 SDK/NDK 絕對路徑寫死於倉庫中。本機特有的路徑僅作為範例。

## 開發路線圖

詳見 `docs/ROADMAP.md`。R8 里程碑包括 Film Roll、Contact Sheet、Film Format/Edge/Date Imprint、RAW/DNG、自適應 UI / CameraSkins、Native 效能優化。

## 跨電腦交接

新電腦重建開發環境請參見 `docs/BUILDING.md` 與 `docs/START_HERE.md`。最新工作狀態請參見 `.agent-state/RUN_STATE.json`。
