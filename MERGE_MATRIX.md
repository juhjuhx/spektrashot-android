# MERGE_MATRIX.md

**Generated**: 2026-11-16T23:10:00+08:00
**Branch**: feat/r9-8-c4-engineering
**HEAD**: b7ed2aa8660a843c728e8e6867413b384782c390
**Purpose**: Document PR merge order dependencies, conflict resolution strategy, and post-merge verification gates for #21→#34 sequence.

---

## Merge Order & Dependencies

### Phase 1: R9.5/R9.7 Core (main branch targets)
| Order | PR | Target Base | Dependencies | Blockers |
|-------|-----|-------------|--------------|----------|
| 1 | #21 | main | None | ChatGPT CODE APPROVED (G1/G2/G3 pending) |
| 2 | #22 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; P1 pageIndex alignment pending #21 |
| 3 | #23 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; JNI JniTransactionLock |
| 4 | #25 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; UI ViewModel wiring (commit 0d1478c) |
| 5 | #26 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; DSH Harness contract |
| 6 | #28 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; MemoryBudgetController |
| 7 | #29 | feat/r9-7-integration-recovery | #21, #22 merged | ChatGPT CODE APPROVED; Contact Sheet Room v4 (commit 5311613) |
| 8 | #30 | feat/r9-7-integration-recovery | #21-#29 merged | ChatGPT CODE APPROVED; 18-file incomplete integration — DO NOT mechanically merge #30→#31 |
| 9 | #31 | feat/r9-7-integration-recovery | #21-#29 merged | ChatGPT CODE APPROVED; Integration Recovery (commit 8850cf3, JVM 487/487) |

### Phase 2: C3/C4 Advanced (feat/r9-8-manual-camera base)
| Order | PR | Target Base | Dependencies | Blockers |
|-------|-----|-------------|--------------|----------|
| 10 | #32 | feat/r9-8-manual-camera | Phase 1 complete | ChatGPT CODE APPROVED; C3 Manual Camera (C3-01 to C3-05) |
| 11 | #34 | feat/r9-8-manual-camera | #32 merged | ChatGPT CODE APPROVED; C4 + V14-V17 (this branch, feat/r9-8-c4-engineering) |

---

## Conflict Resolution Strategy

### Known Conflict Zones

| Zone | Files | Strategy |
|------|-------|----------|
| **FilmRollRepository.kt** | #21, #31, #34 | Sequential merge (#21→#31→#34); each adds non-overlapping methods (AtomicFrameCommitter, exportRoll/recoverRoll, existingSessionActive). No same-line conflicts expected. |
| **ContactSheetRepository.kt** | #22, #29, #31 | Sequential merge; #22 adds multi-page, #29 adds Room v4 schema, #31 fixes upsert logic. Verify mergeByPageIndex/recalcOverallStatus not duplicated. |
| **RenderCoordinator.kt** | #23, #28, #31, #34 | High conflict risk. #23 adds JniTransactionLock, #28 wires MemoryBudgetController, #31 updates BatchDevelopmentCoordinator caller, #34 adds existingSessionActive + NativePoolTrimPolicy. **Manual merge required** — review each hunk. |
| **SpektraLabEngine.java** | #23, #31, #34 | #23 adds sessionHandle to JNI, #34 updates nativeCopyArgbRange signature. Sequential merge (#23→#34); verify nativeCopyArgbRange signature consistency. |
| **spektralab_jni.cpp** | #23, #34 | #23 adds JniTransactionLock (process-level), #34 adds g_result_session ownership + mutex + spk_trim_pool. **Manual merge required** — different concern layers but same file. |
| **build.gradle.kts** | #26, #31, #34 | #26 DSH contract, #31 schema v4, #34 gitHeadSha() worktree-aware. Sequential merge; each modifies different sections. |
| **FilmRollDatabase.kt** | #29, #31 | #29 adds MIGRATION_3_4, #31 adds migration test. Complementary. |
| **app/schemas/4.json** | #29, #31 | #29 creates v4.json with pageErrors, #31 uses it. No conflict. |

### Resolution Protocol

1. **Always merge in declared order** — never skip or reorder
2. **For each PR**: 
   - Fetch latest target base
   - Create local merge branch: `git checkout -b merge-pr-XX <target-base>`
   - `git merge origin/pr-XX-branch` (or equivalent)
   - **Resolve conflicts manually** — never use `git merge -X ours/theirs` blindly
   - Run full gate: `./scripts/ci-local.sh`
   - Only push merge result if ALL GATES PASS
3. **Never force push** — use merge commits, preserve history
4. **No self-approve** — every merge requires ChatGPT CODE APPROVED on the PR

---

## Post-Merge Verification Gates

### After Each PR Merge
```bash
# 1. Update worktree to new main/feat branch HEAD
cd /d/666/spektrashot-canonical
git fetch origin
git checkout <target-branch>
git pull origin <target-branch>

# 2. Run local CI gate
./scripts/ci-local.sh

# 3. Verify specific PR deliverables
# (see PR Integration Map in SOURCE_PROVENANCE_MATRIX.md)

# 4. Update R95_RUN_STATE.json with new HEAD
```

### Phase 1 Completion Gate (after #31 merged to feat/r9-7-integration-recovery)
- [ ] All R9.5-C1, R9.7-C2 defects resolved (F-01 through F-05)
- [ ] JVM tests ≥ 1066 PASS (current baseline)
- [ ] Lint PASS
- [ ] Native build PASS
- [ ] assembleDebug PASS
- [ ] assembleRelease PASS
- [ ] Instrumentation tests on emulator: ≥ 142 tests, 0 failures (7 ProcessDeath skipped acceptable)
- [ ] APK installs and launches on emulator-5554
- [ ] R95_RUN_STATE.json updated with merge commit SHA

### Phase 2 Completion Gate (after #34 merged to feat/r9-8-manual-camera)
- [ ] All C3 manual camera tests PASS (C3-01 to C3-05)
- [ ] All C4/V14-V17 tests PASS (ExportSessionPolicy, NativePoolTrimPolicy, MemoryBudgetController, CopyScratchGuard)
- [ ] JVM tests ≥ 1066 PASS (no regression)
- [ ] Lint PASS
- [ ] Native build PASS
- [ ] assembleDebug PASS
- [ ] assembleRelease PASS
- [ ] APK installs and launches on emulator
- [ ] MainActivity displayed ≤ 6s
- [ ] Manual camera controls accessible (if activity in manifest)
- [ ] Darkroom navigation functional
- [ ] R95_RUN_STATE.json updated with merge commit SHA

### Final Main Merge Gate (feat/r9-8-manual-camera → main)
- [ ] Phase 1 + Phase 2 complete
- [ ] All PRs #21-#34 merged in order
- [ ] Full gate on main: `./scripts/ci-local.sh` PASS
- [ ] Release APK built, signed, SHA-256 recorded
- [ ] Emulator smoke test PASS
- [ ] ChatGPT CODE APPROVED on final merge PR
- [ ] User authorization for merge
- [ ] D:/666 consolidation re-verified
- [ ] R9.8 Engineering Preview tag created

---

## Conflict Scenarios & Resolutions

### Scenario: RenderCoordinator.kt merge conflict (#34 into post-#31)
**Likely conflicts**: 
- `existingSessionActive` logic (V15-P1-01 vs #31 BatchDevelopmentCoordinator caller)
- `NativePoolTrimPolicy` import and usage
- Memory budget ceiling calculation

**Resolution**:
```kotlin
// Keep V15-P1-01 logic (reads persistentSession)
val session = persistentSession
val existingSessionActive = session != null && !session.isClosed

// Keep #31 caller signature (added context parameter)
val result = renderExport(..., context)

// Add V17 NativePoolTrimPolicy call after export closes session
if (exportResult.allComplete) {
    NativePoolTrimPolicy.decide(...).also { decision ->
        if (decision.shouldTrim) {
            SpectralEngine.trimIdleMemory(decision.keepBytes)
        }
    }
}
```

### Scenario: spektralab_jni.cpp merge conflict (#34 into post-#23)
**Likely conflicts**:
- `g_result_mutex` vs `g_result_session` mutex
- `nativeCopyArgbRange` signature
- `spk_trim_pool` function

**Resolution**:
- Keep #23's `JniTransactionLock` (process-level ReentrantLock in Kotlin)
- Keep #34's `g_result_session` ownership + `g_result_mutex` (native-level mutex)
- They operate at different layers: Kotlin serializes sessions, native protects result slot
- Merge both mutexes; ensure lock ordering: Kotlin lock → native mutex (never reverse)
- `nativeCopyArgbRange(long sessionHandle, ...)` signature from #34
- `spk_trim_pool` from #34; #23 doesn't touch it

### Scenario: ContactSheetRepository.kt merge conflict (#31 into post-#22/#29)
**Likely conflicts**:
- `mergeByPageIndex` / `recalcOverallStatus` internal vs top-level
- `dao.insertContactSheet` vs `dao.updateContactSheet` first-create logic

**Resolution**:
- Use #31's fix: `dao.insertContactSheet` for first create (Room @Insert onConflict=REPLACE)
- Keep `mergeByPageIndex`/`recalcOverallStatus` as top-level internal (from #31)
- Preserve #22's `planPages` by max effective frameNumber logic
- Pre
