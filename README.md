<p align="center">
  <img src="docs/brand/spektrashot-icon.svg" alt="SpektraShot spectral aperture" width="124" height="124">
</p>

<h1 align="center">SpektraShot</h1>
<p align="center"><strong>拍下光，慢慢顯影。</strong><br>Analog-inspired camera &amp; spectral darkroom for Android.</p>

<p align="center">
  <a href="https://github.com/juhjuhx/spektrashot-android/releases"><img alt="GitHub pre-releases" src="https://img.shields.io/badge/Download-Internal%20QA-E2AD66?style=flat-square"></a>
  <a href="https://github.com/juhjuhx/spektrashot-android/actions/workflows/ci.yml"><img alt="GitHub CI" src="https://github.com/juhjuhx/spektrashot-android/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Android 11 and later" src="https://img.shields.io/badge/Android-11%2B-70B6AD?style=flat-square">
  <img alt="arm64" src="https://img.shields.io/badge/ABI-arm64--v8a-151B20?style=flat-square">
</p>

SpektraShot 是以底片攝影為靈感、在 Android 上運作的離線相機與暗房。它不只是在照片上疊一層濾鏡，而是把機身操作、底片卷、鏡頭能力與光譜顯影放進同一個攝影流程。為想要保留拍攝儀式感、同時需要快速直出的使用者而設計。

## 目前版本（最新）

| 項目 | 值 |
|---|---|
| 產品版本 | `R9.9.2-rc-film-mech`（r11） |
| versionCode | `89` |
| 通道 | `INTERNAL_QA`（工程預覽，非商業穩定版） |
| 套件 | `com.spektrashoot.app.internalqa`（與正式版並存） |
| 簽章 | QA 金鑰，`SIGNING_STATE=INTERNAL_TEST_ONLY`；**不是正式發行金鑰** |
| 真機狀態 | X200 Pro / MIAD01 **全部 `DEVICE_PENDING`** |

版本與通道的唯一來源是 [`version.properties`](version.properties)。建置/簽章細節見 [docs/BUILDING.md](docs/BUILDING.md)。

## r11 做了什麼（用白話說）

r11 不改相機或暗房的外觀，只把「畫面上顯示的狀態」和「真的做到的事」對齊，並補上原本缺少的檢查。三路變更都已有 JVM 測試，但**沒有任何真機（X200 Pro / MIAD01）驗收結果**。

**A. 相機 / RAW**

- 指定鏡頭拍攝 RAW/DNG 時，能力探測、規劃與擷取都用同一個實際 camera ID；指定鏡頭沒有 RAW 能力時會明示失敗，不會悄悄換成另一顆鏡頭。
- DNG 請求真的帶上變焦／裁切區（`CONTROL_ZOOM_RATIO` / `SCALER_CROP_REGION`）與曝光補償（`CONTROL_AE_EXPOSURE_COMPENSATION`），並從 CaptureResult 回讀確認是否生效。
- 手動曝光（`AE_MODE_OFF`）與 EV 互斥：手動曝光接管時 EV 不再可調，不會同時送出衝突的請求。
- 切換鏡頭／重新綁定後，舊的 RAW 能力探測與回讀結果會被丟棄（rebind epoch），不會把舊鏡頭的結果寫進新鏡頭。
- 原有 JPEG 拍攝路徑不變。

**B. 渲染 / 輸出**

- 底片套用結果分為 `APPLIED` / `IDENTITY` / `FAILED`，不再把「原圖」或「失敗」當成 FAST 成功；未知的底片預設不會被當成 identity 直接輸出。
- RAW 的 FAST / FULL 匯出以原始尺寸規劃，受限於匯出預算時會明示降級或拒絕（`FULL` / `DEGRADED` / `REJECTED`），不會用預覽尺寸冒充 FULL。
- JPEG 匯出改為同目錄暫存檔，先驗證編碼結果、結構、尺寸、EXIF 與取消狀態，再原子提交；失敗或取消時保留原片與既有成片，不覆寫。
- 渲染期間持有 RAW 記憶體租約（lease），結束或取消後釋放。

**C. ViewModel / UI**

- 相簿匯入在開始 IO 前就取得操作代次（generation），全程核對；已被取代的舊匯入不會改寫新的 busy、暗房或匯入狀態。
- 持久化的原檔與 Room 紀錄保持一致；匯入中途失敗不會留下半筆狀態。
- `previewEnabled` 與請求的引擎由 ViewModel 單一持有；重新整理、重新綁定、切鏡或換卷都不會把原本關閉的預覽重新打開。
- FULL 引擎只以真實渲染回呼顯示 FAST 或原生光譜，不把「請求 SPECTRAL」當成已生效。
- 後續小修：暗房標題與相機頁引擎徽章改以實際渲染引擎與 Vulkan 可用性顯示（Vulkan 不可用時徽章只能是 FAST）。

**誠實限制（本版不包含）**

- 沒有 Dazz / Gloam / Fimo 等外觀改動。
- 沒有任何效能實測數字；所有延遲、記憶體、幀率都未量測。
- 真機行為未驗（見下方「限制與未驗」）。

## 下載與試拍

**[前往 GitHub Releases 選擇最新 Internal QA 預發行版本](https://github.com/juhjuhx/spektrashot-android/releases)**

目前 GitHub 上最新的 QA 預發行是 [vc88 · 2027-01-01](https://github.com/juhjuhx/spektrashot-android/releases/tag/vR9.9.2-rc-film-mech-vc88)（[直接下載 APK](https://github.com/juhjuhx/spektrashot-android/releases/download/vR9.9.2-rc-film-mech-vc88/SpektraShot-internalQa.apk)）。**vc89 的 release 尚未建立**：它會在本提交推上 `main`、7 關 CI 通過後，由 `.github/workflows/ci.yml` 的 release job 自動建立。

### 如何找到 release 與下載

release 由 GitHub Actions 的 `CI` 工作流程產生，只有 `push` 到 `main` 且 build job 成功後才會跑 release job（`prerelease`、非 latest）。

| 欄位 | 規則 |
|---|---|
| Tag | `v<VERSION_NAME>-vc<VERSION_CODE>`，r11 即 `vR9.9.2-rc-film-mech-vc89` |
| 標題 | `SpektraShot R9.9.2-rc-film-mech · Internal QA (<前 7 位 commit SHA>)` |
| Target commit | 該次 `main` 的 commit SHA |
| 類型 | GitHub Pre-release（需登入 GitHub 才能下載） |
| 下載頁 | `https://github.com/juhjuhx/spektrashot-android/releases` 或 `.../releases/tag/<Tag>` |

每個 release 內含的檔案：

| 檔案 | 說明 |
|---|---|
| `SpektraShot-internalQa.apk` | 可安裝的 QA APK（QA 金鑰簽章） |
| `INTERNAL_QA_MANIFEST.json` | QA 產物清單（版本、套件、APK 指紋） |
| `RELEASE_MANIFEST.json` | 本次 run 的發行清單，綁定本次 receipt 與 commit |
| `SHA256SUMS` | 以上所有檔案的 SHA-256 |
| `ci-receipt-*.json`、`apk-receipt-internal-qa-*.json` | 7 關 CI 與 APK 檢查回執 |
| `SpektraShot-<前 7 位 SHA>-source.zip` | 該 commit 的原始碼（GPL/AGPL 對應來源） |
| `LICENSE`、`THIRD_PARTY_NOTICES.md`、`PRIVACY.md`、`README.md`、`FILM_BODY_R2.md` | 授權、隱私與操作說明 |

APK 的直接下載位址規則是 `.../releases/download/<Tag>/SpektraShot-internalQa.apk`；在 release 建立前該連結不存在，請以下載頁實際列出的檔案為準。

1. 使用 Android 11（API 30）以上、arm64-v8a 裝置，下載 `SpektraShot-internalQa.apk` 與同包 `SHA256SUMS`。
2. 確認 SHA-256 相符，再允許瀏覽器或檔案管理器安裝該 APK。
3. 已安裝同套件、同簽章版本時，直接覆蓋更新。**不要先卸載**，卸載可能刪除既有底片卷、原片與設定；重要照片先備份。
4. QA 套件為 `com.spektrashoot.app.internalqa`，與正式版身份分開。QA 金鑰不是正式發行金鑰。

> **目前是工程預覽 / Internal QA。** 7 關 CI 綠燈不等於 X200 Pro、MIAD01 或其他 Android 實機都已驗收。相機 RAW、實體鏡頭、手動控制與 Vulkan 支援取決於 OEM/裝置能力；沒有開放的鏡頭不冒充可用。遇到錯誤請保留原片，回報裝置、Android 版本及 APK 版本。

## 攝影工作流

| 模式 | 設計 |
|---|---|
| **直出 · Quick shot** | 大取景窗、一級控制、一次快門後保存原片，再依所選引擎產出成片。 |
| **整卷 · Film roll** | 用機身與膠卷預設整理曝光，選格、接觸印樣及批次顯影；機械回饋不應阻擋快拍。 |
| **暗房 · Darkroom** | 以既有光譜引擎調整底片／相紙回應，在裝置支援的情況下提高顯影品質。 |
| **FAST / SPECTRAL** | FAST 為快速近似，SPECTRAL 為光譜處理；實際引擎、降階與失敗需清楚區分（r11 起以實際回呼顯示）。 |

機身構想涵蓋 135 旁軸、半格、SLR、6×7、CCD、即影即有。畫幅、焦段及膠卷效果以真實可用控制優先，不宣稱每種機身的完整實拍體驗均已交付。

## 目前進度

| 項目 | 狀態 |
|---|---|
| 相機前端、一級控制、單拍/整卷路由 | 已合併；真機 `DEVICE_PENDING` |
| RAW 線性入口 | LibRaw 0.22.3 與既有光譜引擎；Android 真 DNG 驗收 `DEVICE_PENDING` |
| r11 A 相機/RAW | JVM 測試通過；真 Camera2 HAL 行為 `DEVICE_PENDING` |
| r11 B 渲染/輸出 | JVM 測試通過；Vulkan / LibRaw FULL 實機輸出 `DEVICE_PENDING` |
| r11 C VM/UI | JVM 測試通過；實機取景、取消時序 `DEVICE_PENDING` |
| RAW 記憶體、色域與渲染效能 | 未測實機峰值與延遲，**無效能數據** |
| 實體 Android、相容性、穩定發行 | `DEVICE_PENDING` |

各版來源、測試、產物與後續計畫：[工程主工單 #43](https://github.com/juhjuhx/spektrashot-android/issues/43) · [GitHub Actions](https://github.com/juhjuhx/spektrashot-android/actions) · [使用說明與限制](docs/FILM_BODY_R2.md)。

## 限制與未驗（`DEVICE_PENDING`）

以下項目在 JVM 上無法驗證，必須在真機（X200 Pro / MIAD01）上確認：

- 真 Camera2 HAL 的 DNG 擷取，以及 zoom / crop 與 EV 的寫入與 CaptureResult 回讀。
- Vulkan / LibRaw 的 FULL 輸出（含降級與拒絕路徑的真實裝置表現）。
- 實機取景、切鏡與重新綁定時的時序，以及取消／逾時的實際行為。
- 效能：未做任何實測，不提供延遲、記憶體或幀率數字。

真機測試完成前，不宣稱「實機可用」或「日用已通過」。

## 架構

```text
Jetpack Compose / Material 3
        │
CameraX + Camera2 Interop ── 原片 / JPEG / DNG
        │
Film Roll · Room · WorkManager
        │
RenderCoordinator ─────── FAST（快速近似）
        │
LibRaw → Linear RGB → SpektraLab / Vulkan Compute
        │
畫幅 · 成片 · 讀回及匯出
```

- **Android:** Kotlin 2.3.0、Compose、Material 3、CameraX/Camera2，minSdk 30 / targetSdk 36。
- **影像:** C++20 / JNI、LibRaw、SpektraLab、Vulkan、libjpeg-turbo。真 RAW 不以嵌入縮圖冒充線性解碼。
- **資料:** Room、Coroutines、WorkManager。保存原片、透明回報實際狀態，避免覆寫原始曝光。
- **隱私:** 主要拍攝與渲染流程在裝置上運行。App 不需要雲端顯影服務。

## 從原始碼建置

所需工具：JDK 17、Android SDK 36、NDK `29.0.14206865`、CMake 3.22.1；Gradle Wrapper 請以倉庫版本為準。

```bash
git clone https://github.com/juhjuhx/spektrashot-android.git
cd spektrashot-android
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
```

APK 輸出位於 `app/build/outputs/apk/`（`debug/`、`internalQa/`、`release/`）。Windows 使用 `gradlew.bat`。建置/簽章詳見 [BUILDING.md](docs/BUILDING.md)。

### 完整驗證（7 關）

```bash
bash scripts/ci-local.sh
```

7 關為：NDK health check、Room schema assets、APK package（`assembleDebug` / `assembleRelease` / `assembleInternalQa`）、JVM unit tests、Lint、Native build、Repository tooling tests。全部通過才算過。

### GitHub Actions

`.github/workflows/ci.yml` 是本專案的 CI：在 `push` 到 `main`、對 `main` 的 PR、或手動 `workflow_dispatch` 時觸發 build job（執行同一支 `scripts/ci-local.sh` 的 7 關），並在 build 成功且為 `main` push 時才執行 release job 建立 Internal QA Pre-release。實際能否觸發取決於倉庫設定與配額，請以 Actions 頁面與 release 的實際記錄為準；不要用手動聲稱代替 CI 結果。

最終發行由 CI 產生 APK、來源包、manifest、測試 receipt 與 SHA256SUMS。不要以 debug/unsigned 產物代替正式簽章版本或偽造通過結果。

## 文件

- [相機與操作契約](docs/FILM_BODY_R2.md)
- [開發路線圖](docs/ROADMAP.md)
- [工程交接](docs/HANDOFF.md)
- [工程入口](docs/START_HERE.md)
- [建置與簽章](docs/BUILDING.md)
- [圖示與品牌素材](docs/brand/README.md)
- [早期工程 README 原文（歷史，非目前驗收結果）](docs/history/README-film-body-vc16.md)
- [隱私說明](PRIVACY.md)
- [第三方來源與授權](THIRD_PARTY_NOTICES.md)

## 致謝與授權

本專案整合 [SpektraLab](https://github.com/JamesQiu2005/SpektraLab)、[SpektraLab Android](https://github.com/SAINTTaiYi/SpektraLab-Android)、[spektrafilm](https://github.com/andreavolpato/spektrafilm)、[LibRaw](https://github.com/LibRaw/LibRaw) 等開源技術。App 層及整合引擎、光譜資料使用不同授權；散發 APK 時須遵守 GPL、CC BY-SA、LibRaw 及其他相應授權條件。參見 [LICENSE](LICENSE)、[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 與 vendored license；不宣稱所有元件均為 Apache-2.0，商業發行前仍需完成授權檢查。
