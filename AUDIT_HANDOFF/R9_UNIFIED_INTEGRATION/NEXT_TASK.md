# NEXT_TASK — R9.4 resume (supersedes the pre-merge R9 Unified Integration plan)

> STATUS (2026-11-05 22:50 +08:00): PR #16 was **CONDITIONALLY_APPROVED** by ChatGPT,
> its two blockers **P0-01** (durable asset filename collision) and **P1-02**
> (persistent storage location identification) were **FIXED** in commit
> `e433dde6759d1b02c63f2fd0f0afd7277d43c760`, CI `42042063225` SUCCESS, PR #16
> marked Ready and **MERGED** into main as the real 2-parent merge commit
> `2f5bda61e6e743d6e92dbe045a0091aeae0f8064` (parents `31b6c2b3d9e8` + `e433dde`).
> Main CI `42043681340` SUCCESS. K-01/K-02 resolved (do NOT stop for old docs).
> K-03 workflow scope remains BLOCKED_BY_PERMISSION and is NON-BLOCKING.

## For the independent auditor (ChatGPT) — post-merge verification
```sh
git fetch origin
git log --oneline --first-parent origin/main -6
git show --stat 2f5bda61e6e743d6e92dbe045a0091aeae0f8064   # merge commit, 2 parents
git diff 18f5628b8b9a93cffe49a66319fe9cb16d49eb2e..e433dde6759d1b02c63f2fd0f0afd7277d43c760 -- \
  app/src/main/java/com/spektrashoot/app/library/CaptureAssetPolicy.kt \
  app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt \
  app/src/test/java/com/spektrashoot/app/DurableAssetStoreCollisionTest.kt \
  app/src/test/java/com/spektrashoot/app/CaptureAssetPolicyTest.kt
```
Audit questions worth asking:
1. Does `Files.move()` (no `REPLACE_EXISTING`, no `ATOMIC_MOVE`) plus the pre-move
   `target.exists()` re-check truly guarantee "never overwrite an existing asset"
   under concurrent capture? (11 collision tests cover same-stamp, 8-thread,
   retry, DNG ext, multi-alternate, race-with-other-writer, reprocess.)
2. Does `isUnderPersistentRoot()` reject `externalCacheDir` and prefix-sibling
   temp dirs while allowing the two legitimate roots (external Pictures /
   app filesDir)? Does it preserve `DurableSaveResult.Success/Failure` and
   `canCommit()`?
3. Does INT-03 still keep one `applyToPixels` shared by Preview and Export
   (Master + R/G/B LUT composition), with old-recipe JSON compatibility?
4. Did any R9.3 feature (HighRes / MaxRes / Ultra HDR / DNG path) regress?
5. Is the merge tree `f207820ef3feb47113ae420bc6f30d691ee674ef` identical to the
   PR #16 head tree? (Verified: YES.)

## Completed since the previous checkpoint
- P0-01 + P1-02 fixed with TDD (RED 9/11 -> helper compile RED -> GREEN 48/48,
  full gate JVM 300/0/0/0, Lint 0 errors, assembleDebug, androidTest compile).
- PR #16 Ready -> merged (no force push, no squash). Main CI verified SUCCESS.
- PR #13/#14/#15 auto-closed as merged; integration comments posted on #12-#15.
  PR #12 kept OPEN/draft as LUNA technical source, comment posted, not merged.
- R9.4 branch `feat/r9-4-device-diagnostics` created from merged main.
- R9.4-A1: `BuildIdentityPolicy` (pure Kotlin, 15 tests), `BuildConfig.GIT_SHA`
  from real `.git/HEAD` (honest UNKNOWN on failure), versionCode 14 /
  `R9.4.0-alpha`, `buildIdentity` sub-object in DeviceDiagnostics JSON.
  Full gate: JVM 315/0/0/0, Lint 0 errors, APK `c13b38ac...`, applicationId
  `com.spektrashoot.app.debug` verified via `aapt2 dump badging`.

## For the owner — exact next action
1. **Finish R9.4-A1 delivery**: commit the 6 files listed in
   `.agent-state/R9_RUN_STATE.json` `nextExactAction`, push
   `feat/r9-4-device-diagnostics`, open a PR, watch CI SUCCESS.
   DO NOT commit `.github/workflows/ci.yml` or `SPEKTRASHOT_R8_建制報告.md`.
2. **R9.4-A2**: wire camera-page JSON export (`DeviceDiagnostics.exportToJsonFile`
   already exists + FileProvider ACTION_SEND in MainActivity) and display
   App Version / Build SHA / applicationId on the camera page; TDD the new UI
   state. Prepare one-click X200 Pro / MIAD01 JSON acceptance entry.
3. **R9.4-B/C/D** per `docs/R9_UNIFIED_INTEGRATION_REPORT.md` section 5 DAG:
   Camera Control Reliability (AF/AE/Zoom observed), Film Roll durability
   (orphan/partial reconciliation), Native Spectral Performance instrumentation
   (measured only, no fabricated percentages).
4. **Device acceptance (DEVICE_PENDING)**: install the versioned R9.4 APK on
   X200 Pro / MIAD01, run `docs/R9_3_ALPHA_ACCEPTANCE.md` section 7 adb scripts
   (parse the real applicationId, never hardcode), export both JSON reports.
   Do NOT uninstall an existing app on a signature mismatch — back up first.
5. **K-03 workflow (BLOCKED_BY_PERMISSION)**: edit
   `.github/workflows/ci.yml` via GitHub web UI using
   `integration/ci_androidtest_step.patch`, OR supply a `workflow`-scoped PAT.
   Exact steps: `integration/CI_ANDROIDTEST_STEP_README.md`. Non-blocking.

## Backlog (R9.4 / later)
- INT-05 contract decision: short Git SHA into `DeviceDiagnostics` (partly
  addressed by BuildIdentityPolicy.gitShaShort); evaluate the 9 unevaluated
  Luna test files against the 315-test mainline suite.
- Multi-frame NR / HDR bracketing / super-resolution (capability-gated, never
  blocking normal capture); RAW+JPEG HAL path; measured VMA/libyuv evaluation.
- R9.4-E Compose/ViewModel 收束 only in areas actually touched; no big rewrite.
