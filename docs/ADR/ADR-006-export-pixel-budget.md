# ADR-006：匯出以像素預算而非固定解析度

- 狀態：Accepted
- 日期：2026-11-03
- 相關：R8-F06、`render/RenderCoordinator.kt`、`diagnostics/DeviceCapabilityProfile.kt`

## 脈絡

R7 的 `RenderCoordinator.renderExport()` 直接
`BitmapFactory.decodeFile(sourceFile.absolutePath)` 解出原圖，
再交給 Native 做 full-tier 渲染。

問題：現代手機的來源圖可能是 50 MP（8000×6250）。
一張 ARGB_8888 的 50 MP bitmap 就是 **200 MB**。
在 Native 側還要複製一份給 Vulkan storage buffer，
瞬間 400 MB。中低階機直接 `OutOfMemoryError`。

`RenderBackendPolicy` 其實已經有 `exportMaxPixels`
（低記憶體 12 MP、≤4 GB RAM 24 MP、其餘不限），但**從來沒有被使用**。

## 決定

匯出前先以 `inJustDecodeBounds` 取得原始尺寸，算出預算，
必要時倍增 `inSampleSize` 再解碼：

```kotlin
private fun decodeForExport(file: File): Bitmap? {
    // 1. inJustDecodeBounds 取得原始 w/h
    // 2. budget = min(policy().exportMaxPixels ?: MAX, ABSOLUTE_EXPORT_MAX_PIXELS)
    // 3. Vulkan 可用時再以 64 MP 與 policy.fitsStorageBuffer(w,h) 收緊
    // 4. 迴圈倍增 inSampleSize 直到 w*h <= budget
    // 5. 以最終 inSampleSize 解碼，RGB_565 於必要時使用
}
```

**SPECTRAL 與 FAST 兩條路徑共用同一個 `decodeForExport()`。**
這是關鍵：如果只有 SPECTRAL 受限，使用者在 SPECTRAL 失敗後
回退到 FAST 反而會 OOM，那就是「越修越糟」。

## 理由

1. **固定解析度假設不了裝置。** 使用者可能拿 12 MP 的舊機，
   也可能拿 200 MP 的旗艦。以像素數（或位元組數）為預算，
   讓同一份程式碼在兩個極端都安全。

2. **寧可縮圖也不要崩潰。** 匯出一張 24 MP 的成片，
   遠勝於匯出時閃退。品質降級是可見且可接受的；
   OOM 是不可恢復的。

3. **儲存緩衝區限制是硬限制。** `fitsStorageBuffer(w,h)` 對應
   Vulkan `maxStorageBufferRange`。超過就是 Vulkan 直接拒絕，
   不是「慢一點」。所以這個檢查必須在解碼**之前**，
   否則已經浪費了 200 MB 才發現畫不出來。

## 後果

- `exportMaxPixels = 0` 的語意是「不限」，
  但仍受 `ABSOLUTE_EXPORT_MAX_PIXELS = 200_000_000` 與
  Vulkan 的 64 MP 掃描上限約束。這是防止誤判的保險，
  刻意不去信任單一策略來源。
- 新增 `exportBudgetDescription()` 方便在診斷畫面顯示
  「這台裝置的匯出上限是多少」，避免使用者疑惑「為什麼我的照片解析度變小」。
- 這個預算**不影響預覽**。預覽走另一條路：
  `policy.previewMaxLongEdge`（1280 / 1536 / 2048 / 2560 依 RAM）。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 固定上限 24 MP | 低記憶體裝置仍會 OOM；高階裝置白白浪費能力 |
| 先解碼再看大小 | 已經配置了記憶體，OOM 來不及救 |
| 用 tiling 分塊渲染 | Native 目前沒有 tiling 介面；需改引擎，屬 R9 |
| 直接捕獲 OOM 後重試小尺寸 | OOM 後 heap 狀態不穩定，重試成功率低 |
