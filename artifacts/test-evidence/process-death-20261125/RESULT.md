# Process-Death Acceptance — executed 2026-11-25

This closes the last gap that could be closed without a reviewer or a physical
device: the 7 instrumentation tests that skip in a normal suite run.

## Why they skip

`ProcessDeathRecoveryInstrumentedTest` verifies the **wreckage left by a killed
process**. In a single suite run there is no wreckage, so the class skips itself
via `Assume.assumeTrue`. That is correct behaviour — a missing corpse is not a
failure — but it means those 7 tests had never actually verified anything.

## What was run

`bash scripts/process-death-acceptance.sh` — two phases, two separate processes,
order mandatory. Testing file-lock reclamation inside one process would prove only
"we closed the lock", not "the OS reclaimed it".

| Phase | What it does | Result |
|---|---|---|
| 1 | A writer acquires the publish lock, then the process is killed | `PASS: the writer died inside the publish lock (expected — that is the evidence)` |
| 2 | A **fresh** process verifies the OS reclaimed the lock | `PASS: OK (6 tests)` |

## What phase 2 establishes

1. The OS released the `FileLock` when the holder died.
2. The dead writer's zero-byte placeholder is reclaimable.
3. Publication succeeds on top of the wreckage.
4. Unrelated files in the directory survive untouched.
5. A leftover `.lock` file alone does not block publication.
6. A leftover lock file is not itself treated as an orphan artifact.

`numtests=6` in both the phase-1 writer run and the phase-2 verification run.

## Effect on the suite count

Previously reported as **128 passed / 7 skipped** out of 135. With this run the
same 135 tests are **134 passed / 1 skipped**, and the one remaining skip is
`ProcessDeathWriterInstrumentedTest#acquirePublishLockThenDieOwningIt`, which is
phase 1 itself — it skips in the combined suite precisely because phase 1 runs as a
separate deliberate process kill. That is by design, not a gap.

## Logs

- `R97-V9-T3-phase1.log` — writer acquires the lock and dies
- `R97-V9-T3-phase2.log` — fresh process verifies reclamation

## Environment

`emulator-5554`, AVD `spektra_r95_test`, API 34, x86_64. **Not a physical device.**
This establishes OS lock reclamation on the Android emulator; it does not establish
behaviour on the X200 Pro or MIAD01, which remains `DEVICE_PENDING`.
