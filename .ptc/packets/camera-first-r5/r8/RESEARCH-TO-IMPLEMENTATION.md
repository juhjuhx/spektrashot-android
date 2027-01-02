# 研究轉成可交付項目｜r8
已讀 #43 科研回執 8297166653、8297167364、docs/FILM_BODY.md、docs/research/DAZZ_CLEAN_ROOM_R1.md。研究不是產品已實作。逐項標 IMPLEMENTED / GAP / NOT_APPLICABLE / DEVICE_PENDING，附產品 caller、測試、SHA，不得只貼研究文件。
|來源|可採用原則 → 本案落點|驗收|
|---|---|---|
|Google Jetpack Camera App (Apache-2.0)，https://github.com/google/jetpack-camera-app | CameraX 用例與狀態分離 → CameraManager 與 UI state adapter；不假定 OEM 都支援 | 同一 session 切換、旋轉、回前景；不支援明示 |
|CameraX 官方 https://developer.android.com/media/camera/camerax/configuration 及 https://developer.android.com/media/camera/camerax/analyze | UseCaseGroup/ViewPort 對齊裁切；KEEP_ONLY_LATEST 與 close 影格 → preview geometry / analyzer | 同靶中心四角、觸控測光、過期幀無回填 |
|FILCamera https://github.com/c52e/filcamera | 獨立開源參考；RAW 校準/白平衡/裁切與渲染分層 → RAW ingress 與既有 spectral session | 不靜默 JPEG 替代；記錄實際尺寸/色彩空間；注意其程式與素材各自授權，不直接拷入 |
|GrapheneOS Camera https://github.com/GrapheneOS/Camera | 擷取與持久化分離 → capture result 與 MediaStore 交易 | 保存失敗不報成功、不損原底 |
|Dazz 公開商店/官方說明；docs/research/DAZZ_CLEAN_ROOM_R1.md | 機身/底片/重沖分離 → immutable frame recipe、reprint 和單面板；本地 OMO 樣本不是已證官方 Dazz | 匯入同原底換配方後確實改像素；原底保留 |
|FIMO、Gloam 公開行為與 #43 科研回執 | 只採可觀察流程與自主設計，逐條映射選卷、快預覽、暗房顯影；未量測不可宣稱像素等同 | 用自製灰卡/色卡/高光/膚色，分 FAST/FULL 測量 |
|M-Lite / M-flim | 身分與實際公開原始碼/授權需核實；不猜同一專案。動畫是後續可選，先保留切換事件介面 | 未核實標 UNKNOWN，禁止拿動畫代替渲染修復 |
不複製私有 APK 程式碼、LUT、shader、圖像、商標、付費資產；只用公開文件或合法自有樣本的可觀察行為。OMO 樣本靜態分析不證明官方 Dazz 內部。Google 原廠演算法非公開可重現物；不宣稱 HDR+ 等同。授權依實際版本與素材逐項核對。