# SpektraShot Workspace — INDEX

`D:/666/SpectraShot` is the single parent folder for this project. 
Everything below lives inside it; nothing project-related is left loose in `D:/666`.

## Where things are

| Path | What it holds |
|---|---|
| `repo/spektrashot-android/` | The primary clone. Holds `.git` and the shared object store for every worktree. |
| `worktrees/` | 13 linked worktrees, one per development line. |
| `delivery/` | Packaged releases. `SpektraShot-V21-REVIEW_READY.zip` is the current one. |
| `artifacts/` | Build outputs, historical APKs, logs, review evidence. |
| `docs/` | Cross-worktree documents: architecture, handoff, research. |
| `manifests/` | Machine-readable inventories (this file is generated from them). |
| `backups/` | Verified tarballs. `pre-relocation-20261125/` was taken immediately before the move. |
| `rollback/` | `RELOCATION_ROLLBACK.md` — exact undo steps for every move made. |
| `archive/` | Superseded snapshots kept for history, not for use. |
| `.agent-state/` | Agent handoff state. Read by the next session. |

## Worktrees

`ACTIVE` is the line currently under development. `PRESERVED` lines are kept
intact because they carry work that is not on `main`; they are not deleted and
not reset. A preserved worktree may be removed only after its branch is merged
or explicitly abandoned by the owner.

| Worktree | Branch | HEAD | Dirty | Status | Last commit |
|---|---|---|---|---|---|
| `r95-c1-roll-ownership` | `feat/r9-5-c1-s2-roll-ownership` | `7a0e0539e` | 0 | PRESERVED | chore: update R95_RUN_STATE — C2-B F-05 JNI exportJpeg lock  |
| `r95-c2-a` | `feat/r9-5-c2-a-contact-sheet` | `d93697960` | 0 | PRESERVED | fix(r9-5-C2-A/T04): Room v4 migration adds pageStatuses colu |
| `r95-c2-b` | `feat/r9-5-c2-b-jni-serialization` | `ea06d3d7c` | 0 | PRESERVED | fix(r9-5-C2-B/F-05): Wrap exportJpeg in JniTransactionLock |
| `r96-m3-adaptive-ui` | `feat/r9-6-m3-adaptive-ui` | `0d1478c71` | 0 | PRESERVED | feat(r9.7 TASK 06): Wire CameraUiState + DarkroomUiState int |
| `r97-dsh-harness` | `feat/r97-dsh-builder-harness-contract` | `794968610` | 2 | PRESERVED | docs(harness): publish DSH builder execution prompt and Wind |
| `r97-h2-dsh-router` | `h2/dsh-router-one-shot` | `d04665ece` | 1 | PRESERVED | DSH H2: Add interrupted publish recovery test (SPK-R97-H2-PE |
| `r97-integration-gate` | `feat/r9-7-integration-gate` | `9239126b7` | 0 | PRESERVED | fix(TASK 09): ContactSheetEntity multi-page fields + remove  |
| `r97-integration-new` | `feat/r9-7-integration-recovery` | `e66db8faa` | 0 | PRESERVED | R97-V11 docs: report section 15 and TODO row for the hook-sc |
| `r97-oom-budget` | `feat/r9-7-t03-oom-memory-budget` | `eff0d56dd` | 1 | PRESERVED | T03: Add MemoryBudgetController process-level OOM admission  |
| `r97-roll-develop-export` | `feat/r9-7-t05-roll-develop-export` | `0fe221ad8` | 0 | PRESERVED | TASK 01: C1 Metadata atomic no-clobber publish via hard-link |
| `r98-c3-manual-camera` | `feat/r9-8-manual-camera` | `86dfcffdc` | 0 | PRESERVED | R9.8-C3-04d-fix: hoist manualState to ViewModel |
| `r98-c4-engineering` | `feat/r9-8-c4-engineering` | `e54d7ed0f` | 3 | ACTIVE | security: remove a live GitHub token from a tracked test fix |
| `r98-c4-research` | `docs/r9-8-c4-upstream` | `e56b41db4` | 0 | PRESERVED | docs(research): C4 上游相容性、工程決策與證據台帳 |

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

