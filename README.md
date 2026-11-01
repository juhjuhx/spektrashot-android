# SpektraShot Android One-Shot MVP

完全離線運行的 Android 底片模擬相機。

## 專案狀態
- 平台：Android (minSdk 30, targetSdk 36)
- UI：Jetpack Compose
- 相機：Camera2 API
- 渲染：OpenGL ES 3.0 (LUT / 底片效果)
- 建置：Gradle + AGP 8.13.2 + Kotlin 2.3.0

## 功能
1. 啟動後直接顯示相機取景畫面
2. 基本拍照、前後鏡頭切換
3. 拍攝前選擇底片風格（6 種以上預設）
4. 取景預覽即時反映所選風格
5. 快門後顯示成片，允許更換底片效果
6. 一鍵儲存到系統相簿 (MediaStore)
7. 保留未修改原始照片
8. 從手機相簿匯入照片再套用效果
9. 無登入、無雲端、無遠端推論、無付費 API

## 授權
- 原始碼：Apache-2.0 (參考 PhotonCamera)
- 底片/LUT 資產：需確認各自授權

## 建置
```
./gradlew assembleDefaultDebug
```
