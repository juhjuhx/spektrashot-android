# Building SpektraShot

這份文件讓任何一台新機器（Windows 或 Linux）在有 Private Repo 存取權的前提下
重建完整開發環境。它同時說明本專案在此工作環境下的**已知建置限制**，
以免下一個 Agent 把環境問題誤判成程式問題。

---

## 1. 必要工具鏈

| 元件 | 版本 | 備註 |
| --- | --- | --- |
| JDK | 17 | AGP 8.x 不接受 8 或 21 |
| Android SDK Platform | 36 | `compileSdk = 36` |
| Android Build-Tools | 36.0.0 | |
| NDK | 29.0.14206865 | 對應 `ndkVersion` |
| CMake | 3.22.1 | 由 SDK Manager 安裝 |
| Gradle | 8.13（Wrapper） | 由 `gradlew` 自動取得，不要用系統 Gradle |
| Kotlin | 2.3.0 | 由 `libs.versions.toml` 指定 |
| AGP | 8.13.2 | |
| CameraX | 1.6.2 | 由 `libs.versions.toml` 指定 |
| Room | 2.8.5 | KAPT |
| KSP | 2.3.0-1.0.29 | declared in libs.versions.toml but not used |

Repo **不包含** SDK 絕對路徑。`local.properties` 由各機器自行產生，
且已被 `.gitignore` 排除。

---

## 2. 環境變數

### Windows（範例；路徑依你本機為準）
```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot
set ANDROID_HOME=C:\Users\%USERNAME%\AppData\Local\Android\Sdk
set PATH=%JAVA_HOME%\bin;%PATH%
```

### Linux / macOS
```sh
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME=$HOME/Android/Sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
```

### `local.properties`（每台機器各建一份，勿提交）

```properties
sdk.dir=C\:/Users/USER/AppData/Local/Android/Sdk
```

Windows 上磁碟機代號的冒號**必須以反斜線轉義**（`C\:`）。寫成未轉義的
`C:/...` 或使用反斜線路徑分隔符，`./gradlew :app:lintDebug` 會以
`PropertyEscape` 錯誤中止整個 gate：

```
local.properties:1: Error: Windows file separators (\) and drive letter separators
(':') must be escaped (\) in property files; use C\:/Users/... [PropertyEscape]
```

這個錯誤只在**全新 clone 第一次**執行 lint 時出現；已存在的
`app/build/intermediates/lint-*` 快取會讓它看起來通過。所以「我的機器上可以」
不是證據——乾淨的 clone 才是。

---

## 3. 取得程式碼

```sh
git clone https://github.com/juhjuhx/spektrashot-android.git
cd spektrashot-android
```

> 若 `git clone` 因環境限制失敗，改用 GitHub REST API 下載 tarball：
> ```sh
> gh api repos/juhjuhx/spektrashot-android/tarball/main > r8.tar.gz
> ```
> 注意：tarball 不含 Git 歷史。

---

## 4. 建置

```sh
./gradlew :app:assembleDebug
```

首次執行會下載 Gradle 8.13 與所有相依套件（需要網路）。

APK 位置：
```
app/build/outputs/apk/debug/app-debug.apk
```

### 原生函式庫
`app/src/main/cpp/CMakeLists.txt` 由 AGP 驅動 CMake 編譯，
產出 `libspektrafilm_engine.so`（僅 `arm64-v8a`）。
Vulkan shader 以預先編譯的 SPV 形式隨 App 打包，**不需要** shader 編譯工具鏈。

### 只建置原生部分（除錯用）
```sh
./gradlew :app:externalNativeBuildDebug
```

---

## 5. 測試與檢查

| 指令 | 內容 |
| --- | --- |
| `./gradlew :app:testDebugUnitTest` | JVM 單元測試（R7 基線為 15 個） |
| `./gradlew :app:connectedDebugAndroidTest` | 儀器測試（需接實機或模擬器） |
| `./gradlew :app:lintDebug` | Android Lint |

### 不依賴 Gradle 的快速檢查

當 Gradle 不可用時（見第 7 節），仍可執行下列**真實**檢查：

```sh
python scripts/kotlin_check.py     # Kotlin 型別檢查（PASS/FAIL 可當 gate）
python scripts/bracecheck.py <files...>
```

`kotlin_check.py` 的做法：直接以本地 Gradle 快取中的
`kotlin-compiler-embeddable` 加 SDK 的 `android.jar` 驅動編譯器，
不經過 Gradle。它能抓到真正的型別錯誤（本輪抓到 4 個），
但無法取代 AGP 的資源合併、manifest 合併與 R 類生成。

### 本機 CI 腳本

```sh
bash scripts/ci-local.sh
```

完整驗證閘門：NDK health、Room schema v1-v4（真正斷言 `contact_sheets` 有 `pageUris`/`pageStatuses`/`pageErrors`/`totalPages`）、JVM tests（`cleanTestDebugUnitTest` 強制重跑）、Lint、Native build（NDK `llvm-nm` 驗 4 個符號）、`assembleDebug` + `assembleRelease`（兩者都在本次執行內重建並驗簽章）。輸出 `ci-receipt.json` + 個別摘要。

**JAVA_HOME 必須覆寫**：本機預設的 JRE 1.8 無法執行 AGP 8.13.2，會失敗於
`Unrecognized option: --add-opens=jdk.compiler/com.sun.tools.javac.main=ALL-UNNAMED`。
腳本會自動指向 `jdk-17.0.2`，但手動跑 Gradle 時要自己設：

```sh
JAVA_HOME='/c/Program Files/Java/jdk-17.0.2' ./gradlew :app:testDebugUnitTest --no-daemon
```

> **2026-11-17 之前的收據一律作廢。** V18 在腳本本身找到 7 個缺陷，其中最嚴重的是 JVM gate
> 被 Gradle 判定 `UP-TO-DATE`、**實際執行 0 個測試**，而收據卻寫著 1066/1066 PASS；同時
> Room schema gate 路徑與 JSON 鍵都錯、永遠通過；release APK 是幾小時前的舊檔。
> V19 又找到 4 個：缺 native library 仍可 PASS、APK 收據無條件寫 `overall="PASS"`、
> `set -e` 讓簽章失敗在寫收據前就中止、以及注入用的變數沒有 export 導致 gate 死於
> `unbound variable`。
>
> 現在唯一有效的收據是 `.agent-state/artifacts/ci-local/ci-receipt-20261117-185630.json`（sourceSha `552e3a2`）。

### 負向驗收（證明閘門會紅）

```sh
bash scripts/ci-local-negative-test.sh
```

9 個案例各自注入一個壞條件（Gradle 非零退出、JUnit XML 缺失／含 failure、Room schema 版本缺失／
v4 缺欄位、native library 不存在、APK 簽章無效、收據 SHA 與磁碟不符，外加一個必須通過的控制組）。
每個案例除了要求非零退出，還要求**因為預期的那個原因**失敗 —— 只斷言非零退出的負向測試，
會在完全不相關的錯誤上也「通過」。

---

## 6. 簽章與敏感資料

**絕對不要提交到 Git：**

- `local.properties`
- `*.jks`、`*.keystore`、`keystore.properties`
- GitHub Token、API Key
- 使用者照片或測試影像

Debug 建置使用 AGP 自動產生的 debug keystore，無需設定。

Release 建置需要自行建立 keystore 並透過環境變數或
`~/.gradle/gradle.properties` 提供，**不可**寫進 repo。

---

## 7. 已知建置限制（重要）

### 7.1 Gradle 在**某些**受限 Agent 沙箱環境下無法啟動（非當前狀態）

> 2026-11-04 更新：本專案已在一般環境（danger-full-access）與 GitHub Actions
> 完整執行 `testDebugUnitTest` + `lintDebug` + `assembleDebug`（含 Native CMake），
> 逐里程碑 CI 全綠。**下列症狀只會出現在特定受限沙箱，不是專案缺陷。**

**症狀**
```
A problem occurred starting process 'Gradle build daemon'
Caused by: java.io.IOException: Cannot run program "...java.exe":
  CreatePipe error=5
```

**原因**：執行環境（例如限制型的 Agent 沙箱）拒絕子行程建立管道。
Gradle 啟動守護行程時必然建立管道，因此**任何** `./gradlew` 指令
都會在進入 configuration 階段之前失敗。`--no-daemon` 也一樣，
因為它仍會啟動一個單次守護行程。

**這不是專案缺陷。** 在一般開發機、CI runner 或容器中不會發生。

**判定方式**
```sh
git ls-remote https://github.com/...   # 若這裡也出現 pipe denied，就是環境問題
```

**因應**：在此類沙箱用 `scripts/kotlin_check.py` 做**輔助型別檢查**（結果標 `BUILD_PENDING`），
並在有完整環境的機器（或 GitHub Actions）執行真正的建置。
本專案的 `.github/workflows/ci.yml` 就是為此而存在；一般機器直接 `./gradlew` 即可。

### 7.2 沒有實機時的範圍

沒有 Android 實機時，仍可完成：
- 一般建置、單元測試、Lint
- 資料層、ViewModel、Compose UI 開發
- Contact Sheet 合成、OutputComposition 等純點陣圖邏輯

**必須**標記 `DEVICE_PENDING` 的部分：
- Vulkan 首帧與 reprint 實際行為
- CameraX 預覽與快門
- RAW_SENSOR 能力偵測與 DNG 色彩
- 實機效能數字

不得在沒有實機證據時宣稱效能提升比例。

---

## 8. GitHub Actions

`.github/workflows/ci.yml` 在高階 runner 上執行
`assembleDebug`、`testDebugUnitTest` 與 `lint`。
CI 產生的 APK 與本機產生的 APK **SHA 不同是正常的**
（時間戳與簽章差異），不可混為同一產物。

---

## 9. 從零驗證清單

新機器接手時，依序確認：

1. `java -version` → 17
2. `./gradlew --version` → 8.13
3. `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL
4. `./gradlew :app:testDebugUnitTest` → 通過
5. APK 存在於 `app/build/outputs/apk/debug/`
6. 安裝到 arm64 裝置後，首頁可開啟、相機可預覽、暗房可拖拉
