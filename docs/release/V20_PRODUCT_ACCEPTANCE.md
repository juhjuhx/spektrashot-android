# SpektraShot V20-07 — Product Flow Acceptance (emulator)

> Executed 2026-11-24 on `emulator-5554` (AVD `spektra_r95_test`, API 34, x86_64).
> APK: V20 debug build, applicationId `com.spektrashoot.app.debug`, versionName `R9.8.0-rc`, versionCode 14.
> Emulator launched with `-camera-back emulated -camera-front emulated -gpu swiftshader_indirect`.
> Verdict: **CONDITIONAL_PASS** — full minimum customer path executes on the emulator; physical-device-specific behavior (RAW/manual hardware, high-memory, Vulkan perf) remains `DEVICE_PENDING` / `UNMEASURED`.

## Steps executed (with evidence)

| # | Step | Result | Evidence |
|---|------|--------|----------|
| 1 | Install + permissions | PASS | `adb install -r` → Success; `pm grant CAMERA`, `pm grant READ_MEDIA_IMAGES`; `dumpsys package` → versionName=R9.8.0-rc, versionCode=14 |
| 2 | Cold launch | PASS | `am start -W` → Status ok, TotalTime 6516 ms; `State -> CAMERA_OPENED \| id=BACK_0 \| size=1038x1384` |
| 3 | Camera preview streaming | PASS | `State -> SESSION_CONFIGURED` (jpeg, main lens) → `PREVIEW_STREAMING` → `FRAME_RECEIVED`; manual capabilities `manualSensor=true iso=100..1600 exp=1000..300000000ns` |
| 4 | Capture | PASS | `State -> CAPTURE_SUCCEEDED | spektra_raw_1795515464235_1.jpg (60101 bytes)` |
| 5 | Develop/render (FAST tier) | PASS | `State -> RENDER_SUCCEEDED (FAST, 41ms)`; auto-navigated into darkroom |
| 6 | Darkroom adjust + save | PASS | UI: `SPECTRAL • 20751ms` (spectral tier via explicit save); `T03 OOM gate: export sample 1 → 2 (heap pressure)` observed during real export |
| 7 | Export JPEG integrity | PASS | `/sdcard/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1795515561097.jpg` — 36,370 B, SOI `ffd8` / EOI `ffd9`, decodes 464x696 RGB, sha256 `09afe241aee064995084d57d5fb856a2a77a2eadfdf25fec4636cebde2cfa1c4` |
| 8 | Restart + recover | PASS | `am force-stop` + cold start (TotalTime 3926 ms) → `CAMERA_OPENED` + `PREVIEW_STREAMING` again; `OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）`; exported JPEG still on disk; Room DB present (92,792 B WAL, reopened) |

## Notes / non-code observations

- A `System UI isn't responding` ANR dialog from swiftshader software rendering appeared on the emulator; dismissed via "Wait". This is an emulator/system artifact, not an app defect.
- The gallery import thumbnail tap opens the Android system photo picker (`This app can only access the photos you select`) — expected behavior for `ActivityResultContracts.GetContent()`, not an app error.
- `getExternalFilesDir(PICTURES)/SpektraShot/originals/.orphans` is empty after the journey — no orphaned assets, `deleted=0` (originals never overwritten/deleted).
- "最近照片" recovery path resolves through the system picker because `READ_MEDIA_IMAGES` grants scoped access; verified the exported JPEG persists and is decodable after restart.

## Scope limits (honest)

- **DEVICE_PENDING**: no X200 Pro / MIAD01 physical device. RAW/DNG capture and true manual-sensor hardware behavior (physical ISO/shutter/focus, logical vs physical lens switching) were not exercised.
- **UNMEASURED**: Vulkan/native performance, high-memory ART-OOM limits. The `T03 OOM gate` log shows the memory-admission path was taken during export, but no quantitative performance claim is made.
- **SELF_REVIEW_ONLY**: no independent Astra/ChatGPT review of this acceptance in this cycle.
- GitHub Actions never ran (`BLOCKED_BILLING`); all evidence here is Local CI (`ci-local.sh`) + manual emulator interaction.

## Artifacts

- `artifacts/v20/v20_01_preview.png` — camera preview screen.
- `artifacts/v20/v20_02_exported.jpg` — the exported, decoded JPEG pulled from the device.

## Verdict

`CONDITIONAL_PASS`. The minimum customer path Launch→Camera→Capture→Develop→Darkroom→Export→Restart→Recover executes on the available emulator with valid artifacts and no original deletion. Physical-device acceptance and independent review remain open gates; do not mark `COMMERCIAL_RELEASE_ACCEPTED`.
