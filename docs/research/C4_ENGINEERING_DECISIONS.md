# C4 — 工程決策：上游落差與可本地驗證的改進候選

- **生成日期：** 2026-11-15
- **分支：** `docs/r9-8-c4-upstream`（READ-ONLY 研究分支）
- **配套文件：** [C4_UPSTREAM_COMPATIBILITY.md](C4_UPSTREAM_COMPATIBILITY.md)（矩陣）、[C4_EVIDENCE_LEDGER.md](C4_EVIDENCE_LEDGER.md)（逐條證據）
- **前提：** 本文件**不含任何效能百分比、benchmark 或「X% 更快」的宣稱**。文中引用的毫秒／MiB 數字全部是上游 repo 自己文件裡的數字，並逐一標明。未執行任何建置或測試。

## 判讀規則

每個維度回答四件事：**他們做什麼 / 我們做什麼 / 值不值得採用 / 證據基礎**。

「值得採用」只有三種答案：

| 答案 | 意義 |
| --- | --- |
| **值得** | 落差真實存在，且改動範圍可界定 |
| **不值得** | 落差存在但代價（授權、架構、維護面）高於收益 |
| **不適用** | 該上游在此維度沒有可比的東西 |

「證據基礎」一律寫到 `file:line` 或 URL 層級；標 `UNVERIFIED` 者表示未讀到，不得當成事實使用。

---

## §1 逐維度落差

### 1.1 Native Engine

**他們做什麼。** U1 的引擎**不在其 repo 內**——`app/src/main/cpp/CMakeLists.txt` 指向 `${PROJECT_ROOT}/../SpektraLab-android-adreno/engine`，repo 內只有 4 個 C++ 檔（`export_metadata.hpp`、`spektralab_jni.cpp`、`spektralab_raw_jni.cpp`、`view_adjust.hpp`）。U2 的引擎在 `engine/spektra-core/src/main/cpp/`，以 12 個 `.comp` shader 組成。U3／U4／U5 沒有影像引擎。

**我們做什麼。** 引擎完整在本 repo：`app/src/main/cpp/spektralab/` 共 73 檔，手寫 C ABI `include/spektrafilm/spk_engine.h`，`SPK_TRANSPORT_VERSION 1`／`SPK_SCHEMA_VERSION 1`，所有入口 `noexcept`，失敗以負值 `spk_status` + `spk_last_error` 表達。

**值不值得採用。** **不適用**。這裡沒有可移植的東西——差別是 repo 邊界，不是技術選擇。反過來說，U1 把引擎外置的代價在 §1.13 會看到：clone 下來無法建置。

**證據基礎。** `app/src/main/cpp/CMakeLists.txt`（U1）；`app/src/main/cpp/spektralab/include/spektrafilm/spk_engine.h`（我方）。

---

### 1.2 JNI Lifecycle

**他們做什麼。** U1 的 `spektralab_jni.cpp` 有全域結果槽 `g_result` 與 `static std::mutex g_source_profile_mutex;`（:637，用於 :864、:1009）。**未找到**引擎／session 註冊表（`grep g_engine|closing|destroyed|openSessions|registry` 只回傳上述 mutex）。U2 的 JNI 生命週期 `UNVERIFIED`。

**我們做什麼。** 兩層防護：native 端 `g_engine_mutex` + `std::map<jlong, EngineInfo> g_engines`，含 `closing`／`destroyed`／`openSessions`，destroy 延後至最後一個 session 關閉且**在 mutex 外**執行；Java 端 `AtomicBoolean closed` CAS（`SpektraLabEngine.java`，註解 R97-V10-P0-01 記錄了先前雙重 destroy 造成 `'FORTIFY: pthread_mutex_lock called on a destroyed mutex'` 與 `'Scudo ERROR: invalid chunk state when deallocating address 0x...'`）。跨呼叫交易由 `render/JniTransactionLock.kt` 包住（F-05：Session B 的 `renderBegin` 曾覆蓋 Session A 的槽）。

**值不值得採用。** **不適用**——我方在此維度領先，沒有可借的東西。若要說有，只有一個可觀測性點子：U1 的 `nativeErrorCode` 把引擎訊息映射成穩定 `E-xxxx` 碼，我方目前只有 `spk_status` 整數。

**證據基礎。** `/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/app/src/main/cpp/spektralab_jni.cpp:637`；`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp`；`app/src/main/java/app/spektralab/engine/SpektraLabEngine.java`；`app/src/main/java/com/spektrashoot/app/render/JniTransactionLock.kt`。

---

### 1.3 Vulkan Compute

**他們做什麼。** U1 面對兩道硬限並各自給了機制：

1. **binding 上限**——`maxStorageBufferRange` 只有 128 MiB（README 稱 34.5% 裝置，多為 Adreno 7xx），而一張 20 MP 中間平面是 240 MB。機制是 `dispatch_window(kernel, args, n, origin, read_bias)` + row-band dispatch + push-constant base（`docs/tiling.md`）。
2. **dispatch 上限**——單一 `vkCmdDispatch` ≤ `maxComputeWorkGroupCount[0]` × 256 = 16,776,960 元素；超過時驅動**靜默丟棄 block**（頂端數百列回到未初始化記憶體，無錯誤）。

`docs/tiling.md` 對 48 個 kernel 做了分類：36 個 `pointwise`（可直接切）、1 個 `fir_radius`（`spk_sep_fir_acc`，僅 `axis == 0` 需垂直 halo）、1 個 `iir_column`（`spk_iir_df_acc`，無界依賴，僅 `axis == 0`）、8 個 `cross_grid`、2 個 `global`（`reduce_max`、`split_probe`，不可切）。

**我們做什麼。** 三層，且與 U1 的敘述有**實質分歧**：

1. `gpu/gpu.hpp` 的 `Arg` 同樣有 `(offset, range)` 綁定視窗與 `Arg::window(...)`；`TilePlan` 帶 `stride` 與 `halo`，並註明 banded 輸出與整框 dispatch **bit-identical**。
2. `pipeline/tiling.hpp` 的 `dispatch_tiled(...)` 由 `max_storage_buffer_range()` 自動推導 `band_rows`，環境變數 `SPK_FORCE_BAND_ROWS` 可覆寫。
3. dispatch 上限**不用 2D 折疊，改用 chunk**：`gpu/vulkan_gpu.cpp:695–733` 的註解直說折疊「made this driver drop whole blocks above 16,776,960 pixels -- the top few hundred rows of a 20 MP frame came back holding whatever the pool last handed out」。`chunk_safe` 排除 `spk_reduce_max` 與 `spk_split_probe`，其餘切成多個純 1D dispatch，shader 加上首元素作為 base。

另有一條 U1 沒有的分支：`probe_cpu_storage_range`（`gpu/vulkan_gpu.cpp:490–534`）對 CPU 裝置（lavapipe）**實測**而非信任公告值——在超出公告上限 16 MiB 處派發 `spk_take_rgb`，兩側都必須讀寫到不同值，才把上限提到 `4 GiB - 4`，並在 `math_mode` 字串記錄；`SPEKTRAFILM_VULKAN_STRICT_LIMITS=1` 可停用。

**值不值得採用。** **不值得**。不是因為沒有落差，而是因為我方在**兩個最關鍵的機制上已經有等價或更保守的實作**，且註解記錄的失敗模式（折疊導致 block 被丟棄）與 U1 README 描述的是同一類現象的兩種解法。唯一真正缺的是 `docs/tiling.md` 那樣的 **kernel 分類表**：我方 `dispatch_tiled` 的呼叫點散在 `blur.cpp`、`engine.cpp`、`pipeline.cpp`、`scene_latitude.cpp`（共 9 處），但沒有一份文件說明「哪些 kernel 可切、哪些需要 halo、哪些根本不能切」。這是**文件落差，不是程式落差**。

> 依任務限制，本節不提出任何 Vulkan pipeline 重寫。

**證據基礎。** `/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/README.md`、`docs/tiling.md`；`app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:490–534`、`:695–733`、`:750–772`；`app/src/main/cpp/spektralab/gpu/gpu.hpp`（`Arg`／`TilePlan`）；`app/src/main/cpp/spektralab/pipeline/tiling.hpp`。

---

### 1.4 16/32-bit Processing

**他們做什麼。** U1：TIFF 16-bit + sRGB ICC、DNG linear 16-bit。U2：PNG16／TIFF16（其 `ExportCache.kt` 自述「PNG16 encode 3251 ms p50」、「TIFF16 71 MB」）。U4：RAW 經 `DngCreator` 出 16-bit DNG。U5：8-bit JPEG，無 RAW。

**我們做什麼。** 內部平面 float32，輸出 `spk_result.rgba16` 為 uint16；JPEG 匯出逐列 uint16→uint8（`jni/spektralab_jni.cpp:1299–1308`）。但 **16-bit TIFF 在 Android 上必然失敗**：`io/image_writer.cpp:132–136` 的 `write_srgb_tiff_impl` 在 `#ifndef _WIN32` 分支直接 `error = "the native TIFF file writer currently requires Windows"; return false;`。且 `nativeExportTiff`（`jni/spektralab_jni.cpp:1398`）**在 Kotlin 側沒有呼叫點**。

**值不值得採用。** **值得，但不是現在。** 落差真實（U1／U2 都能出 16-bit TIFF，我方不能），但修法是在 `io/image_writer.cpp` 補一條 POSIX 寫入路徑，這與本文件挑選的兩個候選無關，且無法在 JVM 驗證（需要 NDK 建置 + 一個真的寫得出來的檔案系統）。**本輪不選它**，理由是它落在「必須建置、且驗證要靠實機或完整 CI」的象限，違反任務的「無實機可驗證」約束。

**證據基礎。** `app/src/main/cpp/spektralab/io/image_writer.cpp:132–136`；`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:1299–1308`、`:1398`；`app/src/main/java/app/spektralab/engine/SpektraLabEngine.java:403–404`。

---

### 1.5 RAW/DNG

**他們做什麼。** U1：LibRaw 原生解碼 CR2／NEF／ARW／RW2／RAF／DNG，Nikon HE／HE★ 回 `E-1108`，DNG 匯出 linear 16-bit。U4：`Camera2RawCaptureController.kt` 以 `ImageFormat.RAW_SENSOR` + `DngCreator` 出 DNG，並附 in-app 檢視／再曝光／再白平衡。U5／U3 完全無 RAW。

**我們做什麼。** **拍攝有、匯出無。** `camera/DngCaptureSession.kt` 以 `DngCreator` + `ImageFormat.RAW_SENSOR`（:185 `ImageReader.newInstance(w,h,ImageFormat.RAW_SENSOR,2)`；:277 執行期檢查 `if (image.format != ImageFormat.RAW_SENSOR)`；:289 `DngCreator(chars, captureResult).use{}`），設計原則第一條寫明「絕不把 JPEG 重新包裝成 DNG」。匯出端 `nativeExportDng` 是空殼：

```cpp
JNI(jintArray, nativeExportDng)(JNIEnv* env, jclass, jlong, jstring, jstring) {
    throw_runtime(env, "DNG export is handled by Android RAW pipeline");
    return nullptr;
}
```

（`jni/spektralab_jni.cpp:1461–1464`。其上方註解描述的是**未實作的設計**——「A DNG is the same render with the display transfer function switched off… shared with the TIFF path」——與程式碼不符。）

**值不值得採用。** **不值得。** U4 的 `DngCreator` 路徑我方已經有（且更嚴格：多了執行期 format 檢查與 `NO_RAW_SENSOR_SIZE` 誠實失敗）。U1 的 LibRaw 路線是**另一個原生相依 + CDDL/LGPL 授權待釐清**，且 `THIRD_PARTY_NOTICES.md` 目前沒有它。我方真正的缺口是**匯出**，而匯出的前置條件（16-bit TIFF 寫入器）在 Android 上本來就是壞的——先修 §1.4 才有意義。

**證據基礎。** `app/src/main/java/com/spektrashoot/app/camera/DngCaptureSession.kt:12,37,142,185,277,289`；`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:1461–1464`；`/tmp/c4-upstream/android_camera-samples/samples/camera2-rawcapture/src/main/java/com/android/camera2/rawcapture/Camera2RawCaptureController.kt:27,81–84,105,149,388`。

---

### 1.6 CameraX/Camera2

**他們做什麼。** U3：**純 CameraX**，版本 `1.7.0-SNAPSHOT`（`gradle/libs.versions.toml:28`），30+ 模組，`camera-compose` 也在用。U5：CameraX `1.6.2` 六件套（`libs.bundles.camerax`）。U4：Camera2 與 CameraX 並列，31 個 sample 各自示範一種 API 用法。

**我們做什麼。** CameraX **1.6.2** + Camera2 Interop（`gradle/libs.versions.toml:17`；`camera/CameraManager.kt:9` import `Camera2CameraInfo`、:248／:395 `@OptIn(ExperimentalCamera2Interop)`、:441 `provider.unbindAll()`、:498 `bindToLifecycle`）。RAW 走「主預覽 `unbindAll()` → 背景 `DngCaptureSession.capture()` → `RawInputModule` 診斷 → 不論成敗都重綁預覽」。

**值不值得採用。** **不值得。** U3 用 `1.7.0-SNAPSHOT` 是**快照版**，跟隨它會把不穩定 API 拉進生產路徑；我方 1.6.2 與 U5 同版，是穩定線。U4 的價值在**範例目錄**而非程式：它的 31 個模組是一份「某個 API 怎麼用」的清單，適合當查閱索引，不適合當相依。

**證據基礎。** `app/gradle/libs.versions.toml:17`；`app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt:9,248,382,395,441,498`；`/tmp/c4-upstream/google_jetpack-camera-app/gradle/libs.versions.toml:28`；`/tmp/c4-upstream/GrapheneOS_Camera/gradle/libs.versions.toml:7`；`/tmp/c4-upstream/android_camera-samples/samples/`。

---

### 1.7 Film Recipe

**他們做什麼。** U1：25 款底片 + 9 款相紙 + 6 段片門／片邊／日期背印。U2：25 款底片 + 9 款相紙、6 組內建 preset、完整編輯器（曝光、亮暗部、白平衡、色調曲線、顆粒、光暈、擴散、放大機濾鏡、相紙號數、日期戳、歷史、版本）。U3／U4／U5：無底片模型。

**我們做什麼。** `model/FilmRecipe.kt` data class → `toSpektraLabParamsJson()`（:71）送 `spk_set_params`；`assets/resources/profiles/` 共 **34** 個 JSON（底片與相紙混合）。

**值不值得採用。** **不適用。** 兩邊都源自同一份 spektrafilm 光譜資料（`THIRD_PARTY_NOTICES.md` §3 記載 spektrafilm commit `3bb2c2d2…`，CC BY-SA 4.0）。U1／U2 的配方數量比我方多，但那是**資料**不是**機制**；補資料不需要讀它們的程式碼。

**證據基礎。** `app/src/main/java/com/spektrashoot/app/model/FilmRecipe.kt:71`；`app/src/main/assets/resources/profiles/`（34 檔）；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/README.md`；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/README.md`。

---

### 1.8 Local Mask

**他們做什麼。** 這是一個三角關係，值得完整記錄：

- **U1 沒有實作它**，而且 README 明言 Vulkan backend 不支援 `contrast_mask_*`，介面**明確拒絕**而非靜默忽略。
- **U2 有獨立實作**，並在 `model/contrast_mask.h` 標頭誠實寫明：「**NOT an upstream spektrafilm stage, so there is no oracle for it. The idea is SpektraLab's RFC-024 \"virtual contrast mask\" (JamesQiu2005/SpektraLab, GPL-3.0-or-later); this is an independent implementation for the Android engine.**」其模型為：`A` = 相紙每通道成像曝光（pre-flash 前）、`x` = `log2(A)` 的通道平均、`b` = `x` 經 guided filter 平滑（sigma = scale × 長邊）、`d` = 往 `[-core, +core]` 的有界拉回、`A' = 2^d · A`。
- **我方也有實作**（`pipeline/contrast_mask.cpp`，同樣引用 RFC-024），採兩段式：`prepare_contrast_mask`（整框一次，`spk_mask_reduce` 降成 canonical 網格，host 端 guided filter／Gaussian 取 base，上傳 per-cell `(a,b)`）＋ `node_contrast_mask_epilogue`（pointwise，可 band）。

**值不值得採用。** **不值得。** 兩邊是同一份 RFC 的獨立實作，我方在**可 band 性**上還多做了一層（epilogue 是 pointwise、可切帶）。U2 的價值是它標頭裡那句話本身——它證明「獨立實作 + 誠實標註來源」是可行的做法，而**這正是我方 `contrast_mask.cpp` 開頭註解在做的事**。

**證據基礎。** `app/src/main/cpp/spektralab/pipeline/contrast_mask.cpp`；`app/src/main/cpp/spektralab/pipeline/engine.cpp:2687`；`app/src/main/cpp/spektralab/pipeline/pipeline.cpp:479,2365`；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/engine/spektra-core/src/main/cpp/model/contrast_mask.h`；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/README.md`。

---

### 1.9 Cache

**他們做什麼。** U2 有五個快取，是本矩陣中設計密度最高的一處：

| 快取 | 內容 | 關鍵設計 |
| --- | --- | --- |
| `ExportCache.kt` | **編碼後的容器位元組** | 內容定址；`Budget(maxBytes = 320 MiB, maxEntries = 4, maxAgeMillis = 24 h)`；payload 先 fsync 再 rename，metadata 後 rename（崩潰只留孤兒 payload = miss）；命中時重驗 key／byte count／SHA-256；`contractVersionOf(app)` 含 `lastUpdateTime`，任何重建即全清 |
| `RenderPayloadCache.kt` | 引擎 float 輸出 | 閒時預先渲染；**刻意單槽**（「a second slot would cost another ~150 MB」）；保留 float 是為了讓匯出仍跑真編碼器 |
| `GradeCache.kt` | PRISTINE 未分級母本 | 單槽；key = SpektraParams + decode key + preview edge；「⚠ The pristine copy MUST be taken before simResultToBitmapGraded runs」 |
| `DecodedSourceCache.kt` / `ProxyDiskCache.kt` | 解碼結果／代理 | — |

U1 只有引擎內部的負片快取 + `spk_reprint`，JNI 註解明言「The engine itself drops the cache when a shoot-layer field changes, so this flag can never reprint a stale negative」。

**我們做什麼。** 三層：`core/setup_cache.cpp`（CAM16 `C_max` 表 + Hanatos `tc_lut`，跨 rebuild 保留）、per-tier cached negative（`cached_negative_bytes`，`engine.cpp:500`）、`RenderCoordinator` 的 `sourceCache` LRU + byte budget（`trimSourceCache` :372）。另有 `alloc_file_backed`／`upload_file_backed` 檔案背襯平面（`gpu/gpu.hpp:348–349`）。

**值不值得採用。** **部分值得，且已鎖定為候選二。** 我方**沒有匯出快取**——每次 `renderExport` 都重新解碼 + 重開 session + 完整重算。U2 的 `ExportCache` 有一條設計原則值得借用：「**a false hit is the worst possible failure here, because it publishes a WRONG image silently, so every uncertainty resolves to a miss**」。但整包照搬 `ExportCache` 會把 GPL-3.0 + §7(b) 署名義務帶進來（見 §1.14），所以**只取契約、不取程式碼**。

**證據基礎。** `app/src/main/cpp/spektralab/core/setup_cache.hpp`；`app/src/main/cpp/spektralab/pipeline/engine.cpp:460–510`；`app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt:372,671,702`；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/app/src/main/java/com/spectrafilm/app/{ExportCache,RenderPayloadCache,GradeCache}.kt`；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/app/src/main/cpp/spektralab_jni.cpp:733–755`。

---

### 1.10 Batch Export

**他們做什麼。** U1：批次匯入／匯出（README）。U2：`BatchExport.kt` + `EditorBatchExport.kt` + `EditorExportHost.kt` + `EditorExportPermissions.kt`。U3／U4／U5：無。

**我們做什麼。** `library/BatchDevelopmentCoordinator.kt`：一捲底片＝一個 WorkManager unique work `"devroll_<rollId>"`，`ExistingWorkPolicy.KEEP`（:90），**併發上限 1**——:32 的註解給了理由：「JNI global result slot is shared; parallel runs would overwrite each other」。

**值不值得採用。** **不適用。** 我方把併發壓到 1 是**由架構事實推導出來的**，不是保守。要提高併發就必須先讓結果槽變成 per-session——那會動到 §1.2 的 JNI 契約，超出本輪範圍，且與 AGENTS.md §3「平行批次渲染會互相覆蓋全域 result slot（R8-F10）」的既有結論一致。

**證據基礎。** `app/src/main/java/com/spektrashoot/app/library/BatchDevelopmentCoordinator.kt:32,90`；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/app/src/main/java/com/spectrafilm/app/BatchExport.kt`。

---

### 1.11 Peak Memory

**他們做什麼。** U1 把 `spk_trim_pool` **接到 JNI**。`spektralab_jni.cpp:105–118` 的 `nativeTrimPool(JNIEnv*, jclass, jlong engineHandle)` 做三件事：把 handle 轉型回 `spk_engine*`、null 時回傳 0、否則把 `spk_trim_pool(e)` 的結果轉成 `jlong` 回傳。其 README 說明為何重要：匯出後不 trim，launcher 會被驅逐。另有 `DeviceProbe.java`：`DISPATCH_PIXEL_CAP = 16_490_040`（:37）、`HARD_PIXEL_CAP = 42_000_000`（:52）、`CANARY_NEED_BYTES = HARD_PIXEL_CAP * 12L`（:62，= 504 MB）、`maxPixelsByBinding()`、`maxPixelsByMemory()`。

U2 以預算制控管：`ExportCache.Budget(maxBytes = 320 MiB, maxEntries = 4, maxAgeMillis = 24 h)`，`RenderPayloadCache` 刻意單槽。

**我們做什麼。** `render/MemoryBudgetController.kt` 有一組明確常數（`MIN_HEAP_HEADROOM_RATIO = 0.25`、`MIN_FREE_HEAP_BYTES = 32 MiB`、`ALLOCATION_SAFETY_FACTOR = 0.5`、`ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES = 128 MiB`、`LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES = 32 MiB`、`OOM_TIGHTEN_THRESHOLD = 2`／`OOM_TIGHTEN_FACTOR = 0.5`），引擎側 `spk_memory_report` 的可觀測性也比我方 Java 層用到的更豐富（`persistent.file_backed_bytes`、`pressure.warn_events`／`critical_events`，`engine.cpp:460–510`）。

**但 `trim_pool` 到不了 Java。** 虛擬函式在 `gpu/gpu.hpp:519`、實作在 `vulkan_gpu.cpp:1015`、內部在 `vulkan_gpu.cpp:529` 有呼叫，可是：

```
$ grep -c trim_pool app/src/main/cpp/spektralab/include/spektrafilm/spk_engine.h
0
```

且 JNI 層沒有對應 entry（`grep TrimPool|trim_pool` 於 `jni/spektralab_jni.cpp` 與 `SpektraLabEngine.java` → 空）。**這是本矩陣中最乾淨、最可界定、也最容易驗證的落差。**

**值不值得採用。** **值得——已鎖定為候選一。**

**證據基礎。** `app/src/main/cpp/spektralab/gpu/gpu.hpp:519`；`app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:529,1015`；`app/src/main/cpp/spektralab/include/spektrafilm/spk_engine.h`（grep 計數 0）；`app/src/main/cpp/spektralab/pipeline/engine.cpp:460–510`；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/app/src/main/cpp/spektralab_jni.cpp:105–118`；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/app/src/main/java/app/spektralab/DeviceProbe.java:37,52,62`。

---

### 1.12 Device Recovery

**他們做什麼。** U5 明顯領先，而且它的優勢**是可測試的**。`capturer/ImageSaver.kt` 的標頭說明四點差異：儲存階段流水線化（`extractJpegBytes()`／`saveImage()`／`generateThumbnail()` 可各自併行處理不同影格）、整張圖只寫一次（androidx 版會寫入後再讀回多次）、`generateThumbnail()` 省掉一次昂貴的 `ContentResolver` 開 Uri、`ImageProxy` 在儲存 IO 期間不再被整段持有。關鍵行：`put(MediaStore.MediaColumns.IS_PENDING, 1)`（:328）→ `Os.fsync(fd)`（:209）→ 失敗 `deleteIncompleteImage(uri)`（:213，定義 :345）；`withoutTrailingPadding(ImageUtil.jpegImageToJpegByteArray(image))`（:106）處理 EOI 尾端填充。

更重要的是它有 **9 個以上耐久性迴歸測試**，各自鎖定一種失敗模式：`TruncatedJpegRegressionTest`、`ZeroPaddedJpegRegressionTest`、`UndecodableLastCaptureRegressionTest`、`StalledMediaProviderRegressionTest`、`StalledMediaserverRegressionTest`、`StorageRunningOutRegressionTest`、`UnreachableStorageRegressionTest`、`FailedIntentCaptureRegressionTest`、`PhotoQualityRegressionTest`。

U2：`recoverAbandonedExportStages` 掃 `cacheDir` 根目錄的 `spektrafilm-export-*.part`；`RenderPublicationGate`（revision + priority）保證「只允許最新、最高品質的 live 請求發佈一次」。

**我們做什麼。** `library/DurableAssetStore.kt:191–207 copyAndSync`：128 KB 緩衝 + `output.flush()` + `output.fd.sync()` + 複製期間 SHA-256（註解標「R9 INT-01 (selective port from Luna PR #12)」），長度不符即 `IllegalStateException("copied byte count mismatch")`。`BatchDevelopmentCoordinator` 每格結果寫入 `PhotoEntity.renderStatus` 後才跑下一格（:34–36），process-death 後重讀 `renderStatus != "developed"` 續跑（:186–192）。`render/SessionClosePolicy.kt` 把 close 納入交易鎖。

**值不值得採用。** **值得，但不在本輪。** 落差是**測試矩陣的形狀**，不是程式碼：我方 `app/src/androidTest/` 有 19 個檔案（含 `ProcessDeathRecoveryInstrumentedTest`、`MemoryPressureInstrumentedTest`、`NativeDeterminismProbeInstrumentedTest`），但沒有 U5 那種「一種失敗模式一個測試」的對應關係。照抄 U5 的測試需要真的讓 MediaProvider 卡死或讓儲存空間耗盡——那需要**實機或可控的模擬器**，超出本輪約束。

**證據基礎。** `app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt:191–207`；`app/src/main/java/com/spektrashoot/app/library/BatchDevelopmentCoordinator.kt:34–36,186–192`；`app/src/main/java/com/spektrashoot/app/render/SessionClosePolicy.kt`；`/tmp/c4-upstream/GrapheneOS_Camera/app/src/main/java/app/grapheneos/camera/capturer/ImageSaver.kt:106,126,209,213,328,345`；`/tmp/c4-upstream/GrapheneOS_Camera/app/src/androidTest/java/app/grapheneos/camera/`。

---

### 1.13 Build Dependencies

**他們做什麼。** U1 **完全不用 Gradle**（`find -name '*.gradle*'` 無結果），改用 `app/build/` 的五步 shell：`build-engine.sh`／`build-native.sh`／`build-libs.sh`／`build-dex.sh`（javac → d8），再以根目錄 `build-apk.sh`（aapt2 + apksigner + 相依閉包檢查）。其中兩個腳本值得記錄：

- `build-libs.sh` 把 `libjpeg.so.8` 改名 `libjpeg_8.so`、`libz.so.1` 改名 `libz_1.so`，並就地改寫 `.dynstr`——因為 AOSP 安裝器會**靜默跳過**帶版本號的 `.so`。
- `check-libs.py` 走訪每個 `.so` 的 `DT_NEEDED` 來擋這類封裝。

U2：根 `build.gradle.kts` **所有 configuration 以 `LockMode.STRICT` 鎖定相依**。U3：AGP 9.3.1（需 Android Studio Quail 以上）、30+ 模組、spotless pre-push hook。U5：`compileSdk 37`、Java 17、`ndkVersion 30.0.16248370`、`enableV4Signing = true`。

**我們做什麼。** Gradle，AGP **8.13.2**、Kotlin **2.3.0**（`gradle/libs.versions.toml:2–3`）；`compileSdk 36`、`minSdk 30`、`targetSdk 36`、`ndkVersion 29.0.14206865`（`app/build.gradle.kts:24–30`）；CMake C++20（`cpp/CMakeLists.txt:4`）；vendored `libjpeg-turbo`（625 檔）、`third_party/{volk,stb}`（8 檔）。

**值不值得採用。** **不值得。** U1 不用 Gradle 是為了繞開特定問題（版本化 `.so` 被跳過），代價是 repo 內沒有約 30 MB 的二進位資源（光譜表／LUT／profile），clone 下來無法建置，且引擎需兄弟 checkout。我方用 Gradle 把這些問題交給建置系統，`THIRD_PARTY_NOTICES.md` 也把相依與授權寫清楚了。

U2 的 `LockMode.STRICT` 是**唯一值得考慮**的一項：全 repo 相依鎖定能讓建置可重現。但它是 `build.gradle.kts` 的全面改動，會讓所有版本升級都必須同步更新 lock 檔，屬於流程決策而非技術修補——應由 repo 所有者決定，不由研究分支提出。

**證據基礎。** `app/gradle/libs.versions.toml:2–3,17,18`；`app/build.gradle.kts:24–30`；`app/src/main/cpp/CMakeLists.txt:4`；`/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/app/build/`；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/build.gradle.kts`；`/tmp/c4-upstream/GrapheneOS_Camera/app/build.gradle.kts`。

---

### 1.14 License Compatibility

**他們做什麼。**

| 上游 | 授權 | 對我方（APK 已宣告 GPL-3.0-or-later）的影響 |
| --- | --- | --- |
| U1 SpektraLab-Android | GPL-3.0（README 宣告 `-or-later`） | 單向相容。我方 `THIRD_PARTY_NOTICES.md` §2 已記載其 commit `43ac3414…` |
| U2 Spektrafilm-android | GPL-3.0 **+ §7(b) 附加署名條款** | **高風險**。`NOTICE.md` 要求在每一種傳達形式（含商店頁面）顯示兩段可點擊署名；移除任一段即失去傳達授權（GPLv3 §8） |
| U3 jetpack-camera-app | Apache-2.0 | 相容 |
| U4 camera-samples | 無根 LICENSE；逐檔 Apache-2.0 | 相容（逐檔保留標頭） |
| U5 GrapheneOS/Camera | MIT | 相容 |

**我們做什麼。** `THIRD_PARTY_NOTICES.md` 末節已明確宣告：「the compiled binary APK is distributed under the terms of the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**」。也就是說 GPL 本身**不是**阻礙——真正的阻礙是 U2 的 **§7(b) 附加條款**。

**值不值得採用。** **U2 的程式碼：不值得。** 採用任何一行都會把兩段可點擊署名義務帶進我方 App，而我方現行 `THIRD_PARTY_NOTICES.md` 是**檔案式列舉**，不是 App 內可點擊 UI——要嘛改 UI，要嘛違約。U2 的 `contrast_mask.h` 也明言其為獨立實作，其點子來自 RFC-024，而我方已有自己的實作，沒有複製的必要。

> **本文件與另兩份文件不含任何上游程式碼片段。** 所有 GPL 內容只以「行為描述 + 檔案路徑 + 行號」形式引用。

**證據基礎。** `THIRD_PARTY_NOTICES.md`（末節）；`/tmp/c4-upstream/thetechgeekko_Spektrafilm-android/NOTICE.md`；各 repo `LICENSE`（見 C4_UPSTREAM_COMPATIBILITY.md §0）。

---

## §2 兩個候選改進

篩選條件：① 落差在 §1 有 `file:line` 證據；② **不需要實機**即可驗證（JVM 單元測試或模擬器 instrumented test）；③ 不重寫 Vulkan pipeline；④ 不引入新的 GPL 相依。

從五個候選（Native Memory Buffer Reuse、large-image Tile/Stripe Processing、Preview/Export Cache Consistency、Export Streaming、JNI Allocation Reduction）中，只有兩個同時滿足全部四條。以下逐一說明**為何另三個落選**，再展開當選的兩個。

### 落選者與理由

| 候選 | 落選理由 |
| --- | --- |
| **large-image Tile/Stripe Processing** | 條件②不成立。`striped` 預設 `false`（`core/params.hpp:481`）且 app 從未設定（`grep striped` 於 `java/`、`assets/`、`res/` 全空）；`choose_strip_height`（`pipeline/pipeline.cpp:2479`）在 `strip_rows == 0` 時直接 `return plane_h`，所以即使打開 `striped` 也只有「一條 = 整框」。要讓它有實際行為必須同時決定 band 高度策略並驗證 bit-identical——而 bit-identical 的驗證需要一次真正的 20 MP 以上渲染，模擬器的 CPU Vulkan 裝置在此規模下會落到 `probe_cpu_storage_range` 的實測路徑，變因過多。**留給有實機的輪次。** |
| **Export Streaming** | 條件③不成立。JPEG 匯出**已經**逐 scanline 寫（`jni/spektralab_jni.cpp:1299–1308`），真正的成本在它之前的 `spk_render` 必須先materialise 整張 `rgba16`。要讓編碼從帶狀渲染直接取料，等於改 pipeline 的輸出契約。 |
| **JNI Allocation Reduction** | 與候選一重疊但範圍更大：`nativeCopyArgbRange` 每次呼叫配置兩個 vector（`std::vector<uint16_t> px_copy` 與 `std::vector<jint> tmp`），以 `chunkRows = 256` 計算，一張 4000 px 寬的圖每 chunk 約 12 MB。**已併入候選一處理**（見下方 C1-b），不另立一項。 |

---

### 候選一：Native Memory Buffer Reuse

#### 具體改動

**C1-a — 把 `spk_trim_pool` 接到 Java。** 三處，全部是加法：

1. `include/spektrafilm/spk_engine.h` 新增一個 C ABI 入口（目前 `grep -c trim_pool` 為 0）：
   ```c
   size_t spk_trim_pool(spk_engine* engine, size_t keep_bytes) noexcept;
   ```
   語意沿用既有的 `gpu::Gpu::trim_pool(size_t keep_bytes)`（`gpu/gpu.hpp:519`，實作 `vulkan_gpu.cpp:1015`）：歸還池中閒置緩衝，保留 `keep_bytes`。與 `spk_memory_report` 一樣走 `g_engine_mutex` 下的引擎查表，不得拋出。
2. `jni/spektralab_jni.cpp` 新增 `nativeTrimPool(JNIEnv*, jclass, jlong engineHandle, jlong keepBytes)`，比照 U1 的寫法（`spektralab_jni.cpp:105–118`）：handle 查不到時回 0，否則回 `jlong(spk_trim_pool(e, size_t(keepBytes)))`。回傳值語意沿用 `gpu.hpp:519` 的註解——**實際釋放的位元組數**，讓呼叫端能分辨「真的歸還了東西」與「池本來就是空的」。
3. `SpektraLabEngine.java` 新增 `public long trimPool(long keepBytes)`，其 `private static native long nativeTrimPool(long handle, long keepBytes);` 與步驟 2 的簽章一致。

呼叫點：`RenderCoordinator.renderExport(...)`（:671）在 `s.exportJpeg(...)`（:702）成功後、`fullSession` 關閉前呼叫一次 `trimPool(0)`。理由與 U1 README 相同：匯出是峰值最高的時刻，匯出後不歸還，下一個前景操作會撞上已膨脹的行程。

**C1-b — 讓 `nativeCopyArgbRange` 重用暫存緩衝。** 目前每次呼叫在鎖內 `px_copy.resize(...)`、鎖外 `std::vector<jint> tmp(...)` 各配置一次（`jni/spektralab_jni.cpp` `nativeCopyArgbRange`）。改為在 `EngineInfo` 或 session 層掛一組可重用緩衝，僅在容量不足時 `resize`：

- `px_copy` 與 `tmp` 提升為 session 作用域成員，呼叫間保留容量。
- 取用時仍須在 `g_result_mutex` 下完成深拷貝（不得因為重用而放寬鎖的範圍——這正是現有註解警告的 use-after-free 來源）。
- session `close()` 時釋放。

**不做的事：** 不動 `spk_render` 的輸出配置策略、不動 `g_result` 的所有權模型、不動 Vulkan 池的配置演算法。

#### 如何在模擬器／JVM 上驗證

| 層 | 驗證方式 | 既有先例 |
| --- | --- | --- |
| **C1-a 契約** | JVM 單元測試：以 fake／mock 的引擎介面斷言「`trimPool(0)` 在 `exportJpeg` 成功後被呼叫恰好一次；`exportJpeg` 失敗時**不**呼叫」。此測試不需要任何 native 載入 | 既有 75 個 `app/src/test/` 檔案中的 `SessionClosePolicy` 風格純 Kotlin 契約測試 |
| **C1-a 行為** | 模擬器 instrumented test：① 開啟 session、渲染一次；② 讀 `memoryReport()` 的 `persistent.*` 與池計數；③ 呼叫 `trimPool(0)`；④ 再讀一次 `memoryReport()`；⑤ 重新渲染並比對像素雜湊 | `app/src/androidTest/.../MemoryPressureInstrumentedTest.kt`、`NativeDeterminismProbeInstrumentedTest.kt` 已有同構步驟 |
| **C1-b 正確性** | 模擬器 instrumented test：對同一 session 連續呼叫 `copyArgbRange` 多次（含 `rowOffset` 非 0、`rowCount` 大於剩餘列、`rowCount` 小於 `chunkRows` 三種邊界），斷言每次回傳的 `int[]` 與首次逐位元相同；再 `close()` 後重開一個新 session 重複，斷言沒有殘留前一 session 的資料 | `NativeSessionDoubleCloseInstrumentedTest.kt`、`NativeSessionOwnershipInstrumentedTest.kt` |
| **C1-b 無洩漏** | 同一測試中比對 `memoryReport()` 在 100 次 `copyArgbRange` 前後的 `persistent.bytes`，斷言未單調成長 | 無先例，需新寫 |

**關鍵：以上全部不需要實機。** 模擬器的 Vulkan 走 CPU 裝置，`probe_cpu_storage_range` 會自行處理 storage range；本候選完全不碰渲染路徑，只碰記憶體歸還與主機端拷貝。

#### 什麼會否證它

1. **`trimPool(0)` 之後 `persistent.*` 也下降** — 表示 trim 誤傷了必須保留的平面（source／cached negative／file-backed），語意錯誤，應撤回。
2. **`trimPool(0)` 之後重新渲染的像素雜湊改變** — 表示被歸還的緩衝仍被引用，這是最嚴重的失敗模式，必須立刻回退。
3. **`memoryReport()` 在 trim 前後完全沒有變化** — 表示入口沒有真正接到 `vulkan_gpu.cpp:1015` 的實作，改動是空的。
4. **C1-b：連續 `copyArgbRange` 的輸出與首次不一致** — 表示重用緩衝沒有正確覆寫，或鎖的範圍被放寬。
5. **C1-b：`close()` 後新 session 讀到舊資料** — 表示緩衝未隨 session 釋放。
6. **任何一個既有 instrumented test 由綠轉紅** — 直接否證。

#### 為何值得

落差有 `file:line` 證據（`grep -c trim_pool spk_engine.h` = 0；`gpu.hpp:519` 有虛擬函式但無出口），改動是純加法（三個新入口 + 兩處緩衝提升），不動渲染語意，且 U1 已用同一形狀的 API 在生產中跑過。

---

### 候選二：Preview/Export Cache Consistency

#### 具體改動

問題陳述（皆有 `file:line`）：`RenderCoordinator.renderExport(...)`（:671）與預覽路徑走**兩條不同的 session 生命週期**——

- 預覽：`getOrCreateSessionLocked(...)`（:564）重用 `persistentSession`，靠 `canReprint`（`hasRenderedOnce && lastFilmFingerprint == filmFp && persistentSourceKey == sourceKey && !nativeInvalidated`，~:494）決定 reprint 或完整重算。
- 匯出：`SpectralEngine.openSession(bitmap)` **新開一個 session**，`s.applyRecipe(recipe)` 後 `s.exportJpeg(outputFile, quality = 95, tier = "full")`（:702）。它**不繼承**任何 `canReprint` 狀態。

**精確的落差在哪裡（避免誇大）。** 匯出路徑**不是**完全沒有記憶體意識：`decodeForExport` 內有 `computeSafeInSampleSize(...)` 的降採樣閘門（:268–274）與 `onOutOfMemoryError` 的收緊回報（:283、:287）。真正的缺口是**解碼之後、開 native session 之前沒有任何准入檢查**——`canAllocateNativeBuffer(...)`（`MemoryBudgetController.kt:197`）在整個 `renderExport` 中一次都沒有被呼叫。解碼階段只約束了 `Bitmap` 的大小，沒有約束 full-tier 原生 session 的配置量。

後果有兩個，都不是效能問題而是**一致性與可預期性**問題：

1. **解碼階段有閘門，原生 session 階段沒有。** `decodeForExport(sourceFile)` 會依 `computeSafeInSampleSize` 降採樣，所以 Bitmap 本身受控；但接著 `openSession(bitmap)` 開的是 **full tier**，其原生平面配置量（float32 多平面 + 池）完全不受 `canAllocateNativeBuffer` 約束。低記憶體裝置上，預覽會因為 `canReprint`／session 重用而避開重配置，匯出則每次都重新配置。
2. **預覽與匯出可能由不同 session 產生。** 兩者套同一個 `FilmRecipe`，所以**配方**一致；但 full-tier 的負片是重新顯影的，`reprint` 快取狀態不共享。這意味著「螢幕上看到的」與「匯出的」在數值上不是同一次計算的產物。

**改動（純 Kotlin，不碰 native）：**

1. 新增 `render/ExportSessionPolicy.kt`，比照 `SessionClosePolicy.kt` 的既有模式——把契約抽成純 Kotlin、無 Android 依賴的物件，讓 JVM 測試能直接驗證。介面草案：
   ```kotlin
   object ExportSessionPolicy {
       enum class ExportRoute { REUSE_SESSION, NEW_SESSION, REFUSED_BUDGET }
       fun decide(
           canReuseSession: () -> Boolean,
           canAllocate: (bytes: Long) -> Boolean,
           requiredBytes: Long
       ): ExportRoute
   }
   ```
   規則：預算不足 → `REFUSED_BUDGET`（呼叫端據此**跳過 SPECTRAL 分支**，讓既有的 FAST 退回路徑接手）；否則可重用 → `REUSE_SESSION`；否則 → `NEW_SESSION`。
2. `renderExport` 在 `decodeForExport` **之前**呼叫 `decide(...)`。`REFUSED_BUDGET` 時不進入 SPECTRAL 分支，直接把 `errorMsg` 設為預算不足的說明，然後**落入既有的 FAST 退回路徑**（`if (!success)` 區塊，:731 起）。**這一點很關鍵**：`renderExport` 本來就有 FAST 退回路徑（SPECTRAL 失敗時改用 `GlesFilmRenderer.applyFilm` + `Bitmap.compress(JPEG, 95)`，:751、:756），所以預算閘門的效果是「低記憶體時降級為 FAST」，不是「匯出失敗」。對外簽章不變。
3. **不新增匯出快取。** §1.9 已說明 U2 的 `ExportCache` 值得借的是契約不是程式碼；本輪只做閘門與路由決策，快取留待後續。

#### 如何在模擬器／JVM 上驗證

| 層 | 驗證方式 |
| --- | --- |
| **策略本身** | JVM 單元測試（新檔 `app/src/test/java/com/spektrashoot/app/ExportSessionPolicyTest.kt`）：以純 lambda 餵入 `canReuseSession`／`canAllocate` 的各種組合，斷言 `ExportRoute` 四種組合的映射正確；特別斷言 `canAllocate == false` 時**一定**得到 `REFUSED_BUDGET`，且此時 `canReuseSession` 不被求值（短路，避免在預算已不足時還去碰 session） |
| **契約與實作一致** | 模擬器 instrumented test：以 `MemoryBudgetController` 的真實常數構造一個「必然拒絕」的情境（`requiredBytes` 大於 `ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES`），斷言 `renderExport` **未進入 SPECTRAL 分支**（`usedTier` 應為 `RenderTier.FAST`、`usedEngine` 為 `EngineType.FAST`），且 `errorMsg` 說明了預算不足 |
| **不誤傷正常路徑** | 同一測試的正常情境：`requiredBytes` 在預算內時，`usedTier == RenderTier.SPECTRAL_FULL` 且輸出檔案長度 > 0（與既有成功判準相同，:705） |
| **無回歸** | `./gradlew :app:testDebugUnitTest` 全綠（75 個既有測試檔）＋ 既有 19 個 instrumented test 不轉紅 |

#### 什麼會否證它

1. **正常預算情境下匯出被誤判為預算不足而降級成 FAST** — 表示 `requiredBytes` 的估算過嚴，閘門誤殺。這是最可能的失敗模式，且因為有 FAST 退路，症狀會是「匯出品質變差」而不是「匯出失敗」——所以驗證必須斷言 `usedTier`，不能只斷言 `success`。
2. **`REFUSED_BUDGET` 時仍進入 SPECTRAL 分支**（`decodeForExport` 被呼叫）— 表示閘門放錯位置，改動無效。
3. **`canAllocate == false` 卻得到 `NEW_SESSION`** — 策略邏輯錯誤，JVM 測試會直接抓到。
4. **預覽路徑行為改變** — 本候選不應觸碰預覽；若 `renderPreviewOnExecutor` 的 `canReprint` 統計改變，表示改動越界。
5. **任何既有測試轉紅。**

#### 為何值得

它是**唯一一個能在 JVM 上完整驗證的候選**——`SessionClosePolicy.kt` 已經建立了「把契約抽成純 Kotlin、用 JVM 測試驗證」的先例，而該檔案的註解原話就是「這個類別把契約抽出來，讓 JVM 測試能直接驗證，而不必上實機」。落差（匯出不查預算）有 `file:line` 證據，改動不碰 native、不碰渲染語意、不引入相依。

---

## §3 誠實聲明

1. **本文件不含任何效能百分比、benchmark 或「X% 更快」的宣稱。** 文中所有毫秒／MiB 數字都是上游 repo 自己文件中的數字，且逐一標明來源；它們不是本專案的量測。
2. **未執行任何建置或測試。** 本分支為純研究分支；`app/` 未被修改。上述「如何驗證」段落描述的是**應如何驗證**，不是已完成的驗證。
3. **未複製任何上游程式碼**，含 GPL-3.0 的 U1／U2。對上游的所有引用都是行為描述 + `file:line`。文中程式碼區塊只有三類，且都不來自上游：① 我方現有程式碼的引用（`jni/spektralab_jni.cpp:1461–1464` 的 DNG 空殼）；② 本文件提出的候選改動簽章（`spk_trim_pool` C ABI、`ExportSessionPolicy` Kotlin 介面草案）；③ 一條 `grep -c trim_pool` 的終端輸出。
4. **兩個候選都未實作。** 它們是提案，不是交付。
5. 本輪**明確不處理** 16-bit TIFF 的 Android 寫入路徑（§1.4）與 U5 式耐久性測試矩陣（§1.12）——兩者都無法在無實機條件下驗證，理由已在各節寫明。
