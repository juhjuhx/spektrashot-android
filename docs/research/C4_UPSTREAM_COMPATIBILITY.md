# C4 — 上游相容性對照矩陣

- **生成日期：** 2026-11-15
- **分支：** `docs/r9-8-c4-upstream`（READ-ONLY 研究分支）
- **本分支 HEAD：** `e66db8faad5e3af2700157bf4656a2ae9f8bd0f4`
- **範圍：** 對五個上游專案與 SpektraShot 現行實作做逐維度對照。**未修改 `app/` 下任何檔案**；未複製任何上游程式碼。
- **方法：** 五個上游以 `git ls-remote` 取得 HEAD/預設分支/tag，再 `git clone --depth 1` 至 worktree 外的 `/tmp/c4-upstream/`，逐檔 `read`/`grep`。我們自己的實作以 `read`/`grep` 讀 `app/src/main/`。
- **GitHub REST API 不可用**（`api.github.com` 對本機 IP 回 HTTP 403 rate-limit），因此**未使用** `/repos`、`/git/trees` 等端點；所有上游事實來自 clone 後的本機檔案或 repo 內文件。GitHub HTML 頁面只回傳導覽外框，未採用。

## 標記圖例

| 標記 | 意義 |
| --- | --- |
| 事實 + 證據 | 已讀到來源；證據為 URL 或 `file:line` |
| `UNVERIFIED` | 無法查證或刻意未讀；理由見 §4 |
| `N/A` | 該維度對此專案不成立（例如無原生引擎者談不上 JNI 生命週期） |

矩陣儲存格只放**短證據指標**；完整敘述與引文見 §2 逐維度註記。

---

## §0 上游專案清單

| # | 專案 | 預設分支 | HEAD（2026-11-15） | 最新 tag | 主要語言／建置 | LICENSE（SPDX） | 最後 commit |
| --- | --- | --- | --- | --- | --- | --- | --- |
| U1 | [SAINTTaiYi/SpektraLab-Android](https://github.com/SAINTTaiYi/SpektraLab-Android) | `master` | `b17f6d2bdcd8024bb62abf212d10819115ca2d87` | `v1.6.2m` | Java + C++20；**無 Gradle**，手寫 shell 五步建置 | **GPL-3.0**（`LICENSE` 35149 B，README 宣告 `GPL-3.0-or-later`） | 2026-11-11 06:01:12 +0800 |
| U2 | [thetechgeekko/Spektrafilm-android](https://github.com/thetechgeekko/Spektrafilm-android) | `main` | `e70771cf99e61481feb471d5c4ac827a488c73f6` | `v1.0.0` | Kotlin + C++／Vulkan；Gradle（AGP + Compose） | **GPL-3.0** + §7(b) 附加署名條款（`NOTICE.md`） | 2026-11-11 04:06:56 -0500 |
| U3 | [google/jetpack-camera-app](https://github.com/google/jetpack-camera-app) | `main` | `811c1289c452daa04b9a44261f74c26571a11f7c` | **無 tag** | Kotlin + Compose；Gradle（AGP 9.3.1） | **Apache-2.0**（`LICENSE` 11358 B） | 2026-11-11 00:39:53 +0000 |
| U4 | [android/camera-samples](https://github.com/android/camera-samples) | `main` | `154c954abc5c80dddf07d264319cf89a3e1ccda9` | **無 tag** | Kotlin + Compose；Gradle | **無根目錄 LICENSE**；逐檔 Apache-2.0 標頭 | 2026-11-03 11:50:11 -0500 |
| U5 | [GrapheneOS/Camera](https://github.com/GrapheneOS/Camera) | `main` | `1054a8b91a82f6e49982adf297db37bcf89d95fe` | `93`（數字型，共 91 個） | Kotlin；Gradle（AGP，Java 17） | **MIT**（`LICENSE` 1058 B） | 2026-11-14 15:37:44 +0200 |

### 各專案做什麼（一段）

- **U1 SpektraLab-Android** — SpektraLab 底片／相紙模擬引擎（Vulkan）的非官方 Android 埠：RAW 進、物理建模的底片出。引擎本體不在本 repo，位於兄弟 checkout `SpektraLab-android-adreno/engine`（`app/src/main/cpp/CMakeLists.txt` 以 `${PROJECT_ROOT}/../SpektraLab-android-adreno/engine` 引用）；本 repo 提供 JNI 橋、Java UI、建置腳本與 RAW 解碼。81 個波長（380–780 nm，5 nm 間隔）、25 款底片、9 款相紙、LibRaw 原生解碼。
- **U2 Spektrafilm-android** — 同一份 spektrafilm 光譜資料的獨立 Android 實作，主打完整編輯器（曝光、亮暗部、白平衡、色調曲線、顆粒、光暈、擴散、放大機濾鏡、相紙號數、日期戳、歷史、版本）與遮罩頁（徑向／漸層／AI 人皮遮罩）。引擎為原生 C++ · Vulkan，位於 `engine/spektra-core/src/main/cpp/`。
- **U3 jetpack-camera-app** — Google 的 CameraX 參考相機 App，「聚焦 app 開發者會用到的功能，完全以 CameraX、Kotlin 與 Jetpack Compose 構成」，供開發者與 OEM 驗證相機功能實作。**無影像處理引擎**：原生碼只有 `core/camera/src/main/cpp/jni_hooks.cpp`，內容是回傳 `JNI_VERSION_1_6` 的 `JNI_OnLoad`。
- **U4 camera-samples** — 單一獨立 App，以目錄形式展示 Camera2 與 CameraX API；31 個各自獨立的 sample 模組共用一層 scaffolding。涵蓋 RAW/DNG、Ultra HDR、Extensions、手動控制、超慢動作、QR/ML 等。
- **U5 GrapheneOS/Camera** — 基於 CameraX 的 GrapheneOS 預設相機，取代 AOSP Camera。無原生碼、無 RAW、無影像引擎；重點在**拍攝耐久性**（`ImageSaver` 的分段流水線、`IS_PENDING` + `fsync`、失敗即刪除）與 9 個以上的耐久性迴歸測試。

### 維護狀態

五個專案在 2026-11-03 至 2026-11-14 之間都有 commit，**全部仍在維護**。最活躍者為 U5（2026-11-14）與 U1／U2／U3（皆 2026-11-11）。

---

## §1 對照矩陣

欄位：**S** = SpektraShot（本 repo）｜**U1**–**U5** 見 §0。

| 維度 | S — SpektraShot | U1 — SpektraLab-Android | U2 — Spektrafilm-android | U3 — jetpack-camera-app | U4 — camera-samples | U5 — GrapheneOS/Camera |
| --- | --- | --- | --- | --- | --- | --- |
| **Native Engine** | C++20，`cpp/spektralab/` 共 73 檔；手寫 C ABI `spk_engine.h`，`SPK_TRANSPORT_VERSION 1`／`SPK_SCHEMA_VERSION 1`，全部 `noexcept`，失敗＝負值 `spk_status` + `spk_last_error`（`include/spektrafilm/spk_engine.h`） | 引擎不在本 repo：`app/src/main/cpp/CMakeLists.txt` 指向 `${PROJECT_ROOT}/../SpektraLab-android-adreno/engine`；本 repo 只有 JNI 橋 `spektralab_jni.cpp` + `spektralab_raw_jni.cpp` | 原生 C++ · Vulkan 引擎在 `engine/spektra-core/src/main/cpp/`；12 個 `.comp` shader（`filming.comp`、`printing.comp`、`grain.comp`、`glare.comp`、`halation_scatter.comp`、`scan_spectral*.comp`、`fft_convolve.comp`、`contrast_mask.comp`、`cctf_encode.comp`） | **無影像引擎**。`core/camera/src/main/cpp/jni_hooks.cpp` 全文只有 `JNI_OnLoad` 回傳 `JNI_VERSION_1_6` | **無原生碼**（`find` 對 `*.cpp`／`*.c`／`CMakeLists.txt` 無結果） | **無原生碼**（同上 `find` 無結果） |
| **JNI Lifecycle** | 引擎註冊表 `g_engine_mutex` + `std::map<jlong, EngineInfo> g_engines`，含 `closing`／`destroyed`／`openSessions`；destroy 延後至最後一個 session 關閉，且**在 mutex 外**執行（`jni/spektralab_jni.cpp`）。結果槽 `g_result` + `g_result_mutex`（~564–566），helpers `g_result_begin`/`assign`/`release`/`owned_by`（~960–978）。Kotlin 側 `JniTransactionLock.kt` 把 Render→Copy→End 包成不可分割交易 | `spektralab_jni.cpp` 有 `g_result` 全域結果槽與 `g_source_profile_mutex`（:637，用於 :864、:1009）；**未見**引擎／session 註冊表。是否延後 destroy：`UNVERIFIED` | `UNVERIFIED`（未讀其 JNI 層） | `N/A`（無 JNI 物件） | `N/A` | `N/A` |
| **Vulkan Compute** | **有**。`gpu/vulkan_gpu.cpp`：`VK_SHADER_STAGE_COMPUTE_BIT`（:1372、:1385、:1403）、`vkCmdDispatch`（:839–840）。三層防護：① `maxStorageBufferRange` 以 `Arg::window(offset,range)` 綁定視窗，超限即報錯並同時印出「需要多少 MiB／裝置允許多少 MiB／最大幾 MP」（:760–772）；② `maxComputeWorkGroupCount[0]` 超限時**切成多個 1D dispatch**（非 2D 折疊），僅 `spk_reduce_max` 與 `spk_split_probe` 保留折疊路徑（:703–733）；③ `dispatch_tiled`（`pipeline/tiling.hpp`）依 `max_storage_buffer_range()` 自動選 band_rows | **有**（Vulkan 引擎）。README 自述兩道硬限：`maxStorageBufferRange` 128 MiB（34.5% 裝置，多為 Adreno 7xx）與 `vkCmdDispatch` ≤ `maxComputeWorkGroupCount[0]`×256；機制為 `dispatch_window(kernel, args, n, origin, read_bias)` + row-band + push-constant base（`docs/tiling.md`） | **有**（Vulkan compute，`.comp` shader 見左欄） | **無** | **無** | **無** |
| **16/32-bit Processing** | 內部平面 float32（`spk_image{const float* data}`），輸出 `spk_result.rgba16` 為 **uint16**（`spk_engine.h`）。JPEG 匯出逐列 uint16→uint8（`jni/spektralab_jni.cpp:1299–1308`）。TIFF 為 16-bit 但**僅 Windows 可寫**（`io/image_writer.cpp:135` 於非 `_WIN32` 直接回 "the native TIFF file writer currently requires Windows"） | TIFF **16-bit** + sRGB ICC；DNG **linear 16-bit**（README） | PNG16／TIFF16（`ExportCache.kt` 自述「PNG16 encode 3251 ms p50」、「TIFF16 71 MB」） | 靜態照 8-bit SDR；Ultra HDR 以 gain map（`JPEG_R`）承載（README） | RAW 經 `DngCreator` 輸出 16-bit DNG（`samples/camera2-rawcapture/.../Camera2RawCaptureController.kt:388`）；Ultra HDR gain map | 8-bit JPEG；**無 RAW**（`grep RAW_SENSOR`／`DngCreator` 於 `app/src/main/java/` 無結果） |
| **RAW/DNG** | **拍攝：有**。`camera/DngCaptureSession.kt` 以 `DngCreator` + `ImageFormat.RAW_SENSOR`（:12、:185、:277、:289），並明訂「絕不把 JPEG 重新包裝成 DNG」。**匯出：無**。`nativeExportDng` 直接 `throw_runtime(env, "DNG export is handled by Android RAW pipeline")`（`jni/spektralab_jni.cpp:1461–1464`），且 Java 端 `nativeExportDng` 在 Kotlin 無呼叫點 | LibRaw 原生解碼 CR2／NEF／ARW／RW2／RAF／DNG；Nikon HE／HE★ 回 `E-1108`；DNG 匯出 linear 16-bit（README） | libraw 封裝存在（`com.spectrafilm.libraw.WhiteBalance` 被 `GradeCache.kt` import）；DNG **匯出**支援：`UNVERIFIED` | **無 RAW**（`grep RAW_SENSOR`／`DngCreator` 無結果） | **有**：`RAW_SENSOR` → `DngCreator`（`camera2-rawcapture`），含 in-app 檢視／再曝光／再白平衡 | **無 RAW** |
| **CameraX/Camera2** | CameraX **1.6.2** + Camera2 Interop（`gradle/libs.versions.toml:17`；`camera/CameraManager.kt:9` import `Camera2CameraInfo`，:248 `@OptIn(ExperimentalCamera2Interop)`）；`ProcessCameraProvider`（:19、:382）、`unbindAll()`（:441）、`bindToLifecycle`（:498） | `UNVERIFIED`（未讀其相機層；repo 內有 `MainActivity.java`） | `UNVERIFIED` | **僅 CameraX**，版本 `1.7.0-SNAPSHOT`（`gradle/libs.versions.toml:28`）；`camera-camera2`／`camera-core`／`camera-compose`（:91–95）；30+ 個 Gradle 模組（`settings.gradle.kts`） | **兩者皆有**：31 個 sample 模組，Camera2（10 個）與 CameraX（21 個）並列（`samples/`） | **僅 CameraX 1.6.2**（`gradle/libs.versions.toml:7`），`bundles.camerax` 六件套（`app/build.gradle.kts` 引用 `libs.bundles.camerax`）；無 Camera2 直接使用 |
| **Film Recipe** | `model/FilmRecipe.kt` data class → `toSpektraLabParamsJson()` 送 `spk_set_params`；`assets/resources/profiles/` 共 **34** 個 JSON（底片＋相紙混合） | 25 款底片 + 9 款相紙（README）；另有 6 段片門／片邊／日期背印 | 25 款底片 + 9 款相紙、6 組內建 preset、完整編輯器、歷史／版本（README） | `N/A`（無底片模型） | `N/A`（有 `camerax-effects` 的 ColorMatrix 濾鏡，非底片模擬） | `N/A` |
| **Local Mask** | **有**。RFC-024 virtual contrast mask：`pipeline/contrast_mask.cpp`（host 端 guided filter／Gaussian 取 base + pointwise epilogue，可 band）；C ABI `spk_contrast_mask_field`（`engine.cpp:2687`）；`node_count_ += contrast_mask_wanted()`（`pipeline.cpp:479`） | **未實作**：README 明言 Vulkan backend 不支援 `contrast_mask_*`，介面**明確拒絕**而非靜默忽略 | **有**。`model/contrast_mask.{h,cpp}` + `gpu/contrast_mask.comp`；`contrast_mask.h` 標頭自述「NOT an upstream spektrafilm stage… The idea is SpektraLab's RFC-024 virtual contrast mask… this is an independent implementation for the Android engine」。另加徑向／漸層／AI 人皮遮罩 | `N/A` | `N/A` | `N/A` |
| **Cache** | 三層：① `core/setup_cache.cpp`（CAM16 C_max 表 + Hanatos tc_lut，跨 rebuild 保留）；② per-tier cached negative（`cached_negative_bytes`，`engine.cpp:500`）；③ `RenderCoordinator` 的 `sourceCache` LRU + byte budget（:372 `trimSourceCache`）；另 `alloc_file_backed`／`upload_file_backed` 檔案背襯平面（`gpu/gpu.hpp:348–349`） | `spk_reprint` 用引擎快取的負片；JNI 註解明言「The engine itself drops the cache when a shoot-layer field changes, so this flag can never reprint a stale negative」（`spektralab_jni.cpp:733–738`）；`spk_trim_pool` 暴露於 JNI（:117） | **五個快取**：`ExportCache`（編碼後容器位元組，SHA-256 + contract version）、`RenderPayloadCache`（引擎 float 輸出）、`GradeCache`（PRISTINE 未分級母本，單槽）、`DecodedSourceCache`、`ProxyDiskCache` | `N/A` | `N/A` | `N/A` |
| **Batch Export** | `library/BatchDevelopmentCoordinator.kt`：一捲底片＝一個 WorkManager unique work `"devroll_<rollId>"`，`ExistingWorkPolicy.KEEP`（:90），**併發上限 1**（:32 註解：「JNI global result slot is shared; parallel runs would overwrite each other」） | 批次匯入／匯出（README） | `BatchExport.kt` + `EditorBatchExport.kt` + `EditorExportHost.kt` | `N/A` | `N/A` | `N/A` |
| **Peak Memory** | `render/MemoryBudgetController.kt`：`MIN_HEAP_HEADROOM_RATIO=0.25`、`MIN_FREE_HEAP_BYTES=32 MiB`、`ALLOCATION_SAFETY_FACTOR=0.5`、`ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES=128 MiB`、`LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES=32 MiB`、`OOM_TIGHTEN_THRESHOLD=2`／`OOM_TIGHTEN_FACTOR=0.5`。引擎側 `spk_memory_report` 回報 pool `live`/`free`/`pending` 與 `persistent.file_backed_bytes`（`engine.cpp:460–510`）。**`trim_pool` 存在於 `gpu/gpu.hpp:519` 與 `vulkan_gpu.cpp:1015`，但未出現在 `spk_engine.h`，也未接 JNI** | `spk_trim_pool` **已接 JNI**（`spektralab_jni.cpp:117`）；`DeviceProbe.java`：`DISPATCH_PIXEL_CAP=16_490_040`（:37）、`HARD_PIXEL_CAP=42_000_000`（:52）、`CANARY_NEED_BYTES=504 MB`（:62） | `ExportCache.Budget(maxBytes = 320 MiB, maxEntries = 4, maxAgeMillis = 24 h)`；`RenderPayloadCache` 刻意單槽（自述「a second slot would cost another ~150 MB」） | `N/A` | `N/A` | `N/A` |
| **Device Recovery** | `BatchDevelopmentCoordinator`：每格結果寫入 `PhotoEntity.renderStatus` 後才跑下一格；process-death 後重讀 `renderStatus != "developed"` 續跑（:34–36、:186–192）。`DurableAssetStore.copyAndSync`：128 KB 緩衝 + flush + `fd.sync()` + SHA-256（:191–207）。`SessionClosePolicy.kt` 把 close 納入交易鎖 | `CrashTrail`（崩潰現場留存）＋ `SpkError` `E-xxxx` 錯誤碼；`DeviceProbe` 能力探測（README／`app/src/main/java/app/spektralab/`） | `recoverAbandonedExportStages` 掃 `cacheDir` 根目錄的 `spektrafilm-export-*.part`；`RenderPublicationGate`（revision + priority，只允許最新最高品質請求發佈一次） | `N/A` | `N/A` | **最完整**：`ImageSaver.kt` 分段流水線（extract／save／thumbnail 可併行），`IS_PENDING=1`（:328）→ `Os.write` 迴圈 → `Os.fsync(fd)`（:209）→ 失敗 `deleteIncompleteImage(uri)`（:345）；`ImageSaverException.Place` 六值定位失敗階段；**9 個以上耐久性迴歸測試**（`TruncatedJpeg`、`ZeroPaddedJpeg`、`UndecodableLastCapture`、`StalledMediaProvider`、`StalledMediaserver`、`StorageRunningOut`、`UnreachableStorage`、`FailedIntentCapture`、`PhotoQuality`） |
| **Build Dependencies** | Gradle，AGP **8.13.2**、Kotlin **2.3.0**（`gradle/libs.versions.toml:2–3`）；`compileSdk 36`、`minSdk 30`、`targetSdk 36`、`ndkVersion 29.0.14206865`（`app/build.gradle.kts:24–30`）；CMake C++20（`cpp/CMakeLists.txt:4`）；vendored `libjpeg-turbo`（625 檔）、`third_party/{volk,stb}`（8 檔） | **完全無 Gradle**（`find -name '*.gradle*'` 無結果）；`app/build/` 五步 shell：`build-engine.sh`／`build-native.sh`／`build-libs.sh`／`build-dex.sh`（javac→d8）＋根目錄 `build-apk.sh`（aapt2 + apksigner + 相依閉包檢查 `check-libs.py`）。C++20，`-O3 -ffast-math -fno-finite-math-only`。**repo 內無約 30 MB 二進位資源**（光譜表／LUT／profile），需自引擎 repo 複製 | Gradle（AGP + Kotlin Compose + serialization + baselineprofile）；根 `build.gradle.kts` **所有 configuration 以 `LockMode.STRICT` 鎖定相依** | Gradle，AGP **9.3.1**（需 Android Studio Quail 以上）；30+ 模組；spotless pre-push hook；`benchmark`／`microbenchmark` 模組 | Gradle；31 個 sample 模組 + `core-camera`／`core-ui`／`core-theme`／`buildSrc`／`app`；**無 Firebase／`google-services.json`** | Gradle；`compileSdk 37`、`minSdk 29`、`targetSdk 37`、Java 17、`ndkVersion 30.0.16248370`（`app/build.gradle.kts`）；相依僅 CameraX 1.6.2 bundle + appcompat + material + constraintlayout + core-ktx + zxing |
| **License Compatibility** | App scaffolding Apache-2.0；**含 SpektraLab 引擎的 APK 以 GPL-3.0-or-later 發佈**（`THIRD_PARTY_NOTICES.md` 末節「License Notice for Distributed APK」）；第三方清單含 SpektraLab-Android（GPL-3.0-or-later）、spektrafilm profiles（CC BY-SA 4.0）、libjpeg-turbo（IJG/BSD/zlib）、volk（MIT） | **GPL-3.0** → 與我方 GPL-3.0-or-later 發佈**相容**（單向相容；不得反向降級為 Apache） | **GPL-3.0 + §7(b) 附加署名條款**。`NOTICE.md` 要求顯示兩段可點擊署名（本專案 + `andreavolpato/spektrafilm`），涵蓋含商店頁面在內的每一種傳達形式；移除任一段即失去傳達授權（GPLv3 §8）。→ **採用其程式碼會把這兩段署名義務一併帶進我方 App** | **Apache-2.0** → 與 GPL-3.0-or-later 相容（Apache-2.0 為 GPLv3 相容授權） | **無根目錄 LICENSE**，逐檔 Apache-2.0 標頭 → 實務上按 Apache-2.0 處理；引用時須逐檔保留著作權與授權標頭 | **MIT** → 相容；保留著作權與授權聲明即可 |

---

## §2 逐維度註記

### Native Engine

我方 C ABI 的三條硬規則寫在標頭裡：不得拋出例外、所有權不得跨越邊界、參數是 JSON。`spk_result` 帶 `row_stride_px`、`elapsed_ms`、`reprint`、`negative_was_cached`、`progress_id[40]`、`owner`。`spk_device_image` 註明「The first Vulkan backend refuses this entry point; use spk_open there」——即 Metal 專用。

U1 的關鍵結構事實是**引擎不在 repo 內**。這使得「對照 U1 的引擎實作」在檔案層面不可能：我們能讀的是它的 JNI 橋與建置腳本。U1 的 `docs/tiling.md` 是其 banded-dispatch 設計文件（48 個 kernel 分類：36 pointwise、1 fir_radius、1 iir_column、8 cross_grid、2 global），這份文件描述的是引擎 repo 的 shader，**本 repo 內沒有那些 shader**。

### JNI Lifecycle

我方與 U1 都有 `g_result` 全域結果槽，這是同一血脈（`THIRD_PARTY_NOTICES.md` 記載 SpektraLab-Android commit `43ac3414…` 為 JNI 橋來源）。差異在**註冊表**：我方另有 `g_engines` map 管理引擎生命週期，destroy 延後至最後一個 session 關閉。U1 的 `spektralab_jni.cpp` 中 `grep` 只找到 `g_source_profile_mutex`（:637），未見等價註冊表。

我方 `nativeCopyArgbRange` 在鎖內深拷貝到 `std::vector<uint16_t> px_copy`，再於鎖外轉成 `std::vector<jint> tmp`，最後 `SetIntArrayRegion`。註解說明為何不能淺拷貝：淺拷貝會與 `g_result` 共享 `rgba16` 指標，提早放鎖後另一執行緒（`renderEnd`／`reprint`／`renderBegin`）釋放該緩衝即造成 use-after-free。

### Vulkan Compute

我方在 `maxStorageBufferRange` 上有一條 U1 沒有的分支：**CPU 裝置的實測升級**。`probe_cpu_storage_range`（`vulkan_gpu.cpp:490–534`）針對 lavapipe 做實測——在超出公告上限 16 MiB 處派發 `spk_take_rgb`，兩側都必須讀寫到不同值，才把上限提到 `4 GiB - 4`，並在 `math_mode` 字串中記錄；`SPEKTRAFILM_VULKAN_STRICT_LIMITS=1` 可停用。註解理由：lavapipe 公告 128 MiB，任何超過約 11 MP 的畫面都會被拒，而 CPU 裝置是無 GPU 機器的後備。

我方的 dispatch 上限處理與 U1 的敘述**不同**：U1 用 2D 折疊（groups 折成列），我方註解明確說折疊「made this driver drop whole blocks above 16,776,960 pixels」，因此改成**切 chunk**（每個 chunk 是純 1D dispatch，shader 加上首元素作為 base），只有 `spk_reduce_max` 與 `spk_split_probe` 保留折疊。

### 16/32-bit Processing

我方 TIFF 路徑的實情需注意：`nativeExportTiff`（`spektralab_jni.cpp:1398`）會呼叫 `spk::io::write_srgb_tiff`，後者轉呼 `write_srgb_tiff_impl`，而該函式在 `#ifndef _WIN32` 分支直接 `error = "the native TIFF file writer currently requires Windows"; return false;`（`io/image_writer.cpp:132–136`）。Android 是 non-`_WIN32`，所以**在 Android 上 16-bit TIFF 匯出必然失敗**。另外 `nativeExportTiff` 在 Kotlin 側沒有呼叫點（`grep exportTiff` 於 `app/src/main/java/com/` 與 `app/src/test` 無結果）。

### RAW/DNG

我方 `DngCaptureSession.kt` 的設計註解明訂三條原則，第一條是「絕不把 JPEG 重新包裝成 DNG。只有 `ImageFormat.RAW_SENSOR` 的 buffer 會被寫入」，且 `:277` 有執行期檢查 `if (image.format != ImageFormat.RAW_SENSOR)`，`:289` 才 `DngCreator(chars, captureResult).use { ... }`。

匯出端則是空的：`nativeExportDng` 直接拋 "DNG export is handled by Android RAW pipeline"，但註解上方描述的行為（「A DNG is the same render with the display transfer function switched off… Everything else — banding, the canvas trim, the deflate — is shared with the TIFF path」）**與實作不符**——註解描述的是未實作的設計。

### Local Mask

U1 與 U2 在這一點上形成有趣的三角：RFC-024 出自 `JamesQiu2005/SpektraLab`（U1 的引擎上游），U1 的 Vulkan backend **不支援**它並明確拒絕；U2 做了獨立實作並在標頭中誠實標註來源與「NOT an upstream spektrafilm stage, so there is no oracle for it」；我方也有實作（`pipeline/contrast_mask.cpp`，註解同樣引用 RFC-024）。

### Peak Memory

我方 `trim_pool` 的可達性是本矩陣中一個明確的落差：虛擬函式在 `gpu/gpu.hpp:519`、實作在 `vulkan_gpu.cpp:1015`，但 `grep -c trim_pool spk_engine.h` 回 0，JNI 層亦無對應 entry。也就是說 Java 端**無法**要求引擎歸還池中閒置緩衝。U1 在 `spektralab_jni.cpp:117` 有 `nativeTrimPool`，直接轉呼 `spk_trim_pool(e)`。U1 README 說明為何這件事重要：匯出後不 trim，launcher 會被驅逐。

我方 `spk_memory_report` 的可觀測性反而比 U1 的單一 trim 入口豐富：`pool.total_bytes` 分 `live`／`free`／`pending`，`persistent.bytes` 分 `source_bytes`／`cached_negative_bytes`／`file_backed_bytes`，另有 `pressure.monitor`／`warn_events`／`critical_events`（`engine.cpp:460–510`）。

### Device Recovery

U5 在此維度明顯領先，且其優勢是**可測試的**：9 個以上的迴歸測試各自鎖定一種失敗模式（截斷、零填充、最後一張不可解碼、MediaProvider 卡死、mediaserver 卡死、儲存空間耗盡、儲存不可達、Intent 拍攝失敗、相片品質）。我方 `DurableAssetStore` 有 fsync + SHA-256（註解標明「R9 INT-01 (selective port from Luna PR #12)」），`BatchDevelopmentCoordinator` 有 process-death 續跑，但 `app/src/androidTest/` 的 19 個測試中沒有與 U5 那 9 個一一對應的失敗模式矩陣。

### Build Dependencies

U1 完全不用 Gradle，代價與收益都清楚：`build-libs.sh` 把 `libjpeg.so.8`→`libjpeg_8.so`、`libz.so.1`→`libz_1.so` 並就地改寫 `.dynstr`，因為 AOSP 安裝器會靜默跳過帶版本號的 `.so`；`check-libs.py` 走訪每個 `.so` 的 `DT_NEEDED` 來擋這類封裝。這是 Gradle 幫你處理掉的一類問題，但代價是 30 MB 二進位資源不在 repo 內、引擎需兄弟 checkout。

U2 的 `LockMode.STRICT` 是全 repo 相依鎖定，比多數專案嚴格。

---

## §3 授權不相容與風險（明確記錄）

| 項目 | 授權 | 與我方（GPL-3.0-or-later APK + Apache-2.0 scaffolding）的關係 | 結論 |
| --- | --- | --- | --- |
| U1 SpektraLab-Android | GPL-3.0（README 宣告 `-or-later`） | 單向相容 | **可採用**，但採用即確認 APK 維持 GPL-3.0-or-later。我方 `THIRD_PARTY_NOTICES.md` 已記載其 commit `43ac3414…` |
| U2 Spektrafilm-android | GPL-3.0 + **§7(b) 附加署名條款** | GPL-3.0 本體相容；**§7(b) 附加條款會轉移** | **高風險**。採用任何一行其程式碼，我方 App 即須在每一種傳達形式（含商店頁面）顯示兩段可點擊署名。與我方現行 `THIRD_PARTY_NOTICES.md` 的署名方式不同（我方是檔案式列舉，非 App 內可點擊 UI）。**若未準備承擔，應避免複製其程式碼** |
| U2 的 `contrast_mask` 標頭 | GPL-3.0 | 同上 | 該標頭明言「independent implementation」，但其**點子**來自 RFC-024（U1 血脈）。點子不受著作權保護；我方實作獨立存在。**不得複製其標頭文字或 `contrast_mask.comp`** |
| U3 jetpack-camera-app | Apache-2.0 | 相容 | **可採用**；保留 NOTICE、標明修改 |
| U4 camera-samples | 逐檔 Apache-2.0（無根 LICENSE） | 相容 | **可採用**；逐檔保留著作權與授權標頭 |
| U5 GrapheneOS/Camera | MIT | 相容 | **可採用**；保留著作權與授權聲明 |

> **GPL 程式碼未被複製。** 本文件與另兩份文件只描述行為與結構，不含上游程式碼片段。

---

## §4 誠實聲明

### 明確聲明

1. **本文件不含任何效能百分比、benchmark 結果或「X% 更快」的宣稱。** 文中出現的毫秒／MiB 數字全部是**上游 repo 自己文件中的數字**，並在每個出現處標明來源；它們不是本專案的量測。
2. **未執行任何建置或測試。** 本分支是純研究分支；`app/` 未被修改。
3. **未使用 GitHub API。** 所有 repo 層級事實來自 `git ls-remote`／`git clone` 後的本機檔案。
4. **未複製任何上游程式碼**，含 GPL-3.0 的 U1／U2。

### 全部 `UNVERIFIED` 項目

| 項目 | 理由 |
| --- | --- |
| U1 的引擎實作（shader、pipeline、spectral 表） | 引擎不在 U1 repo 內，位於兄弟 checkout `SpektraLab-android-adreno/engine`；本任務未取得該 repo |
| U1 的 JNI 是否有引擎／session 註冊表與延後 destroy | 未逐行讀完 `spektralab_jni.cpp`（1851 行量級），僅 `grep` 關鍵字 |
| U1 的 CameraX／Camera2 使用情形 | 未讀其相機層 |
| U2 的 JNI 生命週期實作 | 未讀其 JNI 層 |
| U2 的 CameraX／Camera2 使用情形 | 未讀其相機層 |
| U2 的 DNG 匯出支援 | 只確認 libraw 封裝存在，未確認匯出路徑 |
| U3／U4／U5 的引擎、快取、批次匯出、峰值記憶體 | 這些專案無影像引擎，該等維度為 `N/A` 而非未查證；但若把「相機 App 層」的記憶體策略納入，則未讀 |
| 五個上游的實機行為與效能 | 未執行任何上游 App |

### 與既有文件的落差（需 supersede）

`docs/R9_UPSTREAM_LEDGER.md`（2026-11-05）記錄的 SHA 中，四個已過期，應以 §0 的 HEAD 取代：U3 由 `f671a2d8…` → `811c1289…`；U5 由 `025cb421…` → `1054a8b9…`；U1、U2 亦已前進。U4 的 `154c954a…` 未變。

`docs/R9_UPSTREAM_LEDGER.md` 的 A 節記載 U3 的 `README.md` 為 `UNVERIFIED — content not fetched`；本次已完整讀取，該項目可升級為 `SOURCE_CONFIRMED`。
