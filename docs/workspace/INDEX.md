# SpektraShot Workspace — INDEX

`D:/666/SpectraShot` is the single parent folder for this project. 
Everything below lives inside it; nothing project-related is left loose in `D:/666`.

## Where things are

| Path | What it holds |
|---|---|
| `repo/spektrashot-android/` | The primary clone. Holds `.git` and the shared object store for every worktree. |
| `worktrees/` | 19 linked worktrees, one per development line (see the table below). |
| `delivery/` | Packaged releases. `delivery/current/` holds the one current entry; `delivery/archive/` holds superseded ones. |
| `artifacts/` | Build outputs, historical APKs, logs, review evidence. |
| `docs/` | Cross-worktree documents: architecture, handoff, research. |
| `manifests/` | Machine-readable inventories (this file is generated from them). |
| `backups/` | Verified tarballs. `pre-relocation-20261125/` was taken immediately before the move. |
| `rollback/` | `RELOCATION_ROLLBACK.md` — exact undo steps for every move made. |
| `archive/` | Superseded snapshots kept for history, not for use. |
| `.agent-state/` | Agent handoff state. Read by the next session. |

## Worktrees

`ACTIVE` is the line currently under development. `CANONICAL` is the primary
clone that owns the object store. `BASELINE` is a detached clean worktree pinned
at a review anchor. `FROZEN` is a branch that will not receive new commits but
still backs a pull request. `PRESERVED` lines are kept intact because they carry
work that is not on `main`; they are not deleted and not reset. A preserved
worktree may be removed only after its branch is merged or explicitly abandoned
by the owner.

This table is generated from `git worktree list --porcelain` plus a live
`git status --porcelain` per worktree, not maintained by hand. `scripts/tests/test_workspace_index.py` fails if a row disagrees with git.

| Worktree | Branch | HEAD | Dirty | Status | Last commit |
|---|---|---|---|---|---|
| `repo/spektrashot-android` | `docs/r9-4-final-handoff` | `4e524df99` | 8 | CANONICAL | docs(r9.4): terminal handoff — mainline 7c63a83, R9.4-A1/A2/B delive |
| `r06-main-clean` | `(detached)` | `d89c050a3` | 0 | BASELINE | docs(R03): add section 2c engineering report with verified SHAs |
| `r06-main-final` | `r06-main-evidence` | `28fac38a2` | 0 | PRESERVED | docs(R06): correct the shipped handoff for the merged main |
| `r06-r99-integration` | `feat/r06-r99-integration` | `184a2dd58` | 0 | ACTIVE | merge(R06): bring the merged main (PR #34, 7718466) into the R9.9 in |
| `r95-c1-roll-ownership` | `feat/r9-5-c1-s2-roll-ownership` | `7a0e0539e` | 0 | PRESERVED | chore: update R95_RUN_STATE — C2-B F-05 JNI exportJpeg lock complete |
| `r95-c2-a` | `feat/r9-5-c2-a-contact-sheet` | `d93697960` | 0 | PRESERVED | fix(r9-5-C2-A/T04): Room v4 migration adds pageStatuses column |
| `r95-c2-b` | `feat/r9-5-c2-b-jni-serialization` | `ea06d3d7c` | 0 | PRESERVED | fix(r9-5-C2-B/F-05): Wrap exportJpeg in JniTransactionLock |
| `r95-roll-original-export` | `feat/r9-5-roll-original-export` | `6340386da` | 0 | PRESERVED | port(Issue #35): roll-original export naming/MIME policy from PR #12 |
| `r96-m3-adaptive-ui` | `feat/r9-6-m3-adaptive-ui` | `0d1478c71` | 0 | PRESERVED | feat(r9.7 TASK 06): Wire CameraUiState + DarkroomUiState into ViewMo |
| `r97-dsh-harness` | `feat/r97-dsh-builder-harness-contract` | `98661a821` | 0 | PRESERVED | chore(Issue #27): ignore Python bytecode caches from offline test ru |
| `r97-h2-dsh-router` | `h2/dsh-router-one-shot` | `7d670f5ad` | 1 | PRESERVED | docs(Issue#27 H2): honest SDK 0.2.2rc2 verification → WAIT_EXTERNAL |
| `r97-integration-gate` | `feat/r9-7-integration-gate` | `9239126b7` | 0 | PRESERVED | fix(TASK 09): ContactSheetEntity multi-page fields + remove local.pr |
| `r97-integration-new` | `feat/r9-7-integration-recovery` | `e66db8faa` | 0 | PRESERVED | R97-V11 docs: report section 15 and TODO row for the hook-scope fix |
| `r97-oom-budget` | `feat/r9-7-t03-oom-memory-budget` | `eff0d56dd` | 1 | PRESERVED | T03: Add MemoryBudgetController process-level OOM admission gate |
| `r97-roll-develop-export` | `feat/r9-7-t05-roll-develop-export` | `0fe221ad8` | 0 | PRESERVED | TASK 01: C1 Metadata atomic no-clobber publish via hard-link (fix F- |
| `r98-c3-manual-camera` | `feat/r9-8-manual-camera` | `86dfcffdc` | 0 | PRESERVED | R9.8-C3-04d-fix: hoist manualState to ViewModel |
| `r98-c4-engineering` | `feat/r9-8-c4-engineering` | `d89c050a3` | 0 | FROZEN | docs(R03): add section 2c engineering report with verified SHAs |
| `r98-c4-research` | `docs/r9-8-c4-upstream` | `e56b41db4` | 0 | PRESERVED | docs(research): C4 上游相容性、工程決策與證據台帳 |
| `r99-camera-feature-state` | `feat/r99-camera-feature-state` | `d1626aa2e` | 0 | PRESERVED | docs(R99): align perf-tracing KDoc with actual clear-on-disable beha |

## Rules this tree follows

1. **No force-delete, no `reset --hard`, no `clean -fdx`.** Preserved worktrees hold
   unmerged work; removing them is a decision, not housekeeping.
2. **Dirty files are preserved as-is.** Three worktrees carry uncommitted changes that
   predate this consolidation. They were backed up before the move and left untouched.
3. **User photos are never touched.** They live outside this tree and no command here
   reads or deletes them.
4. **`repo/spektrashot-android` is the only clone.** Every worktree points into its
   object store; moving it again requires re-running `git worktree repair`.

## Recovering from a bad state

See `rollback/RELOCATION_ROLLBACK.md`. The short version: the move was a same-volume
rename, so undoing it is another rename plus restoring the worktree pointers from
`backups/pre-relocation-20261125/git-metadata.tar.gz`.

