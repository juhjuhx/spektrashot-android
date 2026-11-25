# V21 Delivery Package Acceptance

Date: 2026-11-25 · Verifier: engineering agent · Device: `emulator-5554` (AVD `spektra_r95_test`, API 34, x86_64)

This document exists because `START_HERE.md` in the delivery package tells a reader
they can install `app/internal-qa-INTERNAL_TEST_ONLY.apk` **now**. That claim was
written before the artifact was ever installed. It is verified here, from the
delivery copy rather than the build output, so the claim is backed by a command
that ran.

## Artifact under test

Taken from the delivery package, not from `app/build/`:

```
D:/666/SpectraShot/delivery/SpektraShot-V21/app/internal-qa-INTERNAL_TEST_ONLY.apk
```

| Property | Value |
|---|---|
| SHA-256 | `da3bafe88e355e8e…` (full value in `release/SHA256SUMS`) |
| Size | 66,400,277 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` |
| minSdk / targetSdk | 30 / 36 |

## Results

### Install

```
adb install app/internal-qa-INTERNAL_TEST_ONLY.apk
→ Performing Streamed Install
→ Success
```

### Launch

Permissions granted explicitly (`CAMERA`, `READ_MEDIA_IMAGES`), then cold start:

```
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   TotalTime: 4660
```

### Camera pipeline

The full state sequence arrived, in order, with no error state:

```
State -> CAMERA_OPENED      | id=BACK_0 | size=1038x1384 | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=0      | size=1038x1384 | msg=預覽與捕獲會話已綁定（鏡頭=主鏡 35mm 格式=jpeg）
State -> PREVIEW_STREAMING  | id=BACK_0 | size=1038x1384 | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | id=BACK_0 | size=1038x1384 | msg=首幀影格已接收並顯示
```

Manual capability probe reported the emulated camera honestly:

```
手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0
```

### Capture

```
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1795568328941_1.jpg (61287 bytes)
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (FAST, 34ms)
```

### Export

```
RenderCoordinator: T03 OOM gate: export sample 1 → 2 (heap pressure)
State -> SAVE_SUCCEEDED | msg=成片已儲存 (SPECTRAL, 14236ms): SpektraShot_kodak_portra_400_1795568415850.jpg
```

Note the OOM gate firing during a real export: the memory admission path was
exercised by actual heap pressure, not by a synthetic unit test.

The exported file was pulled and decoded:

| Check | Result |
|---|---|
| Size | 37,230 bytes |
| JPEG SOI / EOI | `ffd8` / `ffd9` — well formed |
| Decodes | 464 × 696, RGB |
| SHA-256 | `c9386b79874ba22f2d6656cf64ac1fcc58a51dd53145db36d4d66e8842feaf3d` |

### Restart and orphan reconciliation

```
adb shell am force-stop com.spektrashoot.app.internalqa
adb shell am start -W ...
→ Status: ok   TotalTime: 3623

OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）
State -> CAMERA_OPENED | id=BACK_0
```

`deleted=0` is the invariant that matters: reconciliation must never delete a
user's photo. The exported JPEG was still present after restart.

## Verdict

**The delivery Internal QA APK is installable and functional on the emulator.**
Install → launch → camera open → capture → render → export → restart → recover all
succeeded from the packaged artifact.

## What this does not establish

- **Emulator only.** No X200 Pro or MIAD01 was attached. The camera stack, RAW/DNG,
  OEM extensions, and manual ISO/shutter behaviour on real hardware remain
  `DEVICE_PENDING`.
- **Export timing is not a performance claim.** The 14,236 ms SPECTRAL export and
  34 ms FAST render are single observations on a software-rendered emulator. They
  are recorded because they happened, not as benchmarks.
- **The release candidate was not installed.** It is unsigned and cannot be
  installed; that is intentional and documented in `START_HERE.md`.
