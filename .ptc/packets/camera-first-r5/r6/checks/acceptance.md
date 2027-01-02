# 驗收
G0：SPECTRAL strength 0 不被 FAST 閘誤擋、原片/成片分享正確、延遲重算不丟失、實際 production writer 與 MediaStore 讀回；未具備裝置測試時明標 DEVICE_PENDING。
G1：有效/無效/舊 ID、切卷重啟、實際渲染像素。
G2/G3：選單、最新影格、停用/恢復、旋轉與切鏡。
G4：同 SHA CI、QA APK/manifest/SHA256SUMS、獨立審查；不以 JVM fixture 冒充實機。

逐項標 PASS/FAIL/NOT_EXECUTED 與證據；零強度或中性不可用「像素必不同」誤判。實機與 CI 分欄。動畫 P3 延後，不得卡住功能交付。