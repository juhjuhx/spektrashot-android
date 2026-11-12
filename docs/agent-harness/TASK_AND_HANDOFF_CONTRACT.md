# Task / Handoff JSON 契約 v1

此契約讓不同 LLM 和 DSH 子程序在不共享對話歷史的情況下繼續工作。所有欄位**必須來源可追溯**，不認 Worker 自己宣稱的 PASS。

## Task Packet（開工前）

\`\`\`json
{
  "schemaVersion": 1,
  "taskId": "SPK-R97-C1-METADATA-ATOMIC",
  "kind": "bugfix",
  "riskLevel": "critical",
  "mode": "long_cycle",
  "repo": "juhjuhx/spektrashot-android",
  "worktree": "D:/666/spektrashot-r95",
  "branch": "feat/r9-5-c1-s2-roll-ownership",
  "baseSha": "8604785ad99a2aa1abaab85f840e5a0943b48978",
  "allowedPaths": [
    "app/src/main/java/com/spektrashoot/app/library/PendingCapturePolicy.kt",
    "app/src/androidTest/java/com/spektrashoot/app/PendingMetadataAndroidInstrumentedTest.kt"
  ],
  "acceptance": [
    "Reader never sees partial metadata",
    "No clobber with concurrent writers",
    "Process-death recovery preserves originals",
    "Focused Android test and full JVM/Lint/Build run"
  ],
  "dependsOn": [],
  "sourceRefs": [
    "https://github.com/juhjuhx/spektrashot-android/pull/21",
    "https://github.com/juhjuhx/spektrashot-android/issues/24"
  ],
  "nextExactAction": "Create failure injection showing createNewFile final target is visible before fsync."
}
\`\`\`

這是歷史實例：**執行前必須重新核對 baseSha**，不能用它覆蓋已更新的分支。

## 完成 slice 時 Durable Handoff（交棒前）

\`\`\`json
{
  "schemaVersion": 1,
  "contextVersion": 1,
  "taskId": "SPK-R97-C1-METADATA-ATOMIC",
  "status": "IMPLEMENTED_PARTIAL",
  "repo": "juhjuhx/spektrashot-android",
  "worktree": "D:/666/spektrashot-r95",
  "branch": "feat/r9-5-c1-s2-roll-ownership",
  "headSha": "ACTUAL_40_HEX_SHA_AFTER_WORK",
  "dirtyPaths": [],
  "modelRoute": {"profile": "strong", "provider": "VERIFIED_ID", "model": "VERIFIED_ID", "reasoningEffort": null},
  "completedSlice": "One atomic publication behavior",
  "changedPaths": [],
  "commandsExecuted": [
    {"command": "./gradlew :app:testDebugUnitTest", "exitCode": 0, "testCount": null, "evidencePath": "app/build/test-results/testDebugUnitTest/"}
  ],
  "decisions": [],
  "invariants": ["Never delete originals", "No force push", "No unauthorized merge"],
  "openDefects": ["SPK-P0-001", "SPK-P0-002"],
  "blockers": [],
  "lastFailure": null,
  "nextExactAction": "Add Android test for interrupted publish",
  "expectedResult": "Target file never exists in incomplete state",
  "evidenceUrls": [],
  "timestamp": "ACTUAL_TIMESTAMP"
}
\`\`\`

### Fail-closed 規則

- \`headSha\` 必須是由 Git 取得的 40 HEX，不接受示意值；缺失時 \`HEAD_UNVERIFIED\`，不得寫 \`IMPLEMENTED_AND_VERIFIED\`。
- PASS 的每項測試需保存實際執行指令、exit code、JUnit case count、log 路徑、測試環境。若 testCount 來源是 Gradle actionable tasks，值必須保持 null。
- \`ROUTING_BLOCKED\`、\`CI_ROOT_CAUSE_UNVERIFIED\`、\`DEVICE_PENDING\`、\`PERF_UNMEASURED\` 不能被 Session Compaction 改寫為 PASS。
- 外部產物大於 Context 的只記檔案路徑、Hash 與引用；含憑證與照片的路徑不得上傳。
- 同時工作的不同 Worktree 可以有不同 HEAD；\`NEXT_AGENT_HANDOFF.json\` 必須指明 **哪個 Worktree** 的 HEAD。不得直接覆寫其他 Worktree 的 State。
- 工作站重開後，先核對 Git 事實與測試證據，再將 stale checkpoint 標記 \`RECONCILIATION_REQUIRED\`。
