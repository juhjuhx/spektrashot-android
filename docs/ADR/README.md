# Architecture Decision Records

本目錄記錄**已做出**的重要架構取捨。
每份 ADR 描述：當時的脈絡、決定、被否決的替代方案、以及後果。

| 編號 | 標題 | 狀態 |
| --- | --- | --- |
| [ADR-001](ADR-001-output-composition-outside-vulkan.md) | 片邊／日期／邊框不進 Vulkan 光譜核心 | Accepted |
| [ADR-002](ADR-002-room-for-film-roll.md) | Film Roll 用 Room，配方暫留 SharedPreferences | Accepted |
| [ADR-003](ADR-003-native-invalidation-authority.md) | Reprint 失效判定以 Native 為權威 | Accepted |
| [ADR-004](ADR-004-jni-global-result-slot.md) | 暫不改 JNI 全域 result slot 的 ABI | Accepted（延後） |
| [ADR-005](ADR-005-git-data-api-push.md) | 以 GitHub Git Data API 取代 git 推送（僅受限沙箱；一般環境已回歸標準 git CLI） | Accepted（範圍縮小） |
| [ADR-006](ADR-006-export-pixel-budget.md) | 匯出以像素預算而非固定解析度 | Accepted |
| [ADR-007](ADR-007-rust-port-evaluation.md) | R10：不全面移植 Native Engine 到 Rust，C ABI 保持不變 | Accepted（有條件 / WATCH_LISTED） |

---

## 什麼時候要寫 ADR

當一個決定：
- 會限制未來的選項
- 有明顯的替代方案被否決
- 未來的人看到程式碼會問「為什麼不這樣做」

就不要只寫在 commit message 裡。
