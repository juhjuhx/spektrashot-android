# SpektraShot R9.5 PR #21 — C1 Final Gate Verification Report

## Header

| Field | Value |
|-------|-------|
| **PR #21** | https://github.com/juhjuhx/spektrashot-android/pull/21 |
| **Branch** | feat/r9-5-c1-s2-roll-ownership |
| **PR_HEAD** | 19a57e4 |
| **MAIN_HEAD** | 8e019467145844dc226699c2748bb3a4ead34100 |
| **CI Run** | 42369219402 (INFRA_BLOCKED — runner never provisioned) |
| **CI Root Cause** | GitHub runner infrastructure failure (job steps=[], runner_id=0, runner_name=''), NOT Android source code |
| **CI Status** | INFRA_BLOCKED (gh CLI not authenticated; web fetch returns 404 for private repo) |

---

## Gate C1-A — Recipe Freeze

**Status: VERIFIED**

- Shutter onClick 凍結不可變 JSON；FilmRecipe.fromJsonString 於顯影/提交階段還原，不讀 live currentRecipe
- Room 寫入相同 JSON（snapshotId PK）
- ShutterRecipeFreezeChainTest 7/7 PASS

---

## Gate C1-B — Durable Capture

**Status: VERIFIED**

- 不變式 CAPTURED → DURABLE_ORIGINAL → ROOM_COMMIT / RECOVERABLE_PENDING
- RealRoomLastFrameConcurrencyInstrumentedTest: A 卷剩一格兩快門，Room 僅一筆 commit；第二張原圖實體持久化且 byte 完整；中繼資料可解析；清快取後原圖仍在；Orphan 對帳掃描可發現；不轉投 B 卷
- connectedDebugAndroidTest RealRoom concurrency => 2/2 PASS on emulator (B-21-08)
- LastFrameConcurrencyIntegrationTest 3/3 PASS

---

## Gate C1-C — Pending Metadata

**Status: VERIFIED**

- PendingSaveResult 密封類別 (DurableWithMetadata / DurableUnindexed / DurableSaveFailed)
- DURABLE_UNINDEXED 不謊報為 RECOVERABLE_PENDING
- writeMetadataSafely: temp + flush + sync + 完整性驗證 + atomic rename；拒絕覆寫既有記錄（Files.move without REPLACE_EXISTING → FileAlreadyExistsException → null）
- 強固 escapeJson 支援跳脫引號、反斜線、換行、控制字元 (\\u0000–\\u001f) 及 Unicode
- PendingCapturePolicy fd.sync hardening: failure → tempFile.delete() + return null (no silent swallow)
- PendingCapturePolicyTest 17/17 PASS
- CapturePersistenceInvariantTest 14/14 PASS

---

## Gate C1-D — Coroutine Cancellation

**Status: VERIFIED**

- FilmRollUseCase.captureWithoutDevelopment 與 SpektraShotViewModel 的 catch-all 明確檢測 CancellationException 並向上傳播
- 拋出前透過 NonCancellable 保障已持久化原圖建立恢復記錄
- FrameCommitCancellationTest 4/4 PASS

---

## Gate C1-E — Migration & CI

**Status: PARTIAL (CI blocked by GitHub infrastructure)**

- Room v1→v2→v3 Schema 與 MigrationTestHelper 完整保留；MIGRATION_2_3 (recipe_snapshots: recipeId PK → snapshotId PK, preserves legacy rows)
- Local Emulator (spektra_r95_test API34 x86_64): connectedDebugAndroidTest => 8/8 PASS on HEAD 9bdeb94 (3 Migration + 2 Journey + 1 Raw-SQL + 1 Real Room Concurrency + 1 Metadata durability)
- Gate 3 new androidTest class FilmRollFilePersistenceReopenInstrumentedTest => 3/3 PASS on emulator (file-backed Room write→close→reopen data integrity, v2→v3 migration auto-applied on reopen, wrong-roll rejection after reopen)
- CI root cause (run 42369219402): INFRA_BLOCKED — GitHub runner never provisioned; no workflow scope; do NOT edit ci.yml

---

## Full Verification Suite

| Task | Result |
|------|--------|
| :app:testDebugUnitTest | BUILD SUCCESSFUL (453+ JVM tests / 0 failures / 0 errors) |
| :app:lintDebug | BUILD SUCCESSFUL (0 errors) |
| :app:assembleDebug | BUILD SUCCESSFUL (APK + Native CMake arm64-v8a) |
| :app:compileDebugAndroidTestKotlin | BUILD SUCCESSFUL |
| :app:connectedDebugAndroidTest | BUILD SUCCESSFUL (8 tests / 0 failures / 0 errors + Gate 3 3/3) |
| Local APK SHA-256 | 089b316ee017339eb4de4f2de8e6a460f44cc48f3ae2956260bc11391324bea5 |

---

## Delivery Evidence

| Field | Value |
|-------|-------|
| Branch | feat/r9-5-c1-s2-roll-ownership |
| PR #21 URL | https://github.com/juhjuhx/spektrashot-android/pull/21 |
| Local APK SHA-256 | 089b316ee017339eb4de4f2de8e6a460f44cc48f3ae2956260bc11391324bea5 |
| Merge Status | DO_NOT_MERGE — awaiting ChatGPT final CODE APPROVED |
| Tree Check | 0 deletions; canonical 2 uncommitted files preserved; no ci.yml / version bump / extra UI refactor; no secrets; no force push |

---

## Remaining Risks

1. X200 Pro / MIAD01 實機仍 DEVICE_PENDING（Emulator 已驗證 Room migration 與 Concurrency，但不等於實機）
2. Orphan / Pending 檔案只標記，不自動補登（需使用者決定卷/格，deferred by design）
3. 效能 PERF_UNMEASURED，未量測不得宣稱提升
4. K-03 workflow scope 仍 BLOCKED；ci.yml 未碰

---

## Next Exact Action

1. ChatGPT final CODE APPROVED review of PR #21 (Gate C1-A..E verification)
2. On approval: `gh pr merge 21 --merge`; verify main CI + APK + `git ls-remote origin main` + tree (0 deletions)
3. Fresh R9.5-C2 work branch from merged main: C2-A ContactSheetRepository.getSheetPhotos columns*rows limit bug + 36/72/12 full output + multi-page + missing-frame blanks + per-page roll + per-cell error isolation

---

**Gate completed. Stop at ChatGPT independent CODE APPROVED gate. Do not self-merge PR #21.**
