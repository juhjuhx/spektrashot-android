# Film Body R2 · 內部試拍手冊

這是 #43 的測試候選，不是商業穩定版。從 [GitHub Releases](https://github.com/juhjuhx/spektrashot-android/releases) 取得 **internalQa** APK 和同組 `SHA256SUMS`（Pre-release，需 GitHub 帳號），不要選 unsigned release 或 debug。簽章或版本不相容時停止；不要先卸載或清除資料。

## 從取景到印相

- 機身上方選單張或拍攝卷；卷名與餘張決定下一張寫入位置。從卷盒看 B 卷不會改變 A 卷，只有明確指定或繼續拍攝才變更。左側回看讀取已寫入的格，不以按下快門作為成功。
- 倍率是 CameraX 的變焦要求。點取景器跑 AF/AE；長按或用半按鍵保留定點，輕點重新測光。定點不是曝光鎖。工具頁另列 AE 鎖、日光 WB、閃燈和持續補光，依相機能力及模式開放。手動曝光接管時 EV 和閃燈不可用。RAW 使用另一會話，不沿用預覽倍率或聲稱相同鏡頭。
- 框外操作盤固定高度，轉橫屏移到側邊；控制區可捲動。底片頁可命名儲存、載入配方；進階頁查授權與診斷。按鍵音、震動及忙碌動效分別調整，不攔截平台快門音。石墨旁軸與 Pocket CCD 共用一個快門與寫入端，CCD 優先呈現連續變焦。兩者尚無實機比較結果。
- 單張不建卷，先保留原片、寫入未歸卷資料再算成功。查單張可進暗房；歸卷在選定卷新增格，保留原片與原單張。外部匯入只供編輯，不自動消耗拍攝卷。沖印時不要同時備份。

## 原片備份不是成品匯出

在卷詳情右上橫向捲動選「備份含原片」，用系統檔案選擇器另存 `.spkroll`；回卷盒「還原新卷」。只用自己建立的檔案；包含原片、可能有地點的 EXIF，**未加密**。存放於私人的離線位置。中途離開、缺檔、存量不足時不要依賴半成品；驗證另一卷及每一格前，不要刪舊資料。

`SpektraShot/negatives/1` 按格順序保存片名、底片、ISO、片幅、容量、來源相片 ID、拍攝時間、逐格配方 JSON（含已持久化的沖印設定）、原片及可選沖印檔。尾端 SHA-256 校驗傳輸損壞，不認證來源。只寫入全新目錄，檔名由本機產生。驗後另建 UUID、透過既有 Room 交易及格號分配器重建可編輯照片，不還原成拍攝中卷。上限 256 格、每檔 256 MiB、合計 4 GiB。不是資料庫映像，不含未儲存編輯、外部匯出路徑、排程中工作、個人設定或整個單張庫。JVM 兩格合成測試只驗檔案層，不能證明系統選檔器、Room 實機復原或實拍成功。

## 退化與驗證邊界（#24 P1-006）

| 比較點 | 已知行為 | 不能推論 |
|---|---|---|
| `3169c2d` R9.9-A B03，QA SHA-256 前綴 `dc46bc29bfae` | `.internalqa`；CAMERA、READ_MEDIA_IMAGES；較早的取景控制列顯露倍率／鏡頭選項。camera 原始碼與 `2774c33` 相同 | 不是已確認的機主舊安裝；OS、模式、是否實體切換未知 |
| `2774c33` | 縮放滑桿收在工具頁。等效焦距估算與 ID 綁定混用；指定 ID 找不到時傳回 facing 全集，成功後重綁可能遺失選擇 | 前輪回報的約 24 mm 體感、22 mm 標籤及 6.54 mm 實焦都不是超廣角證據 |
| R2 | 倍率回到取景器。只列 CameraX 與公開目錄交集；嚴格 ID 過濾，失敗明示回退。顯示要求、綁定、預覽活動 ID 及可取得的 still request，不拿 requested ID 充當實際值 | 不猜隱藏 ID；CameraX 可能拒絕特定模式。尚無任何新增實體鏡頭通過成片驗證 |

| 能力 | 廣告／可請求 | 回讀依據 | X200 Pro / MIAD01 成片 |
|---|---|---|---|
| 選鏡、變焦 | 每次重綁掃 CameraX 可見 ID、Camera2 子鏡與倍率界線 | bound ID、活動子鏡（可缺）、zoomState、可用時 still crop/實焦；非邏輯鏡頭 >1× 視為裁切 | NOT_TESTED / NOT_TESTED |
| AF/AE、EV | PreviewView 測光座標、支援檢查、步距 | AF 結果、EV 索引、AE lock 回讀；非同一種狀態 | NOT_TESTED / NOT_TESTED |
| ISO／快門、焦距、WB | 每次綁定探測手動鍵；無任意光學焦距滑桿 | 手動請求與結果分離；WB 日光回讀；無資料不宣稱已套用 | NOT_TESTED / NOT_TESTED |
| 閃光、補光、JPEG/HDR、RAW | flash unit、torch、輸出格式協商、DNG 獨立探測 | 設定值不證明閃光擊發；有降級就不是原請求品質 | NOT_TESTED / NOT_TESTED |

裝置在場再做：同機同距固定靶，保留舊候選與 R2 的中心、四角、實焦、裁切及活動 ID，橫直切換、327 dp / 1.12× 字級、ISO 展開、切模式、回前景、快速連按、TalkBack、單手日光、全卷沖印中斷恢復及峰值。不得強制降版。只交去識別結論，不上傳原片、完整紀錄或識別碼。

## 來源與散布

[Dazz](https://apps.apple.com/us/app/id1422471180) 的機身與附件分類啟發把變焦移出工具抽屜，少一次開啟；[FIMO](https://apps.apple.com/us/app/id1454219307) 的底片選擇啟發把裝卷與格數留在機身，少一次回卷盒查餘量。來自產品說明與流程推演，未實測兩款 App。[Android 多鏡頭](https://developer.android.com/media/camera/camera2/multi-camera)、[CameraX](https://developer.android.com/media/camera/camerax/configuration)、[GrapheneOS Camera](https://github.com/GrapheneOS/Camera/tree/f4802d603d179e1298707bd8003269a659c9fa4e) 僅作介面與行為參照。機身、刻度、文字與測試圖為本專案原生 Compose／測試程式產生，依專案授權散布；無第三方新增素材、程式碼、音檔、字型或依賴。按鍵聲由系統提供。既有整合散布條款見 [致謝](../THIRD_PARTY_NOTICES.md)。
