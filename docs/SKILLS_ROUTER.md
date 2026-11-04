# SKILLS ROUTER

本檔記錄**實際存在並被使用**的 Agent Skills，以及使用時機。
沒有確認存在的技能不得寫進這裡，也不得在回報中宣稱已執行。

本機技能目錄：`/d/666/agent-skills/`（core + extras）

---

## 使用原則

1. **每階段只載入 2–5 個**最相關的技能內容，不要把整份技能庫塞進 context。
2. 需要特定參考時再讀附屬 References。
3. 技能是**方法**，不是事實來源。專案狀態永遠以程式碼與
   `.agent-state/RUN_STATE.json` 為準。

---

## Stage A — 深度審查

| 技能 | 狀態 | 本輪用途 |
| --- | --- | --- |
| `using-superpowers` | AVAILABLE | 技能路由入口 |
| `requesting-code-review` | AVAILABLE | 對 R7 現有程式碼發起獨立審查 |
| `code-review-excellence` | AVAILABLE | 第二條獨立審查路徑：找缺陷 |
| `code-verification` | AVAILABLE | 逐條驗證 finding 是否真的存在於當前 HEAD |
| `receiving-code-review` | AVAILABLE | 判斷建議是否真的適用，避免盲目照做 |
| `pro-workflow`（pro-mcp-audit） | AVAILABLE | MCP 與工具鏈開銷檢查 |
| `source-driven-development` | AVAILABLE | 一切以閱讀實際原始碼為準，不採信舊 HANDOFF |
| `doubt-driven-development` | AVAILABLE | 對「已完成」宣稱保持懷疑，逐項找證據 |

**Alibaba OpenCodeReview**：`UNAVAILABLE` —
`npm install -g @alibaba-group/open-code-review` 在本環境失敗（EPERM，無套件網路），
且沒有可授權的 LLM Provider 處理私有原始碼。
本輪以本地獨立審查取代，並在報告中標示 `OCR_SCAN=NOT_RUN`。

---

## Stage B — 架構與文件

| 技能 | 狀態 | 本輪用途 |
| --- | --- | --- |
| `documentation-and-adrs`（`recording-architecture-decisions`） | AVAILABLE | `docs/ADR/` 六份決策記錄 |
| `context-engineering` | AVAILABLE | 控制主 Agent context，避免整份 repo 注入 |
| `improve-codebase-architecture` | AVAILABLE | 找出 Film Roll / Contact Sheet 的接線位置 |
| `deep-understanding`（`understand`） | AVAILABLE | 建立模組依賴心智圖 |
| `token-efficiency` | AVAILABLE | 壓縮工具輸出、只讀需要的行 |

---

## Stage C — R8 產品開發

| 技能 | 狀態 | 用途 |
| --- | --- | --- |
| `incremental-implementation` | AVAILABLE | 一次一個可驗證切片 |
| `test-driven-development` | AVAILABLE | 純邏輯（DNG 標頭、Contact Sheet 排版）先寫測試 |
| `code-work`（`feature-dev`） | AVAILABLE | 端到端功能開發 |
| `dispatching-parallel-agents` | AVAILABLE | 獨立子任務平行（僅限真正無共享檔案的） |
| `frontend-ui-engineering`（`frontend-design`） | AVAILABLE | Compose Material 3 版型 |
| `performance-optimization` | AVAILABLE | 記憶體預算與解碼策略 |
| `debugging-and-error-recovery`（`systematic-debugging`） | AVAILABLE | 先找根因再修 |
| `finishing-a-development-branch` | AVAILABLE | 收尾與合併判斷 |
| `ui-ux-pro-max` | AVAILABLE | 版型與可讀性檢查 |
| `visual-atelier` | AVAILABLE | 視覺規劃（非 Native 必要條件） |
| `shipping-and-launch` | AVAILABLE | 交付檢查清單 |

**UNAVAILABLE**：
- `stitch-skill` — 本機未安裝
- `pro-batch-orchestration` — 本輪無批次需求，未啟用

---

## 本輪實際啟用（記錄）

| 技能 | 來源 | 用途 | 產出 |
| --- | --- | --- | --- |
| `source-driven-development` | `/d/666/agent-skills/` | 以 tarball 取回的 R7 實際原始碼為唯一事實 | 發現 R7-F03 的 JNI `nullptr` 根因 |
| `code-review-excellence` | 同上 | 兩條獨立審查路徑 | `docs/R8_REVIEW_FINDINGS.md` 14 條 |
| `code-verification` | 同上 | 逐條在當前程式碼確認 | 每條 finding 附檔案行號 |
| `receiving-code-review` | 同上 | 拒絕不適用的建議 | 保留 FilmFormat 資料欄位而非另建模型 |
| `incremental-implementation` | 同上 | 一次一個切片 | P0 → P1 → R8 模組 → 文件 |
| `systematic-debugging` | 同上 | Gradle 失敗的根因 | 推翻「缺 native-platform.dll」，確認為 `CreatePipe error=5` |
| `recording-architecture-decisions` | 同上 | ADR | `docs/ADR/` 六份 |
| `context-engineering` | 同上 | context 控制 | 壓縮工具輸出、只讀必要行 |

---

## 不要使用的技能

| 技能 | 原因 |
| --- | --- |
| 任何需要上傳原始碼到第三方 LLM 的審查服務 | Private repo，無授權 Provider（`OCR_SCAN=NOT_RUN`） |
| Three.js / Web 前端技能 | Android 原生專案，不引入 |

> **環境說明**：`curl` / git 子行程被封鎖只發生在**某些受限 Agent 沙箱**
> （`CreatePipe error=5`）。2026-11-04 起本工作環境已解除該限制，
> `git`、`curl`、`./gradlew` 皆可直接使用，M0-M5 全部以標準 git CLI +
> GitHub Actions CI 交付。若換回受限沙箱，才需要 `scripts/ghx.sh` 走 API、
> 並避免依賴 git 子行程的技能（如 `using-git-worktrees`）。

## M0-M5 實際啟用補充（2026-11-04）

| 技能 | 用途 | 產出 |
| --- | --- | --- |
| `verification-before-completion` | 收尾前重新執行完整驗證再宣稱完成 | 74 tests / Lint 0 / assemble + CI 證據 |
| `finishing-a-development-branch` | 里程碑收尾：驗證 → 環境 → 合併 → 清理 | PR #2-#6 逐里程碑 CI 綠後 merge main |
| `systematic-debugging` | KAPT 崩潰根因定位 | 確認 Room 2.6.1 metadata 不相容 → 升級 2.8.5 |
| `test-driven-development` | 純邏輯先寫真相表測試 | 5 個 Policy/Catalog 模組共 74 tests |
