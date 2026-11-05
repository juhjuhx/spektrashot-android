# R9 交接紀錄

## 最新驗證檢查點

- 專案：SpektraShot Android，私有 GitHub juhjuhx/spektrashot-android。
- 基線 main：31b6c2b3d9e89ae7d0420dfba5f431768639f744；基線 CI #41874808913 SUCCESS。
- 工作分支：feat/r9-1-camera-roll-durable-darkroom；PR [#12](https://github.com/juhjuhx/spektrashot-android/pull/12) 為 draft。
- 最新 CI 驗證 SHA：3e4ef9a1046a21776d294750937c5a44af0b3514。
- CI [#41979068583](https://github.com/juhjuhx/spektrashot-android/actions/runs/41979068583) SUCCESS：JVM Tests、Android instrumentation 編譯、Lint、Native CMake、Assemble Debug APK、APK SHA-256、artifact upload。
- 中間 debug APK SHA-256：8b78298b4fadb8f0534368fbb28fd41a51808749057247bb7ea669af637b8ae0。artifact ID 13393282261，名稱 spektrashot-debug-apk，ZIP 31,041,916 bytes，digest a232323acca5ac1280befcb6eea0371f23ae0ba2bc59553bca5dd8ad91b2863e。不是 R9.1 Alpha；workflow 尚未輸出未壓縮 APK 大小。
- Instrumentation 測試只完成編譯；沒有 emulator 或 vivo X200 Pro／MOONDROP MIAD01，均為 DEVICE_PENDING。
- 本工作環境沒有本機 SpektraShot checkout；透過 GitHub Connector 更新 PR。不可宣稱本機 Gradle/LSP/dirty-worktree 已核驗。

## 已完成的可操作程式切片

- Camera 頁可切換 Single Shot／Film Roll；建立 135/36 或 120/6×6/12 卷後進入拍攝；單張拍攝不寫入選取卷；重啟可還原可續拍卷。
- JPEG/DNG 快門輸出寫到 App 持久原圖位置；DurableAssetStore 驗證完整資料後才允許 Room 提交 Frame。失敗時保留可救回來源，不引用 cache 檔。
- Roll Detail 格子依 Photo ID 回讀原圖與 Recipe Snapshot，開啟既有 Darkroom；成片與配方回寫同一格，原圖不變。
- Roll Detail 可將原始 JPEG/DNG 備份到 MediaStore，完整寫入後才發布相簿項目。
- CameraX AF 結果與 AF lock、ZoomState 連續 zoom／pinch、依實際 EV 範圍／步進的 EV 控制已接線。
- CameraX UseCaseGroup/ViewPort 對齊預覽與 JPEG crop；底片物理格式與 paper ratio／Fit-Fill 獨立持久化。裝置上的預覽與輸出幾何仍待驗收。
- Diagnostics JSON 現含 256 筆本機 operation ring；事件只含固定名稱、結果碼與 timestamp，不含照片、路徑或任意使用者輸入。現有複製／匯出按鈕可匯出該欄位。

## 尚未完成

- Diagnostics APP_BUILD_SHA 欄位、實際 Camera2 CaptureResult/EXIF 曝光 metadata，以及公開能力 gate 的 AE lock／手動 ISO／快門／對焦距離。
- 確認 Contact Sheet 取用真實照片資產；實際 135/36 三格流程（重啟、續拍、收卷、沖印、暗房、匯出）。
- vivo X200 Pro 與 MOONDROP MIAD01 的相機／鏡頭／RAW 分別驗收；維持 DEVICE_PENDING。
- R9.2 Post-Print tone recipe/editor/full-size export 與固定影像效能基準尚未開始；R9.3 高解析 RAW／計算攝影尚未開始。
- 因此不能宣稱 R9.1 Alpha 或 R9 全任務完成。PR 仍為 draft。

## 下一個精確動作

在 app/build.gradle.kts 增加只接受 hex 的 APP_BUILD_SHA BuildConfig 欄位（CI 用 GITHUB_SHA；本機無值時為 unknown），加入 DeviceDiagnostics；再檢查 Contact Sheet 的 photo asset 來源並補 focused check。

## 恢復規則

原 R9 Fast checkpoint 保存在 .agent-state/R9_RUN_STATE.json 的 previousR9FastCheckpoint；不要移除或覆寫該巢狀物件。
