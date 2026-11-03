# Roadmap — SpektraShot Android

## R7 Functional Alpha (current)

- [x] R7.1 FilmRecipe ↔ Native parameter mapping（獨立 Film Exposure / Push-Pull、
      Film Format、Grain、Halation、DIR、M/Y、Preflash）
- [x] R7.2 Spectral Print Darkroom：PaperCatalogue 全項目可載入、Print 參數、
      正負片流程提示（Direct Scan）
- [x] R7.3 Native Session 重用、`spk_reprint` JNI、Reprint 不重跑 Full Render
- [x] R7.4 FILM / PRINT / DETAIL 三頁控制、Before/After、Render route 顯示、
      Reset / Film Defaults / Save Recipe
- [x] R7.5 Recipe persistence（schemaVersion 2）、DeviceCapabilityProfile /
      RenderBackendPolicy、SPECTRAL_FULL 4:4:4 JPEG + ICC/EXIF + MediaStore
- [ ] R7 APK 實機 smoke test（DEVICE_PENDING）

## R8 (planned)

1. Film Roll / Contact Sheet（多張底片一捲、縮圖接觸印相）
2. Half Frame / Medium Format 完整輸出流程（資料層已可選）
3. Film Edge / Date Imprint（片邊文字、日期打印）
4. 進階 Native Darkroom Effects（局部遮罩、dodge/burn）
5. RAW / DNG（Camera2 RAW 擷取 + DNG 包裝）
6. 原創 Camera Skins（CameraSkin 介面已存在，需實作更多主題）

## 已知技術債

- `grainScale` 無 Native 對應，暫不提供 UI。
- Native result 仍為全域槽；目前靠單一 render worker 序列化交易。
  長期可改為 Session-scoped result handle。
- Adaptive layout：可再補 tablet 並排與字體縮放極端值。
