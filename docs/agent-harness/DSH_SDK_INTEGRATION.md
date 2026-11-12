# DSH SDK 接線：Builder-only 多模型執行

Status: **UPSTREAM API VERIFIED / USER RUNTIME NOT CONNECTED**

## DSH 已確認的上游能力

1. [官方模型切換](https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/client/ui-model-selection/README.md)：GUI \`/model\` 或模型選單透過 Session scoped \`selectModel\`，下一個請求生效；執行中的 Step 維持原模型。必須使用精確 provider/model/effort ID，並先讀可用 Model Directory。
2. [官方 Python SDK](https://github.com/deepseek-ai/deepseek-harness/blob/master/python/sdk/README.md)：\`deepseek-harness-sdk\` 搭配 \`deepseek-harness-runtime-bin\`，可以 \`DeepSeekHarness(provider=...,model=...,cwd=...,dsh_home=...,profile="sdk")\` 加上 \`harness.run(prompt,session_id=...)\`，對 DSH 子程序送 Coding 工作。
3. [官方 SDK protocol](https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/sdk/server/README.md)：透過 stdio JSON-RPC \`session/query\` / \`session/prompt\` / \`session/wait\`；\`session/query\` 認得原生 \`/compact\`，不是把 \`/compact\` 當一般 prompt 貼上去。
4. [官方 sdk-minimal 說明](https://github.com/deepseek-ai/deepseek-harness/blob/master/packages/bundle/sdk-minimal/README.md)：預設沒有 AGENTS 自動發現、Skills、子 Agent、完整文字檔 Tools。它只具備持續 Shell、Image Reader、Working Directory。不要誤以為 SDK 最小配置等於目前 Web GUI 的全部能力。

## 本案真正的互操作模式

DSH Web GUI 的 \`http://127.0.0.1:50614\` 是本機互動畫面，帶認證；**不能以其 URL 作任意 HTTP 自動派送，也不能在 ChatGPT 雲端直接打 127.0.0.1**。

建議的實作：**DSH Python SDK Sidecar** 在同一台 Windows 電腦啟動。Web 可保持人工監看，但多模型自動 Coding 使用獨立 SDK Session/Worktree。模組邊界：

\`\`\`text
SpektraShot GitHub Issue/PR + AGENTS.md
         |
         v
Model Router (task/risk/capability, quota health)
         |
         v
Task Packet Builder -- own one write set/worktree
         |
         v
DSH SDK Runner -- exact profile + provider/model/effort
         |
         v
Worker (one_shot OR long_cycle)
         |
         v
Verifier (Gradle/JUnit/Android/Asset integrity)
         |
         v
Checkpoint Writer -- durable JSON + Git commit + Issue
         |
         +-------> Next task / next model / manual blocked handoff
\`\`\`

### SDK 基本範例（示意；須先檢查 profile/模型與 Credential）

\`\`\`python
# 在 DSH 主機使用，不在 ChatGPT 雲端執行
from deepseek_harness import DeepSeekHarness

with DeepSeekHarness(
    dsh_home=r"D:\dsh-sdk-home",       # 明確隔離；由操作員建立
    cwd=r"D:\666\spektrashot-c1",     # 一次只持有自己的 worktree
    profile="sdk",                    # 需先驗證此 Profile 的插件與模型配置
    provider="ACTUAL_PROVIDER_ID",    # 不是可直接執行的模型名稱
    model="ACTUAL_MODEL_ID",
) as harness:
    result = harness.run(
        "Read AGENTS.md and docs/agent-harness/ROUTING_AND_MEMORY.md. "
        "Implement one explicit task slice and write durable handoff.",
        session_id="spk-r97-task-unique-session"
    )
    print(result.final_response)
\`\`\`

使用 SDK 時，要在 profile 內明確安裝/設定所需工具及提供應有權限；不能假設 Web profile 的 API key、模型、Session、插件會自動共享。

**SDK 自動輪調最小步驟**：
1. 在本機 Model Catalog 記錄每個可用且已驗證的 provider/model/effort。配置工作只引用環境的 Credential Reference；不寫入 repo。
2. 獨立 Task Packets 送入一個具穩定 Worktree 的 SDK Session，傳入外部持久 Context。每輪 Builder 僅跑 coding、測試、checkpoint。
3. 輪次完畢讀回 Worker 報告，**由程式用 Git HEAD、JUnit XML、exit code 等驗證**；沒有驗證就不升級狀態。
4. 儲存 \`.agent-state/NEXT_AGENT_HANDOFF.json\`，再使用新的 Session ID/模型繼續；若需同 Session \`/compact\`，只於 idle 並使用具原生指令分派的 SDK 操作。
5. quota/permission/thermal/CI blocked 明確停止或轉到獨立可做工作。對不確定狀態，不自動重試有副作用的工具呼叫。

## 安全與測試檢查

- 可執行工具限定有明確授權與 Worktree；外部 Shell 插件可能修改所有可存取路徑，請以檔案系統權限與隔離工作區限制。
- SDK 配置與 Credentials 不進 Git；\(D:\666\) 其他 Worktree 和兩個 dirty canonical 檔絕對不能清理。
- One-shot 測試：選錯模型、不存在 Provider、配額不足、測試失敗、缺檔、錯誤分支、重複執行，全部 fail-closed。
- Long-cycle 測試：中途 quota、不可壓縮的 Context、模型切換、Process Death、兩個 Writer 競爭、Crash 後 resume，驗證 journal 能重新開始正確 slice。
- ChatGPT Agent Control Plane：目前**沒有已驗證的 live ACP MCP Server** 連線；本檔不能宣稱從 ChatGPT 遠端派遣。若後續接入，應使用 ACP 的實際 Project/Task ID，且 Project 調度層不能取代 DSH 本機的 worktree/命令安全限制。

## 交付階段

- H0：AGENTS/AGENT.md + ADR/Model Registry + 任務/交接格式（本分支）
- H1：具單元測試的離線路由與 JSON Checkpoint Writer
- H2：在本機 SDK profile 的單任務 One-shot 實際執行，附 Runtime Session ID / Git SHA / 測試證據
- H3：長週期 slice + context compaction/resume + quota failover，隔離 Writer
- H4：多模型輪調實測 + STALLED 恢復 + 外部 CI PR Gate 整合

完成 H0 不代表 H2/H3 已上線。
