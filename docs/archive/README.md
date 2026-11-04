# docs/archive/

這裡放**已過期、但保留歷史價值**的文件。
它們**不是現行事實**，新 Agent 不該拿來判斷目前狀態。
現行入口一律見 `../START_HERE.md`。

| 檔案 | 取代者 | 保留原因 |
| --- | --- | --- |
| `ARCHITECTURE_R6.md` | `../ARCHITECTURE.md` | R6 時期的模組切分與取捨，仍有歷史參考價值 |
| `PRODUCT_SPEC_R7_R8.md` | `../PRODUCT_SPEC.md` | R7→R8 早期的規劃版本；已交付功能以 `../PRODUCT_SPEC.md` 與 `../ROADMAP.md` 為準 |
| `THIRD_PARTY_NOTICES_early.md` | 根目錄 `THIRD_PARTY_NOTICES.md` | 早期簡版；詳細版（含上游 commit SHA）在根目錄，README 連結指向它 |

## 為什麼不直接刪

`AGENTS.md` §8：過期檔案移到 `docs/archive/`，不要直接刪——
除非內容已被正式文件**完整吸收**才可刪除並靠 Git 歷史保留。
這三份仍有未被逐字吸收的歷史脈絡，故保留並標明取代關係。

## 「仍含獨有技術資訊、不歸 archived」的文件

這三份**不是過期文件**，留在 `docs/` 正規位置，不要搬進來、不要刪：

- `../RENDERER_COMPARISON.md` — FAST / SPECTRAL 後端實測比較
- `../RENDERING_PIPELINE.md` — 光譜管線階段說明
- `../RESEARCH_LEDGER.md` — 研究決策帳本

搬移／刪除前先比較內容；`../PRODUCT_SPEC.md` 與 `../ARCHITECTURE.md`
已吸收其「現行結論」，但并未逐字收錄量測數據與實驗紀錄。
