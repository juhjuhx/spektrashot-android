# D:/666 Consolidation Verification (R97-12)

**Verified**: 2026-11-14 17:40 +08:00
**Scope**: SpektraShot / SpektraLab workspaces under `D:/666`. Unrelated
projects in `D:/666` were not touched.

## 1. Backup integrity — 10/10 SHA-256 match

Every archive in `/d/666/SektraShot/backups/` was re-hashed and compared
against `ROLLBACK_MAP.md`. All ten match exactly:

| Archive | SHA-256 (first 16) | Match |
|---|---|---|
| spektrashot-c2-a-d936979.tar.gz | `12e99c906853fe3e` | ✓ |
| spektrashot-c2-b-ea06d3d.tar.gz | `6992103cfdc59245` | ✓ |
| spektrashot-canonical-4e524df.tar.gz | `2f5ae718ff272c7c` | ✓ |
| spektrashot-dsh-harness-7949686.tar.gz | `845f824cfa636cb8` | ✓ |
| spektrashot-h2-dsh-d04665e.tar.gz | `a3927a8a3df9dcab` | ✓ |
| spektrashot-integration-9239126.tar.gz | `999a620b58bc205e` | ✓ |
| spektrashot-oom-eff0d56.tar.gz | `01aeb068213c26af` | ✓ |
| spektrashot-r95-7a0e053.tar.gz | `0fe76d21d46cf706` | ✓ |
| spektrashot-roll5-5ede8ba.tar.gz | `83d9aacaf6657231` | ✓ |
| spektrashot-ui-0d1478c.tar.gz | `f1597b2da66cd026` | ✓ |

Note: `spektrashot-roll5` now sits at `0fe221a`, ahead of the `5ede8ba`
recorded in the backup — expected, work continued after the backup was taken.
The backup preserves the earlier state, which is the correct rollback target.

## 2. Worktree inventory — 11 worktrees, all reachable

`git worktree list` from the canonical repo reports 11 live worktrees.
None were moved or deleted; the originals remain at their original paths.

| Worktree | HEAD | Branch |
|---|---|---|
| spektrashot-canonical | 4e524df | docs/r9-4-final-handoff |
| spektrashot-c2-a | d936979 | feat/r9-5-c2-a-contact-sheet |
| spektrashot-c2-b | ea06d3d | feat/r9-5-c2-b-jni-serialization |
| spektrashot-canonical/integration-new | ff316bc | feat/r9-7-integration-recovery |
| spektrashot-dsh-harness | 7949686 | feat/r97-dsh-builder-harness-contract |
| spektrashot-h2-dsh | d04665e | h2/dsh-router-one-shot |
| spektrashot-integration | 9239126 | feat/r9-7-integration-gate |
| spektrashot-oom | eff0d56 | feat/r9-7-t03-oom-memory-budget |
| spektrashot-r95 | 7a0e053 | feat/r9-5-c1-s2-roll-ownership |
| spektrashot-roll5 | 0fe221a | feat/r9-7-t05-roll-develop-export |
| spektrashot-ui | 0d1478c | feat/r9-6-m3-adaptive-ui |

## 3. Uncommitted work — preserved, nothing destroyed

Five worktrees carry uncommitted changes. **None were cleaned, reverted, or
overwritten.** They are listed here so their owner can decide.

| Worktree | Files | Content |
|---|---|---|
| spektrashot-canonical | 9 | `M .github/workflows/ci.yml` (adds `--stacktrace --info` to JVM test step); untracked `.agent-state/REGRESSION_LEDGER.json`, `SPEKTRASHOT_R8_建製報告.md`, `docs/{architecture,engineering,perf,qa,ui}/`, `integration-new/` |
| spektrashot-dsh-harness | 2 | `model_profiles.local.json`, `scripts/__pycache__/*.pyc` |
| spektrashot-h2-dsh | 1 | `M .agent-state/R95_RUN_STATE.json` |
| spektrashot-oom | 1 | `.agent-state/T03_STATE.json` |
| integration-new | 0 | clean |

The `ci.yml` modification in `spektrashot-canonical` could not be pushed
anyway — the token lacks `workflow` scope (verified in R97-10).

## 4. What this verification does NOT claim

- It does **not** claim the consolidation is "complete" in the sense of one
  parent folder containing everything. The worktrees still live at their
  original `D:/666/spektrashot-*` paths; `/d/666/SektraShot/` holds the
  backups, rollback map, archives and docs.
- It does **not** verify the archives directory contents or the old reports;
  only the backup hashes and the worktree list were mechanically checked.
- No folders were deleted. No user photos were touched.
