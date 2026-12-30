# R6 效能基線（P01）

狀態：**DEVICE_PENDING** — 目前沒有實機，X200 Pro／MIAD01 與任何真機的
24 fps、150 ms 首帧、p50／p95、FPS 都**未量測**。本文件與其背後的程式只建立
「可被驗證的量測契約與分階段追蹤」；所有數字若存在，只可能是合成測試資料，
**不得**被引用為裝置效能或「提升 %」的宣稱。

## 契約（`checks/perf-contract.json`，schema `spektrashot.r6-benchmark/v1`）

| 項目 | 值 |
| --- | --- |
| schema | `spektrashot.r6-benchmark/v1` |
| targets.previewFPS | 24（未量測） |
| targets.firstPreviewMs | 150（未量測） |
| targets.exportP95RelativeImprovementGoal | 0.2（P02／M03 目標，非宣稱） |
| notMeasured | `X200 Pro`, `MIAD01` |
| warmup | 5 |
| iterations | 20 |

基線欄位（`RenderBenchmarkFixture.BASELINE_FIELDS`）：
`sourceSha`, `sourceDigest`, `actualCameraID`, `pixelMode`, `width`, `height`,
`profileDigest`, `recipeDigest`, `tier`, `format`, `actualEngine`, `coldWarm`, `thermal`。

12 個量測階段（`MEASURE_STAGES`，順序固定）：
`queue_wait`, `capture_to_durable`, `preview_first_frame`, `decode`,
`spectral_setup`, `negative_or_reprint`, `readback`, `postprint_tone`,
`composition`, `encode`, `media_publish`, `total`。

報表必備指標（`METRICS`）：
`p50`, `p95`, `sampleCount`, `peakPSS`, `RSS`, `VMHWM`, `thermal`, `fallbackReason`。

## 分階段追蹤：實際可量測邊界

`RenderCoordinator` 會在 `PerfLog.enabled`（opt-in）時，對每個 operation 建立
不可變的 `OperationContext`：`op=`（operationId）、`src=`（source key 的
SHA-256 前 6 bytes）、`recipe=`、`profile=`（digest）、`engine=`、`tier=`、
`res=`、`thermal=`、`cache=`、`coldWarm=`。每個 stage sample 寫成
`<ms>ms <tokens> state=<MEASURED|CANCELLED|FAILED|MISSING> [note=...]`。
**只含 digest／opaque id，不含檔名或照片路徑**；note 一律清洗成
`[A-Za-z0-9_.:-]`。

| stage | 來源 | 說明 |
| --- | --- | --- |
| `queue_wait` | Kotlin（preview＋export） | submit → 背景 executor 開始執行的等待 |
| `decode` | Kotlin（preview DNG／一般解碼、export 解碼） | 包住 `decodePreview`／`decodeForExport`／DNG 轉換 |
| `spectral_setup` | Kotlin（preview＋export） | 包住 session 開啟＋`applyRecipe` |
| `negative_or_reprint` | Kotlin（preview） | 包住 `renderLive`／`reprint` |
| `encode` | Kotlin（export） | 包住 SPECTRAL `exportJpeg` 與 FAST fallback 的調色＋JPEG 壓縮 |
| `total` | Kotlin（preview＋export） | 沿用既有 `bench_total`，附加 op/src/recipe/profile/res/thermal/cache/coldWarm/state |
| `capture_to_durable` | 既有 ViewModel `shutter_admit`／`shutter_durable` marks | 不在本切片寫入白名單內；報表以 **MISSING** 表示，不捏造 |
| `preview_first_frame` | native／Surface 回呼邊界 | 無法在 Kotlin 邊界切出；**MISSING** |
| `readback` | native 內部 | 與 `exportJpeg` 不可分；**MISSING** |
| `postprint_tone` | native 內部 | 不可分；**MISSING** |
| `composition` | native 內部 | 不可分；**MISSING** |
| `media_publish` | MediaStore／發佈端 | 不在 RenderCoordinator 邊界；**MISSING** |

被取消（`requestId` 已被取代）、失敗（解碼失敗／原始檔准入拒絕／FAST 失敗）
與缺樣本分開計數；只有 `MEASURED` 且有 duration 的樣本進入 p50／p95。
空集合、全取消、全失敗都標 `valid=false` + `MISSING_SAMPLES`，不會得到 0 ms。
負值 duration 標 `NEGATIVE_DURATION`。

## 記憶體：分開量測，不猜 GPU

`DeviceMemoryProbe.snapshot()` 讀 Java heap（`Runtime`）、native heap
（`Debug.getNativeHeapAllocatedSize/Size`）、`/proc/self/status` 的
VmRSS／VmHWM、`Debug.MemoryInfo` 的 totalPss／nativePss／dalvikPss、以及
`PowerManager.currentThermalStatus`。`PerfLog.benchmarkReport()` 以
`DeviceMemoryProbe.peak()` 對本次 trace 內所有快照取逐欄最大值，欄位保持分開
（不合成單一「記憶體」數字）。GPU 記憶體沒有可靠公開 API → 固定
`UNAVAILABLE_PUBLIC_API`。

## 本切片驗證（合成測試，非裝置量測）

- `RenderBenchmarkFixtureTest`：fixture id、百分位演算法（p50／p95 只來自傳入樣本）、
  空樣本／負值／無效 iterations 標 invalid、記憶體語義、結構不變量。
- `R6PerfTraceContractTest`：契約常數與 12 個 stage 名稱順序；operation context
  token round-trip；`state` 區分 MEASURED／CANCELLED／FAILED／MISSING；note 清洗
  不洩漏路徑；只以 MEASURED 計算；全取消／全失敗／空集合 → `MISSING_SAMPLES`；
  負值 → `NEGATIVE_DURATION`；報表帶 schema、metrics、12 個 stages；GPU 永遠
  `UNAVAILABLE_PUBLIC_API`；`RenderCoordinator` 不得捏造不可分的 stage。

## 真機量測待辦（DEVICE_PENDING）

在固定實機（X200 Pro／MIAD01 尚未量）上，以相同來源、相同 recipe、相同品質、
相同解析度（12 MP 與 50 MP，各自記錄實際 n）各跑冷啟動與暖啟動，暖機 5 次、
量測 20 次，輸出 p50／p95 與實際 FPS；`PerfLog.setBenchmarkFixture(baselineFixture(...))`
先宣告 fixture 再量。24 fps／150 ms 的 FAST 目標在沒有實機前一律標「未量測」。
儀器測試 `D1PerformanceBenchmarkInstrumentedTest` 在本環境僅編譯
（`compileDebugAndroidTestKotlin` 通過），真機執行為 `NOT_EXECUTED / DEVICE_PENDING`。

## P02 靜態多餘工作量假設（未量測，待 P02 用同一契約驗證）

**假設名稱：`fast_fallback_duplicate_decode`。** 在 `renderExport()`，當
SPECTRAL 路徑已解碼來源（`decodedExport` bitmap 或 `RawLinearInput`）但原生
session／`exportJpeg` 失敗或准入拒絕而落到 FAST fallback 時，fallback 會再次
呼叫 `decodeForExport(sourceFile)`（非 DNG）或重建／重讀 raw，再以
`GlesFilmRenderer.applyFilm()` 重新調色、再壓一次 JPEG。這代表同一張照片在同
一次匯出內做了**兩次全解析度解碼＋評級**。P02 應先以同一 fixture 量測
`decode`／`encode`／`total` 的 stage 樣本是否顯示此重複，再考慮在 SPECTRAL
嘗試與 FAST fallback 之間重用已解碼 bitmap／raw（或避免在無望時先解碼），
而不是在沒有量測前宣稱某個百分比提升。
