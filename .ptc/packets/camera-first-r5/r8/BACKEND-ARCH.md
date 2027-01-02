# 後端與中介層｜r8
以 #134 exact head 1bdd65e 的 STATIC_SOURCE 為證，行號以此 SHA 為準。不是完成宣告。
## G0：資料與匯出
- ui/SpektraShotViewModel.kt:2806–2979：savePhotoToGallery 凍結 ExportRequest，renderExport → saveFileToMediaStore(transform=composeFileInPlace) → SavedExportRef → persistSingleAndReport / persistFrameSaveBack。明選原片走獨立入口。分享身份仍須核對 currentShareRef/ExportCallbackPolicy 是否依 showOriginal 而誤拒/誤取；發布後以本次 exportId/photoId/sourceKey/rendition/URI 判斷，不讀暫態比較手勢。
- render/RenderCoordinator.kt:1342–47 對 SPECTRAL 也用 FilmExportPreflight；FilmExportPreflight.kt 只用 FAST preset/matrix classify，合法 native-only profile 可能被拒。拆成共用 canonical/native profile 解析與 FAST matrix 判定，依 engine 選路；零強度/中性明確表達，不誤判 FULL。原生失敗不靜默輸出原圖。
- RenderCoordinator.kt:1723–1754 正式 FAST 走 FastFilmProcessor、Bitmap.compress、ExportAtomicWriter；FastExportFileRenderer 是測試 helper，不等於 Android 正式路徑。檢查 compress 的 Boolean，驗尺寸、EXIF、失敗取消及原子提交；共用可注入編碼邊界，或 Android instrumentation 實走正式匯出與 ContentResolver 解碼讀回。
- VM:2814–17 移除 pendingReprocess。成功、失敗、取消/原片路徑結束時，只對仍相同 photoId+最新 recipe generation 補排一次；切圖/離頁不回填。任何回呼只清自己的 busy。測 slider→立即匯出→取消/切圖。
- finish/ExportPublishCore.kt：transform→暫存→insert/write/publish，失敗刪 pending；檢查 supportsPendingPublish 真實 Android 呼叫及清理；不動原檔，不以檔頭有效代替像素正確。
## G1：配方與資產
- model/FilmRecipe.kt:75–85 的 film_stock/print_stock 由 canonical 解析器輸出。對帳 FilmPreset、FilmStockCatalogue、ProfileManifest、native 查表、APK assets 與舊 JSON。別把同品牌不同 ISO 合併；scan_direct 為內部目標，不當成缺紙。由同一選擇事件更新不可變 recipe、預覽 generation、預設紙及 UI，已拍 frame 保留原快照。
- 對每一 stock × engine × print target 建明確可用/不支援原因。不可把缺表替換成預設然後宣稱成功。重啟、單張與整卷重沖皆需讀回同一配方。
## G3：相機/預覽
- camera/CameraManager.kt:1760–1817 先 toBitmap 再查 epoch；在轉換前檢 epoch、模式、節流及 latest gate，所有路徑 finally close ImageProxy，丟棄舊 bitmap。單一 CameraX session；保留目前可用鏡頭/畫幅路徑，不能以重新綁定每次換卷為代價。
- LiveFilmPreview 與 FilmPreviewEffect 的生命週期歸屬明確；停用/重綁/離頁釋放 executor、surface、bitmap，錯誤不讓 pending 永遠卡住。用不可變 preview snapshot（bindEpoch、filmGeneration、cropToken）而非背景執行緒讀 Compose state。GPU/CPU 實際來源與 fallback 可觀察。
- FAST 低延遲預覽可近似；NATIVE_ONLY 顯示乾淨取景；FULL 使用原始來源與既有 SpectralSession。保留 JniTransactionLock、RAW 准入及記憶體預算，不並行開 native 全域槽。禁止把預覽放大冒充成片。
## G2：UI 薄層
- UI 單一面板狀態、可捲動選單、48dp 觸控；由 backend state 顯示 requested/confirmed/unsupported、實際 engine/tier。選卷/機身/畫幅/鏡頭分離；不讓 UI 直接操作 JNI 或持有第二份權威配方。快門及鏡頭 rail 固定可及，EV/閃燈入口不平鋪遮取景。
- G0 與 G1 的 VM 檔案寫入須串行；G2 與 G3 如需同檔先交主控換 lease。
## 邊界
維持單一相機、單一配方權威、單一匯出交易；以小型純 policy/typed result 與 Android adapter 分離，先沿用既有類別。不要增加第二套佇列、引擎或巢狀 orchestrator。