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

## 下載與試拍

**[前往 GitHub Releases 選擇最新 Internal QA 預發行版本](https://github.com/juhjuhx/spektrashot-android/releases)**

已驗證的開發里程碑：[vc29 · 2026-12-29](https://github.com/juhjuhx/spektrashot-android/releases/tag/vR9.9.2-rc-film-mech-vc29)（[直接下載 APK](https://github.com/juhjuhx/spektrashot-android/releases/download/vR9.9.2-rc-film-mech-vc29/SpektraShot-internalQa.apk)）。之後的 APK 請以 Releases 頁面為準。

1. 使用 Android 11（API 30）以上、arm64-v8a 裝置，下載 `SpektraShot-internalQa.apk` 與同包 `SHA256SUMS`。
2. 確認 SHA-256 相符，再允許瀏覽器或檔案管理器安裝該 APK。
3. 已安裝同套件、同簽章版本時，直接覆蓋更新。**不要先卸載**，卸載可能刪除既有底片卷、原片與設定；重要照片先備份。
4. QA 套件為 `com.spektrashoot.app.internalqa`，與正式版身份分開。QA 金鑰不是正式發行金鑰。

> **目前是工程預覽 / Internal QA。** GitHub CI 綠燈不等於 X200 Pro、MIAD01 或其他 Android 實機都已驗收。相機 RAW、實體鏡頭、手動控制與 Vulkan 支援取決於 OEM/裝置能力；沒有開放的鏡頭不冒充可用。遇到錯誤請保留原片，回報裝置、Android 版本及 APK 版本。

## 攝影工作流

| 模式 | 設計 |
|---|---|
| **直出 · Quick shot** | 大取景窗、一級控制、一次快門後保存原片，再依所選引擎產出成片。 |
| **整卷 · Film roll** | 用機身與膠卷預設整理曝光，選格、接觸印樣及批次顯影；機械回饋不應阻擋快拍。 |
| **暗房 · Darkroom** | 以既有光譜引擎調整底片／相紙回應，在裝置支援的情況下提高顯影品質。 |
| **FAST / SPECTRAL** | FAST 為快速近似，SPECTRAL 為光譜處理；實際引擎、降階與失敗需清楚區分。 |

機身構想涵蓋 135 旁軸、半格、SLR、6×7、CCD、即影即有。畫幅、焦段及膠卷效果以真實可用控制優先，不宣稱每種機身的完整實拍體驗均已交付。

## 目前進度

| 項目 | 狀態 |
|---|---|
| 相機前端、一級控制、單拍/整卷路由 | vc28 A1/A2 已合併；真機待驗 |
| RAW 線性入口 | vc29 B1 接入 LibRaw 0.22.3 與既有光譜引擎；Android 真 DNG 驗收待完成 |
| 即時效果、共用畫幅與取景/出片 | C1 後續工作 |
| RAW 記憶體、色域與渲染效能 | D1 後續工作；未測實機峰值與延遲 |
| 實體 Android、相容性、穩定發行 | E1 / FINAL；`DEVICE_PENDING` |

各版來源、測試、產物與後續計畫：[工程主工單 #43](https://github.com/juhjuhx/spektrashot-android/issues/43) · [GitHub Actions](https://github.com/juhjuhx/spektrashot-android/actions) · [使用說明與限制](docs/FILM_BODY_R2.md)。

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
./gradlew :app:assembleInternalQa
```

APK 輸出位於 `app/build/outputs/apk/internalQa/`。Windows 使用 `gradlew.bat`。建置/簽章詳見 [BUILDING.md](docs/BUILDING.md)。日常開發只做必要的本機針對性檢查；完整七關在 GitHub Actions 對同一提交執行。最終發行由 CI 產生 APK、來源包、manifest、測試 receipt 與 SHA256SUMS。不要以 debug/unsigned 產物代替正式簽章版本或偽造通過結果。

## 文件

- [相機與操作契約](docs/FILM_BODY_R2.md)
- [開發路線圖](docs/ROADMAP.md)
- [工程交接](docs/START_HERE.md)
- [圖示與品牌素材](docs/brand/README.md)
- [早期工程 README 原文（歷史，非目前驗收結果）](docs/history/README-film-body-vc16.md)
- [第三方來源與授權](THIRD_PARTY_NOTICES.md)

## 致謝與授權

本專案整合 [SpektraLab](https://github.com/JamesQiu2005/SpektraLab)、[SpektraLab Android](https://github.com/SAINTTaiYi/SpektraLab-Android)、[spektrafilm](https://github.com/andreavolpato/spektrafilm)、[LibRaw](https://github.com/LibRaw/LibRaw) 等開源技術。App 層及整合引擎、光譜資料使用不同授權；散發 APK 時須遵守 GPL、CC BY-SA、LibRaw 及其他相應授權條件。參見 [LICENSE](LICENSE)、[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 與 vendored license；不宣稱所有元件均為 Apache-2.0，商業發行前仍需完成授權檢查。
