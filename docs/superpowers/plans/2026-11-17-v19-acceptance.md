# V19 Acceptance Plan — Native Concurrency, Camera E2E, Release Acceptance

Date: 2026-11-17
Branch: `feat/r9-8-c4-engineering`
Start HEAD: `6825f550f487f2cbad003bf813fa8c553a37a957`
Target: `R9.8_ENGINEERING_PREVIEW_ACCEPTED_WITH_EXPLICIT_GAPS`

## Constraints carried in

- `LOCAL_CI=PRIMARY`; GitHub Actions is `BLOCKED_BILLING` and must not be retried.
- `MERGE=NOT_AUTHORIZED`. No merge, no force push, no self-issued CODE APPROVED, no release.
- Device acceptance stays `PENDING_UNTIL_HARDWARE` — no X200 Pro / MIAD01 attached.
- `Skipped` is never counted as `Passed`.

## Task matrix

| Task | Priority | Deliverable | Status |
| --- | --- | --- | --- |
| V19-01 | P0 | EngineDoubleClose root cause + deterministic fix | see ledger |
| V19-02 | P1 | Emulator camera recovery | see ledger |
| V19-03 | P1 | Camera / Roll / Darkroom / Export E2E | see ledger |
| V19-04 | P1 | Instrumentation counting consistency | see ledger |
| V19-05 | P1 | Local CI negative-path acceptance | see ledger |
| V19-06 | P1 | APK source/build provenance | see ledger |
| V19-07 | P1 | OpenCodeReview + fixes | see ledger |
| V19-08 | P2 | D:/666 physical consolidation | see ledger |
| V19-09 | P2 | README / BUILDING / PR evidence | see ledger |
| V19-10 | P1 | Final APK build + smoke | see ledger |
| V19-11 | P1 | PR independent review handoff | see ledger |
| V19-12 | P1 | Final progress report | see ledger |

## Method per slice

`IMPLEMENT -> VERIFY -> REPAIR -> COMMIT -> CHECKPOINT -> NEXT`

Two consecutive rounds without new test evidence, new fix, or new root cause
means `STALLED` — record it rather than re-running the same failing command.

## V19-01 approach

1. Read the recorded failure, not the report's paraphrase of it.
2. Separate "the test's criterion depends on the scheduler" from "the engine has a
   lifetime defect". These are different claims and need different evidence.
3. Force the interleaving with latches instead of sleeping, then prove the suite
   still catches a real lifetime defect by mutating the native deferral.

## V19-02 approach

Emulator camera availability is a device configuration fact, not app code. Inspect
the AVD config before concluding the app cannot bind a camera.

## Honesty rules

- A green gate proves only what that gate covers.
- An emulator camera is not an X200 Pro HAL. Emulator E2E never upgrades device
  acceptance.
- Never install an old APK and claim it is the new acceptance artifact.
