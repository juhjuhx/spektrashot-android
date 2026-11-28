# Relocation Rollback — 2026-11-25

Every change made to the filesystem this session, and how to undo it.

## What changed

| # | Change | Reversible by |
|---|---|---|
| 1 | `D:/666/spektrashot-canonical` → `D:/666/SpectraShot/repo/spektrashot-android` | rename back |
| 2 | 13 worktree `.git` pointer files rewritten to the new `.git` path | `git worktree repair` |
| 3 | 13 `gitdir` backlinks inside `.git/worktrees/*` rewritten | same |
| 4 | 12 historical APKs moved from `dist/` to `artifacts/apk/legacy-builds/` | move back |
| 5 | Empty `D:/666/SpectraShot/repos/` removed | `mkdir` |
| 6 | GitHub token removed from a tracked test fixture and from `.git/config` | **do not undo** |

## Undoing 1–3 (the repository move)

The move was a same-volume rename, so no data was copied and none needs restoring.

```bash
# 1. Move the primary clone back
mv D:/666/SpectraShot/repo/spektrashot-android D:/666/spektrashot-canonical

# 2. Restore the pre-move worktree pointers
tar -xzf D:/666/SpectraShot/backups/pre-relocation-20261125/git-metadata.tar.gz \
    -C D:/666 --strip-components=0

# 3. Let git rewrite them to match reality
cd D:/666/spektrashot-canonical
git worktree repair D:/666/SpectraShot/worktrees/*/

# 4. Verify
git worktree list          # expect 14 entries
git worktree prune --dry-run   # expect empty output
```

If step 3 fails, the metadata backup restores the exact pre-move state:
`backups/pre-relocation-20261125/git-metadata.tar.gz` (138 entries, 665,617 B).

## Undoing 4

```bash
mv D:/666/SpectraShot/artifacts/apk/legacy-builds/*.apk D:/666/SpectraShot/repo/spektrashot-android/dist/
```

`dist/` is gitignored, so no commit depends on its contents.

## Verification performed after the move

| Check | Result |
|---|---|
| `git worktree list` | 14 entries (1 primary + 13 linked) |
| `git worktree prune --dry-run` | empty (no stale registrations) |
| Every worktree HEAD | unchanged from pre-move values |
| Every worktree dirty count | unchanged from pre-move values |
| Primary repo dirty count | 8, unchanged |
| `:app:compileDebugKotlin` from the new path | exit 0 |
| `git fetch origin` from a worktree | exit 0 |

## What was NOT done, deliberately

- No `git reset --hard`, no `git clean -fdx`, no force-delete of any worktree.
- Three worktrees carry uncommitted changes that predate this session. They were
  backed up (`*-dirty.tar.gz`) and then left exactly as they were.
- No user photographs were read, moved or deleted.
- No directory under `D:/666` outside `SpectraShot` was touched.

## The one change that must not be reverted

Item 6 removed a live GitHub token from
`app/src/test/java/com/spektrashoot/app/ui/UiStateTest.kt` and from `.git/config`.
Restoring either would republish a working credential. The token still exists in
git history and must be **revoked**, not merely deleted.
