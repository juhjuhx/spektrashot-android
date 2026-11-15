# R97 Autonomous TODO — SpektraShot R9.7 Engineering Preview

**Rebuilt from measured evidence** at source SHA `20028ae`
(2026-11-15 02:50 +08:00). The previous version of this file marked
`R97-01` as ACTIVE and every later task as READY, which had been untrue
since PR #31 opened. States below are what the repository, the JUnit XML,
the APK and the emulator actually show — not what a previous plan said.

Evidence sources: `git log 8e019467..HEAD`, `app/build/test-results/testDebugUnitTest/*.xml`,
`AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/APK_RECEIPT.md`,
`/d/666/.spektrashot/logs/R97-QA-*.log`.

| Task | Pri | State | Evidence | Next exact action |
|---|---|---|---|---|
| R97-01 Contact Sheet retry atomic page state | P0 | **DONE** | `ContactSheetUpsertTest` 17 tests; commit `c69cc61` | — |
| R97-02 Contact Sheet first-export/retry consistency | P0 | **DONE** | `ContactSheetResultConsistencyTest` 9 tests; commit `e90af0e` | — |
| R97-03 Native session lifecycle / JNI ownership | P0 | **DONE** | `SessionBusyGuard` on 8 JNI entry points; commit `116680d` | — |
| R97-04 Room v3→v4 migration | P0 | **DONE (compile)** | `MIGRATION_3_4`; instrumentation covered by migration tests; commit `3dec85b` | — |
| R97-05 Full roll export/recovery | P0 | **DONE** | `FilmRollRepository.exportRoll/recoverRoll`; commit `c0c05ed` | — |
| R97-06 Memory budget | P0 | **DONE** | `MemoryBudgetControllerTest` 8 tests; commit `68790c6` | — |
| R97-07 Material 3 / camera control truth | P1 | **DONE** | `CameraControlStatePolicy`; requested vs confirmed separated; commit `911a835` | — |
| R97-08 Crop fidelity | P1 | **DONE** | `CropSpec.calculate` delegates to `AspectRatioPolicy.centerCrop`; commit `5d48477` | — |
| R97-09 Emulator verification | P0 | **DONE** | emulator-5554 API 34; instrumentation OK (47 tests) at `20028ae` | — |
| R97-10 CI status | P1 | **EXTERNAL** | Root cause confirmed from the GitHub check-run annotation: "The job was not started because recent account payments have failed or your spending limit needs to be increased." Job completes in 2 s with zero steps | Owner restores Actions billing. Separately, the token lacks `workflow` scope so `ci.yml` is not editable |
| R97-11 APK | P0 | **DONE** | `e0b67214…ee5cbb`, 84,969,575 bytes, debug key, INTERNAL_TEST_ONLY; `APK_RECEIPT.md` §7 | — |
| R97-12 D:/666 consolidation | P2 | **DONE (index only)** | 10/10 backup SHA-256 match; 11 worktrees intact; `D666_CONSOLIDATION_VERIFICATION.md` | Relocation remains PENDING_RELOCATION by design |
| R97-C01 Export source selection | P0 | **DONE** | `FilmRollExportSourceTest` 12 tests; commit `ab649bb` | — |
| R97-C02 Durable atomic export + sidecar | P0 | **DONE** | `ExportSidecarJsonTest`; commit `489cc79` | — |
| R97-C03 Export state ≠ development state | P0 | **DONE** | `ExportStatePolicy`; commit `f3d786e` | — |
| R97-C04 Stale `.partial` cleanup | P0 | **DONE** | `RollRecoveryResult.stalePartialsRemoved`; commit `9431e20` | — |
| R97-C05 Deterministic Contact Sheet page files | P0 | **DONE** | `ContactSheetOutputNaming`; commit `6c9adf9` | — |
| R97-C06 `close()` holds JniTransactionLock | P0 | **DONE** | `SessionClosePolicyTest` 9 tests; commit `3252054` | — |
| R97-P0-01 Never export RAW as `.jpg` | P0 | **DONE** | `ExportStatePolicy.exportSourceFor`; commit `9ec121d` | — |
| R97-P0-02 Reclaim stale metadata placeholders | P0 | **DONE** | `placeDisposition`; commit `eb7ec11` | — |
| R97-P0-03 Export asset identity verification | P0 | **DONE** | `ExportIdentityPolicy` 13 tests; commit `9ec121d` | — |
| R97-P0-04 Fault-injection regression | P0 | **DONE** | `ExportFaultInjectionTest` 16 tests; commit `6c5a608` | — |
| R97-P1-01 Single Contact Sheet result source | P0 | **DONE** | `deriveExportResult`; commit `705db05` | — |
| R97-P1-02 Truncated JPEG rejected | P0 | **DONE** | `JpegIntegrity` 14 tests; commit `2b75621` | — |
| R97-P1-03 Strict metadata types/ranges | P0 | **DONE** | `MetadataValidation` 19 tests; commit `c97408b` | — |
| R97-M01 Memory budget device-aware | P1 | **DONE** | `initialiseFromContext`, `consecutiveOomCount`; commit `bdb5108` | — |
| R97-OCR-01/02 Review + fixes | P1 | **DONE** | `.opencodereview/rule.json` 12 rules; F1/F2 fixed; commit `dfa3509` | — |
| R97-QA-01 Publish ownership protocol | P0 | **DONE** | `PublishOwnershipPolicyTest` 12 tests; commit `38c92ec` | — |
| R97-QA-02 On-device product regression | P0 | **DONE** | `ProductRegressionInstrumentedTest` 8 tests; instrumentation OK (34); commit `20028ae` | — |
| R97-V8-T1 Metadata publication TOCTOU | P0 | **DONE** | `withPublishLock` (ReentrantLock + FileLock); `PublishOwnershipPolicyTest` 15 tests, +5 API 34 instrumented; commit `d739e42` | — |
| R97-V8-T2 Real-JNI two-session acceptance | P0 | **DONE** | `NativeSessionOwnershipInstrumentedTest` 6 tests against real Vulkan sessions; commit `efd003c` | — |
| R97-V8-T3 Crop authority unification | P1 | **DONE** | `CropAuthorityBoundaryTest` 16 tests; `OutputComposition` delegates to `centerCropForAspect`; commits `da05c7e`, `20028ae` | Geometry only; pixel-level proof arrived in R97-V9-T2 |
| R97-V8-T5 OCR rule review + single epsilon | P1 | **DONE** | `ocr delegate` local mode; found duplicate `0.0001f`; commit `20028ae` | — |
| REC-03 Checkpoint / auto-resume | P1 | **DONE** | `.agent-state/CHECKPOINT.json` + `scripts/resume_from_checkpoint.sh`, drift detection exercised | — |
| INT-01 Final provenance | P0 | **DONE** | `SOURCE_PROVENANCE_MATRIX.md` rebuilt: 61 commits, blob SHAs, ADDED vs PRE-BASE origin | — |
| INT-02 Independent PR verdict | P0 | **EXTERNAL** | ChatGPT review has not been granted | Owner must obtain ChatGPT CODE APPROVED; this agent must not self-approve or merge |
| TASK 08 Vulkan perf | P1 | **DEVICE_PENDING** | No X200 Pro / MIAD01 | Owner must attach hardware; no percentage will be claimed without measurement |
| Level B device acceptance | P0 | **DEVICE_PENDING** | Same | Same |
| R97-V9-T1 F05-B pixel substitution + double close | P0 | **DONE** | `NativePixelSubstitutionInstrumentedTest` 6 tests (RED: "A received B's pixels"); found and fixed double-close SIGABRT; commit `3a3fc76` | Vulkan backend still DEVICE_PENDING |
| R97-V9-T2 Crop pixel-level acceptance | P1 | **DONE** | `CropPixelAcceptanceInstrumentedTest` 10 tests, coordinate-coded pixels (RED: 4030x4000 off by 30px at 0.01f); commit `e583014` | Real-camera viewfinder vs export framing DEVICE_PENDING |
| R97-V9-T3 Process-death lock release | P0 | **DONE** | `ProcessDeathWriter/RecoveryInstrumentedTest` + `scripts/process-death-acceptance.sh`; RED: 3 of 6 fail on tombstone behaviour; commit `d4f72dc` | Killed between rename and sidecar not covered |
| R97-V9-T4 ART OOM protocol + ART heap measurement | P0 | **IMPLEMENTED_UNVERIFIED** | `ART_OOM_DEVICE_PROTOCOL.md` + `MemoryPressureInstrumentedTest` 6 tests; commit `66c8aca` | SPK-P0-001 stays unverified: original failure was on a real device, none attached |
| R97-V9-T5 Gate + review of the V9 diff | P0 | **DONE** | JVM 736/736, Lint PASS, native PASS, assembleDebug PASS, instrumentation OK (79); 2 low-severity findings fixed; commit `2f0042c` | — |
| R97-V9-T6 Ledger/checkpoint/crop doc rebuild | P1 | **DONE** | 25 defects (21 FIXED_AND_VERIFIED); stale 0.01f text corrected; commit `13093f5` | — |
| R97-V10-P0-01 Engine double close | P0 | **DONE** | `EngineDoubleCloseInstrumentedTest` 9 tests; `EngineInfo` registry with deferred destroy; RED: `FORTIFY: pthread_mutex_lock called on a destroyed mutex`; commit `3e4548e` | Full Vulkan device teardown unproven — no device |
| R97-V10-P0-02 Seven unguarded JNI methods | P0 | **DONE** | `SessionLifecycleInstrumentedTest` 11 tests; `SessionBusyGuard` now on all 14 mutating entry points; RED: `progressJson() on a closed session must fail closed`; commit `3e4548e` | The CLOSING-window interleaving is not directly exercised |
| R97-V10-P1-01 `nativeRenderToBuffer` bounds | P1 | **FIXED_BUT_DEAD_API** | Bound now recomputed from the render result; commit `3e4548e` | **No caller exists** — `grep` and `git log -S` both find none, so no RED test can fail. Removal is the recorded follow-up |
| Final progress report | P0 | **DONE** | `AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/R97_FINAL_PROGRESS_REPORT.md` | — |
| R97-V11-P0-01 Engine query use-after-free | P0 | **DONE** | `EngineQueryCloseRaceInstrumentedTest` 6 tests; `EngineUseGuard` makes check+use one step; RED: `FORTIFY: pthread_mutex_lock called on a destroyed mutex`, SIGABRT in `Thread-4`; commit `7bd14dc` | Destroy ordering vs Vulkan teardown unproven — no device |
| R97-V11-P1-02 Failed open leaked the engine | P0 | **DONE** | `FailedSessionOpenInstrumentedTest` 4 tests; `engineUnreserveSession` now runs the release check; RED snapshot `openSessions:0 closing:true destroyed:false`; commit `7bd14dc` | Needs `nativeSetOpenDelayMs` to reproduce deterministically (inert in shipped code) |
| R97-V11-P1-03 Checkpoint/handoff drift | P1 | **DONE** | `resume_from_checkpoint.sh` names four SHAs and judges each by relationship to HEAD; negative case exit 3; commit `89f60fa` | — |
| R97-V11 review: dead predicate removed | P1 | **DONE** | `engineIsUsable()` had zero call sites after the fix and is a predicate that cannot outlive its lock — deleted; commit `89f60fa` | — |
| R97-V11-P1-04 Test hooks had the wrong scope | P2 | **DONE** | `setQueryDelayMsForTesting`/`setOpenDelayMsForTesting` were instance methods over a process-global atomic; made `static`, plus an `@After` that zeroes both regardless of outcome; commit `04b40a9` | — |
| V12-C3 Manual ISO / shutter / focus | P1 | **NOT_STARTED** | Nothing in `app/src/main` writes `SENSOR_SENSITIVITY` or `CONTROL_AE_MODE_OFF`; `FilmRecipe.shutterSpeed` is a label, not a camera control | Needs its own worktree + stacked PR declaring dependency on #31; real-camera verification is DEVICE_PENDING |
| V12-C4 Upstream comparison | P2 | **NOT_STARTED** | No file mentions SAINTTaiYi/Spektrafilm-android/jetpack-camera-app/GrapheneOS | Research doc only; no percentage claims without measurement |


## What this file will not claim

- No merge has been performed. PR #31 remains an open draft with
  `reviewDecision` empty.
- No performance number is claimed. `VULKAN_PERF_UNMEASURED` stands until
  real hardware is attached.

- CI is not green and it has never run. The cause is measured, not guessed:
  every `build` check run completes in ~2 s with zero steps and carries the
  annotation *"The job was not started because recent account payments have
  failed or your spending limit needs to be increased."* That is an Actions
  billing/quota block. The token's missing `workflow` OAuth scope is a
  **separate** limitation — it blocks editing `ci.yml`, it does not block
  running it. Local gates are the evidence here, and they are labelled as
  local gates.
