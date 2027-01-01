<p align="center">
  <img src="docs/brand/spektrashot-icon.svg" alt="SpektraShot spectral aperture" width="124" height="124">
</p>
<h1 align="center">SpektraShot</h1>
<p align="center"><strong>拍下光，慢慢顯影。</strong><br>Local-first analog-inspired camera and spectral darkroom for Android.</p>
<p align="center">
  <a href="https://github.com/juhjuhx/spektrashot-android/releases"><img alt="Internal QA releases" src="https://img.shields.io/badge/Download-Internal%20QA-E2AD66?style=flat-square"></a>
  <a href="https://github.com/juhjuhx/spektrashot-android/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/juhjuhx/spektrashot-android/actions/workflows/ci.yml/badge.svg"></a>
  <img alt="Android 11+" src="https://img.shields.io/badge/Android-11%2B-70B6AD?style=flat-square">
  <img alt="arm64" src="https://img.shields.io/badge/ABI-arm64--v8a-151B20?style=flat-square">
</p>

SpektraShot 把底片相機、卷盒與數位暗房放在同一台 Android 裝置上。先保留原片，再選底片、畫幅與顯影方式；可單張直出，也可整卷整理、顯影與檢視接觸印樣。影像處理在裝置內完成，不需要帳號或雲端顯影。

**這是 Internal QA 工程預覽，不是 Google Play 正式版。** CI 通過不等於每支手機的相機、RAW、GPU 或拍攝速度都已驗收。X200 Pro／MIAD01 的實機驗收仍為 `DEVICE_PENDING`。

## 下載與安裝

**[下載 vc66 Internal QA APK](https://github.com/juhjuhx/spektrashot-android/releases/download/vR9.9.2-rc-film-mech-vc66/SpektraShot-internalQa.apk)** · [vc66 Release、manifest 與 SHA256SUMS](https://github.com/juhjuhx/spektrashot-android/releases/tag/vR9.9.2-rc-film-mech-vc66) · [所有版本](https://github.com/juhjuhx/spektrashot-android/releases)

本頁固定連到已發布的 vc66；更新版本請看 Releases，勿把開發 PR 或 Actions 的暫存包當成正式發行。APK SHA-256：`f0b529a74ed630b8b303f4158bad7498fc5c8fb60cd6ff17546e8f186b992745`。

1. 確認手機為 Android 11 / API 30 以上、ARM64。下載 APK 和同版 `SHA256SUMS`。
2. 比對 SHA-256 後，依 Android 提示允許該檔案管理器安裝未知來源 App。
3. QA 套件為 `com.spektrashoot.app.internalqa`，使用固定 QA debug 簽章，與正式套件分開。舊 QA 若為同簽章可覆蓋；簽章或版本不符時**先停下，不要為了安裝而卸載或清除資料**。
4. 第一次開啟時允許相機；相簿匯入與震動依功能使用。重要原片先備份，卸載會移除 App 專屬資料。

在 macOS / Linux 比對單檔：

~~~sh
shasum -a 256 SpektraShot-internalQa.apk
~~~

Windows PowerShell：

~~~powershell
Get-FileHash .\SpektraShot-internalQa.apk -Algorithm SHA256
~~~

比對 Release 的同檔名摘要。ADB 安裝只適用已開啟 USB 偵錯且授權此電腦的裝置：`adb install -r SpektraShot-internalQa.apk`。無法更新通常須先核對裝置 ABI、Android 版本、簽章及 versionCode；不要直接卸載。

## 第一次拍攝

| 目的 | 操作 | 應該看到什麼 |
|---|---|---|
| 快速拍一張 | 開啟相機，選「單張」，選畫幅／底片與可用鏡頭，對焦後按快門 | 原片成功寫入後才算完成；單張不會自動開卷 |
| 拍完整卷 | 在機身選「整卷」，建立或指定拍攝卷，確認卷名及剩餘格數 | 每次成功寫入一格；查看別卷不會自動改拍攝卷 |
| 檢查與顯影 | 開卷盒／相簿查看已寫入的格，收卷後選顯影，再開暗房調整 | 保留原片；成片與失敗／降階狀態分開顯示 |
| 匯出或分享 | 在暗房選擇輸出、確認後匯出，再用系統分享 | 成片寫入 `Pictures/SpektraShot`；分享不等於原片備份 |

- **焦段與鏡頭：**只會列裝置公開且可請求的能力。倍率可能是數位裁切；要求的鏡頭不等於實際啟用的實體鏡頭。以診斷回讀與成片為準。
- **FAST / SPECTRAL：**FAST 是快速近似，SPECTRAL 使用光譜路徑；不支援或資源不足時會有回退／拒絕。不要把回退當完整光譜結果。
- **RAW / DNG：**需要 Camera2 RAW 能力；手機可能不提供，或只提供特定尺寸。大圖可能因記憶體預算被拒絕，原片仍應保留。
- **原片備份：**卷詳情選「備份含原片」輸出 `.spkroll`，從卷盒「還原新卷」。檔案未加密，可能含 EXIF；放在私密位置。先驗證還原成功再刪原檔。

詳見 [逐步使用手冊](docs/USER_GUIDE_R5.md)、[相機操作與備份限制](docs/FILM_BODY_R2.md)、[隱私與權限](PRIVACY.md)。

## 工作流程與架構

![Capture, preserve, render, export workflow schematic](docs/brand/workflow-r5.svg)

*流程示意，非 App 截圖。原片、配方與匯出結果分開管理；介面不直接操作 JNI 全域結果。*

~~~text
Compose / CameraX + Camera2
    → ViewModel / Use cases → Room + durable originals
    → RenderCoordinator
        ├─ FAST approximation
        └─ SpectralSession → JNI → SpektraLab / Vulkan
    → output composition → MediaStore export
~~~

Android 使用 Kotlin、Compose、CameraX/Camera2、Room、WorkManager；原生層使用 C++20、LibRaw、SpektraLab 與 Vulkan。共用渲染由 RenderCoordinator 管理，機身外觀不另建渲染器。程式與資料來源、限制及授權見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 從原始碼編譯

需要 **JDK 17、Android SDK Platform 36、Build-Tools 36.0.0、NDK 29.0.14206865、CMake 3.22.1**。使用倉庫的 Gradle Wrapper（8.13），首次建置需網路。先透過 Android Studio SDK Manager 或 sdkmanager 安裝上述元件，並接受 SDK 授權。專案不提交 `local.properties` 或金鑰。

### macOS

~~~sh
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
git clone https://github.com/juhjuhx/spektrashot-android.git
cd spektrashot-android
chmod +x gradlew
./gradlew :app:assembleInternalQa --no-daemon
~~~

### Linux

~~~sh
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
git clone https://github.com/juhjuhx/spektrashot-android.git
cd spektrashot-android
chmod +x gradlew
./gradlew :app:assembleInternalQa --no-daemon
~~~

Linux 的 JDK 路徑依發行版調整，`java -version` 必須顯示 17。SDK 若在其他位置，設定 `ANDROID_HOME` 或於本機 `local.properties` 寫 `sdk.dir`。

### Windows PowerShell

~~~powershell
# 將 JAVA_HOME 改為本機 JDK 17 安裝位置
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
git clone https://github.com/juhjuhx/spektrashot-android.git
cd spektrashot-android
.\gradlew.bat :app:assembleInternalQa --no-daemon
~~~

QA APK 輸出於 `app/build/outputs/apk/internalQa/`。若需要本機測試版：`./gradlew :app:assembleDebug`（Windows 用 `.\gradlew.bat`）。本機 debug 簽章通常**不等於** GitHub QA 固定簽章，不能保證覆蓋已安裝版本。不要提交 keystore、密碼或 token。正式簽章另需發行者提供的安全設定，缺少時不可將 QA 當正式版。

## 驗證與排錯

~~~sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
~~~

Windows 改用 `.\gradlew.bat`。需連接裝置時另跑 `:app:connectedDebugAndroidTest`；編譯 androidTest 不等於裝置已執行。日常採針對性測試，完整七關與同版發行由 [GitHub Actions](https://github.com/juhjuhx/spektrashot-android/actions/workflows/ci.yml) 核對。

| 遇到的狀況 | 先檢查 |
|---|---|
| Gradle 或 AGP 啟動失敗 | `java -version`、`JAVA_HOME` 是否為 JDK 17；SDK / NDK / CMake 是否安裝 |
| 安裝時簽章不符 | 不卸載；核對套件 ID、簽章與版本，先備份原片 |
| 找不到超廣角或長焦 | 裝置 HAL 是否公開該鏡頭；倍率可能是裁切，匯出診斷核對 |
| RAW 拒絕或匯出失敗 | 保留原片，查看記憶體／格式限制與實際引擎；不要清 App 資料 |
| 需要回報問題 | 到 [#43](https://github.com/juhjuhx/spektrashot-android/issues/43) 提供版本、Android 版本、重現步驟及去識別診斷；不要上傳私人照片或序號 |

## 文件與授權

- [使用手冊](docs/USER_GUIDE_R5.md) · [Film Body 操作契約](docs/FILM_BODY_R2.md)
- [建置細節](docs/BUILDING.md) · [工程交接](docs/START_HERE.md) · [目前工單](https://github.com/juhjuhx/spektrashot-android/issues/43)
- [隱私](PRIVACY.md) · [品牌素材](docs/brand/README.md) · [授權清單](THIRD_PARTY_NOTICES.md)

App 原始碼、SpektraLab 整合、光譜資料與 LibRaw 各有不同授權。散布時須遵守適用的 Apache-2.0、GPL-3.0-or-later、CC BY-SA 4.0、LibRaw 及其他第三方條款，並保留對應來源與聲明；請以 [LICENSE](LICENSE) 和第三方清單為準。
