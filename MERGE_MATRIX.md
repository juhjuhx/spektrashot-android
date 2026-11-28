# MERGE_MATRIX.md

**Generated**: 2026-11-17T00:28:00+08:00
**Revised**: 2026-11-17T03:00:00+08:00 — patch-parity audit added; sequential Phase 1 plan marked SUPERSEDED
**Branch**: feat/r9-8-c4-engineering
**HEAD**: 1263e0a9fda1b25f4c845e8cfc65766a11f3bf6b
**Purpose**: Document PR merge order dependencies, conflict resolution strategy, and post-merge verification gates for #21→#34 sequence.

---

## Current PR States (from GitHub API)

| PR | Title | Base | Head SHA | State | Draft | Review Decision |
|----|-------|------|----------|-------|-------|-----------------|
| #21 | R9.5-C1-S2: wrong-roll ownership + snapshot integrity + orphan reconcile | main | 7a0e0539e0ee16ac896f271e8bc3712c5e22bb39 | OPEN | false |  |
| #22 | R9.5-C2-A F-03: Contact Sheet full-roll multi-page export | main | d93697960b687a94392677b48a518c71b3505819 | OPEN | false |  |
| #23 | F-05: JniTransactionLock for process-level Render→Copy→End JNI atomicity | main | ea06d3d7c16bcadab6423db1e926e08af2e52fb5 | OPEN | false |  |
| #25 | feat(ui): Material 3 adaptive layout, unified CropSpec and persistent regression ledger | main | 0d1478c71a9c836ca049ca423a960625ed1fd567 | OPEN | false |  |
| #26 | R9.7 DSH Builder Harness: model routing, durable context and AGENTS contract | main | 794968610af242a162af404353219052c6d24709 | OPEN | false |  |
| #28 | R9.7 T03: OOM Memory Budget — process-level admission gate | main | eff0d56dddaf970c226593d036dab52715417a46 | OPEN | false |  |
| #29 | TASK 05: F-03 Contact Sheet multi-page + Room v4 migration | main | 0fe221ad8e46b6f82a3f499e28322e88929ed816 | OPEN | false |  |
| #30 | R9.7 TASK 09: Integration Gate — all 7 PRs combined, full build+test+APK | main | 9239126b7735c5f561f41197efe25d8db3a730c3 | OPEN | false |  |
| #31 | feat: R9.7 integration recovery branch (draft) | main | e66db8faad5e3af2700157bf4656a2ae9f8bd0f4 | OPEN | true |  |
| #32 | R9.8-C3: manual camera control (ISO / shutter / focus) reaching the hardware | feat/r9-7-integration-recovery | 86dfcffdc6819df8a0c7985c56da497234f0de72 | OPEN | true |  |
| #33 | R9.8-C4: upstream compatibility research (5 projects, 14 dimensions, 2 candidates) | feat/r9-7-integration-recovery | e56b41db4697ae8861681d587b730f806845a75c | OPEN | true |  |
| #34 | R9.8-C4: export memory admission + native pool reclaim | feat/r9-8-manual-camera | 1263e0a9fda1b25f4c845e8cfc65766a11f3bf6b | OPEN | true |  |

---

## Patch-Parity Audit — read before any merge plan

**Executed 2026-11-17 with `git cherry HEAD origin/<branch>` against every legacy branch.** `git cherry` reports `-` for a commit already present in HEAD in patch-equivalent form, `+` for one that is not.

| PR | Branch | Patch-equivalent | Unique commits |
|----|--------|------------------|----------------|
| #21 | feat/r9-5-c1-s2-roll-ownership | **0** | 19 |
| #22 | feat/r9-5-c2-a-contact-sheet | **0** | 9 |
| #23 | feat/r9-5-c2-b-jni-serialization | **0** | 2 |
| #25 | feat/r9-6-m3-adaptive-ui | **0** | 17 |
| #26 | feat/r97-dsh-builder-harness-contract | **0** | 18 |
| #28 | feat/r9-7-t03-oom-memory-budget | **0** | 19 |
| #29 | feat/r9-7-t05-roll-develop-export | **0** | 35 |
| #30 | feat/r9-7-integration-gate | **0** | 10 |

**No legacy commit is patch-identical to anything in HEAD.** Their work was folded into the `feat/r9-7-integration-recovery` line by hand rather than by merging, so git still sees every legacy commit as unique.

Consequence: **the sequential Phase 1 plan below is wrong and is retained only as history.** Merging #21→#22→#23→#25→#26→#28→#29→#31→#30 in order would replay superseded implementations on top of the corrected ones — the exact failure this audit exists to prevent. Do not execute it.

The correct disposition for #21–#30 is a maintainer decision: **close them as superseded by the #31 line**, or cherry-pick specific still-wanted work. Neither is an agent action.

---

## Merge Order & Dependencies (SUPERSEDED — retained as history)

> The plan in this section predates the patch-parity audit above and contradicts it. Kept so the record of the earlier reasoning survives; **do not act on it.**

### Phase 1: R9.5/R9.7 Core (SUPERSEDED)
| Order | PR | Target Base | Dependencies | Blockers |
|-------|-----|-------------|--------------|----------|
| 1 | #21 | main | None | ChatGPT CODE APPROVED (G1/G2/G3 pending) |
| 2 | #22 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; P1 pageIndex alignment pending #21 |
| 3 | #23 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; JNI JniTransactionLock |
| 4 | #25 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; UI ViewModel wiring (commit 0d1478c) |
| 5 | #26 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; DSH Harness contract |
| 6 | #28 | feat/r9-7-integration-recovery | #21 merged | ChatGPT CODE APPROVED; MemoryBudgetController |
| 7 | #29 | feat/r9-7-integration-recovery | #21, #22 merged | ChatGPT CODE APPROVED; Contact Sheet Room v4 (commit 5311613) |
| 8 | #31 | feat/r9-7-integration-recovery | #21-#29 merged | ChatGPT CODE APPROVED; Integration Recovery (commit e66db8fa) |
| 9 | #30 | feat/r9-7-integration-recovery | #21-#29 merged | ChatGPT CODE APPROVED; 18-file incomplete integration — **#30 has head 9239126, #31 has head e66db8fa; DO NOT mechanically merge #30→#31** |

### Phase 2: C3/C4 Advanced (feat/r9-8-manual-camera base)
| Order | PR | Target Base | Dependencies | Blockers |
|-------|-----|-------------|--------------|----------|
| 10 | #32 | feat/r9-7-integration-recovery | Phase 1 complete (#31 merged to feat/r9-7-integration-recovery) | ChatGPT CODE APPROVED; C3 Manual Camera (C3-01 to C3-05) |
| 11 | #34 | feat/r9-8-manual-camera | #32 merged | ChatGPT CODE APPROVED; C4 + V14-V17 (this branch, feat/r9-8-c4-engineering) |
| 12 | #33 | feat/r9-7-integration-recovery | Independent (research) | ChatGPT CODE APPROVED; upstream research doc only |

---

## Corrected Merge Order (replaces the above)

The PRs are stacked, not a flat list against `main`:

```
main
 └── #31  feat/r9-7-integration-recovery
      ├── #32  feat/r9-8-manual-camera
      │    └── #34  feat/r9-8-c4-engineering   ← current work
      └── #33  docs/r9-8-c4-upstream            ← sibling of #32, independent
```

| Order | PR | Target | Prerequisite |
|-------|-----|--------|--------------|
| 0 | — | — | **Independent review of #34.** Nothing merges before this. |
| 1 | #31 | main | review approved |
| 2 | #32 | main (retarget after #31) | #31 merged |
| 3 | #34 | main (retarget after #32) | #32 merged |
| 4 | #33 | main | independent — docs only |
| — | #21–#30 | — | **close as superseded; do not merge** |

See `docs/V18/V18_PR_REVIEW_MATRIX.md` for the full audit including file-level parity tables.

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
- [ ] JVM tests ≥ 1067 PASS (current baseline, executed)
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
- [ ] JVM tests ≥ 1067 PASS (no regression)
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
- [ ] #31 → #32 → #34 merged in stacked order; #33 independent; #21-#30 closed as superseded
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
