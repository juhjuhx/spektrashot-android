# R9 Handoff

## Current source-of-truth checkpoint

- Private repository: juhjuhx/spektrashot-android
- Current main baseline: 31b6c2b3d9e89ae7d0420dfba5f431768639f744
- Baseline CI: https://github.com/juhjuhx/spektrashot-android/actions/runs/41874808913 — SUCCESS, matching head SHA.
- Existing R9-10/11/12/20/30 work is present in history/main. The prior .agent-state/R9_RUN_STATE.json and docs/R9_IMPLEMENTATION_PLAN.md were restored and merged into this branch; prior checkpoint is embedded in previousR9FastCheckpoint.
- Feature branch: feat/r9-1-camera-roll-durable-darkroom; PR #12 is an open draft.
- Current PR test-only commit: 1e449370375db14b64748022db0e12010ce681ee; checkpoint restoration commits follow.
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

PR #12 first added DurableAssetStoreTest.kt before the production class. It covers cache-to-internal persistence on missing external storage and explicit failure with recoverable source. CI result is pending/being checked. The source defect is confirmed in FilmRollUseCase.persistAsset(): on null external directory, copy error or length mismatch it returns the cache source; captureWithoutDevelopment() then writes that path to Room.

Related confirmed gap: FilmRollRepository.reserveNextFrame() only reads max frame number; it does not reserve it. addPhotoToRoll() inserts photo/frame, increments counts and writes snapshots as separate DAO operations, not one transaction. Fix allocation/commit atomically before claiming capture reliability.

## Exact next action

1. Check PR #12 CI and confirm the regression test fails for missing DurableAssetStore.
2. Implement DurableAssetStore with verified byte-for-byte durable output and explicit failure; integrate it into both Film Roll capture and photo-to-roll paths so failed storage never reaches Room.
3. Make Frame allocation/Photo+Frame+counter commit atomic in Room, then wire the actual camera Roll route and restart restore.
4. Complete Frame Photo ID → existing Darkroom → save/reopen; then AF, zoom, EV and aspect capture.
5. Update plan, ledger and state after each completed slice. Continue using CI for Android/JVM/Lint/Native/APK verification while local build is unavailable.

## Recovery ruling

The first docs commit replaced an existing R9 checkpoint because the base already contained .agent-state/R9_RUN_STATE.json and docs/R9_IMPLEMENTATION_PLAN.md. This PR is being corrected by restoring the original data/plan and appending the R9.1–R9.3 extension. Do not delete previousR9FastCheckpoint.
