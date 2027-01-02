# 後端實作契約｜PR #134 exact head 1bdd65e7
本文件是實作要求，不是已驗證成果。先讀當前 SHA；若已修正只補缺口。函式與行號以當前 source 為準，不建立第二套引擎/佇列。

## G0｜正式匯出資料流
- SpektraShotViewModel.savePhotoToGallery → ExportRequest.freeze → RenderCoordinator.renderExport → composeFileInPlace → saveFileToMediaStore / MediaStorePublishCore → SavedExportRef → persistSingleAndReport 或 persistFrameSaveBack。核對實際順序與失敗回呼；ExportRequest 凍結 photoId/sourceKey/originalFile/recipe/frameRef/outputId，不能在非同步回呼讀目前選圖或配方。
- 分離顯示 compareOriginal/showOriginal 與 exportOriginal 意圖。預設 RENDERED；明選 ORIGINAL 才複製原檔。成功回呼攜帶本次 URI/MIME/rendition/exportId；分享不以 UI 顯示狀態推導。ExportCallbackPolicy / SavedExportRef 的 identity 判定要與正式 caller 一致；失效回呼不得寫新照片/卷格、清掉新 busy 或分享舊 URI。
- RenderCoordinator 的 FilmExportPreflight 目前在 SPECTRAL 分支前執行；拆分 native profile 有效性與 FAST 矩陣/強度可用性。filmStrength 僅 FAST 使用，合法 FULL 不應被 FAST identity 拒絕。缺表或 native 失敗不得回傳假成功；fallback 的 requested/used engine、tier、尺寸與原因傳回 UI。RAW 准入拒絕不能靜默降尺寸或假稱 FULL。
- FAST 正式路徑目前 FastFilmProcessor → Bitmap.compress → ExportAtomicWriter；測試 helper 不能證明此路徑。讓 production 與測試共用像素/寫入邊界，或做 Android instrumentation 走真實 caller + ContentResolver 讀回。校驗壓縮布林值、尺寸、EXIF、原子提交與取消清理；先完成後製成功再 insert/write/publish，失敗刪 pending entry。不要刪原片。
- pendingReprocess 80ms 被匯出取消後，成功/失敗/原片三路都以最新 photoId+recipe generation 補排；切圖或離頁丟棄，不重複排程。用可控時鐘重現 slider→立即匯出與取消。
- 使用同一合成原圖的 HP5/Gold 非零效果，驗證正式輸出相對原圖有預期像素改變、相簿解碼與已驗證成片在定義容差內一致；中性/零強度允許相同。分開驗 FULL 和 FAST、黑白、後製、重開、整卷、失敗和取消。JVM/模擬器/真機證據分開。

## G1｜配方、資產、native
- FilmRecipe.toSpektraLabParamsJson 的 film_stock/paper 需對齊 canonical ID 與 native 真實載入規則；舊 JSON 只對確定等價 ID 正規化。檢查 scan_direct internal target、紙張/反轉與一般底片，不把 manifest 已列出當 native 已載入。核對 APK 打包與解壓後可開啟性；缺表回可診斷原因。
- 一次更新選卷、預設紙、配方與 preview generation；保留機身/畫幅覆寫及已拍 frame 的 frozen recipe。重啟讀回與單張/整卷重沖使用同一 ID；黑白/彩色、FAST_ONLY/UNAVAILABLE、舊版本都測。

## G3｜取景與生命週期
- CameraManager 同一 CameraX session 的 ImageAnalysis / Preview；先看 NATIVE_ONLY、epoch、節流再 toBitmap，所有 ImageProxy 成功/失敗/取消分支 finally close。不要另開相機。保持 CropSpec、旋轉、鏡像與真鏡頭路由，無支援時保留原生取景並明示。
- LiveFilmPreviewPipeline 的 LatestFrameGate / LiveDeliveryGate 與 PreviewFrameKey：至多一工作一待處理影格；被取代的 bitmap 釋放，bindEpoch/filmGeneration/cropToken 不符丟棄。stop/rebind/close 釋放 analyzer、surface、executor，不回填舊幀。GPU FilmPreviewEffect 的實際生效與 CPU fallback 分別標示，不能只依開關顯示成功。
- FAST 是低解析近似；NATIVE_ONLY 不影響正式配方。FULL 從原始資料走既有 SpectralSession；JniTransactionLock 保護 render→copy→end 全段，session/RAW buffer 以 finally 釋放，沿用 RawAdmissionPolicy/MemoryBudgetController，不平行使用 native 全域槽。無證據不改 native shader 或開 striped parity。
- 記錄實測裝置、解析度、冷暖、首幀/p50/p95、丟幀、拷貝與記憶體；無裝置標 DEVICE_PENDING，CI 不代替實機。

## G2 / G4 邊界
G2 只呈現真實後端狀態，不能用本地選單狀態假裝硬體或渲染成功。G4 逐一追正式 caller 與測試覆蓋，分開 SOURCE/CI/DEVICE 證據。若需跨租約修改，先交主控調整範圍；不搶寫。