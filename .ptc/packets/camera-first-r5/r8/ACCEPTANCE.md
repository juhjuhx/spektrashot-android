# 執行與驗收
1. 主控先核實 #43 最新 session/branch/head；G0 由原 writer 接增量，未停止不得另派；若失聯確認 lease/工作樹後才續派。G1 等 G0 整合 SHA；G2/G3 可在 G1 契約固定後各自獨立分支，合併有序。G4 為獨立唯讀審查；最多兩位產品 writer，檔案互斥。科研只補尚未核實來源，不重做已交研究。
2. G0 用同一合成彩色原圖套 HP5 黑白、Gold 非零強度；正式輸出相較原圖改變，發布 URI 解碼與已後製檔在 JPEG 容差內一致；原片明選才相同。驗失敗/取消/切圖/重啟/整卷/分享、尺寸與 EXIF。未跑 Android 實際路徑標 NOT_EXECUTED。
3. G1 每卷可用性表：canonical ID、native table、assets、FAST/FULL、print target、舊 JSON；缺表明示不可用。G2 檢 327/360/412dp、橫向、字級 1/1.3/1.6/2、TalkBack、選完返回、無重疊。G3 測快速連換、背景恢復、GPU 失敗、過期幀、資源釋放、首幀與 p50/p95；硬體未接 DEVICE_PENDING。
4. 各 writer 只跑相關快速測試與 git diff --check；完整 CI 放 GitHub Actions，不重複長跑本機全 CI。G4 對整合 exact SHA 追 production caller、實際變更與 test；核對同 SHA Actions、APK manifest/signature/hash、可下載連結。失敗修根因，不弱化測試。既有授權且無重大阻塞才依 repo 規則 merge/release；不冒充真機通過。
5. 每路回 #43：session、base/head、檔案、測試命令/退出碼、CI URL、未驗項、下一依賴。最後交實際 QA APK、SHA256SUMS、release URL；維持 R9.9 主控對齊。研究映射缺口未補不可稱完整。