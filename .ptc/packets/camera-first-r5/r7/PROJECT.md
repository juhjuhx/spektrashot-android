# SpektraShot R9.9 增量續工
基線 main 6b6425dd5cec7a9906990a9783cfee280d40cc0d；#134 head 1bdd65e7383d339346dc76b68ca3d82c269095d0，尚未合併。#43 r3.1 是最新審查；科研已交，勿重做。保留 vc91 可拍、換鏡及畫幅。目標是實際成片可匯出而非只預覽，接續膠卷、UI、FAST。沿用既有 RenderCoordinator/CameraX，不新增遠端服務或第二引擎。以 1–4 路實際可用工作者分工，G0/G1 串行，G2/G3 僅在檔案租約不衝突時並行。G4 必須獨立。只用合成/授權素材；不提交私人照片、憑證或裝置診斷。禁止弱化測試、強推、假裝已執行。依既有授權及 repo 規則，必要 CI 與審查通過且無重大阻塞後可合併、產 QA APK；未驗真機明標 DEVICE_PENDING。

## 不可遺漏的原始要求
完整規格來源：https://github.com/juhjuhx/spektrashot-android/issues/43#issuecomment-8295453235 （選卷、FAST/純取景、UI）、https://github.com/juhjuhx/spektrashot-android/issues/43#issuecomment-8296195122 （匯出 P0）、https://github.com/juhjuhx/spektrashot-android/issues/43#issuecomment-8298474459 （#134 審查）。本包將以上轉為可驗收切片，不以綠 CI 取代實際行為。
優先順序：G0 真正成片→G1 膠卷可用性→G2/G3 操作與預覽→G4 整合。既有實機可拍、135/半格/6×7、0.7×及長焦是回歸保護，不重寫相機。裝卷、機身切換與暗房動畫是後續，不阻塞此輪；需留可略過的 commit 後事件，不改配方或重綁相機。

r7 新增 BACKEND.md：由實際 PR #134 caller 追蹤，明列後端資料流、責任邊界、失敗與測試。r6 未完整說明的部分以此補正。