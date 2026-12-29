# SpektraShot 隱私與權限說明 / Privacy & Permissions

狀態：vc51（DOTS-20）· 對應套件 `com.spektrashoot.app.internalqa`（Internal QA 版）· 授權：Apache-2.0（App 本體）／GPL-3.0-or-later（SpektraLab 引擎整合）／CC BY-SA 4.0（光譜資料），完整清單見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

SpektraShot 是一台**離線**底片相機。以下說明為原始碼與 AndroidManifest 的實際狀態，本文件與 `DOTS20PrivacyNoticeContractTest` 一起驗證；若權限或資料流有變更，必須同步更新本文件與測試。

## 1. 摘要（誠實版）

- **沒有宣告 `android.permission.INTERNET`**。App 沒有任何對外網路連線、上傳、帳號、廣告、分析或追蹤 SDK；不收集個人資料。
- 本 App 不是「下載內容的服務」，是離線相機：照片只留在本機（App 專屬目錄／MediaStore／Room DB／SharedPreferences）。
- 沒有宣告定位、麥克風、通訊錄、簡訊、通話記錄或廣泛儲存空間權限。
- 系統備份關閉：`android:allowBackup="false"`、`fullBackupContent="false"`、`dataExtractionRules`，不會把底片卷／原片備份到雲端或 adb。
- QA 版使用 `INTERNAL_TEST_ONLY` 的 **Android Debug QA 金鑰**簽署（可與正式版並存）；不是正式簽章、沒有上架 Google Play、沒有付款功能。

## 2. 權限與用途

| 權限 | 用途 | 拒絕時 |
| --- | --- | --- |
| `android.permission.CAMERA` | 取景、拍照、RAW/DNG 擷取 | 顯示權限說明；永久拒絕時引導至系統設定重新授權（見 `PermissionOnboardingPolicy`）；沒有相機權限不會崩潰，可從相簿匯入 |
| `android.permission.VIBRATE` | 機械快門回饋（半按／快門／寫入成功） | 無馬達或系統靜音時誠實靜默，不補假震動；可在「設定與關於 → 快門回饋」關閉 |
| `android.permission.READ_MEDIA_IMAGES` | 只在使用者主動「從相簿匯入」時（`ActivityResultContracts.GetContent`）讀取所選影像 | 不影響拍攝；不掃描相簿、不建立媒體索引 |

沒有宣告 `WRITE_MEDIA_IMAGES`：所有輸出走 App 專屬目錄或 `MediaStore.insert`（Android 10+ 不需要廣泛寫入權限）。

## 3. 資料存放位置

| 資料 | 位置 | 備註 |
| --- | --- | --- |
| 原片（DNG/JPEG） | App 專屬外部目錄：`Android/data/com.spektrashoot.app.internalqa/files/Pictures/SpektraShot/originals/frame_<stamp>_orig.<ext>` | **移除 App 會清除**，不是相簿備份；長期保存請匯出成片 |
| RAW+JPEG 伴生 JPEG | 同上目錄 `frame_<stamp>_comp.jpg`（與 RAW 同一 `captureId`／stamp） | 只在 CameraX RAW+JPEG 雙輸出成功時存在；Room `photos.companionJpegAssetUri` 記錄 |
| 成片匯出 | `MediaStore` → `Pictures/SpektraShot`（相簿可見） | 只在使用者按「匯出」時寫入；匯出後可分享 |
| 底片卷／Frame | Room DB：`spektrashoot_rolls.db`（App 私有） | 欄位／遷移見 `FilmRollDatabase`；移除 App 即刪除 |
| 偏好設定 | SharedPreferences：`spektrashoot`、`camera_feedback`（App 私有） | 畫幅／底片／機身／回饋開關／welcome 看過與否 |
| 分享暫存 | `cacheDir/share/share_<ts>.jpg` 與 `cacheDir` 衍生檔 | 透過 `FileProvider` 只授權單一檔案讀取（`FLAG_GRANT_READ_URI_PERMISSION`）；使用者可清除 App 快取 |

相簿匯入的檔案只在使用者選取後複製進 App，不掃描其他照片。診斷 JSON 只在使用者按「匯出 JSON／複製 JSON」時才產生與分享，不自動上傳。

## 4. 網路與遙測

- 沒有任何 `INTERNET` 權限宣告，因此無法對外傳輸；App 也沒有實作任何遠端 API、遙測或當機上傳。
- 效能追蹤（`PerfLog`）與操作事件追蹤預設**關閉**；開啟後只保存在記憶體最近 256／128 筆，關閉即清除，不寫入雲端，也不含檔案路徑或個資。
- 裝置診斷（`DeviceDiagnostics`）在裝置上收集硬體／相機能力，供使用者自行匯出；不包含序號、帳號、私人路徑或照片內容。

## 5. 第三方與授權

- 完整相依與授權清單：[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 光譜引擎與 Android 移植（SpektraLab／SpektraLab-Android／darktable-spektrafilm）為 **GPL-3.0-or-later**；每次 GitHub QA Pre-release 都附上**同 SHA 的對應原始碼 ZIP**（`SpektraShot-<short-sha>-source.zip`），符合 GPL 對應來源義務。
- 光譜量測資料（spektrafilm）為 **CC BY-SA 4.0**；`LICENSE_PENDING` 的 profile 不得打包進 APK，清單與排除見 `THIRD_PARTY_NOTICES.md` 與 `docs/research/C4_UPSTREAM_COMPATIBILITY.md`。
- 本 App 沒有使用任何 Google Play Services、Firebase、Crashlytics 或營利 SDK。

## 6. 使用者如何刪除資料

- 解除安裝 App → 清除 App 專屬原始檔、Room DB 與 SharedPreferences。
- 已匯出到 `Pictures/SpektraShot` 的成片與曾分享的檔案會留在相簿／分享對象端，需在相簿或檔案管理員自行刪除。
- 設定 → 儲存空間可查看原片目錄與可用空間（`SettingsPanelPolicy.storageSummary`）。

## 7. 限制（誠實聲明）

- QA 版為 Debug 金鑰簽署的 Internal QA Pre-release，**不是**正式版、亦未完成 X200 Pro／MIAD01 實機驗收（DEVICE_PENDING）。
- 本 App 未提供雲端備份、同步或跨裝置還原；移除 App 即失去 App 專屬目錄內的原片。
- 未實作 Pixel／Google HDR+ 等專有運算攝影；詳見 `docs` 與 Issue #43 的 DOTS 矩陣。

## 8. 變更

本說明於 vc51 加入（DOTS-20）。任何權限、資料流、第三方元件或簽章政策變更，必須更新本文件、`THIRD_PARTY_NOTICES.md` 與對應測試，並記錄於 Issue #43。
