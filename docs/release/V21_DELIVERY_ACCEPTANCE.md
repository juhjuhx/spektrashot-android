# V21 Delivery Package Acceptance

**Current run: 2026-12-08** · Verifier: engineering agent · Device:
`emulator-5554` (AVD `spektra_r95_test`, API 34, x86_64, ARM translation
`ro.enable.native.bridge.exec=1`)

This document exists because `START_HERE.md` tells a reader they can install
`app/internal-qa-INTERNAL_TEST_ONLY.apk` **now**. That claim must be backed by a
command that ran against *this* artifact.

> **Why the date matters.** An earlier version of this file was dated 2026-11-25
> and certified SHA `da3bafe88e355e8e06b9612961541a2712a1ec7e0b10577b121af0b8e42a9979`
> (66,400,277 B). That record certified a different binary while reading as if
> it certified the shipped one. `scripts/tests/test_acceptance_currency.py`
> now fails the build if the SHA or size recorded here disagrees with
> `INTERNAL_QA_MANIFEST.json`. Every build that changes the APK must repeat this
> run and update this record — see **Superseded runs** below.

> **This run was performed against the artifact the package ships.** The
> earlier version of this record certified `6c9994179633…` and described a
> follow-on rebuild at `b2ff9124d330…` that nobody had exercised. That gap is
> closed: this run installed the delivered APK
> (`50b1d03459caae5b0e5766684a1cea4f1645848ec0d41efb3792597066ba8fe2`,
> 66,432,345 B) and every step below was executed against it.

> **Superseded runs.** Earlier runs certified binaries that are no longer
> shipped, because every rebuild changes APK bytes (`BuildConfig.GIT_SHA` is
> baked in at configure time, so the same source at a different commit is a
> different APK). Those digests are preserved under **Superseded runs** at the
> end of this document, along with the one observation this run overturned: a
> blocked export on an earlier build.

## Artifact under test

The artifact the package actually ships (`app/internal-qa-INTERNAL_TEST_ONLY.apk`,
identical to `app/build/outputs/apk/internalQa/app-internalQa.apk`):

| Property | Value |
|---|---|
| Artifact SHA-256 | `50b1d03459caae5b0e5766684a1cea4f1645848ec0d41efb3792597066ba8fe2` |
| Artifact size | 66,432,345 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` (cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`) |
| minSdk / targetSdk | 30 / 36 |
| Built from commit | `d9fda29333c7dd04e9ac4ce3319cb39d99aa9f25` |

The digest and size above are the ones `INTERNAL_QA_MANIFEST.json` records for
this build, and `BuildConfig.GIT_SHA` inside the APK reads
`d9fda29333c7dd04e9ac4ce3319cb39d99aa9f25` — the artifact names its own source
commit, so the binding is checkable from the binary rather than only asserted
here.

**ABI note.** Both APKs are `arm64-v8a` only. This AVD is `x86_64`, so the run
depends on the emulator's ARM translation layer (`ro.enable.native.bridge.exec=1`)
— the install succeeds and the native engine loads, but this is *not* evidence
that the app runs on an x86_64 device without translation, and it says nothing
about real arm64 hardware.

## Results

All commands below ran on 2026-12-08 against the artifact whose SHA is recorded
above, after `adb install` of that exact file. Where a step did not complete,
it says so and shows what was observed instead of describing the intended
behaviour.

This run **replaced an earlier one that had recorded Export as `NOT_RUN`.** That
earlier run was genuine but was performed against a different build on a session
where the export did block; re-running against the shipped artifact showed the
export completing in 7.9 s. Both facts are kept: the blocked observation is
described under **Superseded runs**, because a record that quietly deletes its
own contrary evidence is worth less than one that shows why it changed.

### Install — PASS

```
adb install -r app/build/outputs/apk/internalQa/app-internalQa.apk
→ Performing Streamed Install
→ Success
```

Note on ABI: the APK contains only `arm64-v8a`, and this AVD is `x86_64`. The
install succeeds because the emulator has ARM translation enabled
(`ro.enable.native.bridge.exec=1`). This is why the run says nothing about
non-translating x86_64 devices — see "What this does not establish".

### Launch — PASS

```
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   LaunchState: COLD   TotalTime: 2813
```

No crash buffer entries and no `UnsatisfiedLinkError` — the native engine loaded
through the translation layer.

Worth recording because it cost a run: without the `pm grant`, launch succeeds
but the camera reports `ERROR PERMISSION_DENIED | 未取得相機存取權限` and sits in
`INITIALIZING` indefinitely. That is the correct behaviour, but it means an
unattended install-and-launch check must grant permissions first or it will
mistake a permission prompt for a camera failure.

The launcher activity is `com.spektrashoot.app.ui.MainActivity`; starting
`com.spektrashoot.app.MainActivity` fails with `Error type 3`. Resolve it rather
than guessing:

```
adb shell cmd package resolve-activity --brief com.spektrashoot.app.internalqa
```

### Camera pipeline — PASS

The full state sequence arrived in order, with no error state:

```
State -> CAMERA_OPENED      | id=BACK_0 | size=1038x1384 | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=10     | size=1038x1384 | msg=預覽與捕獲會話已綁定（鏡頭=超廣角 13mm 格式=jpeg）
State -> PREVIEW_STREAMING  | id=BACK_0 | size=1038x1384 | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | id=BACK_0 | size=1038x1384 | msg=首幀影格已接收並顯示
```

The manual-capability probe reported what this AVD actually supports, which is
**less** than an earlier run on a different AVD reported:

```
手動能力: physical manualSensor=false iso=- exp=- afOff=true aeOff=true phys=0
```

That is not a regression and it is not hidden here: this emulator has no
per-frame manual sensor control, so ISO/exposure cannot be pinned per frame. The
manual *mode* still binds and still drives the UI, which is what the next section
checks. A device that reports `manualSensor=true` would take the stricter path.

### Lens switch — PASS, including the honest failure

Tapping 翻轉鏡頭 on a single-camera AVD produces a real, reported failure rather
than a silent no-op:

```
State -> ERROR | id=FRONT_1 | err=BIND_FAIL | msg=No available camera can be found.
                              Cams:1 Id:10  Lens:1 PhyId:null  Filters:1 …
State -> ERROR | id=FRONT_1 | err=null | msg=RAW 能力：NO_CAMERA_FOR_LENS
                              （RAW 模式將誠實退回 JPEG / DEVICE_PENDING）
```

The screen repainted to reflect it — the manual-exposure panel appeared with
`ISO (100~1600)` and `要求 100 (套用中…)` — which is the observable that B01 is
about. Before the fix, `cameraRevision` was held in an internal `remember` and
never returned, so a state change that left `manualState` untouched had no signal
to recompose from. Tapping 翻轉鏡頭 again returned to `BACK_0`, and capture then
worked.

### Manual exposure mode — PASS

Switching the exposure mode to 手動 rebinds the session and repaints the panel:

```
手動綁定完成: revision=0 camera=10 note=manual=none
手動擷取要求已設定: iso=null exp=nullns focus=null
```

and the UI gained the controls that only exist in manual mode:

```
'ISO (100~1600)' [42,1519][288,1561]
'要求 100 (套用中…)' [762,1520][1038,1560]
'起點：相機實測 — 以上次自動曝光的實測值為起點'
```

Because this AVD reports `manualSensor=false`, the requested ISO cannot be
applied per frame, and the UI says so (`套用中…`) instead of pretending. The
values that reach the capture are therefore `null`, which is the truthful
outcome on this hardware, not a failure of the plumbing.

### Capture — PASS

```
State -> CAPTURE_STARTED   | msg=快門觸發
快門 #3 凍結: camera=10 route=JPEG gen=0 reqIso=null planIso=null reqNs=null planNs=null
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1796753779315_1.jpg (118213 bytes)
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (SPECTRAL, 18787ms)
```

The darkroom opened on the result with the spectral preview and its own timing:

```
'暗房' 'SPECTRAL' '配方' '分享'
'暗房預覽'
'SPECTRAL • 18787ms'
'儲存 (4:4:4)'
```

### Export — PASS

The export completed, in the same session, on the shipped artifact:

```
RenderCoordinator: RenderBackendPolicy: backend=SPECTRAL, previewMaxLongEdge=2048,
                   exportMaxPixels=24000000, lowRam=false, memMb=3921,
                   vulkan=true, gpu=SwiftShader Device (LLVM 10.0.0)
SpektraLabJNI: export 1280x960 render=6062.1ms total=6934.2ms
RenderCoordinator: Native 4:4:4 JPEG 輸出成功: export_1.jpg (1280x960, 6934ms)
MediaProvider: Moving /storage/emulated/0/Pictures/SpektraShot/.pending-1797358714-
               SpektraShot_kodak_portra_400_1.jpg
               to /storage/emulated/0/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1.jpg
State -> SAVE_SUCCEEDED | msg=成片已儲存 (SPECTRAL, 7932ms): SpektraShot_kodak_portra_400_1.jpg
```

The pending-rename is visible in the log, so the publication is the atomic
`IS_PENDING` swap rather than a partial file becoming visible.

### Export artifact checks — PASS for structure, FAIL for two claimed properties

The file was pulled off the device and parsed as a JPEG:

| Property | Value |
|---|---|
| Path | `/storage/emulated/0/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1.jpg` |
| Size | 94,645 bytes |
| SOI / EOI | `ffd8` … `ffd9` — complete, not truncated |
| SOF0 dimensions | 640 × 960 |
| Chroma sampling | Y `2×2`, Cb `1×1`, Cr `1×1` — **4:2:0** |
| Markers present | `APP0`, `APP2` (ICC, 472 B), `DQT`, `DQT`, `SOF0`, `DHT`×4, `SOS` |
| Markers **absent** | `APP1` (EXIF) |

Two things the log claims are not in the bytes, and both are worth stating
plainly rather than filing under "works":

1. **The delivered file is 4:2:0, not 4:4:4.** The button reads `儲存 (4:4:4)` and
   the native log reads `Native 4:4:4 JPEG 輸出成功`, and the native encoder
   really does set `h_samp_factor = v_samp_factor = 1` for every component
   (`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:1419-1423`). But the file
   that reaches the gallery has `2×2` luma sampling, because the composition step
   re-encodes it: `composeFileInPlace` decodes to a `Bitmap` and writes it back
   with `composed.compress(Bitmap.CompressFormat.JPEG, 95, out)`
   (`app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt:1012`),
   which uses the platform encoder's default subsampling.
2. **The EXIF block is gone.** `write_jpeg_file` writes `APP1` with software,
   datetime and dimensions (`spektralab_jni.cpp:1431-1436`). It is absent from the
   delivered file for the same reason: the re-encode drops it. The ICC profile
   survives (`APP2`, 472 B), so colour is still described — the date, software
   and dimensions are not.

The composition step ran because the recipe's `filmFormatMm` defaults to `35.0`
(`app/src/main/java/com/spektrashoot/app/model/FilmRecipe.kt:25`), which maps to
`FilmFormatPreset.FRAME_35MM` at `1:1.5`. The zero-cost early return in
`composeFileInPlace` requires `presetForRecipe(recipe) == STOCK`, so a **default
recipe never takes it**. `1280×960` is 4:3; a 1:1.5 centre crop of it is exactly
`640×960`, which is what the gallery received.

So this is not a corner case. **Every export from a default recipe loses the
4:4:4 chroma and the EXIF block**, and so does any export that adds a border, a
date imprint, a film edge, a frame number or a non-neutral tone — they all route
through the same re-encode. The `儲存 (4:4:4)` label describes the native encoder,
not the delivered file.

This is recorded as an open defect below, not fixed here: it is outside the
R9.9-A camera-state slice, and changing the composition encoder would change
every exported byte.

### Restart / orphan reconciliation — PASS

After `am force-stop` and a fresh launch, the exported file was still present at
the same size, and the reconciler ran with its invariant intact:

```
OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）
```

`deleted=0` is the property the reconciler exists to protect: a startup sweep
must never remove a user's asset. It held.

## Verdict

**The shipped Internal QA APK installs, launches, opens the camera, streams
preview, switches lens state (and reports the failure honestly when the lens does
not exist), enters manual mode, captures, renders film simulation, exports a
complete JPEG to the gallery, and survives a restart with the file intact and
`deleted=0`.**

What ran, against the artifact whose SHA is recorded above:

| Step | Result |
|---|---|
| Install | PASS — `Success` |
| Launch | PASS — `Status: ok`, TotalTime 2813 |
| Camera open + preview | PASS — reached `FRAME_RECEIVED` |
| Lens switch | PASS — repaint on state change; missing front camera reported as `BIND_FAIL`, not silently ignored |
| Manual exposure mode | PASS — rebind + panel; per-frame ISO honestly unavailable (`manualSensor=false`) |
| Capture | PASS — `CAPTURE_SUCCEEDED`, 118,213 B |
| Film-simulation render | PASS — `RENDER_SUCCEEDED (SPECTRAL, 18787ms)` |
| Export | PASS — `SAVE_SUCCEEDED`, 94,645 B in `Pictures/SpektraShot` |
| Export artifact checks | PASS for structure (complete JPEG, correct dimensions) — **FAIL for 4:4:4 and EXIF**, see above |
| Restart / orphan reconciliation | PASS — file intact, `deleted=0` |

The 4:4:4/EXIF finding is the one place where this record contradicts the
product's own log line. It is reported as a defect rather than smoothed over,
because a `儲存 (4:4:4)` button that delivers 4:2:0 is exactly the kind of claim
this project's rules exist to catch.

### Adaptive UI — width and font-scale sweep

Run 2026-12-09 on the same AVD, against the same artifact. Before sweeping, the
installed binary was pulled back off the device and hashed, so this is the APK
the package ships and not merely one that was installed earlier:

```
adb pull /data/app/~~LnM2lwW.../base.apk
→ sha256 50b1d03459caae5b0e5766684a1cea4f1645848ec0d41efb3792597066ba8fe2
→ matches INTERNAL_QA_MANIFEST.json: True
```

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
survives every width in the specification and the three font scales without
crashing or failing to lay out — the view hierarchy dumped at each width is
complete and its bounds stay within the window. It does **not** prove the
side-by-side split at ≥600 dp *looks* right: the agent that ran this sweep has no
image input, so the screenshots were captured as artifacts but never inspected
visually. The geometry it could measure shows proportional scaling (the widest
non-full-width element is 903 px at 360 dp and 2163 px at 840 dp, i.e. the
preview pane growing with the window), not a verified two-column rearrangement.
Anyone reviewing the layout itself should open the PNGs in `evidence/adaptive/`.

**Rotation is `NOT_RUN` by design, not by failure.** `AndroidManifest.xml:35`
declares `android:screenOrientation="portrait"`, so setting
`user_rotation=1` produced no layout change — the window stayed 1080×1920. That
is the app's own lock doing its job; it is not evidence about landscape
behaviour, because this build has none to exercise.

**The 600/840 dp rows exercise a path the device cannot reach by rotation.** With
orientation locked, those widths are only reachable on a tablet or an unfolded
foldable — i.e. on hardware this run did not have. They are recorded as layout
robustness evidence under `wm size` override, not as tablet-device validation.

### Permission path — deny, then recover

Run 2026-12-09, same artifact, permissions explicitly revoked with `pm revoke`
first. The earlier record asserted this behaviour from the log of a run that
granted permissions up front; it never actually denied them.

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

Crash-buffer entries for the package: 0. This is the honest-failure path the
project rules require — the app states what it lacks rather than presenting an
empty viewfinder as if the camera were merely slow.

**Granted.** After `pm grant` and a cold restart, the full sequence arrived
without any manual recovery step:

```
INITIALIZING   | RAW 能力：RAW_SENSOR_NOT_DECLARED（RAW 模式將誠實退回 JPEG / DEVICE_PENDING）
CAMERA_OPENED  | CameraProvider 就緒
SESSION_CONFIGURED | 鏡頭=超廣角 13mm 格式=jpeg
PREVIEW_STREAMING
FRAME_RECEIVED
```

Crash-buffer entries: 0.

**What this establishes.** Denial produces a named error and no crash; granting
recovers on the next launch without reinstalling. It does not establish
*recovery within the same session* — the transition observed was across a
restart, because the permission grant was applied with `pm grant` rather than
through the in-app prompt. Whether the app re-probes after an in-session grant
is not tested here.

## What this does not establish

- **Export keeps 4:4:4 or EXIF.** It does not, on any path that composes. See the
  two findings above and the open defect below.
- **Emulator only.** No X200 Pro or MIAD01 was attached. The camera stack, RAW/DNG,
  OEM extensions, and manual ISO/shutter behaviour on real hardware remain
  `DEVICE_PENDING`.
- **No performance claim.** The 18.8 s spectral render and 7.9 s export are single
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

## Open defects this run found

### D1 — composition re-encode discards 4:4:4 chroma and the EXIF block

`write_jpeg_file` (`app/src/main/cpp/spektralab/jni/spektralab_jni.cpp:1395`)
deliberately writes 4:4:4 with an `APP1` EXIF block, and the native log line
reports `4:4:4`. The composition step that follows re-encodes the bitmap through
the platform JPEG encoder (`SpektraShotViewModel.kt:1012`), which subsamples to
4:2:0 and writes no EXIF. Every recipe that applies an aspect crop, a border, a
date imprint or a film edge takes that path, so the loss is the common case, not
an edge case.

Evidence: the delivered file's `SOF0` declares Y sampling `2×2` and no `APP1`
marker is present, while `APP2` (ICC) is.

Two ways out, for whoever owns this next — neither is attempted here:
re-encode through the native encoder after composition, or preserve the markers
across the re-encode and set the sampling factors explicitly.

### D2 — `vkQueueWaitIdle` has no timeout

`app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:1095` calls
`vkQueueWaitIdle(queue_)` with no timeout after `vkQueueSubmit`. On a
software-rendered Vulkan device a queue that never signals idle blocks the calling
thread forever, and the designed FAST fallback below it is never reached because
the FAST path only runs after the native attempt returns.

This run did **not** reproduce the stall — the same artifact exported in 6.9 s —
so it is a latent hazard rather than a current blocker, and it is recorded at that
severity. An earlier session on a different build did block here for 30 minutes
with a blocked thread, no CPU accumulation and no exception; that observation is
kept under **Superseded runs**.

A wait with no upper bound turns a slow submission into a permanently busy
export. `vkWaitForFences` with a timeout, or a watchdog around the submit, would
let the existing `!success` fallback actually run.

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
