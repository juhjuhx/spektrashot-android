# ADR-004：暫不改 JNI 全域 Result Slot 的 ABI

- 狀態：Accepted（延後）
- 日期：2026-11-03
- 相關：R8-F10、`cpp/spektralab/jni/spektralab_jni.cpp`、`render/RenderCoordinator.kt`

## 脈絡

SpektraLab 的 JNI 介面目前把渲染結果放在**引擎內部的全域槽位**：
`spk_render()` 完成後，結果以一個 process-wide 的 handle 被
`spk_get_result_*()` 系列取用。這代表：

> 同一時間只能有一個「尚未取走的渲染結果」。

R7 靠 `RenderCoordinator` 的單一 `renderExecutor`（單執行緒）
把所有 Native 交易序列化，所以實務上不會撞。
但 R8.2 Contact Sheet、R8.6 批次沖印如果哪天要平行渲染多張照片，
就會互相覆蓋。

## 決定

**本輪不改 ABI。** 明確認知這是個約束，並把它寫進文件與程式註解，
而不是假裝不存在。

## 理由

1. **目前沒有並行需求。**
   Contact Sheet 刻意設計成「用快取的縮圖排版」，不重跑光譜渲染
   （見 R8.2 的設計）。真正的批次重渲染還沒被要求。

2. **ABI 變更是不可逆的。**
   改成 session-scoped result handle 需要動：
   - `spk_render` 的回傳語意
   - 所有 `spk_get_result_*` 的簽章
   - C++ 引擎內部的結果生命週期
   - Kotlin 側 `SpectralSession` 的所有取用點
   - 舊 APK 與新 so 的相容假設

   在還沒有實際的並行需求去驗證新設計時做這件事，
   等於是**憑猜測重寫一個已驗證可用的元件**。違反 `AGENTS.md` §2.3。

3. **序列化本身是有效的解。**
   單執行緒 renderExecutor 不只避開了結果覆蓋，還讓
   Vulkan command buffer 與記憶體配置的競態一併消失。
   這個設計是 R7 刻意的，不是疏忽。

## 約束（必須遵守）

1. **所有 Native 渲染必須經過 `RenderCoordinator`。**
   Film Roll、Contact Sheet、UI 層**不得**直接呼叫 JNI。

2. **`RenderCoordinator` 的 `renderExecutor` 必須保持單執行緒。**
   任何把它換成 `newFixedThreadPool(n>1)` 的改動都會立即引入
   結果覆蓋風險，且不會有編譯錯誤。

3. **若未來真的要平行**，做法是在 `SpectralSession` 內建立
   每 session 的 result 緩衝，並以 session 級互斥鎖保護取用，
   **不是**在全域加鎖（那只是把序列化換個地方做，沒有收益）。

## 後果

- `docs/R8_TODO.md` 的 T-6.5 標為「UNRESOLVED（刻意）」。
- 程式碼中在 `renderExecutor` 的宣告處加註解說明它是正確性需求，
  不只是效能選擇。
- 若有人提出「反正多核心比較快」，答案是：先量測，且必須在不破壞
  結果正確性的前提下。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 立刻改成 session-scoped result | 沒有並行需求去驗證，風險大於收益 |
| 全域 mutex 保護結果槽 | 只把序列化搬個位置，沒有解決能力上限 |
| 每張照片開一個 native session 各自取結果 | 引擎目前不支援多 session 並存結果，需先改 C++ 核心 |
