# ADR-007：R10 — 不全面移植 Native Engine 到 Rust，C ABI 保持不變

- 狀態：Accepted（有條件；附重新評估的觸發條件）
- 日期：2026-11-26
- 相關：R10、`cpp/spektralab/`、ADR-003、ADR-004、`docs/R9_30_PERF_OPT_IN.md`、Issue #24

## 脈絡

R10 要求「只針對具有實際證據的效能或維護瓶頸規劃局部移植，
禁止全面重寫目前穩定的 Native Engine」。目前的事實基礎：

1. **C ABI 已經存在而且穩定。** `include/spektrafilm/spk_engine.h`
   是一份手寫的 C ABI（33 個 entry point：`spk_engine_create` /
   `spk_open` / `spk_render` / `spk_reprint` / `spk_export_*` /
   `spk_trim_pool` …），三個語言（Swift、C++ 測試、`ctypes` oracle）
   都透過它驅動同一份 shipping engine。標頭明確規定三條不變式：
   **nothing throws**、**ownership never crosses**、**parameters are JSON**。
   它刻意ABI-stable，不是過渡產物。
2. **Native Engine 是 C++20 + Vulkan Compute，已交付且有效。** 核心約 7,500 行
   （`core/*.cpp`、`gpu/vulkan_gpu.cpp` 1,479 行、
   `jni/spektralab_jni.cpp` 1,985 行），通過 R7/R8/R9 的 JVM、native、
   instrumentation 測試與 APK gate。
3. **目前有證據的瓶頸都不是語言問題。** Issue #24 的真實瓶頸是
   SPECTRAL Darkroom OOM（`ByteBuffer.allocateDirect(w*h*3*4)` =
   12 B/px）、50 MP 解碼（200 MB ARGB bitmap）、JNI 全域 result slot、
   Vulkan storage buffer 上限。R9-30 已用「opt-in trace + bounded ring +
   bounded thumbnail cache」處理可觀測性與快取成長，**沒有任何實測數據
   指向 C++ 語言本身或 ABI 開銷**。`docs/R9_30_PERF_OPT_IN.md` 明確寫
   「no before/after speed or memory % is claimed」。

## 決定

**本輪不改寫、不移植、不改 C ABI。** 具體而言：

- SpektraLab 核心與 JNI bridge 繼續由 C++20 維護；不引入 Rust toolchain、
  cargo 依賴或 Rust/C++ 混合 ABI。
- `spk_engine.h` 的 33 個 entry point、錯誤碼、所有權規則與 JSON 參數協定
  全部維持現狀。
- R10 的輸出是**這份評估與再評估觸發條件**，不是程式碼變更。

## 理由

1. **沒有「哪裡慢」的實測，就不能決定「用什麼語言重寫」。**
   既有的 defect 都是記憶體預算與並行 ownership 問題
   （見 ADR-004、ADR-006）；把它們搬到 Rust 不會消除 12 B/px 的配置、
   不會放寬 `maxStorageBufferRange`、也不會讓全域 result slot 消失。
   `AGENTS.md` §2.2 明確禁止未量測的效能宣稱。
2. **ABI 變更不可逆且成本集中在邊界。** 手寫 C ABI 的價值正是「Swift /
   C++ / ctypes 三方共用 shipping engine」。改成 Rust 不是換一個 Function
   signature，而是要重新證明三條不變式（no-throw、ownership、JSON schema）
   在新語言下仍成立，並重跑 numba parity oracle。這是在沒有瓶頸證據時
   憑猜測重寫已驗證元件，違反 `AGENTS.md` §2.3。
3. **序列化本身是有效的解。** 單執行緒 `renderExecutor` 不只避開全域
   result slot 覆蓋，也讓 Vulkan command buffer 與記憶體競態消失
   （ADR-004）。Rust 的型別安全不會改善一個刻意單執行緒的路徑。

## 有條件的再評估觸發條件（falsifier）

只有同時滿足以下兩項，才重新開啟 R10 並考慮**局部**移植（不是全面重寫）：

1. **有可重現的實證**：Perfetto / ART / native allocation trace
   指出某個 hotspot 明確落在 C++ 核心的 CPU 邏輯（不是 GPU、不是解碼、
   不是配置預算），並附機型、解析度、冷/熱、tier 與前後對照。
2. **候選範圍局限在單一模組**，且可透過現有 C ABI 隔離（例如某一純計算
   kernel），並能證明替換後 ADR-003/004 的所有權與失效判定不變。

在此之前，R10 的狀態是 **WATCH_LISTED / NEEDS_DEVICE_EVIDENCE**，
不是「已評估完成所以可以重寫」。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 全面移植 C++20 → Rust | 無實證瓶頸；不可逆；違反 AGENTS §2.3 |
| 為了 Rust 先改 C ABI | ABI 是三方共用邊界，改動成本集中在現在最穩定的地方 |
| 用 Rust 解決 OOM | OOM 根因是像素預算與 GPU buffer 限制（ADR-006），不是語言 |
| 把 JNI 全域 slot 換成 Rust-safe handle | 見 ADR-004：並行需求尚未出現，且序列化已有效 |

## 後果

- Native Engine 的語言所有權維持 C++20；C ABI 維持穩定（baseline 不變，
  `docs/ARCHITECTURE.md` §1 的分層圖仍為權威）。
- 本地程式碼不變；本 ADR 是 R10 的交付物。
- Issue #24 的效能驗收仍為 `DEVICE_PENDING`；取得實機 trace 後
  以本 ADR 的觸發條件重新評估，而不是直接開始移植。
