# R9 Handoff

## Current source-of-truth checkpoint

- Private repository: juhjuhx/spektrashot-android
- Current main baseline: 31b6c2b3d9e89ae7d0420dfba5f431768639f744
- Baseline CI: https://github.com/juhjuhx/spektrashot-android/actions/runs/41874808913 — SUCCESS, matching head SHA.
- Existing R9-10/11/12/20/30 work is present in history/main. The prior .agent-state/R9_RUN_STATE.json and docs/R9_IMPLEMENTATION_PLAN.md were restored and merged into this branch; prior checkpoint is embedded in previousR9FastCheckpoint.
- Feature branch: feat/r9-1-camera-roll-durable-darkroom; PR #12 is an open draft.
- Branch head when this handoff update began: f22ae11235836f098bb96217ac2c1ca030bf039b; state checkpoint records its parent head 7b0245896813f16ed5d0ca53379cff463bb555ff. Each GitHub contents update advances the branch, so query PR #12 before the next write.
- PR #12 CI run 41970204857 succeeded at code head 6a85bd8af8dc1232b36c85f46b7efa67d92e49a9: JVM Tests, Lint, Native CMake, Assemble Debug APK, SHA-256 and artifact upload all green. A later instrumentation assertion update and this checkpoint commit require a fresh latest-head run.
- No local SpektraShot checkout was found in the scoped Desktop/Documents/Downloads/tools/Sites search. Local working-tree dirty state is unavailable; no local edits were observed.
- Local gh token is invalid and shell DNS to GitHub is blocked. The authenticated GitHub connector can read/write this private repo and PR CI remains available.
- Devices: vivo X200 Pro and MOONDROP MIAD01 are not attached; both DEVICE_PENDING.

## Existing R9 work — do not repeat

- R9-10/11: typed DeviceCapabilityReport and Diagnostics JSON copy/export.
- R9-12: NEW roll exposure defect fixed; Android instrumentation journey scaffold compiles, but it was not executed on a device.
- R9-20: CameraX 1.6.2 and stable RAW capability API.
- R9-30: opt-in PerfTrace and bounded thumbnail cache; current main CI includes merged work.
- Prior checkpoint reports 98 JVM tests, Lint 0, Native CMake/assemble success before merge; baseline PR #11 main CI is the current authority.

## Current implementation slice

PR #12 followed test-first order. The initial RED CI failed because `DurableAssetStore` did not exist. Production storage now writes a temporary file under app-specific Pictures, verifies length and SHA-256, fsyncs, and publishes by same-directory rename; when external Pictures is unavailable it falls back to app `filesDir`. It never reports a cache path as durable success, leaves the source untouched, and returns a clear failure that prevents Room frame commit. The same policy is used by the rendered-photo roll path; a failed processed copy falls back to a raw-only frame while preserving the original.

Camera UI now exposes Single Shot / Film Roll, a route to the roll list, and a continue-shooting action from Roll Detail. New rolls route back to camera after load. The selected roll is saved in preferences and passed into Film Roll capture. Single Shot no longer auto-adds its capture to the selected roll. The instrumentation journey assertion was updated to the explicit capture-result type and verifies original bytes.

Run 41970204857 is green for code head `6a85bd8af8dc1232b36c85f46b7efa67d92e49a9`: JVM tests, lint, Native CMake, debug APK assembly, SHA-256, and artifact upload. The intermediate artifact is not R9.1 Alpha because Roll Frame → Darkroom and the rest of the acceptance path are still incomplete. Latest branch head must be checked independently.

A remaining confirmed data gap: `FilmRollRepository.reserveNextFrame()` only reads max frame number; it does not reserve it. `addPhotoToRoll()` inserts photo/frame, increments counts and writes snapshots as separate DAO operations, not one transaction. Make allocation + Photo + Frame + counter commit atomic before declaring capture reliable.

## Exact next action

1. Check CI for the latest PR #12 head after the checkpoint and instrumentation assertion update.
2. Implement Photo ID → Room reload → recipe snapshot restore → Darkroom preview.
3. On full export, persist a durable processed asset and transactionally update that same Photo/Frame recipe snapshot.
4. Make frame allocation and Photo + Frame + counter commit atomic in Room.
5. Add MediaStore original export, then AF, continuous zoom, EV and real capture/print aspect control.
6. Update plan, ledger and state after each slice; keep X200 Pro/MIAD01 marked DEVICE_PENDING until an actual device run.

## Recovery ruling

The first docs commit replaced an existing R9 checkpoint because the base already contained .agent-state/R9_RUN_STATE.json and docs/R9_IMPLEMENTATION_PLAN.md. This PR is being corrected by restoring the original data/plan and appending the R9.1–R9.3 extension. Do not delete previousR9FastCheckpoint.
