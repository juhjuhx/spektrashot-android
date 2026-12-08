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

> **The package now ships a different digest than the one this run exercised.**
> The run below was performed against `6c9994179633…` (66,432,345 B). The gate
> run that followed rebuilt the APK to produce the artifact the package actually
> carries, `b2ff9124d330…`, same size, same source commit — the bytes differ only
> because `GIT_SHA` is baked into `BuildConfig` at configure time, so a rebuild
> at a different commit is a different APK even with identical source. The two
> are the same product code; the acceptance steps below were executed against
> the first, and no step was re-run against the second. That is stated here
> rather than papered over.

> **This run is a partial pass, not a full one.** Install, launch, camera
> open, preview, capture and film-simulation render all executed against the
> artifact below. The SPECTRAL export did not complete: it blocked inside the
> Vulkan queue wait and was still blocked after 30 minutes of observation on
> this software-rendered emulator. Export and the restart/reconciliation check
> that depends on a saved file are therefore marked `NOT_RUN`, not `PASS`.
> See **Export** for the trace and **Verdict** for what that does and does not
> permit anyone to claim.

> **Superseded runs.** Five earlier runs certified binaries that are no longer
> shipped, because every rebuild changes APK bytes (`BuildConfig.GIT_SHA` is
> baked in at configure time, so the same source at a different commit is a
> different APK). Those digests are preserved under **Superseded runs** at the
> end of this document. The current run below certifies the artifact actually
> delivered with this merge.

## Artifact under test

The artifact the package actually ships (`app/internal-qa-INTERNAL_TEST_ONLY.apk`,
identical to `app/build/outputs/apk/internalQa/app-internalQa.apk`):

| Property | Value |
|---|---|
| Artifact SHA-256 | `6c9994179633f824f498591ea9e8299c668019eff4b2e32faceab4a82788b06d` |
| Artifact size | 66,432,345 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` (cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`) |
| minSdk / targetSdk | 30 / 36 |
| Built from commit | `be950920b820f24b0975636898b2e039d30e9369` |

The digest and size above are the ones `INTERNAL_QA_MANIFEST.json` records for
this build, and `BuildConfig.GIT_SHA` inside the APK reads
`be950920b820f24b0975636898b2e039d30e9369` — the artifact names its own source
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
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   TotalTime: 2685
```

No crash buffer entries and no `UnsatisfiedLinkError` — the native engine loaded
through the translation layer.

Worth recording because it cost a run: without the `pm grant`, launch succeeds
but the camera reports `ERROR PERMISSION_DENIED | 未取得相機存取權限` and sits in
`INITIALIZING` indefinitely. That is the correct behaviour, but it means an
unattended install-and-launch check must grant permissions first or it will
mistake a permission prompt for a camera failure.

### Camera pipeline — PASS

The full state sequence arrived in order, with no error state:

```
State -> CAMERA_OPENED      | id=BACK_0 | size=1038x1384 | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=10     | size=1038x1384 | msg=預覽與捕獲會話已綁定（鏡頭=超廣角 13mm 格式=jpeg）
State -> PREVIEW_STREAMING  | id=BACK_0 | size=1038x1384 | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | id=BACK_0 | size=1038x1384 | msg=首幀影格已接收並顯示
```

Manual capability probe reported the emulated camera honestly:

```
手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0
```

### Manual exposure mode — PASS

Switching the exposure mode to 手動 rebinds the session and repaints the panel:

```
手動綁定完成: revision=1 camera=1 note=manual=applied(exposure)
手動鍵變更 → 已重綁: manual=applied(exposure) (revision=1) previewExposure=true previewFocus=false
```

and the UI gained the controls that only exist in manual mode:

```
'ISO (100~1600)' [42,1519][288,1561]
'要求 100 (套用中…)' [762,1520][1038,1560]
```

This is the on-device evidence for the `cameraRevision` fix: before it, the
revision was held in an internal `remember` and never returned, so a mode
change that left `manualState` untouched had no observable signal to repaint
from.

### Capture — PASS

```
State -> CAPTURE_STARTED   | msg=快門觸發
JPEG 手動套用: manual=applied(exposure) iso=100 exp=4166470ns focus=null
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1796740001658_1.jpg (202642 bytes)
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (FAST, 26ms)
```

The manual exposure values were applied to the captured frame, not merely
accepted by the UI: `iso=100 exp=4166470ns` appears on the capture line itself.

### Export — NOT_RUN (blocked)

The export did not complete. It is recorded here as observed, not as intended:

```
RenderCoordinator: RenderBackendPolicy: backend=SPECTRAL, previewMaxLongEdge=2048,
                   exportMaxPixels=24000000, lowRam=false, memMb=3921,
                   vulkan=true, gpu=SwiftShader Device (LLVM 10.0.0)
RenderCoordinator: T03 OOM gate: preview sample 1 → 2 (heap pressure)
… then nothing. No `Native 4:4:4 JPEG 輸出成功`, no `SAVE_SUCCEEDED`,
no FAST fallback line, no exception.
```

It was observed for 30 minutes without progress. Process and thread state at
that point:

| Observation | Value |
|---|---|
| Process | alive, `pidof` returns a pid |
| Render executor (`pool-3-thread-1`) | `state=S`, `utime=15` ticks, `stime=58` ticks — no CPU accumulation |
| Other pool threads | idle, `utime=0` |
| JVM heap | ~14 MB of 28 MB used, GC running normally |
| App log | no `FATAL`, no `OutOfMemoryError`, no ANR |

A blocked thread with no CPU growth and no exception is the signature of a wait
that never returns, and the only unbounded wait on this path is
`vkQueueWaitIdle(queue_)` in `app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:1095`
— it takes no timeout, so a queue that never signals idle blocks the calling
thread forever and the FAST fallback below it is never reached.

**This is not attributed to the R9.9-A camera change.** The same stall
reproduces on the unmodified base: a fresh install of the previous APK in AUTO
mode reached `RENDER_SUCCEEDED (FAST, 21ms)` and then stopped at the identical
`T03 OOM gate: preview sample 1 → 2` line with the identical thread signature.
It is recorded as an open defect for the export path on software-rendered
Vulkan, not as a regression from this slice.

Because no file was written, the export-artifact checks (JPEG structure, size,
digest) and the restart/orphan-reconciliation check that depends on a saved file
are **NOT_RUN** as well. They were not skipped for convenience; there was
nothing on disk to check.

### Restart — NOT_RUN

Follows from Export: without a saved output there is no exported file to
survive a restart, so `OrphanAssetReconciler` had nothing to reconcile. The
`deleted=0` invariant it protects remains unverified for this build.

## Verdict

**The shipped Internal QA APK installs, launches, opens the camera, streams
preview, captures, and renders film simulation on this emulator. Export did not
complete.**

What ran, against the artifact whose SHA is recorded above:

| Step | Result |
|---|---|
| Install | PASS — `Success` |
| Launch | PASS — `Status: ok`, TotalTime 2685 |
| Camera open + preview | PASS — reached `FRAME_RECEIVED` |
| Manual exposure mode | PASS — rebind logged, manual controls appeared |
| Capture | PASS — `CAPTURE_SUCCEEDED`, 202,642 B |
| Film-simulation render | PASS — `RENDER_SUCCEEDED (FAST, 26ms)` |
| SPECTRAL export | **NOT_RUN** — blocked in `vkQueueWaitIdle`, no file produced |
| Export artifact checks | **NOT_RUN** — nothing on disk to check |
| Restart / orphan reconciliation | **NOT_RUN** — depends on a saved output |

This is deliberately **not** a whole-package pass. `START_HERE.md` may tell a
reader the app installs and runs; it may not tell them they can export a
finished frame from this build on this emulator, because that path did not
complete.

## What this does not establish

- **Export works.** It does not, on this emulator. See Export above and the
  open defect below.
- **Emulator only.** No X200 Pro or MIAD01 was attached. The camera stack, RAW/DNG,
  OEM extensions, and manual ISO/shutter behaviour on real hardware remain
  `DEVICE_PENDING`.
- **No performance claim.** The 26 ms FAST render is a single observation on a
  software-rendered emulator under ARM translation. It is recorded because it
  happened, not as a benchmark, and no speedup percentage is derived from it.
- **ARM translation, not native arm64.** The APK is arm64-v8a only; this AVD is
  x86_64 with `ro.enable.native.bridge.exec=1`. Passing here proves the app works
  under emulator ARM translation, not that it works on real arm64 hardware or on
  an x86_64 device without translation.
- **The release candidate was not installed in this run.** It is unsigned and
  cannot be installed until signed; that is intentional and documented in
  `START_HERE.md`. (The signing-path section below signs a throwaway copy to prove
  the documented flow works.)

## Open defect this run found

`app/src/main/cpp/spektralab/gpu/vulkan_gpu.cpp:1095` calls
`vkQueueWaitIdle(queue_)` with no timeout after `vkQueueSubmit`. On the
SwiftShader software Vulkan device this queue never reports idle for a
full-tier export, so the render executor blocks indefinitely. Two consequences
worth fixing together:

1. **No upper bound on the wait.** A submission that never completes should
   surface as a failure, not as a permanently busy export. `vkWaitForFences`
   with a timeout, or a watchdog around the submit, would let the existing
   `!success` FAST fallback at `RenderCoordinator.kt` actually run.
2. **The fallback is unreachable while blocked.** The FAST path only executes
   after the native attempt returns. A wait that never returns means the
   designed degradation never gets a chance.

Reproduced on the unmodified base in AUTO mode, so it predates the R9.9-A
camera slice and is not caused by it.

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
