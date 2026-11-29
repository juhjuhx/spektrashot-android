# SpektraShot — Workspace Root

`D:/666/SpectraShot` is the single parent folder for the SpektraShot project.
The repository lives *inside* it rather than beside it, so the project can be
moved or backed up as one unit.

## Start here

| If you want to… | Read |
|---|---|
| know what is where | [`INDEX.md`](INDEX.md) |
| see the actual directory layout | [`FOLDER_TREE.txt`](FOLDER_TREE.txt) |
| install and try the app | `START_HERE.md` at the root of the current delivery ZIP |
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

- Active line: `worktrees/r06-r99-integration`, branch `feat/r06-r99-integration`
- Build anchor: `eaa1ac986d196e8c2bbb1052156f0c41b5236aee` (Local CI 7/7 PASS)
- Gate: 7/7 gates PASS, JVM 129 classes / 1207 tests / 0 failures, plus 59
  repository-tooling tests
- Delivery: the single current entry is under `delivery/current/`; its digest is
  recorded in `delivery/current/TRANSPORT_RECEIPT_R06.json`, outside the package
  (a digest stored inside the archive it describes invalidates itself)
- Merge to `main`: **held**, pending the owner's FC-07 revocation statement and a
  genuine independent approval of this exact build

## Two things a newcomer should know

1. **Nothing here is a customer release.** The release candidate is unsigned
   (`SIGNING_PENDING`), hosted CI is disabled by owner decision after the billing
   quota was exhausted (`disabled_manually`), so every gate result in this tree is
   a *Local CI* result and must never be read as a hosted-CI pass. No physical
   device has been used (`DEVICE_PENDING`); the emulator run depends on ARM
   translation because the APKs are arm64-v8a only.
2. **A GitHub token was exposed and must be revoked.** It was removed from the
   current tree and from the rebuilt delivery package, but it remains in git
   history. See the "Security notice" section of `START_HERE.md` in the current
delivery ZIP.

## Rules

- No `git reset --hard`, no `git clean -fdx`, no force-delete of worktrees.
- Dirty files in preserved worktrees are intentional; they predate consolidation.
- Never delete user photographs.
- `repo/spektrashot-android` is the only clone. Moving it again requires
  `git worktree repair` on all 13 worktrees.
