# R9 交接紀錄

## 最新檢查點

- 專案：SpektraShot Android，私有 GitHub 儲存庫 `juhjuhx/spektrashot-android`
- 基線 main：`31b6c2b3d9e89ae7d0420dfba5f431768639f744`；基線 CI #41874808913 SUCCESS。
- 工作分支：`feat/r9-1-camera-roll-durable-darkroom`，PR [#12](https://github.com/juhjuhx/spektrashot-android/pull/12) 仍為 draft。
- 最新已驗證程式碼：`0fefbc0bd517bf632ba6c3d93c9a0fa6ff831a71`。
- CI [#110 / 41974012229](https://github.com/juhjuhx/spektrashot-android/actions/runs/41974012229) SUCCESS：JVM tests、Android instrumentation 編譯、Lint、Native CMake、assembleDebug、APK SHA-256、artifact upload。
- 該次 APK SHA-256：`0c29d0142be11113ed89641ffd3a9eaccbab065e6266aedad0d5b8057e6f8233`；artifact ZIP ID `13390214316`，ZIP SHA-256 `fe8309b313ab25b022a4a04ccc050298260fd754c71b99a39810e4cad9e8ee21`。這是中間 debug 建置，不能標為 R9.1 Alpha。
- Instrumentation 測試只完成編譯，未在模擬器或實機執行。vivo X200 Pro 與 MOONDROP MIAD01 均為 `DEVICE_PENDING`。
- 本環境沒有本機 SpektraShot checkout；本地 Gradle、LSP 及 dirty worktree 狀態不可用。透過 GitHub Connector 更新私有分支並以 Actions 驗證。

## 已完成的可操作程式路徑

- Camera 頁可以切換「單張／底片卷」；Single Shot 不會寫進選取的卷。建立新卷可選 135/36 或 120/6×6/12，建卷後回到相機。
- 可續拍卷 ID 和拍攝模式保存到偏好設定；重啟後若該卷仍可拍，恢復 Film Roll；已收卷時退回 Single Shot。
- JPEG/DNG 快門輸出直接寫入 app 持久原圖目錄，外部 Pictures 不可用時採用 app 內部 filesDir。空檔或儲存錯誤會回報失敗；Room 不會引用 cache/未完成來源。
- Room 交易同時檢查卷狀態與容量、分配下一格、寫入 Photo/Frame/Recipe Snapshot 並更新計數；並行一格容量測試驗證只有一個提交成功。
- Roll Detail 的格子會依 Photo ID 回讀原圖與 Recipe Snapshot，開啟現有暗房；匯出成片與 recipe 回寫同一格，保留原始 URI/位元組。
- 相機頁增加 AF 能力探測與成功/失敗結果、AF 鎖定、依 ZoomState 的連續變焦滑桿/雙指縮放，以及依相機 EV 範圍/步進生成的 EV 控制。

## 尚未完成與驗收界線

- Roll 原圖逐格匯出 MediaStore 的備份入口仍待補（特別是未支援 RAW 暗房解碼的 DNG）。
- 4:3／3:2／1:1／16:9 實際取景與輸出裁切、相紙 Fit/Fill、曝光 CaptureResult/EXIF metadata、診斷操作事件 ring buffer 尚未完成。
- 手動 ISO／快門／對焦距離只在實際相機能力有公開支援時呈現；目前未做完相應 capability gate。
- Film Roll 完整驗收流程尚未在裝置執行，不能宣稱 R9.1 完成或 Alpha 已交付。

## 下一個精確動作

新增底片卷原圖 MediaStore 匯出/備份入口，逐檔保留 JPEG/DNG MIME 與原始位元組；寫入失敗時不發布 MediaStore 項目，並提供可見成功/失敗結果。接著處理相機構圖比例與 OutputComposition 的可重現中心裁切及配方持久化。

## 恢復規則

原 R9 Fast checkpoint 已保存在 `.agent-state/R9_RUN_STATE.json` 的 `previousR9FastCheckpoint`。不要刪除或覆寫該巢狀內容。