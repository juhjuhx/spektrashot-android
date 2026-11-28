# SPK-P0-001 — ART OOM 實機驗收協議（R97-V9-T4）

**狀態：`IMPLEMENTED_UNVERIFIED` — 未經實機驗證。**

這份文件是**可重複執行的協議**，不是通過紀錄。它存在的目的是讓下一個
拿到實機（X200 Pro / MIAD01）的人，能用同一組步驟產生可比較的數字，
而不是憑印象宣稱「記憶體問題修好了」。

> 誠實邊界：本輪沒有任何實機。V9-T4 交付的是協議與可量測的
> 程式內instrumentation，**不是** Level B 通過。`SPK-P0-001` 維持
> `IMPLEMENTED_UNVERIFIED`，不得因為本文件存在而改判。

---

## 1. 已修的缺陷與其證據狀態

**原始失敗**：實機上以高解析度（12MP 以上）連續顯影時出現
`java.lang.OutOfMemoryError`，ART heap 被 bitmap 撐爆，App 崩潰。

**已實作的修復**（`app/src/main/java/com/spektrashoot/app/render/MemoryBudgetController.kt`）：

| 機制 | 位置 | 說明 |
|---|---|---|
| 裝置初始化 | `initialiseFromContext(context)` | 讀 `ActivityManager.memoryClass` / `isLowRamDevice` / `Runtime.maxMemory`；舊版 `initialise()` 有 **零個呼叫點** |
| 低記憶體上限 | `LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES = 32MB` | `isLowRamDevice()` 為真時把 128MB 收緊到 1/4 |
| 旗艦上限 | `ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES = 128MB` | 48MP ARGB_8888 的實際需求 |
| 連續 OOM 計數 | `consecutiveOomCount` | 舊版 `OOM_TIGHTEN_THRESHOLD = 2` 宣告了卻沒用，**第一次** OOM 就收緊 |
| 收緊後上限 | `effectiveMaxSingleAllocationBytes()` | 把「裝置上限」與「OOM 收緊」合成**單一**數字 |
| 取樣計算 | `computeSafeInSampleSize()` | 舊版先按長邊縮放、再用 sample=1 去問預算，於是 8000×6000 回傳 sample=1（約 192MB 解碼） |

**已驗證的**：JVM 單元測試（`MemoryBudgetControllerTest`、`MemoryBudgetPolicyTest`）
涵蓋門檻、收緊、回復、取樣計算。那是**純策略**驗證。

**未驗證的**：真實 ART heap 在高解析度連續顯影下的行為。
JVM 的 `Runtime.maxMemory()` 與 ART 的 heap 上限是不同東西，
`Bitmap` 在 JVM 測試裡也不存在。**單元測試通過不能推論實機 OOM 已消除。**

---

## 2. 可量測的程式內部分

`app/src/androidTest/java/com/spektrashoot/app/MemoryPressureInstrumentedTest.kt`
（本輪新增）在**模擬器**上量測真實 ART heap 的行為：

- `computeSafeInSampleSize` 對 12MP / 24MP / 50MP 輸入回傳的 sample
- 該 sample 下的實際 bitmap 位元組數 vs `effectiveMaxSingleAllocationBytes()`
- 連續 N 次解碼後 ART heap 的成長曲線（`Runtime.totalMemory() - freeMemory()`）
- OOM 注入後收緊是否生效、`resetOomTightening()` 是否正確回復

**模擬器的限制**：`sdk_gphone64_x86_64` 的 `memoryClass` 與實機不同，
ART heap 上限也不同。模擬器上「沒 OOM」**不能**推論實機不會 OOM；
但模擬器上「OOM 了」是**真缺陷**，可以直接判紅。
這是單向證據：模擬器綠燈不充分，模擬器紅燈充分。

---

## 3. 實機協議（拿到 X200 Pro / MIAD01 後執行）

### 3.1 前置

```bash
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb shell am force-stop com.spektrashoot.app.debug
# 記錄裝置基線，報告必須附上這些數字
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
adb shell dumpsys meminfo com.spektrashoot.app.debug | head -20
adb shell dumpsys activity | grep -i "heapgrowthlimit\|heapsize"
```

### 3.2 解析度矩陣

每個解析度都要跑一次，**記錄實際數字**（不是「通過」）：

| 解析度 | 對應機型場景 | 單張顯影 | 連續 5 張 | 前後台切換 | 取消後重試 |
|---|---|---|---|---|---|
| 12MP (4000×3000) | 預設 | ART heap 峰值 | 峰值 + 成長率 | 是否重啟 | 是否洩漏 |
| 24MP (6000×4000) | 高解析模式 | 同上 | 同上 | 同上 | 同上 |
| 50MP (8160×6120) | 全感光元件 | 同上 | 同上 | 同上 | 同上 |

每格要記錄：
- `Runtime.totalMemory() - freeMemory()` 在顯影前 / 峰值 / 結束後
- 是否有 `OutOfMemoryError`（`adb logcat -s MemBudget:* AndroidRuntime:E`）
- 最終 bitmap 的實際寬高與 `inSampleSize`
- 若被降採樣，記錄降了多少（這是功能降級，必須讓使用者知道）

### 3.3 崩潰門檻

```bash
adb logcat -c
# 執行顯影流程
adb logcat -d | grep -E "OutOfMemoryError|MemBudget|FATAL"
```

**判定**：
- 出現 `OutOfMemoryError` → 缺陷仍在，`SPK-P0-001` 維持 `IMPLEMENTED_UNVERIFIED`，並把新堆疊補進 ledger
- 沒有 OOM 但被靜默降採樣 → 記錄降採樣倍率，這是**已知限制**而非通過
- 沒有 OOM 且未降採樣 → 才可升級為 `FIXED_AND_VERIFIED`

### 3.4 不可做的事

- **不得**為了讓測試過而調高全域記憶體上限。`ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES`
  只能在有新的失敗證據時才調整，且必須記錄理由。
- **不得**在沒有實機的情況下把 `SPK-P0-001` 標成 `FIXED_AND_VERIFIED`。
- **不得**只跑 12MP 就宣稱三檔都通過。

---

## 4. 目前狀態總結

| 項目 | 狀態 | 依據 |
|---|---|---|
| 策略邏輯（門檻、收緊、取樣） | `FIXED_AND_VERIFIED` | JVM 單元測試 |
| 模擬器上的 ART heap 行為 | 見 instrumentation 日誌 | 單向證據（紅燈有效、綠燈不足） |
| 實機 12MP | `NOT_MEASURED` | 無裝置 |
| 實機 24MP | `NOT_MEASURED` | 無裝置 |
| 實機 50MP | `NOT_MEASURED` | 無裝置 |
| **整體 `SPK-P0-001`** | **`IMPLEMENTED_UNVERIFIED`** | 原始失敗發生在實機，實機未重測 |

`DEVICE_ACCEPTANCE = PENDING`（X200 Pro / MIAD01 未連接）。
