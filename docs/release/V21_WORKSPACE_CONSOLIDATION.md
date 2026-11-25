# V21 P0-B — Workspace Consolidation (performed)

Executed 2026-11-25. Unlike the V20 pass, this one **moved things**.

## What was wrong

`D:/666/spektrashot-canonical` sat *beside* the package folder, not inside it, so
`D:/666/SpectraShot` was not the single project parent the owner asked for. Three
owner-required inventory outputs (`README.md`, `INDEX.md`, `FOLDER_TREE.txt`) did
not exist at all.

## What was done

| # | Change |
|---|---|
| 1 | 12 historical APKs moved `dist/` → `artifacts/apk/legacy-builds/` (955 MB, gitignored) |
| 2 | Primary clone renamed `D:/666/spektrashot-canonical` → `D:/666/SpectraShot/repo/spektrashot-android` |
| 3 | 13 worktree `.git` pointers and 13 `gitdir` backlinks rewritten to the new path |
| 4 | Empty `repos/` removed |
| 5 | `README.md`, `INDEX.md`, `FOLDER_TREE.txt`, `WORKTREE_MANIFEST_V21.json`, `MIGRATION_LEDGER_V21.json` created |

The move was a same-volume rename (device `3399259565`), so no data was copied and
none needs restoring.

## The failure and how it was recovered

After step 2 every worktree failed with
`fatal: gitfile does not point to a valid repository`. `git worktree repair` reported
`.git file broken` for all 13 and **fixed none of them** — it cannot repair a pointer
that names a path which no longer exists.

Recovery:

1. Re-extracted `.git/worktrees/*` metadata from the pre-move backup
   (`backups/pre-relocation-20261125/git-metadata.tar.gz`, 138 entries).
2. Rewrote each worktree's `.git` file to point at
   `D:/666/SpectraShot/repo/spektrashot-android/.git/worktrees/<meta>`.
3. Rewrote each `<meta>/gitdir` backlink to the real worktree path.

The two sides use **different directory names** — metadata dirs are named after the
old branch-era worktrees (`spektrashot-r95`, `spektrashot-roll5`, …) while the
directories are `r95-c1-roll-ownership`, `r97-roll-develop-export`, … — so the
mapping had to be established by reading each `gitdir` backlink before rewriting it.
Guessing would have silently attached the wrong metadata to the wrong worktree.

After the rewrite `git worktree repair` completed with no errors, `git worktree list`
returned 14 entries and `git worktree prune --dry-run` was empty.

## Verification

| Check | Result |
|---|---|
| Worktrees listed | 14 (1 primary + 13 linked) |
| `prune --dry-run` | empty |
| Every worktree HEAD | identical to pre-move |
| Every worktree dirty count | identical to pre-move |
| Primary repo | `4e524df` on `docs/r9-4-final-handoff`, 8 dirty, unchanged |
| `:app:compileDebugKotlin` from the new path | exit 0 |
| `git fetch origin` from a worktree | exit 0 |

## Preserved dirty state

Three worktrees carry uncommitted changes that predate this session. All were backed
up first, then left untouched:

| Worktree | Files | Backup |
|---|---|---|
| `r97-dsh-harness` | `model_profiles.local.json`, `scripts/__pycache__/…pyc` | `r97-dsh-harness-dirty.tar.gz` |
| `r97-h2-dsh-router` | ` M .agent-state/R95_RUN_STATE.json` | `r97-h2-dsh-router-dirty.tar.gz` |
| `r97-oom-budget` | `?? .agent-state/T03_STATE.json` | `r97-oom-budget-dirty.tar.gz` |
| primary clone | 8 entries incl. the K-03 `ci.yml` edit | `canonical-dirty.tar.gz` |

## What was deliberately not done

No `git reset --hard`, no `git clean -fdx`, no worktree deleted, no user photograph
read, no directory outside `D:/666/SpectraShot` touched. Git history is unchanged —
no reset, no rebase, no force-push.

Rollback instructions: `rollback/RELOCATION_ROLLBACK.md` in the workspace root.
