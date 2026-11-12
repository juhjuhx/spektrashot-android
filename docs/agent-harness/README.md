# DSH Builder Harness H1

## 已寫入功能

- AGENTS.md §10：唯一的永久 Agent 角色、路由、寫入、生命週期規則。
- AGENT.md：DSH 相容入口，必須再讀 AGENTS.md。
- ROUTING_AND_MEMORY.md：模型能力分層、One-shot/Long-cycle、停機/輪調/壓縮。
- DSH_SDK_INTEGRATION.md：上游官方 SDK 介面與隔離要求。
- DSH_BUILDER_MASTER_PROMPT.md：直接給 DSH 執行的 Builder-only Prompt。
- scripts/dsh_harness_router.py：離線 route/checkpoint/resume，不發送 LLM/API。
- scripts/tests/test_dsh_harness_router.py：離線安全路由、Handoff 持久化與 fail-closed 測試。

## 在使用者 Windows DSH 工作站驗證

~~~powershell
git fetch origin
git switch feat/r97-dsh-builder-harness-contract
py -3.10 -m unittest discover -s scripts/tests -p "test_dsh_harness_router.py" -v

New-Item -ItemType Directory -Force .agent-state/harness | Out-Null
Copy-Item docs/agent-harness/MODEL_PROFILES.example.json .agent-state/harness/model_profiles.local.json
# 根據 DSH Settings -> Models 確認真正的 provider、model、effort，並填入模型能力/可用配額、最新 checkedAt。
# 不得把 Token/API Key 寫進 Git 或本地配置範例！

py -3.10 scripts/dsh_harness_router.py route --task docs/agent-harness/TASK_PACKET.example.json --registry .agent-state/harness/model_profiles.local.json
~~~

未配置的 MODEL_PROFILES.example.json 故意全部 disabled、model=null，因此 route 應 ROUTING_BLOCKED；填入真正能力可用的 Model ID 之後才允許路由。

完成一個實際 C1 切片後，按 TASK_AND_HANDOFF_CONTRACT.md v1 建立符合契約的 Handoff JSON（現存舊版 NEXT_AGENT_HANDOFF.json 可能不相容，不可直接假定可用），再執行：

~~~powershell
py -3.10 scripts/dsh_harness_router.py checkpoint --handoff D:/666/spektrashot-r95/.agent-state/NEXT_AGENT_HANDOFF.json --store .agent-state/harness/runtime
py -3.10 scripts/dsh_harness_router.py resume --task-id SPK-R97-C1-METADATA-ATOMIC --store .agent-state/harness/runtime
~~~

checkpoint 會重新執行 git rev-parse HEAD，並拒絕報告 SHA 與本機 Worktree 不一致的交棒。Runtime 路徑已列入 .gitignore。

## 真實完成度

H0 的規格文件、H1 路由與 Checkpoint 原始碼已推送，但**未在 DSH Windows 實際跑上述 Python unittest、Gradle、SDK Session**，目前只能標 SOURCE_COMMITTED / TEST_NOT_RUN。

H2 需要 DSH 實機安裝官方 deepseek-harness-sdk 並以隔離 DSH_HOME/profile/sdk 建立 One-shot SDK Runner；H3 要實測 Long-cycle、Session Rotation、Quota、/compact、Stalled Resumption；H4 才能稱作自主長期運作。

ChatGPT 的 Agent Control Plane MCP 尚未驗證可連線；不能宣稱遠端已派送。
