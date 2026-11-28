# V19 Final Report — Native Concurrency, Camera E2E & Release Acceptance

Date: 2026-11-17
Branch: `feat/r9-8-c4-engineering`
Start HEAD: `6825f550f487f2cbad003bf813fa8c553a37a957`
Final HEAD: `01fc6ad48eea9536bd32446680b40c38b59888c7`
Target: `R9.8_ENGINEERING_PREVIEW_ACCEPTED_WITH_EXPLICIT_GAPS`

## Verdict

**R9.8_ENGINEERING_PREVIEW_READY — DEVICE_ACCEPTANCE_PENDING.**

The engineering preview is internally consistent: every claim below is backed by an artifact produced on this machine at the stated commit. It is **not** release-accepted, because three of the four acceptance axes are external and remain closed: no independent review, no physical device, and CI has never run.

## What V19 changed

V19 added no features. Its value was making the gate honest and the artifacts self-describing — and in the process it found **four more defects in the build and the gate script**, plus one flaky test. None of them were in the app.

| ID | Defect | Evidence |
|----|--------|----------|
| V19-01 | `EngineDoubleClose` racing test asserted on scheduler timing, not native lifetime | `sleep(0)` → `opened=0 refused=12`, `AssertionError` at `EngineDoubleCloseInstrumentedTest.kt:275`, **no** SIGSEGV/SIGABRT/Scudo/FORTIFY in logcat |
| V19-02 | emulator AVD had `hw.camera.front = none`, `hw.gpu.enabled = no` | `dumpsys media.camera` went from 1 device to 2 after relaunch with `-camera-back emulated -camera-front emulated` |
| V19-04 | Gradle printed "Finished 142 tests"; XML holds 135 | JUnit XML at `app/build/outputs/androidTest-results/connected/debug/` |
| V19-05 | gate accepted an absent native library; APK `overall` hardcoded `PASS`; `set -e` aborted before writing a receipt; seams unexported | `scripts/ci-local-negative-test.sh`, 9 cases + control |
| V19-06a | `BuildConfig.GIT_SHA` empty in both APKs | linked worktrees keep refs in `commondir`, not the worktree gitdir |
| V19-06b | `assembleRelease` emitted `app-release-unsigned.apk` | `apksigner verify` → `Missing META-INF/MANIFEST.MF` |
| V19-07 | `PublishOwnershipPolicyTest` bet on filesystem timestamp granularity | `fileKey()` null 20/20; NTFS creationTime granularity ≈15 ms; identical FileTime 2/40 |

### The mutation test that matters

Rewriting a flaky test is only legitimate if the test still catches the defect it was written for. Removing the native deferral in `engineBeginClose` (always `destroyed = true; return DESTROY_NOW;`) still makes the suite fail hard:

```
F libc : FORTIFY: pthread_mutex_lock called on a destroyed mutex (0x7a88dde9bdc0)
F libc : Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE)
```

So V19-01 did not relax an assertion into passing — it replaced a scheduler race with a deterministic handshake while the invariant stayed armed.

## Gate of record

`.agent-state/artifacts/ci-local/ci-receipt-20261117-193105.json` — sourceSha `680854f9bc0655f8efb0275b625aee5a66036a12`, exit 0.

| Gate | Result |
|------|--------|
| NDK health | PASS |
| Room schema v1–v4 | PASS (v4 `contact_sheets` asserted to carry `pageUris`/`pageStatuses`/`pageErrors`/`totalPages`) |
| JVM | **1068 tests, 0 failed, 0 errors, 0 skipped** |
| Lint | PASS |
| Native | PASS, 20,700,752 B, 4/4 symbols (`spk_trim_pool`, `spk_session_release`, `nativeTrimPool`, `spk_engine_create`) |
| debug APK | `10ab09a232c6907702c851ef0327a4e5097c9e21a8deb911b968f17bc485a276`, 90,013,993 B, signature verified |
| release APK | `f149b03e96156d94…`, 66,431,349 B, signature verified |

Both APK receipts are re-hashed against the artifact on disk inside the same run. `:app:assembleRelease` is bit-reproducible at a fixed HEAD.

**Why the release SHA keeps moving.** `2ecaff99` (at `552e3a2`) → `f149b03e` (at `680854f`) with byte-identical size. The APK now embeds `BuildConfig.GIT_SHA`; the source commit changed. An artifact whose hash tracks its source is the intended behaviour of V19-06a.

Three receipts are committed on purpose, including two RED ones:

| Receipt | Result | What it exposed |
|---------|--------|-----------------|
| `ci-receipt-20261117-181206.json` | 2 gates FAILED | the unsigned release APK |
| `ci-receipt-20261117-183050.json` | 2 gates FAILED | the `PublishOwnershipPolicyTest` flake |
| `ci-receipt-20261117-193105.json` | ALL PASSED | — |

A receipt set containing only green runs cannot demonstrate that the gate is capable of going red.

## Camera end-to-end (V19-03, V19-10)

Real app on `emulator-5554`, no fixtures:

| Step | Observed |
|------|----------|
| cold launch | `Status: ok`, TotalTime 5875 ms |
| camera | `CAMERA_OPENED id=BACK_0 size=1038x1384`, `手動能力: manualSensor=true iso=100..1600 exp=1000..300000000ns` |
| capture | `CAPTURE_SUCCEEDED … 60488 bytes` |
| render | `RENDER_SUCCEEDED (FAST, 7ms)` |
| darkroom | opened showing `FAST · 7ms` |
| export | `SAVE_SUCCEEDED (FAST, 44ms)` |
| artifact | pulled JPEG 12,582 B, SOI `ffd8` / EOI `ffd9`, decodes 464×696 RGB, sha256 `6cdf8bb8451aeecc…` |

Logcat during the export shows `T03 OOM gate: export sample 1 → 2 (heap pressure)` — the memory budget controller engaging in a real export, not only in a unit test. That is better evidence than the unit tests alone, though it still does not constitute an induced-OOM acceptance (see gaps).

Screenshots: `D:/666/SpectraShot/artifacts/v19/v19_10_final_capture.png`, `v19_11_final_export.jpg`.

## Instrumentation

**135 discovered / 128 passed / 0 failed / 0 errors / 7 skipped**, 22 classes.

| Class | Result |
|-------|--------|
| `ManualCameraWiringInstrumentedTest` | 5 PASSED (was 5 skipped before V19-02 fixed the AVD) |
| `EngineDoubleCloseInstrumentedTest` | 9/9 PASSED |
| `FilmRollJourneyInstrumentedTest` | 2/2 PASSED |
| `ProcessDeathRecoveryInstrumentedTest` | 6 SKIPPED |
| `ProcessDeathWriterInstrumentedTest` | 1 SKIPPED |

The 7 skips need a separate process-death harness. **Skipped is not passed**, and the 128 figure is the one to quote.

## Task ledger

| Task | Status |
|------|--------|
| V19-01 EngineDoubleClose root cause + deterministic test | CODE_VERIFIED |
| V19-02 Emulator camera recovery | CODE_VERIFIED |
| V19-03 Camera / Roll / Darkroom / Export E2E | CODE_VERIFIED |
| V19-04 Instrumentation counting consistency | CODE_VERIFIED |
| V19-05 Local CI negative-path acceptance | CODE_VERIFIED |
| V19-06 APK source/build provenance | CODE_VERIFIED |
| V19-07 Flaky-test root cause (OpenCodeReview unavailable) | CODE_VERIFIED |
| V19-08 D:/666 physical consolidation | CODE_VERIFIED |
| V19-09 README / BUILDING / PR evidence | CODE_VERIFIED |
| V19-10 Final APK build + smoke | CODE_VERIFIED |
| V19-11 PR independent review handoff | CODE_VERIFIED (request posted; review not obtained) |
| V19-12 Final progress report | CODE_VERIFIED (this document) |

## Explicit gaps

| Gap | Status | Why it is not closed |
|-----|--------|---------------------|
| Independent code review | **SELF_REVIEW_ONLY** | `ocr` v1.13.10 installed but no LLM endpoint (`OCR_LLM_URL`/`OCR_LLM_TOKEN`/`OCR_LLM_MODEL` unset). PR #34 `reviewDecision` is `""`. I will not self-issue CODE_APPROVED. |
| Physical device acceptance | **PENDING_UNTIL_HARDWARE** | No X200 Pro, no MIAD01. Camera2 RAW/DNG, OEM extension probing, real AF/AE/EV application, and Vulkan performance are all unverified. Emulator evidence covers the CameraX path only. |
| GitHub Actions | **BLOCKED_BILLING** | Never executed. Workflow also cannot be edited (gh lacks workflow scope, K-03). LOCAL_CI is the only gate that has ever run. |
| ART OOM | **IMPLEMENTED_UNVERIFIED** | `MemoryBudgetController` engages under real heap pressure (observed), but no OOM has been induced on a physical device. |
| Vulkan performance | **UNMEASURED** | No measurement exists. No percentage improvement is claimed anywhere in V19 output. |
| Process-death recovery | **SKIPPED_BY_DESIGN** | 7 instrumentation tests need a separate harness. Not counted as passing. |
| PR merge | **NOT_AUTHORIZED** | Legacy #21–#30 carry zero patch-equivalent commits against HEAD and must be closed as superseded, not merged. |

## Commits

| SHA | Task | Summary |
|-----|------|---------|
| `d63f902` | V19-01 | deterministic EngineDoubleClose racing test |
| `8201ce9` | V19-05 | ci-local.sh fail-closed + 9-case negative suite |
| `741b574` | V19-06 | GIT_SHA resolves through commondir |
| `9178800` | V19-06 | release variant signed by Gradle |
| `83756c0` | V19-07 | PublishOwnershipPolicyTest no longer bets on the clock |
| `552e3a2` | V19 | gate receipts including the two RED runs |
| `418b351` | V19 | clean-tree receipt of record at `552e3a2` |
| `680854f` | V19-09 | docs + state synced to V19 figures |
| `01fc6ad` | V19-10 | final gate receipt at `680854f` |

## Next action

1. Obtain independent review of PR #34 (a real second party, or configure an `ocr` endpoint). Until then the code stays `SELF_REVIEW_ONLY`.
2. Attach a physical device (X200 Pro or MIAD01) and run Level B acceptance: RAW/DNG capture, manual ISO/shutter/focus applied-and-read-back, OEM extension probe honesty, Vulkan measurement.
3. Resolve Actions billing to let CI run once against `01fc6ad`.
4. Only then consider merge, in the order main → #31 → #32 → #34, closing #21–#30 as superseded.
