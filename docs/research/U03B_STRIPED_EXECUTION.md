# U03b（性能三參數）— striped 分帶執行：policy 與 native consumer 接線

狀態：**WIRED_POLICY_OFF（DEVICE_PENDING）** — 三個參數已從 typed render policy 接到
native consumer，但真機 bit-identical parity 證據尚未取得，生產路徑一律 OFF。
本輪**不宣稱**任何 12/24/50MP 或 GPU 效能數字。

## 工單

#43 U03b（comment 8217308782）：「性能 3（striped/strip_rows/strip_budget_bytes）
歸 render policy，依 P01/P02 同解析度／畫質 parity、p50/p95、peak RAM 決定，
非使用者亂填…在 native implementation 未驗以前不得把任何欄位標記 EFFECTIVE…
不得只改 JSON、表格或把參數送給忽略其值的 API 便結票。」

## 接線（本切片）

| 層 | 位置 | 內容 |
| --- | --- | --- |
| Typed render policy | `app/src/main/java/com/spektrashoot/app/render/StripedExecutionPolicy.kt` | `StripedExecution(striped, stripRows, stripBudgetBytes, reason)`；`decide(tier, width, height, budgetBytes, parityVerified)`；`rowBytes(width)=width*3*4`；`stripRowsFor` 鏡像 native `choose_strip_height` |
| Session delta | `SpectralSession.applyStripedExecution(execution)` | `striped=false` → 不送任何 delta（回 false）；`striped=true` → `nativeSession.setParams(execution.toDeltaJson())`，只含三鍵，於 `JniTransactionLock` 內 |
| 呼叫點 | `RenderCoordinator.renderExport` 的 FULL export 會話（`applyRecipe(recipe)` 之後） | `decide(tier = RenderTier.SPECTRAL_FULL, width, height, budgetBytes = MemoryBudgetController.effectiveCeilingBytes(), parityVerified = false)` → `applyStripedExecution` |
| Native consumer | `pipeline.cpp::choose_strip_height(plane_h, plane_w, node_count, budget_bytes, requested_rows)` + `strip_plan(plane_h, plane_w)` 呼叫點 `cur.w`/`cmy.w` | `requested_rows != 0` → `min(requested_rows, plane_h)`；否則 `budget_bytes == 0 || plane_w == 0` → 整個平面（舊預設不變）；否則 `rows = budget_bytes / (plane_w * 3 * sizeof(float))` 夾在 `[1, plane_h]` |

政策閘門（`StripedExecutionPolicy.decide` 的順序）：

1. 寬高非法 → `invalid_dimensions`
2. tier 非 `SPECTRAL_FULL` → `tier_not_eligible`
3. `parityVerified == false` → `parity_unverified`（**目前生產路徑永遠走這條**）
4. 預算 < 一列分帶 → `budget_below_one_row`
5. 預算容納的 strip 高度 ≥ 平面高度 → `single_strip`（等於未分帶）
6. 否則 `StripedExecution(striped=true, stripRows=0, stripBudgetBytes=min(budget, 8e9), reason="memory_bounded")`

`stripRows` 固定送 **0**：`params.hpp` 註明計數是政策，由引擎的
`choose_strip_height` 從 `strip_budget_bytes` 決定，app 不挑數字。

## 為什麼不進 recipe JSON、不改快取 provenance

`params.hpp`：三鍵是**執行**設定，不是外觀設定 — 影像 bit-identical（§6 的閘門是
hash），任何一個都不得讓已快取的負片或 tier 失效，因此 schema 標為 `live`
（`apply_live_delta`，不重建管線）。所以：

- `FilmRecipe.toSpektraLabParamsJson()` 仍只送 26 個 mapped 鍵，三個鍵**不**出現在
  配方 JSON（`R5UpstreamCoverageTest` 斷言 native-only 鍵不得由 recipe JSON 送出）；
- `filmFingerprint()` / `imagingFingerprint()` 不含這三鍵，policy 決定不改變指紋；
- 舊 recipe 的 native 預設（`striped=false, strip_rows=0, strip_budget_bytes=0`）在
  政策 OFF 時完全不變（不送 delta）。

## 驗證（本切片）

- JVM：`app/src/test/java/com/spektrashoot/app/render/StripedExecutionPolicyTest.kt`
  — 政策閘門、預算公式鏡像 native、delta 只有三鍵且在 schema 範圍（16384 / 8e9）、
  配方 JSON 不含三鍵且指紋不變、native consumer 原始碼斷言（engine.cpp 的
  `settings.striped` 分支、pipeline.cpp 的預算公式與 `strip_plan(cur.h, cur.w)`、
  params.cpp 的 live 欄位、params.hpp 的預設值）、`SpectralSession` 只在
  `striped=true` 時送 delta、`RenderCoordinator` 僅在 FULL export 會話套用一次、
  取消守衛 `SPK_NODE`（`progress_->cancelled` → `render cancelled`）涵蓋分帶
  stage 迴圈。
- 原生編譯：由 GitHub hosted 7-gate CI 的 `native` 閘門
  （`:app:externalNativeBuildDebug`）驗證。
- 真機 parity／p50/p95／peak RAM／取消回收：**DEVICE_PENDING／NOT_EXECUTED**
  （無實機；repo 無 native 測試 harness，`externalNativeBuildDebug` 只編譯）。

## 真機閘門（P02 之後）

1. 同一來源（12MP / 50MP）、同一 recipe、同一 tier/quality，`striped=false` 與
   `striped=true`（`strip_budget_bytes` 由帳本 ceiling 決定）各輸出 JPEG，比對
   pixel hash 必須一致（bit-identical）。
2. 比對 `progressJson().strip_segments`：`plan` 的 strip 高度來自預算、覆蓋
   `[0, height)` 一次。
3. 量測 p50/p95 與 VMHWM；以「同品質不變慢」為前提決定是否把
   `parityVerified` 改為可為 true 的裝置證據（目前恆 false，因 P01/P02 的真機
   量測尚未進行）。
4. 取消／回收：渲染中途 `spk_cancel` 必須在下一個 node 邊界停下並回
   `render cancelled`，緩衝區回到 pool。

## 已知限制

- native 分帶執行器目前是 scaffold（`pipeline.cpp` 註解：每個 strip 重跑整個
  segment，`n_strips` 倍工作量，較慢）——所以即使 parity 成立，仍須等 P02 的
  step 5 形態與量測才可能開啟。
- `nativeExportJpeg` 的 `stripRows` 參數仍被忽略；本切片不走該參數，三鍵只由
  session params delta 送入。
- `overscan` 路徑不支援 striped（`overscan.cpp`），本切片未涉及。
