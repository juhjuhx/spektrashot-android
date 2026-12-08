# SpektraShot — R9.9-A Candidate Package

**Verdict: REVIEW_READY / SIGNING_PENDING / DEVICE_PENDING.** This is not a
customer release, and it is not approved.

This package is a **candidate**, separate from the stable R07 delivery baseline.
R07 closed formally as `R07_CLOSED_INTERNAL_QA_WITH_DOCUMENTED_LIMITATIONS`; its
FINAL_MAIN APK at `be9617f` remains the delivery baseline and was not re-packaged,
rebuilt, re-reviewed or re-bound by this work.

## What is here

| Path | What it is |
|---|---|
| `app/release-candidate-UNSIGNED_SIGNING_READY.apk` | The release candidate. **Unsigned** — no production key exists. |
| `app/internal-qa-INTERNAL_TEST_ONLY.apk` | Debug-signed, installable now, distinct applicationId. Internal QA only. |
| `source/corresponding-source.tar.gz` | Full source for the packaged commit. GPL-3.0 obligation. |
| `signing/` | Scripts to sign and verify once you have a key. |
| `licenses/` | GPL-3.0 text, third-party notices, CycloneDX SBOM. |
| `customer/` | User guide, supported devices, known limitations, update/recovery. |
| `release/` | Manifests, release notes, gate receipt, `SHA256SUMS`. |
| `engineering/` | Build instructions, architecture, engineering report, delivery acceptance, `R99A_BUILD_GOAL.md`, `R99A_ARCHITECTURE.md`. |
| `evidence/` | The raw gate log, 133 JUnit XML files, both Lint reports, and `EVIDENCE_MANIFEST.json` with their digests. |
| `workspace/` | Workspace inventory, folder tree, worktree manifest, migration ledger, rollback steps, next-stage plan. |

Verify the package first:

```
sha256sum -c release/SHA256SUMS
```

The archive itself was verified the same way it is built: `build_delivery.py
--check` re-derives every file from git and recomputes `SHA256SUMS` independently
of the package. It returns `DELIVERY CHECK OK — package agrees with 7c55e6700cc3
and its gate receipt`.

## Three SHAs, one product

| SHA kind | Value |
|---|---|
| `main` (unchanged by this slice) | `be9617fa6fc284d5f293cdc88c1fc1ad5b26cf3a` |
| Gated tree (`receipt.sourceSha`) | `0778097e940d3bb5bef06bbff4788954e02532a8` |
| Build-certified SHA — **the review target** | `d9fda29333c7dd04e9ac4ce3319cb39d99aa9f25` |
| Branch tip / packaged contents | `7c55e6700cc3bd0efef919ac1c6d32d85e50673f` |

`GIT_SHA` is a `buildConfigField` (`app/build.gradle.kts:137`), so the APK bytes
belong to the build commit; no later commit can reproduce them. The tip differs
only by evidence and documentation commits.
`build_delivery.product_code_identical` returns `True` for gated↔tip and
build↔tip, so the application code is identical at all three. Review the **build
SHA**, because that is what the APK bytes prove.

## Try it now (Internal QA APK)

The QA APK is debug-signed and installs on any Android 11+ device or emulator:

```
adb install app/internal-qa-INTERNAL_TEST_ONLY.apk
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
```

It has been installed and exercised on an API 34 emulator: camera open → lens
switch → manual control → capture → render → darkroom → JPEG export →
force-stop → relaunch, with the exported file surviving the restart. See
`engineering/V21_DELIVERY_ACCEPTANCE.md` for the exact commands and outputs.

**It has never run on a physical device.** RAW/DNG, OEM extensions, manual
ISO/shutter on real hardware, and Vulkan performance are all unverified.

**One known export defect.** Export completes, but the delivered file is 4:2:0
with no EXIF block even though the native encoder writes 4:4:4 with EXIF and the
button reads `儲存 (4:4:4)`: the composition step re-encodes the bitmap through
the platform JPEG encoder, which drops both. A default recipe always composes, so
this affects every export. See defect **D1** in
`engineering/V21_DELIVERY_ACCEPTANCE.md`.

## What this slice changed

`feat/r9-9-a-camera-state-holder` gives the camera route a single owner for
camera state and events, and makes camera-state changes actually reach the screen:

- **B01 (done)** — `CameraScreen` read six plain `var`s off `CameraManager`, none
  observable, so `cameraRevision` was the only possible recomposition signal and
  `CameraRouteStateHolder` never returned it. Lens switches, quality-mode changes
  and focus updates did not repaint when `manualState` was unchanged. The holder
  now returns the revision; the screen consumes it. No second callback, no event
  bus, no shim.
- **B02 (done)** — new behavioural tests for what the refactor changed: state
  propagation, callback install/restore, lifecycle, stale results. The seven
  pre-existing policy tests were kept.
- **B03 (not done)** — `CameraScreen` still depends on the ViewModel and
  `CameraManager`. It is **not** claimed as a pure screen. MainActivity,
  `CameraRoute`, Native, Room and Gradle modules were left untouched.
- **C (done)** — the acceptance document was asserting a historical runtime
  measurement, current artifact integrity and source CI as one contract, so any
  one moving invalidated all three. Split: historical facts keep their APK, date
  and SHA; an unmeasured version is `NOT_RUN`; a `PASS` must match the actual APK;
  artifact integrity checks packaged bytes; source CI does not depend on a final
  APK digest. Regression tests cover both a legitimate `NOT_RUN` and an
  illegitimate `PASS`.

## Security notice

An earlier V21 build of this package shipped a **live GitHub token** inside
`source/corresponding-source.tar.gz` — it was used as a "should be redacted"
fixture in `UiStateTest.kt`. That has been replaced with a fake all-zeros value
and the archive rebuilt.

**Revoke that credential if you have not already.** Removing it from the current
tree does not remove it from git history; only revocation makes the historical
copy inert. This remains an owner action (`BLOCKED`): the Builder must not revoke
credentials, rewrite history, or output any token.

## What is *not* established

1. **No independent review.** `SELF_REVIEW_ONLY` is not `CODE_APPROVED`. No
   `CODE_APPROVED` exists for `d9fda29`, and the Builder must not issue one. The
   merge to `main` is held until a real reviewer signs off on that exact SHA.
2. **No physical device.** Emulator only (`DEVICE_PENDING`).
3. **No hosted CI.** Workflow `404744943` is `disabled_manually` (confirmed via
   the API on 2026-12-09), so zero hosted minutes were consumed. Every gate claim
   in this package is **Local CI** and must never be reported as a hosted SUCCESS.
4. **No production signature.** `SIGNING_PENDING`. The release candidate is
   unsigned by design; see `signing/SIGNING_GUIDE.md`.
5. **No performance claims.** Nothing was benchmarked on hardware, so nothing is
   claimed.
6. **Two profiles have unresolved licensing** (`cinestill_800t`,
   `fujifilm_neopan_acros_100_ii`) — `LICENSE_PENDING`, excluded, not shipped.

## Release identity

- Product: SpektraShot
- versionName `R9.8.0-rc`, versionCode `14`, channel `COMMERCIAL_RC`
- Release candidate applicationId: `com.spektrashoot.app`
- Internal QA applicationId: `com.spektrashoot.app.internalqa`
- Product source commit: see `source/README.md`
- Gate: **7/7 PASS**, JVM **1247 tests / 0 failures / 0 errors**, 0 skipped, from
  raw JUnit XML (`release/GATE_RECEIPT_OF_RECORD.json`, `evidence/`)

## Next step

Obtain an independent review of the build-certified SHA
`d9fda29333c7dd04e9ac4ce3319cb39d99aa9f25` (draft PR #38). If `CHANGES_REQUIRED`,
fix and re-gate. If `CODE_APPROVED` for that exact SHA, merge to `main`
fast-forward only, then re-run the gate on `main` and record the merge receipt.
