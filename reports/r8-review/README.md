# reports/r8-review/ — R8 獨立審查產物

本目錄對應 m00001 §2.1 要求的 OCR 掃描產物位置。
**實際狀態：`OCR_SCAN=NOT_RUN` / `BLOCKED_PROVIDER`**（見下）。
本檔記錄阻塞原因與等價流程，避免下一位 Agent 誤以為「掃描已跑過但檔案不見了」。

## 為什麼沒有 OCR_FULL_SCAN.json 等檔案

| 檢查項 | 結果 |
| --- | --- |
| 本機是否已有 `ocr` | 否 |
| `npm install -g @alibaba-group/open-code-review` | 受限環境失敗（EPERM，無套件網路），且未驗證 CLI 版本 |
| 是否有可授權、可接收**私有原始碼**的 LLM Provider | **否** |
| Private Repository 約束（m00001 §2.1） | 明確禁止把私有原始碼上傳到未授權服務；不得上傳憑證/Keystore/使用者照片 |

依使用者的記憶規則「私有程式碼與 OCR LLM 使用約束」（`ocr-private-code-security-rule`），
以及 m00001 §2.1「如果沒有可授權的 OCR Provider，記錄 `OCR_BLOCKED_PROVIDER`，
改用本地 Code Review 工具，繼續執行」：

- **不**上傳任何原始碼到第三方 LLM。
- **不**假裝已執行 OCR / 不偽造 `OCR_*.json`。
- 標記 `OCR_BLOCKED_PROVIDER`，改用本地雙路徑審查並**繼續執行任務**。

## 等價流程（實際執行，非跳過）

兩條獨立思路，Coordinator 依原始碼與 CI 裁決：

1. **找缺陷**：`source-driven-development` + `code-review-excellence`
   —— 直接讀 R7/R8 實際原始碼，不採信舊 HANDOFF 完成清單。
2. **判斷是否真影響本專案／修復是否會回歸**：`code-verification` +
   `receiving-code-review` —— 逐條在當前 HEAD 驗證，拒絕不適用的建議。

### 產物（實際存在）

| 建議檔名 | 等價落地位置 |
| --- | --- |
| `OCR_FINDINGS_SUMMARY.md` | `docs/R8_REVIEW_FINDINGS.md`（14 條 finding，含 ID/Severity/Status/Source File/Line/Evidence/Affected Workflow/Recommended Change/Verification） |
| `OCR_FULL_SCAN.json` | 不予產生（掃描未執行）；逐條結果以 Markdown 表格呈現 |
| `OCR_R7_DIFF.json` | Git diff 與 commit 歷史（PR #2–#6），不另產 JSON |
| `OCR_NATIVE_REVIEW.json` | `docs/R8_REVIEW_FINDINGS.md` 的 JNI / Vulkan / Native 條目 + `docs/ADR/ADR-004-jni-global-result-slot.md` |
| `OCR_ANDROID_REVIEW.json` | `docs/R8_REVIEW_FINDINGS.md` 的 Storage / Camera Lifecycle / ViewModel 條目 + `docs/ARCHITECTURE.md` |
| 排除規則 | 未掃描 `.gradle/`、`.cxx/`、`build/`、自動生成檔、libjpeg-turbo 上游原始碼；第三方授權另見根目錄 `THIRD_PARTY_NOTICES.md` |

## 最終審查統計

`P0 2/2 FIXED` · `P1 7/7 FIXED` · `P2 3/5 FIXED · 2 UNRESOLVED`
（後續另修 M1-A 預設顯影零成片、M4-A cacheDir 資料遺失兩個 P0 等級缺陷）。
完整結案狀態見 `docs/R8_FINAL_REPORT.md` §6。

## 若將來要補跑 OCR

需要同時滿足：(1) 使用者明確授權某個 LLM Provider 處理此 PRIVATE repo；
(2) 該 Provider 不留存原始碼、不用于訓練；(3) 先 `ocr version` /
`ocr --help` / `ocr scan --help` / `ocr review --help` 確認實際 CLI 參數；
(4) 排除憑證、Keystore、使用者照片、`.cxx`、大型第三方原始碼；
(5) 把產物寫入本目錄，並在 `docs/R8_FINAL_REPORT.md` 把 `OCR_SCAN` 從
`NOT_RUN` 改為實際 run id。**在此之前，不得把本目錄視為「已掃描」。**
