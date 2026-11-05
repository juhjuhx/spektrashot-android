# R9 交接紀錄

## 最新驗證檢查點

- 專案：SpektraShot Android，私有 GitHub `juhjuhx/spektrashot-android`。
- 基線 main：`31b6c2b3d9e89ae7d0420dfba5f431768639f744`；基線 CI #41874808913 SUCCESS。
- 工作分支：`feat/r9-1-camera-roll-durable-darkroom`；PR [#12](https://github.com/juhjuhx/spektrashot-android/pull/12) 保持 Draft。
- 最新程式碼驗證 SHA：`14547e16b3497aaa6fd9ef18da557fd49d8eae17`；CI [#41981138513](https://github.com/juhjuhx/spektrashot-android/actions/runs/41981138513) SUCCESS。
- 全部 CI 步驟成功：JVM Tests、Instrumentation 編譯、Lint、Native CMake、Assemble Debug APK、SHA-256、artifact upload。
- Debug APK SHA-256：`2c07cccc0c634ebfe7a66d57f2356b7aa0574c3c99834767992fb0db382ffcfd`；artifact `13394367511`，ZIP 31,043,116 bytes，ZIP digest `7c82554e2b1d47ae38d9864f42a268f4a1ed06c536ad9abfbccc9f46ab1bc768`。這是通用 `app-debug.apk`，尚非 R9.1 Alpha；Gradle versionName 仍是 R8.0.0，workflow 未提供 APK 未壓縮大小。
- Android Instrumentation 僅編譯、未執行。emulator、vivo X200 Pro、MOONDROP MIAD01 都未接入，維持 DEVICE_PENDING。
- 本工作環境沒有本機 SpektraShot checkout；透過 GitHub Connector 更新 PR。不能宣稱本機 Gradle/LSP/dirty-worktree 已核驗。

## 已完成並 CI 驗證的使用流程切片

- Camera 頁可切換 Single Shot／Film Roll；建立 135/36 或 120/6×6/12 卷後進入相機；單張拍攝不加入卷；重啟可還原可續拍卷。
- JPEG/DNG 原圖先寫入並驗證持久位置，DurableAssetStore 成功後才原子提交 Room frame/recipe/count；失敗不引用 cache 或占格。
- Roll Detail 依 Photo ID 與 Recipe Snapshot 開啟既有暗房；成片及配方回寫原格，原始位元組保留。
- Roll Detail 可把 JPEG/DNG 原圖完整寫入 MediaStore 後發布備份。
- AF 支援查詢／非阻塞結果／鎖焦、ZoomState 連續滑桿／pinch、真實 EV 範圍及步進控制已接線。
- CameraX UseCaseGroup/ViewPort 使預覽與拍攝共用 crop；紙張比例與 Fit/Fill 可持久化。
- Diagnostics JSON 包含固定代碼、256 筆有界本機操作 ring 與已篩選的 `appBuildSha`。
- Contact Sheet 按 frame number 使用實際 processed asset，無成片時退回原圖；缺格保持空白。JVM 回歸測試通過。

## 尚未完成

- R9.1 必需的重啟、續拍、收卷、批次沖印、接觸印相、暗房編輯與匯出完整流程尚未在 emulator/真機執行。
- 手動 ISO／快門／對焦距離、AE lock capability gate、實際 Camera2 CaptureResult/EXIF metadata 與綁定後真實鏡頭驗證仍待實作／驗收。
- vivo X200 Pro 與 MOONDROP MIAD01 相機、鏡頭、RAW 能力分別 DEVICE_PENDING。
- R9.2 Post-Print tone controls、曲線、全尺寸輸出、固定性能基準仍待實作；R9.3 高解析 RAW/計算攝影未開始。
- 不可宣稱 R9.1 Alpha 或 R9 任務完成；不要把通用 R8.0.0 Debug APK 重新命名為 Alpha。

## 下一個精確動作

建立 SpektraShot 自有 `PostPrintTone` recipe/JSON schema 與全域色調像素處理器；在 Darkroom 加入可持久化控制，Post-Print 更新只處理已顯影預覽、不觸發 Native Film fingerprint。加入測試後，再將同一管線接入完整尺寸 JPEG 匯出並驗證尺寸／EXIF。

## 恢復規則

原 R9 Fast checkpoint 保存在 `.agent-state/R9_RUN_STATE.json` 的 `previousR9FastCheckpoint`；不要移除或覆寫該巢狀物件。
