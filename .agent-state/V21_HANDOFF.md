# V21 Handoff — SpektraShot

Written 2026-11-25. Read this before touching the repository.

---

## Current position

| Item | Value |
|---|---|
| Repository | `juhjuhx/spektrashot-android` (private) |
| Branch | `feat/r9-8-c4-engineering` |
| Worktree | `D:/666/SpectraShot/worktrees/r98-c4-engineering` |
| **Review anchor (product source)** | **`e54d7ed0f12b406eeee0b2b513af9917e5b5d342`** |
| Gate receipt | `.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json` — exit 0 |
| JVM tests | 1123 / 1123, 0 failures, 0 errors, 0 skipped |
| Delivery ZIP | `D:/666/SpectraShot/delivery/SpektraShot-V21-REVIEW_READY.zip` |
| ZIP SHA-256 | `1625e8e55e0a4bd57e040d4b41baad49fca4b95d0543393365a3c7008364b22c` |

The branch tip may advance with docs-only commits. **The review anchor does not
move.** When someone asks "what exactly are you asking me to approve", the answer
is `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`, not whatever `HEAD` happens to be.

## What is actually done

- Ten stale PRs (#21–#33) closed with machine-derived evidence, not by number.
  For each one, `git diff --name-status HEAD origin/<branch> --diff-filter=A`
  proved zero missing production files. 27 branch-only test files were recovered
  and now run in the suite.
- One legacy test was **deliberately rejected**:
  `ContactSheetSourcePolicyTest.kt` asserts the pre-F-03 page count (1 page for
  frames [1,3,5] at 2×2). Importing it would have silently reverted the Contact
  Sheet truncation fix. `ContactSheetPagingTest` is the authority.
- Asset integrity: all 35 shipped profiles enumerated, every hash recomputed from
  the shipped bytes (17/22 were wrong before), and the Kotlin `ProfileManifest`
  regenerated so the two copies cannot drift.
- Licensing: the three previously `LICENSE_PENDING` assets (`sRGB.icc`, two test
  charts) are now generated deterministically by `scripts/generate_assets.py` with
  pinned hashes and a provenance test. Two profile-rights questions remain open
  and need a human, not code.
- APK gate: `RELEASE_MANIFEST.json` binds APK bytes to the source commit the gate
  certified, and `--check` compares durable claims only so it can actually report
  OK. Both directions are mutation-verified.
- Delivery package assembled, secrets-scanned, photo-scanned, SHA256SUMS verified
  27/27.

## What is genuinely blocked

| Blocker | Why it cannot be resolved here |
|---|---|
| Merge to `main` | Needs a real independent `CODE_APPROVED`. Self-approval would be a fabrication. |
| Production signing | No keystore exists. `SIGNING_PENDING` is the honest state. |
| Device acceptance | No X200 Pro / MIAD01 attached. Emulator results do not transfer. |
| GitHub Actions | Billing-blocked; the token also lacks `workflow` scope. |
| Two profile licences | Rights-chain question for the owner. |

The merge plan is written and ready in `docs/release/V20_MERGE_PLAN.md`. Do not
execute it without a review.

## Environment traps that will cost you time

1. **`JAVA_HOME` must be JDK 17.** `export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"`.
   The default JDK on this machine fails Gradle 8.13.
2. **Python cannot read MSYS paths.** `python3` resolves `D:/666/...` but not
   `/d/666/...` or `/tmp/...`. A script that "silently did nothing" is usually this.
3. **`SHA256SUMS` must be written with LF.** `open(..., 'w')` on Windows emits CRLF
   and `sha256sum -c` then fails with `'file'$'\r': No such file or directory`.
   Use `io.open(..., newline='\n')`.
4. **`adb` needs `MSYS_NO_PATHCONV=1`** for shell paths and for `pull`/`push`,
   otherwise `/sdcard/...` is rewritten to a Windows path.
5. **Gradle caches test results.** Any mutation test needs `--rerun-tasks`, or the
   tampered state appears to pass because the task was `UP-TO-DATE`.
6. **The emulator must be launched detached** (`nohup ... & disown`). A plain `&`
   inside a tool call dies when that call returns.
7. **Never blind-replace a SHA with `sed`.** That produced a fabricated mixed SHA
   in an earlier round. Anchor on the immutable product source SHA instead.

## Working commands

```bash
export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"
cd /d/666/SpectraShot/worktrees/r98-c4-engineering

./scripts/ci-local.sh                      # full gate, writes RECEIPT_OF_RECORD on exit 0
./scripts/ci-local-negative-test.sh        # 9 injected faults, each must fail for the right reason
python3 scripts/emit_release_manifest.py --check   # APK <-> source binding
python3 scripts/generate_assets.py         # regenerate ICC + test charts deterministically
```

## Open defects

See `.agent-state/REGRESSION_LEDGER.json` and `OPEN_DEFECTS.md`. The two that
matter for a customer release are the `LICENSE_PENDING` profiles and the absent
production keystore; everything else is either fixed or waiting on hardware.

## Next exact action

Obtain a real independent review of `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`. If the reviewer returns
`CHANGES_REQUIRED`, fix, re-gate, and publish a new anchor SHA. If `CODE_APPROVED`,
execute `docs/release/V20_MERGE_PLAN.md` exactly as written (fast-forward only),
then re-run the gate on `main` and record the merge receipt.
