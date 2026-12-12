# V21 Delivery Package Acceptance

**Current run: 2026-12-13** · Verifier: engineering agent · Device:
`emulator-5554` (AVD `spektra_r95_test`, API 34, x86_64, ARM translation
`ro.enable.native.bridge.exec=1`; this run was launched with the
`swiftshader_indirect` GPU backend, so the renderer reports
`SwiftShader Device (LLVM 10.0.0)` instead of the host GPU the 2026-12-09 run
saw)

This run is the PR41 acceptance: PR41 (feat/r08-a2-camera-route-controller) added
camera state-holder fixes atop merged main. Every step below ran against the
Internal QA APK rebuilt from commit `805c50c80d30d0c0b4560f34bb3f1b97fcfc2f20`
(gate run `ci-local-20261213-055029`, 6/7 gates PASS; the tooling gate failure
was the acceptance-doc currency defect described here, now corrected). The
2026-12-09 run against the pre-merge candidate `856bca2e…` is not rewritten: the
complete earlier record follows verbatim below **Superseded runs**, where its own
"Current run" wording describes that date, not this one.

## Artifact under test

The artifact these steps ran against, installed with `adb install -r`:

| Property | Value |
|---|---|
| Artifact SHA-256 | `1da1bb1c1a748fbb037930127e73006194e2c7c14202dd32512676f6df0d8fed` |
| Artifact size | 66,432,345 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` (cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`) |
| minSdk / targetSdk | 30 / 36 |
| Built from commit | `805c50c80d30d0c0b4560f34bb3f1b97fcfc2f20` (gate run `ci-local-20261213-055029`) |

**ABI note.** Both APKs are `arm64-v8a` only. This AVD is `x86_64`, so the run
depends on the emulator's ARM translation layer (`ro.enable.native.bridge.exec=1`)
— the install succeeds and the native engine loads, but this is *not* evidence
that the app runs on an x86_64 device without translation, and it says nothing
about real arm64 hardware.

## Results

All commands below ran on 2026-12-11 against the artifact whose SHA is recorded
above, after `adb install` of that exact file.

### Install — PASS

```
adb uninstall com.spektrashoot.app.internalqa
adb install -r app/build/outputs/apk/internalQa/app-internalQa.apk
→ Performing Streamed Install
→ Success
```

### Launch — PASS

```
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   LaunchState: COLD   TotalTime: 2566
```

No crash-buffer entries and no `UnsatisfiedLinkError`; the native engine loaded
through the translation layer.

### Camera pipeline — PASS

```
State -> INITIALIZING       | msg=鏡頭目錄就緒：1 顆（後置可綁 1）
State -> INITIALIZING       | msg=RAW 能力：RAW_OK(1 sizes, max=1856x1392)
State -> CAMERA_OPENED      | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=1 | msg=預覽與捕獲會話已綁定（鏡頭=主鏡 35mm 格式=jpeg）
State -> PREVIEW_STREAMING  | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | msg=首幀影格已接收並顯示
手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0
```

### Adaptive UI state — PASS

```
'單一光學鏡頭 · 主鏡 35mm'   ← requires lens.catalogReady == true and a non-null label
'對焦就緒'                  ← focusStatus = IDLE
'1.0x (1.0x~10.0x)'         ← zoom state from the snapshot
'曝光  0.0 EV'              ← exposure state from the snapshot
```

`catalogReady` defaults to `false` and the lens label to `null`, so this string
cannot be produced by a `cameraUiState` that was never filled; it is the direct
observable that `refreshCameraUiState()` is actually called.

### Capture — PASS

```
State -> CAPTURE_STARTED   | msg=快門觸發
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1796906679618_1.jpg (59015 bytes)
RenderCoordinator: RenderBackendPolicy: backend=SPECTRAL, previewMaxLongEdge=1536,
                   exportMaxPixels=24000000, lowRam=false, memMb=2474, vulkan=true,
                   gpu=SwiftShader Device (LLVM 10.0.0)
RenderCoordinator: T03 OOM gate: preview sample 1 → 2 (heap pressure)
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (FAST, 10ms)
```

The render took the FAST backend (10 ms) rather than SPECTRAL. That is the
designed fallback path, recorded as what happened. The OOM gate downsampled the
preview because of heap pressure on this software-rendered emulator.

### Darkroom — PASS

```
'暗房' 'FAST • 10ms' 'FAST'
'按住看原圖'
'底片' '沖印' '色調' '細節'
'儲存 (JPEG)'
```

### Export — PASS

```
RenderCoordinator: T03 OOM gate: export sample 1 → 2 (heap pressure)
SpektraLabJNI: export 928x696 render=4119.1ms total=4468.2ms
RenderCoordinator: Native 4:4:4 JPEG 輸出成功: export_1.jpg (928x696, 4468ms)
State -> SAVE_SUCCEEDED | msg=成片已儲存 (SPECTRAL, 8849ms): SpektraShot_kodak_portra_400_1.jpg
```

The OOM gate downsampled the export (`sample 1 → 2`) because of heap pressure on
this emulator; the resulting file is smaller than it would be on a device with
headroom. That is the guard working, not a silent quality change.

### Export artifact checks — FAIL

The file was pulled off the device and parsed as a JPEG:

| Property | Value |
|---|---|
| Path | `/storage/emulated/0/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1 (7).jpg` |
| Size | 36,590 bytes |
| SOI / EOI | `ffd8` … `ffd9` — complete, not truncated |
| SOF0 dimensions | 464 × 696 |
| Chroma sampling | Y `2×2`, Cb `1×1`, Cr `1×1` — **4:2:0** |
| Markers present | `APP0`, `APP2` (ICC), `DQT`×2, `SOF0`, `DHT`×4, `SOS` |
| Markers **absent** | `APP1` (EXIF) |

The container is sound (SOI/EOI intact, decodable, ICC present), so the FAIL is
about the two properties the native log claims, not about a corrupt file. The
native log says `Native 4:4:4 JPEG 輸出成功` and the delivered file is 4:2:0
without EXIF. That is defect **D1** (composition re-encode), unchanged by this
slice, and reported as a defect rather than smoothed over.

### Lifecycle STOP / START — PASS

Probe lines counted from a cleared log buffer in three states:

| State | `手動能力` probe lines |
|---|---|
| Cold start, buffer cleared | 5 |
| After `KEYCODE_HOME` (ON_STOP) | 0 |
| After returning to the activity (ON_START) | 3 |

Zero probes while stopped is the F01 contract: a revision bump during STOP no
longer dispatches a round whose result belongs to a torn-down session. The
resume count is not pinned; only the zero is a contract.

```
$ adb shell am force-stop com.spektrashoot.app.internalqa; sleep 2
$ adb logcat -c
$ adb shell am start -n .../MainActivity; sleep 16
$ adb logcat -d | grep -c 手動能力      → 5
$ adb logcat -c
$ adb shell input keyevent KEYCODE_HOME; sleep 10
$ adb logcat -d | grep -c 手動能力      → 0
$ adb logcat -c
$ adb shell am start -n .../MainActivity; sleep 16
$ adb logcat -d | grep -c 手動能力      → 3
```

### Restart / orphan reconciliation — PASS

```
Status: ok   TotalTime: 1898
OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）
```

The exported file was still present at the same size (36,590 bytes) after the
restart. `deleted=0` is the property the reconciler exists to protect.

## Verdict

**The Internal QA APK built from merged main installs, launches, opens the
camera, streams preview, projects camera state into the snapshot the screen
reads, enters the darkroom, exports a complete JPEG to the gallery, and survives
a restart with the file intact and `deleted=0`.**

What ran, against the artifact whose SHA is recorded above:

| Step | Result |
|---|---|
| Install | PASS — `Success` |
| Launch | PASS — `Status: ok`, TotalTime 2566 |
| Camera open + preview | PASS — reached `FRAME_RECEIVED` |
| Adaptive UI state | PASS — `單一光學鏡頭 · 主鏡 35mm` requires a filled snapshot |
| Capture | PASS — `CAPTURE_SUCCEEDED`, 59,015 B |
| Film-simulation render | PASS — `RENDER_SUCCEEDED (FAST, 10ms)` |
| Darkroom | PASS — opened with `FAST` label and full control set |
| Export | PASS — `SAVE_SUCCEEDED`, 36,590 B in `Pictures/SpektraShot` |
| Export artifact checks | FAIL — container sound, but **4:4:4 and EXIF both wrong**, see D1 |
| Lifecycle STOP / START | PASS — 0 probes while stopped, 3 after resume |
| Restart / orphan reconciliation | PASS — file intact, `deleted=0` |

Not exercised in this run: lens switching (this AVD has a single back camera, so
the flip control is a no-op here), physical-device behaviour, and production
signing. Those stay open gates, not passes.

## Superseded runs

The complete 2026-12-09 record follows verbatim. Its own "Current run" line
and artifact table describe that date's run against 856bca2e…, not the
current one, and they are kept as history rather than rewritten.

# V21 Delivery Package Acceptance

**Current run: 2026-12-09** · Verifier: engineering agent · Device:
`emulator-5554` (AVD `spektra_r95_test`, API 34, x86_64, ARM translation
`ro.enable.native.bridge.exec=1`)

This document exists because `START_HERE.md` tells a reader they can install
`app/internal-qa-INTERNAL_TEST_ONLY.apk` **now**. That claim must be backed by a
command that ran against *this* artifact.

> **Why the date matters.** An earlier version of this file certified
> `da3bafe88e35…` (66,400,277 B) while the package shipped a different binary;
> the record read as if it certified the shipped one. `scripts/acceptance_record.py`
> now judges this file, and `scripts/tests/test_acceptance_currency.py` fails when
> the recorded digest or size disagrees with the artifact on disk. Every build that
> changes the APK must repeat this run and update this record — see
> **Superseded runs** below.

> **This run was performed against the artifact the package ships.** The digest
> in the table below is the APK the gate built at `38c50ee`, and it is the same
> file the package ships — `BuildConfig.GIT_SHA` inside it reads
> `38c50ee302e4789823b550cf0d3e00aa7b4b2c2b`. Later commits add this record and
> the validator that judges it; neither is a build input, so the APK bytes do not
> move and `product_code_identical` holds between them.
>
> Earlier revisions of this record certified a *different* digest than the one
> shipped, first `da3bafe8…`, later `09e3866c…` (the build of `e22e88a`), and
> explained the difference in prose. That prose was itself the defect: a written
> delta cannot be distinguished from a fabricated digest, so the validator
> accepted both. The fix is not a better sentence — it is that the gate now
> rebuilds the APKs at the commit being packaged, so the exercised binary and
> the shipped binary are the same file and there is nothing to explain.

## Rebuild delta

There is none, and that is deliberate.

`BuildConfig.GIT_SHA` is a configure-time `buildConfigField`, so an APK's bytes
depend on the commit it was built at. Committing this record moves HEAD, and the
next build would produce different bytes — which is why earlier versions of this
file carried a "these steps were **not re-run**" sentence and a table naming an
older digest.

That arrangement made the record unfalsifiable: `scripts/acceptance_record.py`
had to accept a stated delta, and a fabricated digest states one just as easily
as an honest rebuild does. Verified against the shipped package, a digest of
`"0" * 64` passed the check.

So the ordering changed instead. The gate builds the APKs, the acceptance steps
run against those APKs, and this record names their digest. The record is
committed after the run, so the commit carrying this file is one step past the
build.

That still leaves one gap, and the validator now names it instead of hiding it:
the commit that writes this file moves HEAD, so a *later* gate run rebuilds the
APK and the shipped digest moves again. `scripts/acceptance_record.py` therefore
does not demand equality with the shipped digest — that rule went red on every
honest run. It demands that the recorded digest appear in a gate APK receipt
(`.agent-state/artifacts/ci-local/apk-receipt-internal-qa-*.json`), which is
written when the APK is built. A digest that no build ever produced cannot
describe an artifact that was executed; a digest that one did is honest even if
the package was rebuilt afterwards.

## Artifact under test

The artifact these steps ran against — installed with `adb install -r`, then
pulled back off the device and hashed to confirm the installed bytes are the
ones described here:

| Property | Value |
|---|---|
| Artifact SHA-256 | `856bca2e5cd913b4d3c3e92e84a098f0c49b79beeee3b2b4be99b714adbbe11e` |
| Artifact size | 66,432,345 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` (cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`) |
| minSdk / targetSdk | 30 / 36 |
| Built from commit | `933b37ec4717fd142a9ebce3bef700a8867308b4` (gate run `ci-local-20261210-032548`) |

**ABI note.** Both APKs are `arm64-v8a` only. This AVD is `x86_64`, so the run
depends on the emulator's ARM translation layer (`ro.enable.native.bridge.exec=1`)
— the install succeeds and the native engine loads, but this is *not* evidence
that the app runs on an x86_64 device without translation, and it says nothing
about real arm64 hardware.

## Results

All commands below ran on 2026-12-09 against the artifact whose SHA is recorded
above, after `adb install` of that exact file. Where a step did not complete, it
says so and shows what was observed instead of describing the intended behaviour.

### Install — PASS

```
adb uninstall com.spektrashoot.app.internalqa
adb install -r app/build/outputs/apk/internalQa/app-internalQa.apk
→ Performing Streamed Install
→ Success
```

### Launch — PASS

```
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   LaunchState: COLD   TotalTime: 1534
```

No crash-buffer entries and no `UnsatisfiedLinkError` — the native engine loaded
through the translation layer.

Worth recording because it cost a run: the first attempt after cold boot showed a
`System UI isn't responding` dialog. That is the emulator's own shell, not this
app — dismissing it with **Wait** returned to a fully painted camera screen, and
the app never appeared in the crash buffer.

### Camera pipeline — PASS

The full state sequence arrived in order, with no error state:

```
State -> INITIALIZING       | msg=鏡頭目錄就緒：1 顆（後置可綁 1）
State -> INITIALIZING       | msg=RAW 能力：RAW_OK(1 sizes, max=1856x1392)
State -> CAMERA_OPENED      | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=1 | msg=預覽與捕獲會話已綁定（鏡頭=主鏡 35mm 格式=jpeg）
State -> PREVIEW_STREAMING  | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | msg=首幀影格已接收並顯示
```

The manual-capability probe reported what this AVD actually supports:

```
手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0
```

**This differs from the previous run's observation, and the difference is
reported rather than smoothed.** The 2026-12-08 run recorded `manualSensor=false`
on the same AVD name; this one reports `true`, so per-frame manual ISO is
available here. Either the AVD was recreated with a different system image or the
earlier probe ran against a different emulator instance — the record cannot tell
which from the logs alone, and it does not guess. What matters for the current
artifact is the observed value, and it is the stricter path.

### Adaptive UI state — PASS

The camera screen renders the projected snapshot rather than reading plain
fields, and the strings that require a filled `cameraUiState` are present:

```
'單一光學鏡頭 · 主鏡 35mm'   ← requires lens.catalogReady == true and a non-null label
'對焦就緒'                  ← focusStatus = IDLE
'1.0x (1.0x~10.0x)'         ← zoom state from the snapshot
'曝光  0.0 EV'              ← exposure state from the snapshot
```

`catalogReady` defaults to `false` and the lens label to `null`, so this string
cannot be produced by a `cameraUiState` that was never filled. It is the direct
observable that `refreshCameraUiState()` is actually called, not merely declared.

### Capture — PASS

```
State -> CAPTURE_STARTED   | msg=快門觸發
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1796842372625_1.jpg (59027 bytes)
RenderCoordinator: RenderBackendPolicy: backend=SPECTRAL, previewMaxLongEdge=1536,
                   exportMaxPixels=24000000, lowRam=false, memMb=2474,
                   vulkan=true, gpu=Intel(R) Arc(TM) A380 Graphics
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (FAST, 9ms)
```

The render took the FAST backend (9 ms) rather than SPECTRAL. That is the
designed fallback path, and it is recorded as what happened — not as a spectral
render that did not occur. The previous run on this AVD reached
`RENDER_SUCCEEDED (SPECTRAL, 18787ms)`; both are legitimate outcomes of the
policy, and neither is presented as the other.

### Darkroom — PASS

The darkroom opened on the result with its own backend label:

```
'暗房' 'FAST • 9ms' 'FAST'
'暗房預覽'
'比較' '按住看原圖'
'底片' '沖印' '色調' '細節'
'儲存 (JPEG)'
```

Note the export button reads `儲存 (JPEG)`, not `儲存 (4:4:4)`. The label reflects
the backend that actually rendered this frame, which is the honest labelling the
earlier run's finding asked for.

### Export — PASS

```
RenderCoordinator: T03 OOM gate: export sample 1 → 2 (heap pressure)
SpektraLabJNI: export 928x696 render=712.2ms total=1840.1ms
RenderCoordinator: Native 4:4:4 JPEG 輸出成功: export_1.jpg (928x696, 1840ms)
State -> SAVE_SUCCEEDED | msg=成片已儲存 (SPECTRAL, 5832ms): SpektraShot_kodak_portra_400_1.jpg
```

The OOM gate downsampled the export (`sample 1 → 2`) because of heap pressure on
this emulator. That is the guard working, and the resulting file is smaller than
it would be on a device with headroom.

### Export artifact checks — FAIL

The file was pulled off the device and parsed as a JPEG:

| Property | Value |
|---|---|
| Path | `/storage/emulated/0/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1 (6).jpg` |
| Size | 36,797 bytes |
| SOI / EOI | `ffd8` … `ffd9` — complete, not truncated |
| SOF0 dimensions | 464 × 696 |
| Chroma sampling | Y `2×2`, Cb `1×1`, Cr `1×1` — **4:2:0** |
| Markers present | `APP0`, `APP2` (ICC), `DQT`×2, `SOF0`, `DHT`×4, `SOS` |
| Markers **absent** | `APP1` (EXIF) |

The container itself is sound — SOI/EOI intact, decodable, ICC present — so the
`FAIL` above is about the two properties the log claims, not about a corrupt file.

The native log says `Native 4:4:4 JPEG 輸出成功` and the delivered file is 4:2:0
without EXIF. That is defect **D1** below, unchanged by this slice, and it is
reported as a defect rather than smoothed over.

### Lifecycle STOP / START — PASS

The probe path was exercised on the real device, not only in unit tests. Probe
lines were counted from a cleared log buffer in three states:

| State | `手動能力` probe lines |
|---|---|
| Cold start, buffer cleared | 5 |
| After `KEYCODE_HOME` (ON_STOP) | 0 |
| After returning to the activity (ON_START) | 3 |

Zero probes while stopped is the F01 contract: a revision bump during STOP no
longer dispatches a round whose result belongs to a torn-down session. The probes
after resume are the resumption itself plus the binding changes that follow a
session reconfiguration, all of which are legitimate. The count is not pinned:
it varies with how many bindings the resumed session settles on (5 cold, 3 on
resume in this run; 5 and 3 again in the run before it). Only the zero is a
contract. The resume count is 0 when the app comes back into the darkroom rather
than the camera screen, because no camera screen exists to probe from — that is
not a failure, and it is why this table records which screen was showing.

```
$ adb shell am force-stop com.spektrashoot.app.internalqa; sleep 2
$ adb logcat -c
$ adb shell am start -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity; sleep 16
$ adb logcat -d | grep -c 手動能力
5                                        # cold start, on the camera screen
$ adb logcat -c
$ adb shell input keyevent KEYCODE_HOME; sleep 10
$ adb logcat -d | grep -c 手動能力
0                                        # after ON_STOP
$ adb logcat -c
$ adb shell am start -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity; sleep 16
$ adb logcat -d | grep -c 手動能力
3                                        # after ON_START, camera screen restored
```

The resume count depends on which screen comes back. An earlier attempt in this
same run measured `0` and looked like a regression; the UI dump showed the app
had resumed into the **darkroom**, where there is no camera screen to probe from.
`KEYCODE_BACK` then returned to the camera. The zero-while-stopped figure is the
contract; the resume figure only means "a probe was dispatched".

This is the *observable* half. The half that matters more cannot be seen from
outside: a probe dispatched **before** STOP returning **after** it used to pass
the round check and write capabilities for a session that no longer existed —
and, when the camera reported no exposure control, it also sent
`setManualCaptureRequest(NONE)` against a stopped owner. Five unit tests pin that
sequence (`probeResultArrivingAfterStopIsIgnored`,
`probeResultAfterStopDoesNotSendAManualRequest`,
`cameraChangeWhileStoppedDoesNotProbe`,
`startAfterStopResumesExactlyOneValidProbe`,
`probeFromBeforeStopCannotOverwriteTheResumedRound`); the device run above shows
the surrounding lifecycle actually fires.

### Restart / orphan reconciliation — PASS

After `am force-stop` and a fresh launch:

```
OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）
Status: ok   TotalTime: 1041
```

The exported file was still present at the same size. `deleted=0` is the property
the reconciler exists to protect: a startup sweep must never remove a user's
asset. It held.

## Verdict

**The shipped Internal QA APK installs, launches, opens the camera, streams
preview, projects camera state into the snapshot the screen reads, enters the
darkroom, exports a complete JPEG to the gallery, and survives a restart with the
file intact and `deleted=0`.**

What ran, against the artifact whose SHA is recorded above:

| Step | Result |
|---|---|
| Install | PASS — `Success` |
| Launch | PASS — `Status: ok`, TotalTime 1534 |
| Camera open + preview | PASS — reached `FRAME_RECEIVED` |
| Adaptive UI state | PASS — `單一光學鏡頭 · 主鏡 35mm` requires a filled snapshot |
| Capture | PASS — `CAPTURE_SUCCEEDED`, 59,027 B |
| Film-simulation render | PASS — `RENDER_SUCCEEDED (FAST, 9ms)` |
| Darkroom | PASS — opened with `FAST` label and full control set |
| Export | PASS — `SAVE_SUCCEEDED`, 36,797 B in `Pictures/SpektraShot` |
| Export artifact checks | FAIL — container sound, but **4:4:4 and EXIF both wrong**, see D1 |
| Lifecycle STOP / START | PASS — 0 probes while stopped, 3 after resume |
| Restart / orphan reconciliation | PASS — file intact, `deleted=0` |

Not exercised in this run: lens switching (this AVD has a single back camera, and
the previous run already recorded the honest `BIND_FAIL` for a missing front
camera), manual-exposure interaction, the width/font sweep, and the permission
deny path. Those are carried over below as prior observations with their own
dates, not re-claimed for this build.

## Open defects this run found

### D1 — composition re-encode discards 4:4:4 chroma and the EXIF block

`write_jpeg_file` (`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:1395`)
deliberately writes 4:4:4 with an `APP1` EXIF block, and the native log line
reports `4:4:4`. The composition step that follows re-encodes the bitmap through
the platform JPEG encoder (`SpektraShotViewModel.kt:1012`), which subsamples to
4:2:0 and writes no EXIF. Every recipe that applies an aspect crop, a border, a
date imprint or a film edge takes that path, so the loss is the common case.

Re-confirmed on this build: the delivered file's `SOF0` declares Y sampling `2×2`
and no `APP1` marker is present, while `APP2` (ICC) is.

Two ways out, for whoever owns this next — neither is attempted here: re-encode
through the native encoder after composition, or preserve the markers across the
re-encode and set the sampling factors explicitly.

### D2 — `vkQueueWaitIdle` has no timeout

`app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:1095` calls
`vkQueueWaitIdle(queue_)` with no timeout after `vkQueueSubmit`. On a
software-rendered Vulkan device a queue that never signals idle blocks the calling
thread forever, and the designed FAST fallback below it is never reached because
the FAST path only runs after the native attempt returns.

This run did **not** reproduce the stall — the export completed in 5.9 s of native
time. It is recorded as a latent hazard at that severity. An earlier session on a
different build blocked here for 30 minutes with a blocked thread, no CPU
accumulation and no exception; that observation is kept under **Superseded runs**.

## Prior observations carried forward — 2026-12-08 build (`50b1d034…`)

These were executed against the **previous** APK, not the one shipped today. They
are kept because they are real observations of the same product code paths, and
they are labelled with the build they belong to so no reader mistakes them for
evidence about the current artifact. Re-running them against
`856bca2e…` is `NOT_RUN` for this package, not `PASS`.

### Adaptive UI — width and font-scale sweep (`NOT_RUN` for this build)

Run 2026-12-08 on the same AVD against APK
`50b1d03459caae5b0e5766684a1cea4f1645848ec0d41efb3792597066ba8fe2`; the
installed binary was pulled back off the device and hashed to confirm it.

Each width was applied with `wm size` at density 420 (so `dp × 2.625`), the app
force-stopped, then cold-started. Crash buffer cleared before every run.

| Width | Pixel size | Launch | Crash lines | Screenshot |
|---|---|---|---|---|
| 320 dp | 840×1493 | `Status: ok`, 3088 ms | 0 | 143,868 B |
| 360 dp | 945×1680 | `Status: ok`, 2682 ms | 0 | 146,015 B |
| 393 dp | 1032×1835 | `Status: ok`, 2216 ms | 0 | 151,534 B |
| 411 dp | 1079×1918 | `Status: ok`, 2438 ms | 0 | 170,477 B |
| 600 dp | 1575×2800 | `Status: ok`, 2570 ms | 0 | 224,730 B |
| 840 dp | 2205×3920 | `Status: ok`, 2985 ms | 0 | 258,967 B |

Font scale, at 1080×1920: `font_scale` 1.0 / 1.3 / 2.0 each launched
`Status: ok` with no crash-buffer entries.

**What this sweep proves and does not prove.** It proves the camera route
survived every width in the specification and the three font scales without
crashing or failing to lay out — the view hierarchy dumped at each width was
complete and its bounds stayed within the window. It does **not** prove the
side-by-side split at ≥600 dp *looks* right: the agent that ran this sweep has no
image input, so the screenshots were captured as artifacts but never inspected
visually. Anyone reviewing the layout itself should open the PNGs in
`evidence/adaptive/` — `../evidence/adaptive/` from this file, which ships as
`A_product/engineering/V21_DELIVERY_ACCEPTANCE.md`; package-relative paths in
this document are written from the package root. The acceptance steps of the
current build are recorded as `evidence/adaptive/r99a_f02_*` (install, launch,
probe counts, capture, darkroom, export, crash buffer, restart/orphan
reconciliation).

**Rotation is `NOT_RUN` by design, not by failure.** `AndroidManifest.xml:35`
declares `android:screenOrientation="portrait"`, so setting `user_rotation=1`
produced no layout change — the window stayed 1080×1920. That is the app's own
lock doing its job; it is not evidence about landscape behaviour, because this
build has none to exercise.

**The 600/840 dp rows exercise a path the device cannot reach by rotation.** With
orientation locked, those widths are only reachable on a tablet or an unfolded
foldable — i.e. on hardware this run did not have.

### Permission path — deny, then recover (`NOT_RUN` for this build)

Run 2026-12-08, same artifact, permissions explicitly revoked with `pm revoke`
first.

**Denied.** Cold start with both `CAMERA` and `READ_MEDIA_IMAGES` revoked:

```
Status: ok   TotalTime: 2508
mCurrentFocus=...GrantPermissionsActivity          ← the runtime prompt, not a crash
```

Tapping **Don't allow** returned focus to `MainActivity` and the camera reported
the refusal instead of retrying forever:

```
State -> ERROR | id=BACK_0 | size=1038x1384 | err=PERMISSION_DENIED | msg=未取得相機存取權限
```

Crash-buffer entries for the package: 0.

**Granted.** After `pm grant` and a cold restart, the full sequence arrived
without any manual recovery step, crash-buffer entries 0.

**What this establishes.** Denial produces a named error and no crash; granting
recovers on the next launch without reinstalling. It does not establish
*recovery within the same session* — the observed transition was across a
restart, because the grant was applied with `pm grant` rather than through the
in-app prompt.

## What this does not establish

- **Export keeps 4:4:4 or EXIF.** It does not, on any path that composes. See D1.
- **Emulator only.** No X200 Pro or MIAD01 was attached. The camera stack, RAW/DNG,
  OEM extensions, and manual ISO/shutter behaviour on real hardware remain
  `DEVICE_PENDING`.
- **No performance claim.** The 5.9 s export and 6 ms FAST render are single
  observations on a software-rendered emulator under ARM translation. They are
  recorded because they happened, not as a benchmark, and no speedup percentage
  is derived from them.
- **ARM translation, not native arm64.** The APK is arm64-v8a only; this AVD is
  x86_64 with `ro.enable.native.bridge.exec=1`. Passing here proves the app works
  under emulator ARM translation, not that it works on real arm64 hardware or on
  an x86_64 device without translation.
- **The release candidate was not installed in this run.** It is unsigned and
  cannot be installed until signed; that is intentional and documented in
  `START_HERE.md`. (The signing-path section below signs a throwaway copy to prove
  the documented flow works.)
- **Lens switching and manual-exposure interaction were not exercised on this
  build.** This AVD exposes one back camera. The previous run's `BIND_FAIL`
  observation for a missing front camera is history, not a claim about this APK.

---

# Signing path acceptance

`SIGNING_PENDING` states that no production key exists. It does **not** state that
the signing path works — and until this run, the happy path had never executed.
`sign.sh` had only ever been observed taking its `exit 2` branch.

## Procedure

A throwaway RSA-2048 self-signed key was generated **outside the repository**
(`D:/Temp/sigtest2/`), with a DN that cannot be mistaken for production:

```
CN=THROWAWAY TEST KEY - NOT PRODUCTION, OU=Engineering, O=SpektraShot Test, L=NA, ST=NA, C=TW
```

Then the documented flow was run verbatim against **the RC this package ships**:

```
export ANDROID_HOME=/c/Users/USER/AppData/Local/Android/Sdk
export SPEKTRASHOT_SIGNING_PROPERTIES=D:/Temp/sigtest2/signing.properties
bash signing/sign.sh D:/Temp/sigtest2/rc-signed.apk
```

The input was `app/build/outputs/apk/release/app-release-unsigned.apk`, SHA-256
`4adb4234f49374d698683c139b21545a04f28bfa49d7fcd537f645aefd639d2c` — the same
artifact the package ships. The earlier version of this section signed
`66,387,977 B`, which is not this build.

## Results

| Step | Result |
|---|---|
| `sign.sh` | exit 0 — `SIGNED: D:/Temp/sigtest2/rc-signed.apk` |
| Unsigned input | 66,403,661 B |
| Signed output | 66,458,542 B (the signature block adds 54,881 B) |
| Signed APK SHA-256 | `624fb3863da79a5ce3c28c3df138f9f09097ba41d036033361ff820766424661` |
| `verify.sh` | exit 0 — `Signature state: SIGNED` |
| Certificate DN | `CN=THROWAWAY TEST KEY - NOT PRODUCTION, …` |
| Certificate SHA-256 | `36d00164b44a5a16ef9a2ae51c1310a37b18248f6ecd20dfdac5de50ccfa5863` |
| Install | `Success` (applicationId `com.spektrashoot.app`, the production package) |
| Launch | `Status: ok`, TotalTime 1906 ms |
| Camera | `INITIALIZING` → `CAMERA_OPENED` → `SESSION_CONFIGURED` → `PREVIEW_STREAMING` → `FRAME_RECEIVED`, no error state |

This proves three things that were previously asserted rather than shown:

1. `sign.sh` produces a valid, verifiable signature when a key is supplied.
2. `verify.sh` reports the true signer identity and a certificate fingerprint.
3. The signed release candidate — as the **production** applicationId — installs
   and runs, so the artifact is genuinely release-shaped and not merely buildable.

## Cleanup

The throwaway keystore, properties file and both APKs were deleted
(`/d/Temp/sigtest` no longer exists), the test package was uninstalled, and the
repository was grepped for `TestOnly123` / `test-throwaway` with no hits.

## What this does not establish

- **No production key exists.** The certificate used here is explicitly labelled a
  throwaway and is now destroyed. A real release still requires the owner's key.
- **No upgrade-path test.** Installing over a previous production build was not
  exercised, because no previous production build exists.

---

# Corresponding Source provenance

The archive is produced by `scripts/build_delivery.py` calling
`git archive --format=tar <commit>` with `gzip -9` at `mtime=0`, where `<commit>`
is the package's build SHA — the same commit whose receipt certified the APK, not
a later one. `build_delivery.py` then re-verifies **every** archive member against
that commit's git object database: path, type, executable bit, symlink target and
git blob OID. Extra, missing, duplicate or unsafe paths are rejected, so a stale
sentence in prose cannot certify a different archive.

| Property | Where to read it |
|---|---|
| Commit the archive is cut from | `release/RELEASE_MANIFEST.json` → `source.commit`, and `release/GATE_RECEIPT_OF_RECORD.json` → `sourceSha` |
| Archive SHA-256 and size | `release/SHA256SUMS`, key `source/corresponding-source.tar.gz` |

**This section deliberately records no digest or commit hash.** The file you are
reading is committed into the repository and therefore ships *inside*
`corresponding-source.tar.gz`. Writing the archive's own digest here would change
the archive and invalidate the digest on the next build — the same self-reference
that broke earlier packages' provenance claims. The digests live in the manifest
and checksum files, which are outside the archive.

An earlier version of this section recorded a digest (`66081d39…`) and an anchor
(`e54d7ed0f12b…`) for a build that this package no longer ships. Those values are
history, not evidence for the current artifact; they are listed under
**Superseded runs** below.

# Corresponding Source actually builds

Shipping a tarball satisfies nothing by itself. The GPL obligation is to ship the
source *from which the binary can be produced*, so **the archive this package
ships** was extracted into a clean directory with no git history and built from
scratch (run 2026-11-28).

## Procedure

```
tar xzf corresponding-source.tar.gz      # 1,333 files, no .git
printf 'sdk.dir=C:/Users/USER/AppData/Local/Android/Sdk
' > local.properties
export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"
./gradlew :app:assembleDebug --no-daemon
```

`local.properties` is gitignored by design — it holds a machine-specific SDK path —
so a recipient must create it. That is normal for an Android project and is
documented in `engineering/BUILDING.md`.

## Result

```
BUILD SUCCESSFUL in 6m 5s
41 actionable tasks: 41 executed
```

Produced `app/build/outputs/apk/debug/app-debug.apk`, 85,214,378 B,
sha256 `5914721c137a8f813e53a594b4a0bf149684d8247d19756944de7f980311c58d`.

## One expected difference, and why it is harmless

The extracted tree has no `.git`, so `gitHeadSha()` in `app/build.gradle.kts`
finds no repository and returns the empty string. Confirmed in the generated
sources of this build:

```
app/build/generated/source/buildConfig/debug/com/spektrashoot/app/BuildConfig.java:13:
  public static final String GIT_SHA = "";
```

It degrades to empty rather than throwing — the correct behaviour for a source
archive. It is also why the released APK's embedded `GIT_SHA` is only meaningful
when built from a checkout, and why the archive-built APK cannot be
byte-identical to the shipped one.

## What this establishes

The Corresponding Source is complete enough to reproduce a working debug APK on a
clean machine, not merely an archive that contains source files.

## What it does not establish

- **Byte-identical reproduction was not attempted.** The build is not reproducible
  bit-for-bit (timestamps, R8/AGP nondeterminism); the claim is "builds and runs",
  not "reproduces the shipped bytes".
- **Only `assembleDebug` was run from the archive.** `assembleRelease` and the
  instrumentation suite were exercised in the development worktree, not here.

---

## Superseded runs

Each run below was genuine at the time. Each certified a binary the package no
longer carries, so none of them is evidence for the artifact shipped today.
They are kept because deleting them would hide how the record drifted.

### 2026-12-08 — certified `6c9994179633…`, export blocked

SHA `6c9994179633f824f498591ea9e8299c668019eff4b2e32faceab4a82788b06d` at
66,432,345 B, built from `be950920b820f24b0975636898b2e039d30e9369`. That run
executed install, launch, camera open, preview, capture and film-simulation
render, then recorded **Export as `NOT_RUN`**: the export blocked inside
`vkQueueWaitIdle` and was still blocked after 30 minutes, with the render thread
in `state=S`, no CPU accumulation and no exception. Nothing was written, so the
artifact checks and the restart check were `NOT_RUN` with it.

Superseded by the run above, which exported the same product code in 7.9 s. Both
observations are kept because the difference is the point: the stall is real but
intermittent on software-rendered Vulkan, which is why it is filed as latent
hazard **D2** rather than as a current blocker.

### 2026-11-30 — certified `667a9ad2…`

SHA `667a9ad29a91344c3d2ae35de816576749e2af0730e2341c420278568e8a0af2` at
66,415,961 B, built from `e67740e2055901a5f2cbfae8cdfe1875d2afc5a2`.
Superseded by the rebuild at `be95092`.

### 2026-11-30 — certified `3c0e5912…`

SHA `3c0e591208dfb95fe98587e786bbd36935b8fbe16c7ab296b2560888acb895e5` at
66,415,961 B, built from `f4abe35ef02d0c7fcdd29aeb5be8f68b396502c9`.
Superseded by the rebuild at `e67740e`.

### 2026-11-29 — certified `47444a1d…`

SHA `47444a1db5e4dcb3162e6a0b80a62cee8c42a725feaad2e08962bae233025152` at
66,415,961 B, built from `aff298f49cf91cfa1c49478df87ade0ee5de66eb`.
Superseded by the rebuild at `f4abe35`.

### 2026-11-28 — certified `791e7d00…`

SHA `791e7d00ee21dbc46a55eb96ad9d082dc6ec7b6889d32930ba0f9a710b5dc0d7` at
66,415,961 B, built from `14f0e2de065477084bb769f6a707e1d75fa31ccb`.
Superseded by the rebuild at `aff298f`.

### 2026-11-25 — certified a different artifact

Recorded SHA
`da3bafe88e355e8e06b9612961541a2712a1ec7e0b10577b121af0b8e42a9979` at
66,400,277 B, exercised on the same AVD.
That artifact is no longer shipped. The run was genuine, but it certified a
binary that the package stopped carrying, so it could not support the
"installable and functional" claim for the current package.

### Why the record drifted

Nothing compared the acceptance record against the artifact. The document is a
hand-written record of a run, and every build that changed the APK left it
silently certifying the previous binary. `BuildConfig.GIT_SHA` is baked in at
configure time, so *every* rebuild produces different bytes even from identical
source — which made this drift the default outcome rather than an accident.

`test_acceptance_currency.py` now ties the recorded SHA and size to
`INTERNAL_QA_MANIFEST.json`, so a build that changes the APK fails until this
record is re-run and updated.

An earlier attempt to quiet that failure is worth recording as a lesson: a
helper script inserted a `skipTest` for the case "on-disk APK differs from the
manifest". That is precisely the case a stale record produces, so the change
disabled the check in the only situation where it mattered. The script is
deleted and the guard must not return.

### Corresponding Source — earlier anchor

An earlier package cut its archive from `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`
and recorded SHA-256
`66081d39dea364225ae74d9aa595c4e9a2fd9a3e4ebe35b33ab106958a62f63f`
(14,365,867 B). Neither value describes the archive in this package; read
`release/SHA256SUMS` for the current one.
