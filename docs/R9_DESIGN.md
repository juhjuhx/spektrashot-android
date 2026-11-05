# SpektraShot R9 設計摘要

## 目的

在既有 SpektraShot Android 專案內修復使用者實際遇到的相機與底片卷流程，逐步交付 R9.1–R9.3 Alpha APK。保留 Kotlin、Jetpack Compose、CameraX/Camera2、Room、WorkManager 與 SpektraLab C++20/Vulkan；SpektraLab 引擎不重寫。

## 目標與界線

- R9.1：底片卷可從相機建立、選取、拍攝、重啟恢復、收卷、沖印並進暗房；原圖先耐久保存再提交 Frame；相機支援 truthful focus/zoom/EV/aspect 控制及診斷匯出。
- R9.2：新增非破壞式 Post-Print 色調配方、曲線與可量測的滑桿預覽及輸出效能。
- R9.3：依 CameraCharacteristics、CaptureResult 與真機能力，擴充 RAW、高解析度和有條件的多幀處理。
- Single Shot 保留；FAST/LUT 不得標為 SPECTRAL_FULL；相機 OEM 私有功能沒有公共介面時不得假稱可用。
- 照片、Room 資料和使用者既有媒體不因錯誤、重啟或清快取而刪除。

## 考慮過的作法

1. **在既有模組選擇性移植已核實的上游模式（採用）**：保留現有 Engine、CameraManager、Room、ViewModel 和 Compose 畫面，按資料耐久性、相機操作、暗房三條可驗收流程逐步完成。能直接延續 R7/R8 的功能與 CI。
2. 整個 Fork 一個開源相機 App：會引入不同產品架構、版本與授權，無法保留 SpektraLab/R8；不採用。
3. 重寫 Camera/Render Stack：範圍過大且破壞已存在的 Session、WorkManager 與 CameraX/Camera2 能力；不採用。

## 工程決策

採用作法 1。上游只移植已閱讀的相關原始碼模式，先確認 commit 與 LICENSE，再記錄來源、修改範圍及 NOTICE 義務。所有相機控制都以綁定後 CameraInfo/CameraControl 和實際 CaptureResult 為準。原圖完成耐久複製與驗證後才可讓 Room Frame 指向它。暗房編輯以獨立 Post-Print Recipe 表示，不混入底片或相紙物理曝光。多個 Native Render 不可同時覆寫共享 JNI Result Slot。

## 驗收

R9.1 產品路徑：建立 135/36 格底片卷、拍三張、重啟後原圖仍在、回卷繼續拍攝、收卷、批次沖印、Contact Sheet 顯示真實影像、從 Frame 進 Darkroom 修改與匯出。R9.2/R9.3 各自以實際輸出、配方重開和 CI APK 驗證。沒有連接 vivo X200 Pro 或 MOONDROP MIAD01 時一律標示 DEVICE_PENDING。
