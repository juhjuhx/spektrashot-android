# ADR-001：片邊／日期／邊框不進 Vulkan 光譜核心

- 狀態：Accepted
- 日期：2026-11-03
- 相關：R8.3、`finish/OutputComposition.kt`、`model/FilmRecipe.kt`

## 脈絡

R8.3 要做 Film Edge（片邊文字）、Date Imprint（日期打印）、
Border Style（邊框），以及 35mm / Half Frame / 中片幅的裁切比例。

最直覺的做法是把這些全部丟進 SpektraLab 的 Vulkan 光譜核心，
讓它在輸出前一次畫完。這樣只需要一次 GPU pass，也不需要在
Kotlin 側再做一次 bitmap 複製。

## 決定

**光譜核心只負責攝影意義上的成像**：底片光譜響應、顯影、grain、
halation、DIR couplers、印相濾色、preflash。
片邊、日期、邊框、Frame 號屬於 **Output Composition**，
由 `finish/OutputComposition.kt` 在 Native 輸出之後、以純 Canvas 合成。

## 理由

1. **它們不是光學現象。**
   片邊是掃描／放相階段的黑框與印字，日期是相機在底片上打的 LED，
   邊框是排版。把它們放進光譜模型，等於讓物理模型描述不存在的物理。

2. **會讓 reprint 快取失效。**
   `RenderCoordinator` 用 `filmFingerprint()` 判斷能不能走 `spk_reprint()`
   （重用負片、只重跑印相）。若邊框參數進入 `spk_set_params`，
   每改一次邊框就會被判定為「底片側改變」→ 觸發完整光譜重算。
   使用者拖一次「邊框寬度」滑桿就要重算 20 秒，是明顯的體驗災難。

3. **會污染 halo 與 grain 的計算域。**
   SpektraLab 的顆粒與光暈是在影像域上捲積的。若邊框已經畫在影像上，
   顆粒會長在邊框上、光暈會從邊框邊緣散射，產生不該存在的偽影。

4. **合成成本可忽略。**
   Output Composition 是一次 Canvas draw（畫框 + 貼圖 + 畫字），
   在 UI 執行緒的控制下對一張已渲染好的 bitmap 完成，毫秒級。
   相比之下，重跑一次 full-tier 光譜渲染是秒級。

## 後果

- `FilmRecipe` 增加 `filmEdge` / `dateImprint` / `dateFormat` /
  `borderStyle` / `borderWidthPx` / `frameNumberOverlay` 六個欄位，
  schema 升到 v3。這些欄位**不**進 `toSpektraLabParamsJson()`，
  但**要**進 `filmFingerprint()` 以外的持久化 JSON。

- `OutputComposition.compose()` 在無需修飾時**回傳同一個 Bitmap 物件**。
  呼叫端必須做身分比較（`if (out !== source) source.recycle()`）才能回收，
  否則會把要用的圖回收掉。

- 匯出流程變成：Native 渲染 → `OutputComposition.compose()` → JPEG 編碼。
  多一次記憶體配置，換來的是滑桿即時反應。

## 被否決的替代方案

| 方案 | 為何否決 |
| --- | --- |
| 在 Vulkan 核心畫邊框 | 見上，會觸發全光譜重算並污染顆粒／光暈 |
| 在 JPEG 編碼前用 RenderScript 合成 | RenderScript 已棄用 |
| 邊框與日期做成獨立的預覽濾鏡（不寫入成片） | 使用者要的是「成片就有片邊」，不是螢幕特效 |
