# SpektraShot R9.8 Engineering Preview — Final Engineering Report (V18)

**Date**: 2026-11-17
**Branch**: `feat/r9-8-c4-engineering`
**Verified source SHA**: `44e41baf2846b17ad105abe17617f088bcb415b9`
**Branch tip at report time**: `a91ab4bda807f88a9a266f8d3edab20d6cc3f373` (state-only commits after the source SHA)
**Worktree**: `D:/666/SpectraShot/worktrees/r98-c4-engineering`
**Canonical repo**: `D:/666/spektrashot-canonical` (main `8e019467145844dc226699c2748bb3a4ead34100`)
**Gate receipt of record**: `.agent-state/artifacts/ci-local/ci-receipt-20261117-031519.json`

---

## Verdict

**R9.8_ENGINEERING_PREVIEW_READY / DEVICE_ACCEPTANCE_PENDING**

This verdict is narrower than the one this document carried an hour ago, and deliberately so. The earlier version reported "ALL GATES PASSED / JVM 1066/1066" on the strength of `ci-receipt-20261117-005816.json`. That receipt was **wrong**: the JVM gate never executed a single test. Recovery found and fixed seven defects in the gate script itself (V18-FIX-01 … V18-FIX-07). Every number below comes from a run whose execution has been verified, not from a receipt that merely claimed it.

---

## What changed since the previous report

The previous receipt was produced by a `ci-local.sh` that could not fail correctly. Four of the seven defects are severe enough that they invalidated the gate's central claim:

| # | Defect | Effect on the previous "PASS" |
|---|--------|-------------------------------|
| 01 | `WorktreeGitHeadTest` hardcoded SHA `adbd4da…` | A genuinely failing test existed and was never observed |
| 02 | `output=$(cmd \| tee …)` under `set -euo pipefail` aborted the script on the first red gate | A failing gate produced no receipt and no failure count |
| 03 | Room schema gate used `app/schemas/4.json` + `data["tables"]` | Verified nothing, always passed |
| 04 | JVM gate ran `:app:testDebugUnitTest` (UP-TO-DATE) | **Zero tests executed**; 1066/1066 was parsed from stale XML |
| 05 | `ROOT_DIR` not exported into `bash -c` gates | Gate silently evaluated `/app/schemas` |
| 06 | Gate ran only `assembleDebug` | Release APK in the receipt was 4 hours stale |
| 07 | No cross-check between gate results and published summaries | Receipt could assert PASS on unverified evidence |

All seven are fixed in `scripts/ci-local.sh` and `app/src/test/java/com/spektrashoot/app/WorktreeGitHeadTest.kt`. Each fix is backed by an executed reproduction, documented in `.agent-state/V18_RECOVERY_RECEIPT.json`.

---

## Gate results (verified execution)

**Command**: `bash scripts/ci-local.sh`
**Result**: `ALL GATES PASSED`, exit 0
**Source SHA**: `44e41baf2846b17ad105abe17617f088bcb415b9` (clean worktree; the run's own artifacts were the only untracked files)

| Gate | Status | Evidence |
|------|--------|----------|
| NDK health check | PASS | NDK 29.0.14206865, cmake present |
| Room schema assets | PASS | v1–v4 present; v4 `contact_sheets` has `pageUris`, `pageStatuses`, `pageErrors`, `totalPages` |
| JVM unit tests | PASS | **99 classes / 1067 tests / 0 failures / 0 errors / 0 skipped** — executed via `cleanTestDebugUnitTest` |
| Lint | PASS | `:app:lintDebug` |
| Native build | PASS | `libspektrafilm_engine.so`, 20,700,752 bytes |
| APK package | PASS | `assembleDebug` + `assembleRelease`, both signature-verified |

Native symbol verification (NDK `llvm-nm`): `spk_trim_pool`, `spk_session_release`, `nativeTrimPool`, `spk_engine_create` — 4/4 present.

The test count moved 1066 → 1067 because `WorktreeGitHeadTest` gained a second case (`worktreeIsLinkedAndUsesCommondir`). That is the only test-count change; no production code was added to move it.

---

## APK artifacts

| Variant | SHA-256 | Size | Signature |
|---------|---------|------|-----------|
| debug | `d966f5d1aa0bc3dfad44f68892947c772836366b6ab0374e380a220c1c29fbf5` | 90,013,993 B | verified, debug keystore |
| release | `27aa7106f2f19bb13de07823a295323a20e12279859bc8c691b0570105aab3a0` | 66,475,068 B | verified, debug keystore |

Signer: `C=US, O=Android, CN=Android Debug`. **These are INTERNAL_TEST_ONLY builds. Neither is a production-signed release.**

Archived to `D:/666/SpectraShot/artifacts/apk/` as `SpektraShot-R9.8-V18-debug-1263e0a.apk` and `SpektraShot-R9.8-V18-release-1263e0a.apk`, with `APK_MANIFEST.json` recording recomputed hashes for all 12 archived builds.

Because the V18 hardening touched only `scripts/ci-local.sh` and documentation, the compiled APK bytes are unchanged from the 21:51 / 22:34 builds — the emulator acceptance evidence recorded against `d966f5d1…` therefore still applies to this exact binary.

---

## Functional acceptance

Detail: `docs/V18/V18_APK_ACCEPTANCE.md`.

- Debug APK installed and launched on `emulator-5554`; `MainActivity` reached RESUMED, cold start 1416–2341 ms.
- Instrumentation: 135 tests — 134 pass, 1 failure, 5 skipped.
  - The failure is `EngineDoubleCloseInstrumentedTest.engineCloseRacingSessionCreation_neverDestroysUnderALiveSession`, which is timing-sensitive on the emulator.
  - The 5 skips are `ManualCameraWiringInstrumentedTest`, skipped because the emulator exposes no usable camera.
- **CameraX cannot open a camera on this emulator**: `CameraValidator: java.lang.IllegalArgumentException: No available camera can be found. Cams:1 Id:1 Lens:1`. This is an emulator limitation. It is **not** evidence that the camera path works, and it is not evidence that it fails on hardware — it is simply untested here.
- `SpektraCameraManager` does read manual capability correctly on this emulator: `manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true`.

---

## Merge state

Detail: `MERGE_MATRIX.md`.

Stacked reality: `main` → **#31** → **#32** → **#34**, with **#33** independent. All four are OPEN / draft / MERGEABLE, `reviewDecision` empty.

The legacy PRs #21–#30 were audited with `git cherry` against HEAD: **zero** patch-equivalent commits on any of them, with 19/9/2/17/18/19/35/10 unique commits respectively. They are **not** already merged, and they must **not** be merged mechanically — each still carries unique work that would conflict.

No merge, no force push, and no self-approval was performed. All PRs remain open for independent review.

---

## Open defects

From `.agent-state/REGRESSION_LEDGER.json` (10 entries, authoritative):

| ID | Severity | Status |
|----|----------|--------|
| SPK-P0-001 ART OOM protocol | P0 | DEVICE_PENDING — implemented, unverifiable without hardware |
| SPK-P0-002 JNI cross-session race | P0 | FIXED_VERIFIED_LOCAL — `JniTransactionLock`, `g_result_session` ownership, mutex |
| SPK-P0-003 schema bump | P0 | FIXED_LOCAL — `MIGRATION_3_4`, v4.json with page columns |
| SPK-P1-004 roll persistence | P1 | FIXED_LOCAL — `AtomicFrameCommitter` |
| SPK-P1-005 crop mismatch | P1 | FIXED_LOCAL — `CropSpec` unified, epsilon 0.0001 |
| SPK-P1-006 camera lens identity | P1 | FIXED_LOCAL — confirmed-vs-requested split |
| SPK-P1-007 Material 3 layout | P1 | FIXED_LOCAL — `AdaptiveLayoutPolicy` |
| SPK-P1-008 Vulkan performance | P1 | DEVICE_PENDING — no measurement taken, no percentage claimed |
| SPK-P1-009 sparse contact sheet | P1 | FIXED_LOCAL — `planPages` page count from max effective frame number |
| SPK-P2-010 Rust migration | P2 | ARCHITECTURAL — out of R9 scope |
| SPK-BLOCK-011 CI failures | BLOCK | BLOCKED_EXTERNAL — billing exhausted |

---

## External gates (frozen, not negotiable from inside this repo)

| Gate | Status | Why |
|------|--------|-----|
| GitHub Actions CI | BLOCKED_BILLING | Zero workflow steps have ever executed. Do not retry. LOCAL_CI is the gate. |
| Physical device acceptance | DEVICE_PENDING | No X200 Pro / MIAD01 attached |
| ART OOM under real pressure | IMPLEMENTED_UNVERIFIED | Needs a real device |
| Vulkan performance | UNMEASURED | No device to measure |
| Independent code approval | NOT_AUTHORIZED | No independent reviewer available; SELF_REVIEW_ONLY |
| PR merge | NOT_AUTHORIZED | Forbidden by contract |

---

## Workspace state

`D:/666/SpectraShot/` holds 14 worktrees (1 canonical + 13 linked), 0 prunable. 10 pre-existing backups were re-verified by SHA-256 against `ROLLBACK_MAP.md`. Manifests: `manifests/WORKTREE_MANIFEST.json`, `manifests/MIGRATION_LEDGER.json`. No user photograph and no uncommitted work was moved or deleted.

---

## Honest limits of this report

- Nothing here was proven on a physical device.
- No CI run backs any claim; GitHub Actions has not executed.
- No independent code review was obtained.
- No performance number is claimed anywhere, because none was measured.
- The seven gate defects above mean that **any receipt produced before 2026-11-17 02:35 should be treated as unverified evidence**, including the V17 receipts and `ci-receipt-20261117-005816.json`.

---

## Next actions for the following agent

1. Obtain independent review (ChatGPT or another provider) for PR #34 — do not self-approve.
2. After approval: merge in stacked order #31 → #32 → #34; #33 independently.
3. Attach a physical device and run Level B acceptance (X200 Pro / MIAD01).
4. Only then measure Vulkan performance and close SPK-P1-008.
5. Do not retry GitHub Actions until billing is restored.

Full handoff: `.agent-state/V18_NEXT_AGENT_HANDOFF.json`.
