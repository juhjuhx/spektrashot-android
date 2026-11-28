# SpektraShot — Workspace Root

`D:/666/SpectraShot` is the single parent folder for the SpektraShot project.
The repository lives *inside* it rather than beside it, so the project can be
moved or backed up as one unit.

## Start here

| If you want to… | Read |
|---|---|
| know what is where | [`INDEX.md`](INDEX.md) |
| see the actual directory layout | [`FOLDER_TREE.txt`](FOLDER_TREE.txt) |
| install and try the app | `delivery/SpektraShot-V21/START_HERE.md` (inside the ZIP) |
| undo a filesystem change | [`rollback/RELOCATION_ROLLBACK.md`](rollback/RELOCATION_ROLLBACK.md) |
| resume engineering work | `worktrees/r98-c4-engineering/.agent-state/V21_HANDOFF.json` |
| check machine-readable inventories | [`manifests/`](manifests/) |

## Shape of the tree

```
SpectraShot/
  repo/spektrashot-android/   primary clone — the only one
  worktrees/                  13 linked worktrees, 1 active + 12 preserved
  delivery/                   packaged releases (ZIP + SHA256SUMS)
  artifacts/                  build outputs, historical APKs, logs, review evidence
  docs/                       architecture, handoff, research (cross-worktree)
  manifests/                  generated inventories
  backups/                    verified tarballs, incl. pre-relocation-20261125/
  rollback/                   exact undo instructions
  archive/                    superseded snapshots, kept for history
  .agent-state/               agent handoff state
```

## Current state

- Active line: `worktrees/r98-c4-engineering`, branch `feat/r9-8-c4-engineering`
- Product source anchor: `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`
- Gate: 6/6 PASS, JVM 1124/1124 executed, 0 skipped
- Delivery: `delivery/SpektraShot-V21-REVIEW_READY.zip`
- Merge to `main`: **held**, pending real independent review

## Two things a newcomer should know

1. **Nothing here is a customer release.** The release candidate is unsigned
   (`SIGNING_PENDING`), CI has never run (`BLOCKED_BILLING`), and no physical
   device has been used (`DEVICE_PENDING`).
2. **A GitHub token was exposed and must be revoked.** It was removed from the
   current tree and from the rebuilt delivery package, but it remains in git
   history. See `delivery/SpektraShot-V21/START_HERE.md`, "Security notice".

## Rules

- No `git reset --hard`, no `git clean -fdx`, no force-delete of worktrees.
- Dirty files in preserved worktrees are intentional; they predate consolidation.
- Never delete user photographs.
- `repo/spektrashot-android` is the only clone. Moving it again requires
  `git worktree repair` on all 13 worktrees.
