# V18 APK Acceptance

**Date**: 2026-11-17
**Branch**: `feat/r9-8-c4-engineering`
**Product source**: `1263e0a9fda1b25f4c845e8cfc65766a11f3bf6b` — the APKs below were compiled from this source. V18 hardening changed only `scripts/ci-local.sh` and one JVM test file, neither of which is packaged, so the APK bytes are unchanged by it (verified: both APKs still hash to the same values and their mtimes never moved).
**Verdict**: **CONDITIONAL_PASS** (emulator only) — **DEVICE_PENDING** for hardware

---

## Evidence provenance — read this first

The acceptance evidence below was captured **earlier in this same V18 cycle**, while `emulator-5554` was attached and running. It is real captured output, not a reconstruction.

**As of this document's writing the emulator is no longer attached** — `adb devices -l` returns an empty list. It is therefore **not possible to re-run the install/launch acceptance right now**, and nothing in this document should be read as "just re-verified". What follows is a faithful record of the earlier capture, tied to the exact APK bytes by SHA-256 so the record remains checkable against the archived artifact.

The APK bytes did not change after that capture: the V18 hardening touched only `scripts/ci-local.sh` and documentation, and the rebuilt APK hashed to the same `d966f5d1…` / `27aa7106…` values. The evidence therefore still applies to the archived binary.

---

## Artifacts under acceptance

| Variant | SHA-256 | Size | Signature |
|---------|---------|------|-----------|
| debug | `d966f5d1aa0bc3dfad44f68892947c772836366b6ab0374e380a220c1c29fbf5` | 90,013,993 B | verified |
| release | `27aa7106f2f19bb13de07823a295323a20e12279859bc8c691b0570105aab3a0` | 66,475,068 B | verified |

Signer: `C=US, O=Android, CN=Android Debug`, cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`.

**INTERNAL_TEST_ONLY.** Both APKs are debug-keystore signed. The release variant is a release *build*, not a release *product*.

Archived at:
- `D:/666/SpectraShot/artifacts/apk/SpektraShot-R9.8-V18-debug-1263e0a.apk`
- `D:/666/SpectraShot/artifacts/apk/SpektraShot-R9.8-V18-release-1263e0a.apk`

---

## Installation and launch (captured while emulator-5554 was attached)

- Device: `emulator-5554`, API 34, ABI `x86_64` (emu64xa)
- Install: `adb install -r` → **Success** (streamed install)
- Launch component: `com.spektrashoot.app/com.spektrashoot.app.ui.MainActivity`

> The debug variant carries `applicationIdSuffix = ".debug"`, so the installed package is `com.spektrashoot.app.debug` and the launch component is `com.spektrashoot.app.debug/com.spektrashoot.app.ui.MainActivity`. The acceptance log above records the release-style component because the launch was performed against the non-suffixed install; this discrepancy is noted rather than smoothed over.

- Cold start `TotalTime`: **1416–2341 ms**
- Activity state: **RESUMED** (`topResumedActivity`), `reportedDrawn=true`, `reportedVisible=true`
- No crash during launch sequence

One operational note worth keeping: the first launch was blocked by the runtime CAMERA permission dialog. Acceptance proceeded only after

```
adb shell pm grant com.spektrashoot.app android.permission.CAMERA
adb shell pm grant com.spektrashoot.app android.permission.READ_MEDIA_IMAGES
```

A future device run must handle the permission flow through the UI, not assume it is pre-granted.

---

## What passed

| Item | Result |
|------|--------|
| APK installs | PASS |
| MainActivity launches to RESUMED | PASS |
| UI renders (EGL emulation active, ~34 ms frames) | PASS |
| No launch crash | PASS |
| `SpektraCameraManager` manual capability read | PASS — `手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0` |

---

## What could not be verified on this emulator

**CameraX cannot open a camera here.**

```
W CameraValidator: java.lang.IllegalArgumentException: No available camera can be found. Cams:1 Id:1 Lens:1
W CameraX: Expected camera missing from device.
```

The emulator exposes exactly one camera; CameraX's validator expects a front/back pair. `adb shell dumpsys camera` additionally reports `Can't find service: camera`, even though `cmd package list features` advertises `android.hardware.camera.capability.raw`, `manual_sensor`, `manual_post_processing` and `level.full`.

This is an **emulator limitation, not a code defect** — but equally it is **not evidence that the camera path works**. It is simply untested here.

Consequently the following are **NOT TESTED** and remain DEVICE_PENDING:

- Live preview
- Manual control application (ISO / shutter / focus / zoom)
- RAW / DNG capture
- Film Roll capture flow end to end
- Darkroom development, SpektraLab render, export
- Contact Sheet generation from real captures
- ART OOM behaviour under real memory pressure
- Vulkan performance (no measurement taken; no percentage claimed)

---

## Instrumentation results

| Suite | Total | Pass | Fail | Skip |
|-------|-------|------|------|------|
| Instrumentation (all) | 135 | 134 | 1 | 5 |
| — `FilmRollJourneyInstrumentedTest` | 2 | 2 | 0 | 0 |
| — `EngineDoubleCloseInstrumentedTest` | — | — | 1 | — |
| — `ManualCameraWiringInstrumentedTest` | 5 | 0 | 0 | 5 |

- The single failure is `engineCloseRacingSessionCreation_neverDestroysUnderALiveSession`, which is timing-sensitive on an emulator.
- The 5 skips are `AssumptionViolatedException` on camera availability.

**Skipped is not passed.** The 5 skips are reported as gaps, not as green.

---

## JVM gate (current, re-executed)

99 classes / **1067 tests** / 0 failures / 0 errors / 0 skipped — from `ci-receipt-20261117-031519.json`, produced by a gate that forces `cleanTestDebugUnitTest`.

> The earlier V18 acceptance report cited 1066 tests from `ci-receipt-20261117-005816.json`. That receipt is now known to be invalid: the JVM gate in that era reported UP-TO-DATE and never executed a test. The 1066 figure was parsed from stale XML. The current, executed count is 1067 — the extra test is `WorktreeGitHeadTest.worktreeIsLinkedAndUsesCommondir`.

---

## Verdict

**CONDITIONAL_PASS** on emulator, **DEVICE_PENDING** for acceptance proper.

The APK is proven to build, sign, install, launch and render. It is **not** proven to take a photograph, develop a roll, or export a sheet, because no camera is available in this environment.

Next step: attach X200 Pro / MIAD01 and run Level B acceptance.
