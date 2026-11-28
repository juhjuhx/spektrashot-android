# C4 — 證據台帳

- **生成日期：** 2026-11-15
- **分支：** `docs/r9-8-c4-upstream`（READ-ONLY 研究分支）
- **範圍：** [C4_UPSTREAM_COMPATIBILITY.md](C4_UPSTREAM_COMPATIBILITY.md) 與 [C4_ENGINEERING_DECISIONS.md](C4_ENGINEERING_DECISIONS.md) 兩份文件中每一條事實宣稱的來源與信心等級。
- **前提：** 本文件不含任何效能百分比或 benchmark 結果。未執行任何建置或測試。

## 信心等級定義

| 等級 | 意義 | 判準 |
| --- | --- | --- |
| `SOURCE_CONFIRMED` | 直接在來源檔案／repo 檔案中讀到 | 有 `file:line` 或 repo 內檔案全文可指 |
| `INFERRED` | 由已讀到的東西推出，但來源沒有直接這樣說 | 推論鏈在「推論依據」欄寫明 |
| `UNVERIFIED` | 無法查證或刻意未讀 | 理由寫在「備註」欄 |

## 來源代號

| 代號 | 實體 | 存取方式 |
| --- | --- | --- |
| `SELF` | SpektraShot worktree `D:/666/SpectraShot/worktrees/r98-c4-research` | `read`／`grep` |
| `U1` | `SAINTTaiYi/SpektraLab-Android` @ `b17f6d2b…` | `git clone --depth 1` → `/tmp/c4-upstream/SAINTTaiYi_SpektraLab-Android/` |
| `U2` | `thetechgeekko/Spektrafilm-android` @ `e70771cf…` | 同上 |
| `U3` | `google/jetpack-camera-app` @ `811c1289…` | 同上 |
| `U4` | `android/camera-samples` @ `154c954a…` | 同上 |
| `U5` | `GrapheneOS/Camera` @ `1054a8b9…` | 同上 |
| `GH` | GitHub repo 頁面 | 未使用（HTML 只回導覽外框；`api.github.com` 回 HTTP 403 rate-limit） |

## 統計

下表為 §A–§P 的宣稱列計數（以正規表達式對本檔逐列計數得出，非人工估算）：

| 等級 | 條數 |
| --- | --- |
| `SOURCE_CONFIRMED` | **211** |
| `INFERRED` | **14** |
| `UNVERIFIED` | **5** |
| **合計** | **230** |

另有一份 **§Q 全部 `UNVERIFIED` 項目匯總（13 項）**，涵蓋表中 5 條 `UNVERIFIED` 列加上 8 項整體層級的未查證範圍（上游引擎實作、實機行為、效能、未執行的測試等）。§Q 是範圍聲明，不是額外的宣稱列，故不重複計入上表。

---

## A. 上游專案身份（§0 矩陣）

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| A01 | U1 預設分支為 `master`，HEAD `b17f6d2bdcd8024bb62abf212d10819115ca2d87` | `git ls-remote` U1 | `SOURCE_CONFIRMED` | |
| A02 | U1 最新版本 tag 為 `v1.6.2m` | `git ls-remote --tags` U1，版本排序 | `SOURCE_CONFIRMED` | 另有 v1.4.4／v1.5.0e／v1.6.0e／v1.6.0f／v1.6.0t |
| A03 | U1 最後 commit 為 2026-11-11 06:01:12 +0800 | `git log -1` U1 | `SOURCE_CONFIRMED` | |
| A04 | U1 授權為 GPL-3.0，`LICENSE` 35149 B | `U1/LICENSE` 全文 | `SOURCE_CONFIRMED` | 標題「GNU GENERAL PUBLIC LICENSE Version 3, 29 June 2007」 |
| A05 | U1 README 宣告 `GPL-3.0-or-later` | `U1/README.md` | `SOURCE_CONFIRMED` | |
| A06 | U1 另有 `LICENSE-SPEKTRAFILM.txt`（23677 B），film／paper 設定為 CC BY-SA 4.0 | `U1/LICENSE-SPEKTRAFILM.txt`、`U1/README.md` | `SOURCE_CONFIRMED` | |
| A07 | U2 預設分支 `main`，HEAD `e70771cf99e61481feb471d5c4ac827a488c73f6` | `git ls-remote` U2 | `SOURCE_CONFIRMED` | |
| A08 | U2 最新 tag 為 `v1.0.0` | `git ls-remote --tags` U2 | `SOURCE_CONFIRMED` | 另有 v0.4.0…v0.11.0 |
| A09 | U2 最後 commit 為 2026-11-11 04:06:56 -0500 | `git log -1` U2 | `SOURCE_CONFIRMED` | |
| A10 | U2 授權為 GPL-3.0，`LICENSE` 35149 B | `U2/LICENSE` | `SOURCE_CONFIRMED` | |
| A11 | U2 有 `NOTICE.md` 附加 GPLv3 §7(b) 署名條款 | `U2/NOTICE.md` | `SOURCE_CONFIRMED` | |
| A12 | U3 預設分支 `main`，HEAD `811c1289c452daa04b9a44261f74c26571a11f7c` | `git ls-remote` U3 | `SOURCE_CONFIRMED` | |
| A13 | U3 **無任何 tag** | `git ls-remote --tags` U3 → 空 | `SOURCE_CONFIRMED` | |
| A14 | U3 最後 commit 為 2026-11-11 00:39:53 +0000 | `git log -1` U3 | `SOURCE_CONFIRMED` | |
| A15 | U3 授權為 Apache-2.0，`LICENSE` 11358 B | `U3/LICENSE` | `SOURCE_CONFIRMED` | |
| A16 | U4 預設分支 `main`，HEAD `154c954abc5c80dddf07d264319cf89a3e1ccda9` | `git ls-remote` U4 | `SOURCE_CONFIRMED` | |
| A17 | U4 **無任何 tag** | `git ls-remote --tags` U4 → 空 | `SOURCE_CONFIRMED` | |
| A18 | U4 最後 commit 為 2026-11-03 11:50:11 -0500 | `git log -1` U4 | `SOURCE_CONFIRMED` | |
| A19 | U4 **根目錄沒有 LICENSE 檔** | `ls LICENSE*` U4 → 無結果 | `SOURCE_CONFIRMED` | |
| A20 | U4 逐檔帶 Apache-2.0 標頭 | `U4/samples/camera2-rawcapture/.../Camera2RawCaptureController.kt` 等檔頭 | `SOURCE_CONFIRMED` | |
| A21 | U5 預設分支 `main`，HEAD `1054a8b91a82f6e49982adf297db37bcf89d95fe` | `git ls-remote` U5 | `SOURCE_CONFIRMED` | |
| A22 | U5 tag 為數字型，最大 `93`，共 91 個 | `git ls-remote --tags` U5 | `SOURCE_CONFIRMED` | |
| A23 | U5 最後 commit 為 2026-11-14 15:37:44 +0200 | `git log -1` U5 | `SOURCE_CONFIRMED` | |
| A24 | U5 授權為 MIT，`LICENSE` 1058 B，`Copyright © 2021-2025 GrapheneOS` | `U5/LICENSE` | `SOURCE_CONFIRMED` | |
| A25 | 五個上游在 2026-11-03…2026-11-14 間皆有 commit，全部仍在維護 | A03／A09／A14／A18／A23 的綜合 | `INFERRED` | 由各自的 `git log -1` 時間戳推得「仍在維護」；「維護」本身無客觀門檻 |

---

## B. Native Engine

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| B01 | 我方引擎為 C++20，`cpp/spektralab/` 共 73 檔 | `SELF:app/src/main/cpp/spektralab/` 遞迴計數；`SELF:app/src/main/cpp/CMakeLists.txt:4` `set(CMAKE_CXX_STANDARD 20)` | `SOURCE_CONFIRMED` | |
| B02 | 我方 C ABI 所有入口 `noexcept` | `SELF:app/src/main/cpp/spektralab/include/spektrafilm/spk_engine.h` | `SOURCE_CONFIRMED` | |
| B03 | 標頭載明三條規則：不得拋出、所有權不跨界、參數為 JSON | 同上 | `SOURCE_CONFIRMED` | |
| B04 | `SPK_TRANSPORT_VERSION 1`、`SPK_SCHEMA_VERSION 1` | 同上 | `SOURCE_CONFIRMED` | |
| B05 | 失敗以負值 `spk_status` + `spk_last_error` 表達；`SPK_OK 0` … `SPK_ERR_INTERNAL -8` | 同上 | `SOURCE_CONFIRMED` | |
| B06 | `spk_result` 欄位為 `rgba16`／`texture`／`width`／`height`／`row_stride_px`／`elapsed_ms`／`reprint`／`negative_was_cached`／`progress_id[40]`／`owner` | 同上 | `SOURCE_CONFIRMED` | |
| B07 | Tier 名稱為 `"live"`／`"preview"`／`"full"` | 同上 | `SOURCE_CONFIRMED` | |
| B08 | `spk_device_image` 為 Metal 專用，Vulkan backend 拒絕該入口 | `SELF:.../spk_engine.h` 註解「The first Vulkan backend refuses this entry point; use spk_open there」 | `SOURCE_CONFIRMED` | |
| B09 | U1 的引擎**不在其 repo 內**，CMake 指向 `${PROJECT_ROOT}/../SpektraLab-android-adreno/engine` | `U1/app/src/main/cpp/CMakeLists.txt` | `SOURCE_CONFIRMED` | |
| B10 | U1 的 `app/src/main/cpp/` 只有 4 個 C++ 檔 | `ls U1/app/src/main/cpp/*.cpp *.hpp` | `SOURCE_CONFIRMED` | `export_metadata.hpp`／`spektralab_jni.cpp`／`spektralab_raw_jni.cpp`／`view_adjust.hpp` |
| B11 | U2 引擎位於 `engine/spektra-core/src/main/cpp/`，含 12 個 `.comp` shader | `U2/engine/spektra-core/src/main/cpp/` | `SOURCE_CONFIRMED` | shader 名見 U2 清單 |
| B12 | U3 的原生碼只有 `jni_hooks.cpp`（`JNI_OnLoad` 回 `JNI_VERSION_1_6`）、`CMakeLists.txt`、`opengl_debug_jni.cpp` | `U3/core/camera/src/main/cpp/` | `SOURCE_CONFIRMED` | |
| B13 | U4 完全沒有原生碼 | `find U4 \( -name '*.cpp' -o -name '*.c' -o -name 'CMakeLists.txt' \)` → 空 | `SOURCE_CONFIRMED` | |
| B14 | U5 完全沒有原生碼 | 同上，對 U5 | `SOURCE_CONFIRMED` | |

---

## C. JNI Lifecycle

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| C01 | 我方有引擎註冊表 `g_engine_mutex` + `std::map<jlong, EngineInfo> g_engines`，含 `closing`／`destroyed`／`openSessions` | `SELF:app/src/main/cpp/spektralab/jni/spektralab_jni.cpp` | `SOURCE_CONFIRMED` | |
| C02 | 引擎 destroy 延後至最後一個 session 關閉，且於 mutex 外執行 | 同上（註解與控制流） | `SOURCE_CONFIRMED` | |
| C03 | 全域結果槽 `g_result` + `g_result_mutex`，helpers `g_result_begin`／`assign`／`release`／`owned_by` 約在 :564–566 與 :960–978 | 同上 | `SOURCE_CONFIRMED` | |
| C04 | `nativeCopyArgbRange` 在鎖內深拷貝到 `std::vector<uint16_t> px_copy`，鎖外轉 `std::vector<jint> tmp` 後 `SetIntArrayRegion` | 同上 | `SOURCE_CONFIRMED` | |
| C05 | 該處註解說明淺拷貝會共享 `rgba16`，並行 `renderEnd`／`reprint`／`renderBegin` 釋放後即 use-after-free | 同上 | `SOURCE_CONFIRMED` | |
| C06 | Java 端 `close()` 以 `AtomicBoolean closed` CAS 保護 | `SELF:app/src/main/java/app/spektralab/engine/SpektraLabEngine.java` | `SOURCE_CONFIRMED` | |
| C07 | 該處註解 R97-V10-P0-01 記錄先前雙重 destroy 造成 `'FORTIFY: pthread_mutex_lock called on a destroyed mutex'` 與 `'Scudo ERROR: invalid chunk state when deallocating address 0x...'` | 同上 | `SOURCE_CONFIRMED` | |
| C08 | `renderEnd()` 在已關閉時刻意不拋出（於 `finally` 執行） | 同上 | `SOURCE_CONFIRMED` | |
| C09 | `JniTransactionLock.kt` 為 `object` + `ReentrantLock`，記載 F-05（Session B 的 `renderBegin` 覆蓋 Session A 的槽） | `SELF:app/src/main/java/com/spektrashoot/app/render/JniTransactionLock.kt` | `SOURCE_CONFIRMED` | |
| C10 | U1 的 `spektralab_jni.cpp` 有 `static std::mutex g_source_profile_mutex;`（:637，用於 :864、:1009） | `U1/app/src/main/cpp/spektralab_jni.cpp:637,864,1009` | `SOURCE_CONFIRMED` | |
| C11 | U1 **未見**引擎／session 註冊表 | `grep g_engine\|closing\|destroyed\|openSessions\|registry` U1 `spektralab_jni.cpp` → 只回 mutex | `UNVERIFIED` | 只做了關鍵字 grep，未逐行讀完該檔；「不存在」需要全文閱讀才能斷定 |
| C12 | U2 的 JNI 生命週期實作 | 未讀 | `UNVERIFIED` | 本輪未讀 U2 的 JNI 層 |
| C13 | U1 有 `nativeErrorCode` 把引擎訊息映射成穩定 `E-xxxx` 碼 | `U1/app/src/main/cpp/spektralab_jni.cpp:105` 附近；`U1/app/src/main/java/app/spektralab/SpkError.java` | `SOURCE_CONFIRMED` | |

---

## D. Vulkan Compute

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| D01 | 我方使用 `VK_SHADER_STAGE_COMPUTE_BIT` 與 `vkCmdDispatch` | `SELF:.../gpu/vulkan_gpu.cpp:839–840,1372,1385,1403` | `SOURCE_CONFIRMED` | |
| D02 | `storage_range_limit_` 取自 `properties_.limits.maxStorageBufferRange` | 同上 `:300` | `SOURCE_CONFIRMED` | |
| D03 | `probe_cpu_storage_range` 於 `gpu/vulkan_gpu.cpp:490–534`，以實測決定是否提升 CPU 裝置的 storage range 上限 | 同上 | `SOURCE_CONFIRMED` | |
| D04 | 該探測在 `SPEKTRAFILM_VULKAN_STRICT_LIMITS=1` 時跳過；成功後設 `storage_range_limit_ = 0xFFFFFFFCull` | 同上 | `SOURCE_CONFIRMED` | |
| D05 | 該探測的驗證式為 `pattern(i) = float(uint32_t(i * 2654435761u) >> 8)`，逐元素比對 | 同上 | `SOURCE_CONFIRMED` | |
| D06 | 該探測的理由註解：lavapipe 公告 128 MiB，任何超過約 11 MP 的畫面會被拒；CPU 裝置是無 GPU 機器的後備 | 同上 | `SOURCE_CONFIRMED` | |
| D07 | 我方 dispatch 上限**不用 2D 折疊而用 chunk**，`chunk_safe` 排除 `spk_reduce_max` 與 `spk_split_probe` | 同上 `:695–733` | `SOURCE_CONFIRMED` | |
| D08 | 該處註解記錄折疊造成「above 16,776,960 pixels … the top few hundred rows of a 20 MP frame came back holding whatever the pool last handed out」 | 同上 | `SOURCE_CONFIRMED` | |
| D09 | `Arg` 有 `offset`／`range` 綁定視窗與 `Arg::window(...)`；`TilePlan` 帶 `stride` 與 `halo` | `SELF:.../gpu/gpu.hpp` | `SOURCE_CONFIRMED` | |
| D10 | 該處註解宣稱 banded 輸出與整框 dispatch bit-identical | 同上 | `SOURCE_CONFIRMED` | 這是**註解中的宣稱**，未經本輪驗證 |
| D11 | `dispatch_tiled` 由 `max_storage_buffer_range()` 推導 `band_rows`，可用 `SPK_FORCE_BAND_ROWS` 覆寫 | `SELF:.../pipeline/tiling.hpp` | `SOURCE_CONFIRMED` | |
| D12 | `dispatch_tiled` 有 9 個呼叫點，分布於 `blur.cpp:74,78,311,325`、`engine.cpp:576,2289,2359`、`pipeline.cpp:499`、`scene_latitude.cpp:66` | `grep dispatch_tiled` SELF | `SOURCE_CONFIRMED` | |
| D13 | U1 面對 `maxStorageBufferRange` 128 MiB 與 `vkCmdDispatch` 上限，機制為 `dispatch_window(...)` + row-band + push-constant base | `U1/README.md`、`U1/docs/tiling.md` | `SOURCE_CONFIRMED` | |
| D14 | U1 README 稱 34.5% 裝置 `maxStorageBufferRange` 僅 128 MiB，多為 Adreno 7xx | `U1/README.md` | `SOURCE_CONFIRMED` | 上游自述數字，非本專案量測 |
| D15 | U1 的 `docs/tiling.md` 對 48 個 kernel 分類為 36 pointwise／1 fir_radius／1 iir_column／8 cross_grid／2 global | `U1/docs/tiling.md` | `SOURCE_CONFIRMED` | |
| D16 | U1 的 grain 無 halo；glare 與 couplers 為 pointwise | `U1/docs/tiling.md` | `SOURCE_CONFIRMED` | |
| D17 | U1 README 自述 live preview ~70 ms/frame、reprint layer 16 ms | `U1/README.md` | `SOURCE_CONFIRMED` | **上游數字，非我方量測；本文件不作效能宣稱** |
| D18 | U1 README 自述 58 MP 畫布 9102×6336 需 28.8 s、峰值 1335 MiB；20.9 MP 5973×3222 需 10.1 s；77 MP 9134×8435 於 1335 MiB 完成 | `U1/README.md` | `SOURCE_CONFIRMED` | **同上，上游數字** |
| D19 | U1 的 Vulkan backend **未實作** `contrast_mask_*`，介面明確拒絕而非靜默忽略 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| D20 | U1 在 128 MiB 裝置上任意角度旋轉會回 `E-1001` | `U1/README.md` | `SOURCE_CONFIRMED` | |
| D21 | U1 匯出的 DNG 無法在行動版 Lightroom 開啟（Adobe 已知問題），桌面版可 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| D22 | U2 有 Vulkan compute shader（`filming.comp`、`printing.comp`、`grain.comp`、`glare.comp`、`halation_scatter.comp`、`scan_spectral*.comp`、`fft_convolve.comp`、`contrast_mask.comp`、`cctf_encode.comp`） | `U2/engine/spektra-core/src/main/cpp/gpu/` 與 `shaders/` | `SOURCE_CONFIRMED` | |

---

## E. 16/32-bit Processing

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| E01 | 我方內部平面為 float32（`spk_image{const float* data; …}`） | `SELF:.../include/spektrafilm/spk_engine.h` | `SOURCE_CONFIRMED` | |
| E02 | 我方輸出 `spk_result.rgba16` 為 uint16 | 同上 | `SOURCE_CONFIRMED` | |
| E03 | JPEG 匯出逐列 uint16→uint8 | `SELF:.../jni/spektralab_jni.cpp:1299–1308` | `SOURCE_CONFIRMED` | |
| E04 | **我方 TIFF 寫入器僅支援 Windows**，非 `_WIN32` 直接回 `"the native TIFF file writer currently requires Windows"` | `SELF:.../io/image_writer.cpp:132–136` | `SOURCE_CONFIRMED` | |
| E05 | 因此 Android 上 16-bit TIFF 匯出必然失敗 | E04 + Android 為 non-`_WIN32` | `INFERRED` | 由 `#ifndef _WIN32` 分支的無條件 `return false` 推得；未在 Android 上實跑 |
| E06 | `nativeExportTiff` 在 Kotlin 側沒有呼叫點 | `grep exportTiff\|exportDng` SELF `java/com/` 與 `src/test` → 空；僅 `SpektraLabEngine.java:403–404` 的 `private static native` 宣告 | `SOURCE_CONFIRMED` | |
| E07 | U1 匯出 TIFF 16-bit + sRGB ICC、DNG linear 16-bit | `U1/README.md` | `SOURCE_CONFIRMED` | |
| E08 | U2 匯出 PNG16／TIFF16 | `U2/app/src/main/java/com/spectrafilm/app/ExportCache.kt`（自述「PNG16 encode 3251 ms p50」、「TIFF16 71 MB」） | `SOURCE_CONFIRMED` | 該毫秒數為上游註解中的數字 |
| E09 | U3 靜態照 8-bit SDR；Ultra HDR 以 gain map（`JPEG_R`）承載 | `U3/README.md` | `SOURCE_CONFIRMED` | |
| E10 | U4 以 `DngCreator` 輸出 16-bit DNG | `U4/samples/camera2-rawcapture/.../Camera2RawCaptureController.kt:388` | `SOURCE_CONFIRMED` | |
| E11 | U5 只輸出 8-bit JPEG，無 RAW | `grep RAW_SENSOR\|DngCreator` U5 `app/src/main/java/` → 空 | `SOURCE_CONFIRMED` | 為「未找到」；嚴格說屬證據缺失，但 `ImageSaver` 全篇只處理 JPEG，見 E12 |

---

## F. RAW/DNG

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| F01 | 我方 `DngCaptureSession.kt` 以 `DngCreator` + `ImageFormat.RAW_SENSOR` 拍攝 | `SELF:.../camera/DngCaptureSession.kt:12,185,277,289` | `SOURCE_CONFIRMED` | |
| F02 | 該檔設計原則第一條為「絕不把 JPEG 重新包裝成 DNG。只有 `ImageFormat.RAW_SENSOR` 的 buffer 會被寫入」 | `SELF:.../camera/DngCaptureSession.kt:37` | `SOURCE_CONFIRMED` | |
| F03 | 該檔在寫入前有執行期檢查 `if (image.format != ImageFormat.RAW_SENSOR)` | `SELF:.../camera/DngCaptureSession.kt:277` | `SOURCE_CONFIRMED` | |
| F04 | 該檔在無 RAW 尺寸時誠實回 `NO_RAW_SENSOR_SIZE` | `SELF:.../camera/DngCaptureSession.kt:142` | `SOURCE_CONFIRMED` | |
| F05 | **我方 `nativeExportDng` 是空殼**，直接 `throw_runtime(env, "DNG export is handled by Android RAW pipeline")` | `SELF:.../jni/spektralab_jni.cpp:1461–1464` | `SOURCE_CONFIRMED` | |
| F06 | 該函式上方註解描述的行為（「A DNG is the same render with the display transfer function switched off… shared with the TIFF path」）與實作不符 | `SELF:.../jni/spektralab_jni.cpp:1458–1464` | `SOURCE_CONFIRMED` | 註解與程式碼同處一檔，可直接對照 |
| F07 | U1 以 LibRaw 原生解碼 CR2／NEF／ARW／RW2／RAF／DNG，Nikon HE／HE★ 回 `E-1108` | `U1/README.md` | `SOURCE_CONFIRMED` | |
| F08 | U1 有 `libraw-he-sniff.patch` 與 `build-libs-raw.sh` | `U1/app/build/` | `SOURCE_CONFIRMED` | |
| F09 | U4 的 `Camera2RawCaptureController.kt` 以 `RAW_SENSOR` + `DngCreator` 出 DNG，需同時取得 `Image` 與 `TotalCaptureResult` | `U4/samples/camera2-rawcapture/.../Camera2RawCaptureController.kt:27,81–84,105,149,388` | `SOURCE_CONFIRMED` | |
| F10 | U3 完全無 RAW | `grep -rln "RAW_SENSOR\|DngCreator\|ImageFormat.RAW" --include=*.kt` U3 → 空 | `SOURCE_CONFIRMED` | |
| F11 | U5 完全無 RAW | 同上，對 U5 | `SOURCE_CONFIRMED` | |
| F12 | U2 有 libraw 封裝（`com.spectrafilm.libraw.WhiteBalance` 被 `GradeCache.kt` import） | `U2/app/src/main/java/com/spectrafilm/app/GradeCache.kt` import 段 | `SOURCE_CONFIRMED` | |
| F13 | U2 是否支援 DNG **匯出** | 未讀其匯出路徑 | `UNVERIFIED` | 只確認 libraw 封裝存在 |

---

## G. CameraX/Camera2

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| G01 | 我方 CameraX 版本為 1.6.2 | `SELF:gradle/libs.versions.toml:17` | `SOURCE_CONFIRMED` | |
| G02 | 我方使用 Camera2 Interop（`Camera2CameraInfo`、`@OptIn(ExperimentalCamera2Interop)`） | `SELF:.../camera/CameraManager.kt:9,248,395` | `SOURCE_CONFIRMED` | |
| G03 | 我方使用 `ProcessCameraProvider`、`unbindAll()`、`bindToLifecycle` | `SELF:.../camera/CameraManager.kt:19,382,441,498` | `SOURCE_CONFIRMED` | |
| G04 | U3 只用 CameraX，版本 `1.7.0-SNAPSHOT` | `U3/gradle/libs.versions.toml:28` | `SOURCE_CONFIRMED` | |
| G05 | U3 依賴 `camera-camera2`／`camera-core`／`camera-compose` | `U3/gradle/libs.versions.toml:91–95` | `SOURCE_CONFIRMED` | |
| G06 | U3 有 30+ 個 Gradle 模組 | `U3/settings.gradle.kts` | `SOURCE_CONFIRMED` | |
| G07 | U5 只用 CameraX 1.6.2，六件套 bundle | `U5/gradle/libs.versions.toml:7,25–30,41+`；`U5/app/build.gradle.kts` `libs.bundles.camerax` | `SOURCE_CONFIRMED` | |
| G08 | U4 有 31 個 sample 模組，Camera2 與 CameraX 並列 | `ls U4/samples/` | `SOURCE_CONFIRMED` | camera2-×10、camerax-×21 |
| G09 | U1 的相機層使用情形 | 未讀 | `UNVERIFIED` | 本輪未讀 U1 的相機層 |
| G10 | U2 的相機層使用情形 | 未讀 | `UNVERIFIED` | 本輪未讀 U2 的相機層 |

---

## H. Film Recipe

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| H01 | 我方 `FilmRecipe` 為 data class，經 `toSpektraLabParamsJson()` 送 `spk_set_params` | `SELF:.../model/FilmRecipe.kt:71` | `SOURCE_CONFIRMED` | |
| H02 | 我方 `EngineType` 只有 `FAST` 與 `SPECTRAL` 兩值 | `SELF:.../model/FilmRecipe.kt` | `SOURCE_CONFIRMED` | |
| H03 | 我方 `assets/resources/profiles/` 共 34 個 JSON（底片與相紙混合） | `ls SELF:app/src/main/assets/resources/profiles/` 計數 | `SOURCE_CONFIRMED` | |
| H04 | U1 支援 25 款底片、9 款相紙 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| H05 | U2 支援 25 款底片、9 款相紙、6 組內建 preset | `U2/README.md` | `SOURCE_CONFIRMED` | |
| H06 | U3／U4／U5 無底片模擬模型 | U3／U5 README 與模組清單；U4 只有 `camerax-effects` 的 ColorMatrix 濾鏡 | `INFERRED` | 由「未找到 film／profile 相關模組」推得；未逐一讀完三個 repo |

---

## I. Local Mask

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| I01 | 我方有 RFC-024 virtual contrast mask 實作 | `SELF:.../pipeline/contrast_mask.cpp` | `SOURCE_CONFIRMED` | |
| I02 | 我方實作分兩段：`prepare_contrast_mask`（整框一次）+ `node_contrast_mask_epilogue`（pointwise，可 band） | `SELF:.../pipeline/contrast_mask.cpp` 檔頭註解 | `SOURCE_CONFIRMED` | |
| I03 | 我方網格為 canonical（`kCellsPerSigma`／`kGridMinLongEdge`），非 per-tier | 同上 | `SOURCE_CONFIRMED` | |
| I04 | 我方 C ABI 有 `spk_contrast_mask_field` | `SELF:.../pipeline/engine.cpp:2687` | `SOURCE_CONFIRMED` | |
| I05 | 我方 pipeline 在 `contrast_mask_wanted()` 時增加一個節點 | `SELF:.../pipeline/pipeline.cpp:479` | `SOURCE_CONFIRMED` | |
| I06 | 我方在 `mask_on_` 時插入 `node_contrast_mask_epilogue` | `SELF:.../pipeline/pipeline.cpp:2365` | `SOURCE_CONFIRMED` | |
| I07 | U1 的 Vulkan backend 未實作 `contrast_mask_*`，介面明確拒絕 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| I08 | U2 有獨立實作，且標頭自述「NOT an upstream spektrafilm stage, so there is no oracle for it. The idea is SpektraLab's RFC-024 \"virtual contrast mask\" (JamesQiu2005/SpektraLab, GPL-3.0-or-later); this is an independent implementation for the Android engine.」 | `U2/engine/spektra-core/src/main/cpp/model/contrast_mask.h` | `SOURCE_CONFIRMED` | |
| I09 | U2 的模型為 `A` = 相紙每通道成像曝光（pre-flash 前）、`x` = `log2(A)` 通道平均、`b` = guided filter 平滑、`d` = 往 `[-core,+core]` 有界拉回、`A' = 2^d · A` | 同上 | `SOURCE_CONFIRMED` | |
| I10 | U2 的 `ContrastMaskParams` 有 `active`／`highlights`／`shadows`／`core = 0.25` | 同上 | `SOURCE_CONFIRMED` | |
| I11 | U2 另有徑向／漸層／AI 人皮遮罩 | `U2/README.md` | `SOURCE_CONFIRMED` | |

---

## J. Cache

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| J01 | 我方有 `core/setup_cache.hpp`，跨 rebuild 保留 CAM16 `C_max` 表與 Hanatos `tc_lut` | `SELF:.../core/setup_cache.hpp` | `SOURCE_CONFIRMED` | |
| J02 | 該檔頭引用「160 ms (-O2) and 250 ms (-O0)」 | 同上 | `SOURCE_CONFIRMED` | **上游引用的數字**，非我方量測 |
| J03 | 我方有 per-tier cached negative，`memory_report` 回報 `cached_negative_bytes` | `SELF:.../pipeline/engine.cpp:500` | `SOURCE_CONFIRMED` | |
| J04 | 我方 `RenderCoordinator` 有 per-source LRU `sourceCache` 與 `trimSourceCache(keepKey)` | `SELF:.../render/RenderCoordinator.kt:372` | `SOURCE_CONFIRMED` | |
| J05 | 我方有 `alloc_file_backed`／`upload_file_backed` 檔案背襯平面 | `SELF:.../gpu/gpu.hpp:348–349` | `SOURCE_CONFIRMED` | |
| J06 | **我方沒有匯出快取** | `SELF:.../render/RenderCoordinator.kt:671–720` `renderExport` 每次都 `decodeForExport` → `openSession` → `exportJpeg` | `SOURCE_CONFIRMED` | 讀完整個 `renderExport` 方法 |
| J07 | U2 有 `ExportCache`（編碼後容器位元組）、`RenderPayloadCache`、`GradeCache`、`DecodedSourceCache`、`ProxyDiskCache` | `ls U2/app/src/main/java/com/spectrafilm/app/*Cache*.kt` | `SOURCE_CONFIRMED` | |
| J08 | U2 `ExportCache.Budget` 為 `maxBytes = 320 MiB`、`maxEntries = 4`、`maxAgeMillis = 24 h` | `U2/app/src/main/java/com/spectrafilm/app/ExportCache.kt` | `SOURCE_CONFIRMED` | |
| J09 | U2 `ExportCache` 的 payload 先 fsync 再 rename、metadata 後 rename | 同上 | `SOURCE_CONFIRMED` | |
| J10 | U2 `ExportCache` 命中時重驗 key／byte count／SHA-256 | 同上 | `SOURCE_CONFIRMED` | |
| J11 | U2 `contractVersionOf(app)` 含 `lastUpdateTime`，任何重建即全清 | 同上 | `SOURCE_CONFIRMED` | |
| J12 | U2 的原則句「a false hit is the worst possible failure here, because it publishes a WRONG image silently, so every uncertainty resolves to a miss」 | 同上 | `SOURCE_CONFIRMED` | |
| J13 | U2 `RenderPayloadCache` 刻意單槽，理由是「a second slot would cost another ~150 MB」 | `U2/app/src/main/java/com/spectrafilm/app/RenderPayloadCache.kt` | `SOURCE_CONFIRMED` | |
| J14 | U2 `GradeCache` 保留 PRISTINE 未分級母本，且母本必須在 `simResultToBitmapGraded` 之前取 | `U2/app/src/main/java/com/spectrafilm/app/GradeCache.kt` | `SOURCE_CONFIRMED` | |
| J15 | U2 註解稱首次匯出成本為 decode ~0.98 s + 引擎 ~5 s（BASE）／~13.5 s（HEAVY） | `U2/app/src/main/java/com/spectrafilm/app/RenderPayloadCache.kt` | `SOURCE_CONFIRMED` | **上游數字，非我方量測** |
| J16 | U1 的引擎在 shoot-layer 欄位變更時自行丟棄負片快取，故 reprint 不會用到過期負片 | `U1/app/src/main/cpp/spektralab_jni.cpp:733–755` | `SOURCE_CONFIRMED` | |
| J17 | U1 有 `spk_reprint` 路徑重用快取負片 | 同上 `:749` | `SOURCE_CONFIRMED` | |

---

## K. Batch Export

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| K01 | 我方一捲底片＝一個 WorkManager unique work `"devroll_<rollId>"`，`ExistingWorkPolicy.KEEP` | `SELF:.../library/BatchDevelopmentCoordinator.kt:90` | `SOURCE_CONFIRMED` | |
| K02 | 我方批次併發上限為 1，理由註解為「JNI global result slot is shared; parallel runs would overwrite each other」 | `SELF:.../library/BatchDevelopmentCoordinator.kt:32` | `SOURCE_CONFIRMED` | |
| K03 | 我方輸出目錄常數 `DEV_OUTPUT_SUBDIR = "SpektraShot/developed"` | `SELF:.../library/BatchDevelopmentCoordinator.kt:56` | `SOURCE_CONFIRMED` | |
| K04 | 我方原圖 JPEG 不被覆寫 | `SELF:.../library/BatchDevelopmentCoordinator.kt`（輸出走獨立目錄） | `SOURCE_CONFIRMED` | |
| K05 | 我方 roll 狀態為 DEVELOPED／PARTIALLY_DEVELOPED／ERROR | 同上 | `SOURCE_CONFIRMED` | |
| K06 | U1 支援批次匯入／匯出 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| K07 | U2 有 `BatchExport.kt`／`EditorBatchExport.kt`／`EditorExportHost.kt`／`EditorExportPermissions.kt` | `ls U2/app/src/main/java/com/spectrafilm/app/` | `SOURCE_CONFIRMED` | |
| K08 | U3／U4／U5 無批次匯出 | 未在三個 repo 找到對應模組 | `INFERRED` | 為「未找到」；未逐一讀完三個 repo 的全部檔案 |
| K09 | 提高我方批次併發需先讓結果槽變成 per-session | K02 + `SELF:.../jni/spektralab_jni.cpp` 的 `g_result` 為 process-global | `INFERRED` | 由兩個 `SOURCE_CONFIRMED` 事實串接推得；未實作驗證 |

---

## L. Peak Memory

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| L01 | 我方 `MemoryBudgetController` 的常數：`MIN_HEAP_HEADROOM_RATIO=0.25`、`MIN_FREE_HEAP_BYTES=32 MiB`、`ALLOCATION_SAFETY_FACTOR=0.5`、`ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES=128 MiB`、`LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES=32 MiB`、`OOM_TIGHTEN_THRESHOLD=2`、`OOM_TIGHTEN_FACTOR=0.5` | `SELF:.../render/MemoryBudgetController.kt` | `SOURCE_CONFIRMED` | |
| L02 | 我方 `canAllocateNativeBuffer(b)` 實作為 `canAllocateBitmap(b * 2)` | 同上 | `SOURCE_CONFIRMED` | |
| L03 | 我方 `computeSafeInSampleSize(w,h,maxLongEdge=2560)` | 同上 | `SOURCE_CONFIRMED` | |
| L04 | **`trim_pool` 未出現在 `spk_engine.h`** | `grep -c trim_pool SELF:.../include/spektrafilm/spk_engine.h` → `0` | `SOURCE_CONFIRMED` | 計數為 0 是直接輸出 |
| L05 | `trim_pool` 存在為 `virtual size_t trim_pool(size_t keep_bytes) = 0;` | `SELF:.../gpu/gpu.hpp:519` | `SOURCE_CONFIRMED` | |
| L06 | `trim_pool` 實作在 `vulkan_gpu.cpp:1015`，內部於 `:529` 被呼叫 | `SELF:.../gpu/vulkan_gpu.cpp:529,1015` | `SOURCE_CONFIRMED` | |
| L07 | **`trim_pool` 未接 JNI，Java 端無法呼叫** | `grep TrimPool\|trim_pool` SELF `jni/spektralab_jni.cpp` 與 `SpektraLabEngine.java` → 空 | `SOURCE_CONFIRMED` | |
| L08 | 我方 `spk_memory_report` 回報 `pool` 的 `live`／`free`／`pending` 與 `persistent.file_backed_bytes`、`pressure.warn_events`／`critical_events` | `SELF:.../pipeline/engine.cpp:460–510` | `SOURCE_CONFIRMED` | |
| L09 | U1 把 `spk_trim_pool` 接到 JNI 為 `nativeTrimPool` | `U1/app/src/main/cpp/spektralab_jni.cpp:105–118` | `SOURCE_CONFIRMED` | |
| L10 | U1 README 說明匯出後不 trim 會導致 launcher 被驅逐 | `U1/README.md` | `SOURCE_CONFIRMED` | |
| L11 | U1 `DeviceProbe.java` 的 `DISPATCH_PIXEL_CAP=16_490_040`、`HARD_PIXEL_CAP=42_000_000`、`CANARY_NEED_BYTES=HARD_PIXEL_CAP*12L`（504 MB） | `U1/app/src/main/java/app/spektralab/DeviceProbe.java:37,52,62` | `SOURCE_CONFIRMED` | |
| L12 | U2 的 `ExportCache.Budget` 為 320 MiB／4 entries／24 h | 見 J08 | `SOURCE_CONFIRMED` | |
| L13 | 我方 `renderExport` **未呼叫** `canAllocateNativeBuffer(...)`／`canAllocateBitmap(...)` 任何准入檢查 | `SELF:.../render/RenderCoordinator.kt:671–771` 全文；`grep -n 'canAllocate' RenderCoordinator.kt` → 無結果 | `SOURCE_CONFIRMED` | 讀完整個方法。**注意**：該方法**確實**經 `decodeForExport` 間接使用 `MemoryBudgetController`（`computeSafeInSampleSize` :268、`onOutOfMemoryError` :283/:287），所以「完全不查記憶體」的說法不成立；精確說法是「解碼後、開 native session 前沒有准入檢查」 |
| L14 | 我方 `renderExport` 不繼承預覽 session 的 `canReprint` 狀態（另開新 session） | 同上（`SpectralEngine.openSession(bitmap)` 為新開） | `SOURCE_CONFIRMED` | |

---

## M. Device Recovery

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| M01 | 我方 `DurableAssetStore.copyAndSync` 使用 128 KB 緩衝 + `flush()` + `fd.sync()` + SHA-256 | `SELF:.../library/DurableAssetStore.kt:191–207` | `SOURCE_CONFIRMED` | |
| M02 | 該處註解標明「R9 INT-01 (selective port from Luna PR #12)」 | 同上 | `SOURCE_CONFIRMED` | |
| M03 | 該處在長度不符時拋 `IllegalStateException("copied byte count mismatch")` | 同上 | `SOURCE_CONFIRMED` | |
| M04 | 我方每格結果寫入 `PhotoEntity.renderStatus` 後才跑下一格 | `SELF:.../library/BatchDevelopmentCoordinator.kt:34–36` | `SOURCE_CONFIRMED` | |
| M05 | 我方 process-death 後重讀 `renderStatus != "developed"` 續跑 | `SELF:.../library/BatchDevelopmentCoordinator.kt:186–192` | `SOURCE_CONFIRMED` | |
| M06 | 我方 `SessionClosePolicy` 把 close 納入交易鎖，且 `isClosed` 必須是 lambda | `SELF:.../render/SessionClosePolicy.kt` | `SOURCE_CONFIRMED` | |
| M07 | 該檔註解原話「這個類別把契約抽出來，讓 JVM 測試能直接驗證，而不必上實機」 | 同上 | `SOURCE_CONFIRMED` | |
| M08 | 我方 `app/src/androidTest/` 有 19 個檔案，含 `ProcessDeathRecoveryInstrumentedTest`、`MemoryPressureInstrumentedTest`、`NativeDeterminismProbeInstrumentedTest` | `ls SELF:app/src/androidTest/java/com/spektrashoot/app/` 計數 | `SOURCE_CONFIRMED` | |
| M09 | 我方沒有 U5 那種「一種失敗模式一個測試」的對應矩陣 | M08 的檔名清單與 U5 清單對照 | `INFERRED` | 由兩份檔名清單的差異推得；未逐一讀完 19 個測試的內容 |
| M10 | U5 `ImageSaver.kt` 的儲存階段流水線化（extract／save／thumbnail 可併行處理不同影格） | `U5/app/src/main/java/app/grapheneos/camera/capturer/ImageSaver.kt` 檔頭註解 | `SOURCE_CONFIRMED` | |
| M11 | U5 整張圖只寫一次（androidx 版會寫入後再讀回多次） | 同上 | `SOURCE_CONFIRMED` | |
| M12 | U5 以 `put(MediaStore.MediaColumns.IS_PENDING, 1)` 標記進行中 | `U5/.../ImageSaver.kt:328` | `SOURCE_CONFIRMED` | |
| M13 | U5 以 `Os.fsync(fd)` 確保落盤 | `U5/.../ImageSaver.kt:209` | `SOURCE_CONFIRMED` | |
| M14 | U5 失敗時 `deleteIncompleteImage(uri)` | `U5/.../ImageSaver.kt:213,345` | `SOURCE_CONFIRMED` | |
| M15 | U5 以 `withoutTrailingPadding(...)` 處理 EOI 尾端填充 | `U5/.../ImageSaver.kt:106,126` | `SOURCE_CONFIRMED` | |
| M16 | U5 有 9 個以上耐久性迴歸測試 | `ls U5/app/src/androidTest/java/app/grapheneos/camera/` 篩選 | `SOURCE_CONFIRMED` | 檔名見相容性文件 §1 |
| M17 | U2 以 `recoverAbandonedExportStages` 掃 `cacheDir` 根目錄的 `spektrafilm-export-*.part` | `U2/app/src/main/java/com/spectrafilm/app/ExportCache.kt` | `SOURCE_CONFIRMED` | |
| M18 | U2 的 `RenderPublicationGate` 只允許最新、最高品質的 live 請求發佈一次 | `U2/app/src/main/java/com/spectrafilm/app/RenderPublicationGate.kt` | `SOURCE_CONFIRMED` | |

---

## N. Build Dependencies

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| N01 | 我方 AGP 8.13.2、Kotlin 2.3.0 | `SELF:gradle/libs.versions.toml:2–3` | `SOURCE_CONFIRMED` | |
| N02 | 我方 compileSdk 36、minSdk 30、targetSdk 36、ndkVersion 29.0.14206865 | `SELF:app/build.gradle.kts:24–30` | `SOURCE_CONFIRMED` | |
| N03 | 我方 native 建置為 CMake C++20 | `SELF:app/src/main/cpp/CMakeLists.txt:4` | `SOURCE_CONFIRMED` | |
| N04 | 我方 vendored `libjpeg-turbo` 共 625 檔 | `find SELF:app/src/main/cpp/libjpeg-turbo -type f` 計數 | `SOURCE_CONFIRMED` | |
| N05 | 我方 `third_party/` 共 8 檔（`stb`、`volk`） | `find SELF:.../third_party -type f` 計數 | `SOURCE_CONFIRMED` | |
| N06 | 我方 CMake 由三個 TTF 產生 `spk_imprint_fonts.hpp` | `SELF:app/src/main/cpp/CMakeLists.txt` | `SOURCE_CONFIRMED` | |
| N07 | **U1 完全沒有 Gradle** | `find U1 -name '*.gradle*' -not -path './.git/*'` → 空 | `SOURCE_CONFIRMED` | |
| N08 | U1 的建置腳本為 `build-engine.sh`／`build-native.sh`／`build-libs.sh`／`build-dex.sh`／`check-libs.py` 等 | `ls U1/app/build/` | `SOURCE_CONFIRMED` | |
| N09 | U1 的 `build-libs.sh` 把 `libjpeg.so.8`→`libjpeg_8.so`、`libz.so.1`→`libz_1.so` 並改寫 `.dynstr`，因 AOSP 安裝器靜默跳過帶版本號的 `.so` | `U1/app/build/build-libs.sh` | `SOURCE_CONFIRMED` | |
| N10 | U1 的 `check-libs.py` 走訪每個 `.so` 的 `DT_NEEDED` | `U1/app/build/check-libs.py` | `SOURCE_CONFIRMED` | |
| N11 | U1 repo 內無約 30 MB 的二進位資源（光譜表／LUT／profile），需自引擎 repo 複製 | `U1/README.md` + `U1` 目錄樹無對應檔案 | `INFERRED` | 由 README 說明與目錄樹的缺席共同推得 |
| N12 | U1 的 CMake 使用 `-O3 -ffast-math -fno-finite-math-only` | `U1/app/src/main/cpp/CMakeLists.txt` | `SOURCE_CONFIRMED` | |
| N13 | U2 根 `build.gradle.kts` 以 `LockMode.STRICT` 鎖定所有 configuration | `U2/build.gradle.kts` | `SOURCE_CONFIRMED` | |
| N14 | U3 使用 AGP 9.3.1，需 Android Studio Quail 以上 | `U3/README.md` | `SOURCE_CONFIRMED` | |
| N15 | U3 有 spotless pre-push hook | `U3/README.md` | `SOURCE_CONFIRMED` | |
| N16 | U4 不需 Firebase／`google-services.json` | `U4/README.md` | `SOURCE_CONFIRMED` | |
| N17 | U5 的 `compileSdk 37`、`minSdk 29`、`targetSdk 37`、Java 17、`ndkVersion 30.0.16248370` | `U5/app/build.gradle.kts` | `SOURCE_CONFIRMED` | |
| N18 | U5 支援可選 `keystore.properties` 並啟用 `enableV4Signing = true` | 同上 | `SOURCE_CONFIRMED` | |

---

## O. License Compatibility

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| O01 | 我方 `THIRD_PARTY_NOTICES.md` 記載 SpektraLab core commit `445e314e28b9b455d2457471fadaffd28c07270b`，GPL-3.0-or-later | `SELF:THIRD_PARTY_NOTICES.md` §1 | `SOURCE_CONFIRMED` | |
| O02 | 我方記載 SpektraLab-Android commit `43ac34145996574ff5365fe0793a46ff556953b4`，GPL-3.0-or-later | 同上 §2 | `SOURCE_CONFIRMED` | |
| O03 | 我方記載 spektrafilm profiles commit `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`，CC BY-SA 4.0，列出 17 個 profile | 同上 §3 | `SOURCE_CONFIRMED` | |
| O04 | 我方記載 darktable-spektrafilm（GPL-3.0-or-later）、PhotonCamera（Apache-2.0）、libjpeg-turbo（IJG/BSD/zlib）、volk（MIT） | 同上 §4–§7 | `SOURCE_CONFIRMED` | |
| O05 | **我方已宣告含 SpektraLab 引擎的 APK 以 GPL-3.0-or-later 發佈** | 同上末節「License Notice for Distributed APK」 | `SOURCE_CONFIRMED` | 原文：「the compiled binary APK is distributed under the terms of the GNU General Public License v3.0 or later (GPL-3.0-or-later)」 |
| O06 | U2 的 `NOTICE.md` 要求在每一種傳達形式（含商店頁面）顯示兩段可點擊署名 | `U2/NOTICE.md` | `SOURCE_CONFIRMED` | |
| O07 | U2 的 `NOTICE.md` 稱移除任一段署名即失去傳達授權（GPLv3 §8） | 同上 | `SOURCE_CONFIRMED` | |
| O08 | 採用 U2 的程式碼會把兩段可點擊署名義務帶進我方 App | O06 + O07 | `INFERRED` | 由 §7(b) 條款的傳達範圍推得；未經法務確認 |
| O09 | 我方現行 `THIRD_PARTY_NOTICES.md` 是檔案式列舉，不是 App 內可點擊 UI | `SELF:THIRD_PARTY_NOTICES.md` 全文 | `SOURCE_CONFIRMED` | |
| O10 | GPL-3.0（U1）與我方 GPL-3.0-or-later 發佈相容 | O05 + A04 | `INFERRED` | 標準授權相容推論，未經法務確認 |
| O11 | Apache-2.0（U3）與 GPLv3 相容 | 業界通行結論 | `INFERRED` | 未在本 repo 找到明文記載 |
| O12 | MIT（U5）與我方相容 | 同上 | `INFERRED` | 同上 |
| O13 | U4 實務上按 Apache-2.0 處理（逐檔標頭） | A19 + A20 | `INFERRED` | 無根 LICENSE，只能由逐檔標頭推得 |
| O14 | 本文件與另兩份文件不含任何上游程式碼片段 | 三份文件全文 | `SOURCE_CONFIRMED` | 所有引用皆為行為描述 + 路徑 + 行號 |

---

## P. 決策文件專屬宣稱

| # | 宣稱 | 來源 | 等級 | 備註 |
| --- | --- | --- | --- | --- |
| P01 | 我方 `striped` 預設為 `false` | `SELF:.../core/params.hpp:481` | `SOURCE_CONFIRMED` | |
| P02 | 我方 `striped` 的 schema 行為 `{"striped","settings.striped",B,PRINT,false,0,0,true}` | `SELF:.../core/params.cpp:98` | `SOURCE_CONFIRMED` | |
| P03 | **我方 app 從未設定 `striped`** | `grep striped` 於 `SELF:app/src/main/java/`、`app/src/test`、`assets/`、`res/` → 空；`FilmRecipe.toSpektraLabParamsJson()` 不產生 `settings.*` 鍵 | `SOURCE_CONFIRMED` | 兩項獨立證據 |
| P04 | `medium_probe_params` 強制 `p.settings.striped = false` | `SELF:.../pipeline/engine.cpp:2614` | `SOURCE_CONFIRMED` | |
| P05 | `choose_strip_height` 在 `requested_rows == 0` 時回傳 `plane_h`（即一條 = 整框） | `SELF:.../pipeline/pipeline.cpp:2479` | `SOURCE_CONFIRMED` | |
| P06 | 因此即使打開 `striped`，預設仍只有一條 = 整框 | P05 + P02（`strip_rows` 預設 0） | `INFERRED` | 由兩個 `SOURCE_CONFIRMED` 事實串接推得 |
| P07 | `pipeline/overscan.cpp:550` 錯誤訊息稱 overscan 不支援 striped executor | `SELF:.../pipeline/overscan.cpp:550` | `SOURCE_CONFIRMED` | |
| P08 | `nativeExportJpeg` 的註解稱「the session is opened with `striped` already on」，該敘述**與程式碼不符** | `SELF:.../jni/spektralab_jni.cpp:1327` 對照 P01／P03／P04 | `SOURCE_CONFIRMED` | 註解與三項獨立事實矛盾；判定為過期註解 |
| P09 | `nativeExportJpeg` 對 `stripRows` 參數做 `(void)stripRows;`（忽略） | `SELF:.../jni/spektralab_jni.cpp:1328` | `SOURCE_CONFIRMED` | |
| P10 | JPEG 匯出已逐 scanline 寫入 | 見 E03 | `SOURCE_CONFIRMED` | |
| P11 | `nativeCopyArgbRange` 每次呼叫配置兩個 vector | `SELF:.../jni/spektralab_jni.cpp` `nativeCopyArgbRange` 內 `px_copy` 與 `tmp` | `SOURCE_CONFIRMED` | |
| P12 | `SpectralSession` 以 `chunkRows = 256.coerceAtMost(h)` 分塊拷貝 | `SELF:.../render/SpectralSession.kt` `copyCurrentResultToBitmap` | `SOURCE_CONFIRMED` | |
| P13 | 一張 4000 px 寬的圖每個 chunk 約 12 MB | 4000 × 256 × 4 bytes ≈ 4.1 MB（`px_copy` 為 uint16 ×4 通道 ≈ 8.2 MB，`tmp` 為 jint ≈ 4.1 MB，合計約 12.3 MB） | `INFERRED` | 算術推導，非量測；本文件不以此作效能宣稱 |
| P14 | 我方 `renderExport` 在 `exportJpeg` 成功後未呼叫任何池歸還 | `SELF:.../render/RenderCoordinator.kt:671–720` 全文 | `SOURCE_CONFIRMED` | 與 L07 一致 |
| P15 | 兩個候選（C1、C2）均未實作 | 本分支 `app/` 未被修改 | `SOURCE_CONFIRMED` | `git status` 可驗 |

---

## Q. 全部 `UNVERIFIED` 項目（匯總）

| # | 項目 | 理由 |
| --- | --- | --- |
| Q01 | U1 是否真的沒有引擎／session 註冊表（C11） | 僅關鍵字 grep，未逐行讀完 `spektralab_jni.cpp` |
| Q02 | U2 的 JNI 生命週期實作（C12） | 未讀其 JNI 層 |
| Q03 | U2 是否支援 DNG 匯出（F13） | 只確認 libraw 封裝存在 |
| Q04 | U1 的相機層使用情形（G09） | 未讀 |
| Q05 | U2 的相機層使用情形（G10） | 未讀 |
| Q06 | U1 引擎的 shader／pipeline／spectral 表實作 | 引擎不在 U1 repo 內，位於兄弟 checkout，本輪未取得 |
| Q07 | 五個上游的實機行為 | 未執行任何上游 App |
| Q08 | 五個上游的效能 | 未執行任何 benchmark |
| Q09 | 我方在 Android 上 16-bit TIFF 匯出失敗的實測 | E05 為靜態推論，未在 Android 上實跑 |
| Q10 | 我方 Vulkan banded 輸出與整框 dispatch bit-identical（D10） | 僅讀到 `gpu.hpp` 的註解宣稱，未驗證 |
| Q11 | 我方 `app/src/test` 的 75 個測試目前是否全綠 | 本輪未執行 `./gradlew` |
| Q12 | 我方 19 個 instrumented test 目前是否全綠 | 本輪未執行，且需要模擬器或實機 |
| Q13 | U3／U4／U5 是否在未被讀到的檔案中有批次匯出能力（K08） | 為「未找到」，非「已證明不存在」 |

---

## R. 誠實聲明

1. **本文件不含任何效能百分比、benchmark 或「X% 更快」的宣稱。** 表中出現的毫秒／MiB 數字（D17、D18、J02、J15、P13）全部是**上游 repo 自己文件或註解中的數字**，或**算術推導**，並在備註欄逐一標明；它們不是本專案的量測。
2. **未執行任何建置或測試。** `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` 未執行；`app/` 未被修改。因此本文件中所有關於我方程式碼行為的敘述都是**讀碼結論**，不是執行結論。
3. **未複製任何上游程式碼**，含 GPL-3.0 的 U1／U2。所有引用皆為行為描述 + 檔案路徑 + 行號。
4. **未使用 GitHub REST API**（`api.github.com` 回 HTTP 403 rate-limit）。所有 repo 層級事實來自 `git ls-remote`／`git clone` 後的本機檔案。
5. 表中 `UNVERIFIED` 共 **5** 條（C11、C12、F13、G09、G10）；加上 §Q 另外列出的 8 項整體層級未查證範圍（Q06–Q13 中的引擎實作、實機行為、效能、未執行的測試等），合計 **13** 項。這是預期且可接受的結果，不得在後續文件中被當成事實引用。
