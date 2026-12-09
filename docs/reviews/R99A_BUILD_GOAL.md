# BUILD_GOAL — R9.9-A Camera Feature State Ownership

**Branch:** `feat/r9-9-a-camera-state-holder`
**Base:** `main` @ `be9617fa6fc284d5f293cdc88c1fc1ad5b26cf3a`
**Candidate SHA:** `e22e88a9b340d637a77d1b195f77bcec7afb593c`
**Status:** `REVIEW_READY` — not approved, not merged

---

## 1. What this build is for

R07 closed as `R07_CLOSED_INTERNAL_QA_WITH_DOCUMENTED_LIMITATIONS`. Its FINAL_MAIN
APK stays the stable delivery baseline and is **not** re-packaged, rebuilt,
re-reviewed or re-bound by this work.

R9.9-A is the next product slice: give the camera route a single owner for
camera state and events, so that camera-state changes actually reach the screen.

## 2. The two gaps this build closes

### B01 — `cameraRevision` must reach the consumer

`CameraScreen` reads six plain `var`s off `CameraManager` (`catalog`,
`activeLens`, `qualityDecision`, `currentLensFacing`, `currentFlashMode`,
`focusStatus`). None are observable, so `cameraRevision` was the only possible
recomposition signal — and the holder kept it in an internal `remember` and
never returned it. Lens switches, quality-mode changes and focus updates
therefore did not repaint whenever `manualState` happened to be unchanged.

Two chips even carried comments asserting "revision drives recomposition" while
no revision was passed to them; Compose's skippability silently cut them.

**Done.** The holder returns `revision`; `CameraScreen` takes it as a parameter
and passes it to `QualityModeChip` and `CameraControlStrip`. Confirmed on the
emulator: `手動綁定完成: revision=1 camera=1`, the ISO chip appeared
(`'ISO (100~1600)' [42,1519][288,1561]`), and capture logged
`JPEG 手動套用: manual=applied(exposure) iso=100 exp=4166470ns`.

### B02 — tests that actually correspond to the refactor

The seven pre-existing tests exercised the policy functions that got composed
together. They proved the policies were correct; they could not prove that after
the refactor the callbacks were still installed or the revision still delivered.

**Done.** `CameraRouteControllerTest` now has 19 behavioural tests covering
install/restore, revision propagation, lifecycle invalidation, stale results and
probe rounds. Writing them found two real defects, both fixed:

1. A capability-probe result arriving **after** `restore()` still wrote state —
   visible on device as manual controls showing values from a session that had
   already ended.
2. Two probes issued in one round both applied, so a slow older answer landing
   after a newer one silently reverted it.

Both were RED before the fix and are GREEN after.

## 3. What this build does NOT claim

**B03 is partially complete, and `CameraScreen` is still not a pure screen.**
It is 944 lines with 33 `viewModel.` and 24 `cameraManager.` call sites.

What moved: every non-observable camera *state* read is gone from the screen.
`qualityDecision`, `focusStatus`, `currentState`, `currentZoomState()`,
`currentEvUiState()`, `catalog` and `activeLens` were plain `var`s that the
screen read directly while an external `cameraRevision` integer forced
recomposition. `refreshCameraUiState()` existed for exactly this purpose but
**had no caller at all**, so `cameraUiState` sat at its default value forever —
a state holder that looked wired and was never filled. It is now refreshed on
every revision change, and the screen reads the snapshot instead. A boundary
test fails if any of those seven reads come back.

What did not move: the screen still calls `cameraManager` *commands*
(`takePhoto`, `switchCamera`, `setZoomRatio`, `selectLens`, `applyPinchZoom`,
`cycleQualityMode`, `cycleFlashMode`, `focusAndMeter`, `setEvOffset`,
`setManualCaptureRequest`, `applyAspectRatio`, `logState`) and still reads
`viewModel` for recipe, roll and export state. Those are events and app state,
not camera state, and moving them is a larger slice than this one. So the
"pure screen" claim is still **not** made.

Not changed, per the directive: `MainActivity`, `CameraRoute` structure, Native,
Room, Gradle modules, and no new frameworks. PreviewView, CameraManager, CameraX,
manual exposure, HAL capability judgement, shutter, and the
`CaptureResultIdentity` contract are preserved.

## 4. Verification

Local CI, 7 gates, all PASS at `19a6adc` on a clean tree. The product code is
`e22e88a`'s — `19a6adc` changes only the acceptance validator and the documents
that cite it, so the certified artifact and the reviewed build are the same
application:

| Gate | Result |
|---|---|
| NDK health check | PASS |
| Room schema assets | PASS |
| APK package (debug + release + internalQA) | PASS |
| JVM unit tests | PASS |
| Lint | PASS |
| Repository tooling tests | PASS |
| Native build | PASS |

Artifacts, hashed from disk after the run:

| Artifact | SHA-256 | Size |
|---|---|---|
| Internal QA APK (signed, `INTERNAL_TEST_ONLY`) | `a0bc98a268065f8890fb0cec7d7041ee97d0edc1dfbffb90c23edc9cc5819949` | 66,432,345 B |
| Release RC (unsigned) | `3e63fc6fd2f89cab4a61b125339d9144ed02bb5addb96a2961803ac4d7f8b42f` | 66,420,045 B |

These are the artifacts of build `c299f89`, which the package ships. The
acceptance run was executed against `09e3866c…`, the build of review target
`e22e88a`; the two commits have identical build inputs, so the shipped APKs and
the exercised one are the same product. `09e3866c…` remains valid evidence for
`e22e88a` and is cited as such in the acceptance record.

The QA APK's signature was re-verified from the packaged copy with `apksigner
verify --print-certs`: `C=US, O=Android, CN=Android Debug`, certificate SHA-256
`9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`, matching the
`INTERNAL_QA_MANIFEST.json` record. The RC APK is deliberately unsigned
(`SIGNING_PENDING`); `apksigner verify` on it reports `DOES NOT VERIFY —
Missing META-INF/MANIFEST.MF`, which is the correct result for an unsigned
artifact and is recorded rather than suppressed.

## 5. Honest limitations

| Item | State | Why |
|---|---|---|
| Physical-device validation | `DEVICE_PENDING` | X200 Pro / MIAD01 not attached this round |
| Export on emulator | **PASS** | `SAVE_SUCCEEDED`, 37,049 B in `Pictures/SpektraShot`, atomic pending-rename visible. The OOM gate downsampled it (`export sample 1 → 2`). An earlier run on a different build blocked in `vkQueueWaitIdle`; that is kept as latent hazard D2 because it did not reproduce here. The delivered file is 4:2:0 without EXIF (defect D1) |
| Hosted CI | `BLOCKED` | Workflow `404744943` is `disabled_manually`; local 7-gate run is the authoritative verification |
| Independent review | `PENDING` | ChatGPT / RepoGuard must approve this exact SHA before merge |
| FC-07 token revocation | `BLOCKED` | Requires an owner statement; the Builder must not revoke, rewrite history, or output any credential |

## 6. Next exact action

Request independent review of `e22e88a9b340d637a77d1b195f77bcec7afb593c`. Do not
merge before a real `CODE_APPROVED` for that exact SHA.
