# SpektraShot R9.7 DSH Builder Harness：路由、上下文與架構記憶

Status: **CONTRACT_ESTABLISHED / SDK_ADAPTER_NOT_DEPLOYED**  
Owner: SpektraShot / DSH Builder  
Authority: [AGENTS.md](../../AGENTS.md) §10  
Source of defects: [GitHub Issue #24](https://github.com/juhjuhx/spektrashot-android/issues/24)

## 1. 目標、非目標

**目標**：DSH 把精力用在現有程式碼的真正開發、修復、解耦、驗證、提交；每個模型只接可完成的任務，模型中途更換時能讀取經 Git/測試核對的狀態，持續推進而不無限重審。

**非目標**：在 SpektraShot App 內加入伺服器、登入、遠端渲染或模型 SDK；讓 Builder 自行批准 GitHub PR；從桌面 Web GUI URL 模擬未公開的控制 API；未經實測就升級 Rust/Vulkan；讓「自動 compaction」代替持久工程狀態。

## 2. 路由能力契約

以配置的 **provider/model/effort** 精確 ID 為執行身份，不猜型號、上下文大小、速度或支援能力。模型層級是**本專案本地評估的任務能力分級**，不是廠商標示的智慧排名。

| Profile | Layer | 可派送類型 | 任務上限與驗證 | 原則 |
| --- | --- | --- | --- | --- |
| economy | L1 | 已有 SPEC 的文件整理、簡單測試、明確單檔缺陷 | one-shot，一個 patch、一項 focused test | 低成本、禁跨 API |
| general | L2 | 單一功能模組、小型重構、可重現且邊界清楚的 Bug | one-shot 或至多兩個 slice | 中階主力 |
| strong | L3 | C1 metadata 修復、C2-B JNI、UI 真正接線、Room 子交易 | 多 slice 長週期，每 slice 存 checkpoint | 高風險切片的主要 builder |
| architecture | L4 | 重大 Native 所有權、跨模組資料遷移、Rust FFI 契約 | 契約固定後分批 commit，隔離回退 | 只在 L3 不足或風險高時派 |

每個任務必須填：\`taskId\`、\`kind\`、\`riskLevel\`、\`mode\`、\`sourceRefs\`、\`acceptance\`、\`allowedPaths\`、\`worktree\`、\`baseSha\`、\`dependsOn\`。不提供 \`allowedPaths\` 就不可寫入。

**路由演算法：**

1. 先讀可用模型清單（DSH 真正的 Model Catalog）；配置 \`available\` 與 \`quota\` 必須有來源及更新時間。
2. \`task.kind\` 必須位於 profile \`capabilities\`；\`riskLevel=critical\` 不允許 economy/general。持續任務要求 \`supportsLongCycle=true\`。
3. 能力符合者先按最低成本級、可用配額、可容納 Context 與本地成功證據排序。未知配額/上下文容量時不按數字推斷，先保守短 slice。
4. \`preferred\` 不是硬規則；必要時升級能力。**不允許**為降低成本讓 L1 執行 Room Migration、JNI ownership 或外部命令權限調整。
5. 沒有可用且已核實的 model id → \`ROUTING_BLOCKED\` 並產生可交接包，不能發送虛構 provider/model。

**One-shot**：一個具體任務，明確 RED 或可重現證據，變更範圍受限，focused test / build，正常 commit，回報下一件事。失敗一次後簡述根因，可再做一次有根據的修正；第二輪仍無進展即換模型／標 STALLED，不停機等待評論。

**Long-cycle**：建立數個互不衝突的 vertical slices，每輪最多一個 integration owner。分工只針對不同 write set；同一時刻不共寫 \`MainActivity.kt\`、Gradle、Room Schema、C++。每個 slice 都可獨立回滾，實作→測試→checkpoint→可用時 commit→下一個 slice。單輪最多 4 個 slice 的初始預算，超出需建立新任務承接。

## 3. 工程狀態的分層（防止上下文壓縮失憶）

| 層 | 位置 | 要記什麼 | 權威 |
| --- | --- | --- | --- |
| L0 不變式 | 根 \`AGENTS.md\`、ADR | App 架構、API/安全/資料契約、不可違反規則 | 高 |
| L1 現況 | Git HEAD、Worktree、PR diff、Issue #24 | 當前程式碼、真實阻斷、依賴關係 | 高 |
| L2 Durable Handoff | \`.agent-state/NEXT_AGENT_HANDOFF.json\`、\`REGRESSION_LEDGER.json\` | Slice 的測試/變更/決策/nextExactAction | 高，但要核對 HEAD |
| L3 Runtime Journal | \`.agent-state/harness/runtime/\`（本地不提交） | Token 估計、模型回覆、進度、失敗重試、租約 | 低 |
| L4 壓縮摘要 | DSH session /compaction, chat history | 對話連貫、上下文尾段 | 最低 |

**固定交接格式**（例子見 [TASK_AND_HANDOFF_CONTRACT.md](TASK_AND_HANDOFF_CONTRACT.md)）：

\`\`\`text
schemaVersion / contextVersion
repo / worktree / branch / headSha / dirtyPaths
taskId / goal / completedSlice / changedPaths
commandsExecuted[{command,exitCode,testCount,evidencePath}]
openDefects / decisions / invariants / constraints
lastFailure / blockers / modelRoute / quotaState
nextExactAction / expectedResult / evidenceUrls
\`\`\`

新模型在這些欄位有缺失時，必須標 \`UNKNOWN\` 並從源頭讀取，不得靠「上個模型說已完成」補齊。Checkpoint 的 JSON Schema 要固定版本，舊 schema 必須升級而不無聲覆寫。

## 4. 模型輪調 / 上下文壓縮協議

\`\`\`text
BOOT
  -> RECONCILE (Git + Ledger + Issue + PR)
  -> ROUTE (profile capability, task risk, quota and context)
  -> BUILD SLICE (evidence-first; RED -> GREEN -> Build)
  -> CHECKPOINT (durable, atomic write + tests + SHA)
  -> {continue same model | rotate session/model | compact at safe idle}
  -> BOOT again
\`\`\`

**輪調觸發**：
- Slice 邊界且新模型更適合下一件事；
- 配額確定用盡 / adapter 無法用 / 設定上下文超限；
- 連續兩輪無可辨識 SHA 或測試進展（STALLED）；
- 真正的 Context Used 比例到 70%（先記錄），80% 前將新工作停止。
- 若 DSH 只有不可靠 token 指標，退回每 slice 保存，不虛報使用比例。

**先保存、再切換**：
1. 結束寫入，退出 active Render/Room Test，收集 \`git status\` 與測試 exit status。
2. 以不可變 TaskId + Timestamp + Repo SHA 記錄 Checkpoint；寫入暫存、\`fsync\` 後原子替換檔案；保存失敗 **不得**壓縮/輪調。
3. Snapshot 內只收斂必要結論，長日誌以路徑和 Hash 參照，不把使用者照片/Token/密鑰塞進上下文。
4. 若 DSH 有原生 session compaction，僅於 idle 發送**獨立的** \`/compact\`；確認壓縮完成。DSH SDK 的 \`session/query\` 才認識原生命令，低階 \`session/prompt\` 不保證解釋斜線命令。
5. 切換模型必須在**下一個未開始的 Request** 生效，不可中斷正在執行的 Tool；新模型讀取當下 Git/Checkpoint 再工作。
6. 每次變更 model/catalog/effort 需要記錄 provider/model/effort、可用性、拒絕原因；若來源更改，Provider KV-cache 命中率可能下降，不推定性能提升。
7. 同一失敗不要無限 retry；回到下一個已驗證可用 profile 或明確 \`BLOCKED_WITH_HANDOFF\`。

## 5. 降低耦合、增加內聚的完成標準

單位：Kotlin package / UseCase / repository / adapter / JNI ABI / Native backend。

- **Changes-together invariant**：共享相同責任與生命週期才收進同一模組；不同資料所有權不得做成單例雜物桶。
- **Dependency direction**：UI/Camera → ViewModel/UseCase → Repository 或 RenderCoordinator → Native/IO Adapters。依賴指向穩定抽象；Repository 不可回呼 Composable；Native 不能持有 UI。
- **Single owner**：CaptureContext、CropSpec、FilmRoll metadata、JNI result slot 的唯一寫入/生命週期持有者，禁止新建第二個平行實現。
- **Characterization test first**：寫行為對照，記錄 pre/post API、圖像 hash、Room schema/migration、事件順序及例外路徑。保行為的重構與使用者可見的新功能分開 PR/slice。
- **Quality Gate**：\`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon\`，必要時 Android Instrumentation、設備實測；Gradle action count ≠ JUnit test count。

## 6. R9.7 當前執行順序（須每輪遠端核對）

- C1 PR #21 metadata metadata temp + fsync + 真正 no-clobber atomic publish；Room v2→v3 真實 migration fixture；**不 Merge 直到獨立 Gate 達標**。
- C2-B PR #23 JNI global result 交易不容許 Java API 繞過；Android JNI A/B 多 Session 真實測試。
- UI PR #25 真正 Runtime Wiring，不只寫新 Composable；注意其分支原本基於 C1，不能把未合併的 C1 偷渡進 main。
- C2-A PR #22 在 C1 整合後完成 v3→v4，Contact Sheet 稀疏格號/頁面持久化與整卷成片。
- OOM（SPK-P0-001）與 Vulkan（SPK-P1-008）仍需真機 Logcat、Perfetto/GPU profiling，不能因有診斷介面就標 FIXED。
- GitHub Actions 幾秒內失敗且無 Steps 時，除非拿到真實 Billing 訊息/Check Annotation，保持 \`CI_ROOT_CAUSE_UNVERIFIED\`。

## 7. 失敗停止與回報

\`NO_PROGRESS\` 必須有可觀測定義（沒有新 SHA、無新測試證據、相同 trace 未減少），不能以模型文字判斷。兩次重複失敗後升級路由或換縮小工作範圍。

每次 Builder 輸出 \`TASK / HEAD / DIFF / TESTS / BLOCKERS / NEXT_EXACT_ACTION / ROUTE\`。只要未取得真機報告，就不能聲稱裝置通過；只要未取得獨立 PR Gate，就不能自己宣稱 CODE_APPROVED。

## 8. 官方上游

- DSH Model Selection: https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/client/ui-model-selection/README.md
- DSH Python SDK & runtime: https://github.com/deepseek-ai/deepseek-harness/blob/master/python/sdk/README.md
- DSH SDK session/query and /compact: https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/sdk/server/README.md
- DSH command /compact: https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/compaction/command-compact/README.md
- AGENTS.md portable standard: https://agents.md/
- OpenCode Compaction (V2): https://opencode.ai/v2/docs/compaction
- Claude Code project memory: https://code.claude.com/docs/en/memory

**落地狀態**：本文件是 SpektraShot 的可執行設計契約；具體模型 Catalog、DSH runtime、實際跑批和 SDK 連線需在使用者的 DSH 工作站由 Builder 驗證後才能升級狀態。
