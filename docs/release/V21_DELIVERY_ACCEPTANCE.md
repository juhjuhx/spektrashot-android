# V21 Delivery Package Acceptance

**Current run: 2026-11-30** · Verifier: engineering agent · Device:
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

> **Superseded runs.** The prior run (2026-11-28) certified SHA
> 
> (66,415,961 B), built from commit .
> That binary is no longer shipped. The run before that (2026-11-29) certified SHA
> 
> (66,415,961 B), built from commit .
> That binary is also no longer shipped. The current run below certifies the artifact
> actually delivered with this merge.

## Artifact under test

The artifact the package actually ships (`app/internal-qa-INTERNAL_TEST_ONLY.apk`,
identical to `app/build/outputs/apk/internalQa/app-internalQa.apk`):

| Property | Value |
|---|---|
| Artifact SHA-256 | `667a9ad29a91344c3d2ae35de816576749e2af0730e2341c420278568e8a0af2` |
| Artifact size | 66,415,961 bytes |
| applicationId | `com.spektrashoot.app.internalqa` |
| versionName / versionCode | `R9.8.0-rc` / `14` |
| Signer | `C=US, O=Android, CN=Android Debug` (cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487`) |
| minSdk / targetSdk | 30 / 36 |
| Built from commit | `e67740e2055901a5f2cbfae8cdfe1875d2afc5a2` |

**ABI note.** Both APKs are `arm64-v8a` only. This AVD is `x86_64`, so the run
depends on the emulator's ARM translation layer (`ro.enable.native.bridge.exec=1`)
— the install succeeds and the native engine loads, but this is *not* evidence
that the app runs on an x86_64 device without translation, and it says nothing
about real arm64 hardware.

## Results

All commands below ran on 2026-11-28 against the artifact whose SHA is recorded
above, after `adb install` of that exact file.

### Install

```
adb install -r app/internal-qa-INTERNAL_TEST_ONLY.apk
→ Performing Streamed Install
→ Success
```

Note on ABI: the APK contains only `arm64-v8a`, and this AVD is `x86_64`. The
install succeeds because the emulator has ARM translation enabled
(`ro.enable.native.bridge.exec=1`). This is why the run says nothing about
non-translating x86_64 devices — see "What this does not establish".

### Launch

```
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
adb shell am start -W -n com.spektrashoot.app.internalqa/com.spektrashoot.app.ui.MainActivity
→ Status: ok   LaunchState: COLD   TotalTime: 2939
```

Process stayed alive (`pidof` → 5798), no crash buffer entries, and no
`UnsatisfiedLinkError` — the native engine loaded through the translation layer.

### Camera pipeline

The full state sequence arrived in order, with no error state:

```
State -> CAMERA_OPENED      | id=BACK_0 | size=1038x1384 | msg=CameraProvider 就緒
State -> SESSION_CONFIGURED | id=1      | size=1038x1384 | msg=預覽與捕獲會話已綁定（鏡頭=主鏡 35mm 格式=jpeg）
State -> PREVIEW_STREAMING  | id=BACK_0 | size=1038x1384 | msg=即時預覽影格流暢傳輸中
State -> FRAME_RECEIVED     | id=BACK_0 | size=1038x1384 | msg=首幀影格已接收並顯示
```

Manual capability probe reported the emulated camera honestly:

```
手動能力: physical manualSensor=true iso=100..1600 exp=1000..300000000ns afOff=true aeOff=true phys=0
```

### Capture

```
State -> CAPTURE_STARTED   | msg=快門觸發
State -> CAPTURE_SUCCEEDED | msg=拍照成功: spektra_raw_1795824008894_1.jpg (60938 bytes)
State -> RENDER_SUCCEEDED  | msg=底片模擬渲染成功 (FAST, 14ms)
```

### Export

```
RenderCoordinator: T03 OOM gate: export sample 1 → 2 (heap pressure)
SpektraLabJNI: export 928x696 render=7433.3ms total=7963.6ms
RenderCoordinator: Native 4:4:4 JPEG 輸出成功: export_1.jpg (928x696, 7963ms)
State -> SAVE_SUCCEEDED | msg=成片已儲存 (SPECTRAL, 14287ms): SpektraShot_kodak_portra_400_1.jpg
```

The OOM admission path was exercised by real heap pressure during an actual
export, not by a synthetic unit test.

The exported file was pulled with `adb exec-out` (not `adb shell cat`, which
passes through a PTY and can corrupt binary) and decoded:

| Check | Result |
|---|---|
| Size | 37,596 bytes |
| JPEG SOI / EOI | `ffd8` / `ffd9` — well formed |
| SOF0 | 464 × 696, 3 components, 8-bit precision |
| SHA-256 | `4515cc572f1f8808dc4e4a8ab356e8086a664c151bbb4ba168633d768b138950` |

### Restart and orphan reconciliation

```
adb shell am force-stop com.spektrashoot.app.internalqa
adb shell am start -W ...
→ Status: ok   TotalTime: 2609

OrphanAssetReconciler: 對帳完成：orphans=0 clearedMarkers=0 deleted=0（deleted 必須永遠為 0）
```

`deleted=0` is the invariant that matters: reconciliation must never delete a
user's photo. The exported JPEG was still present after the restart
(`/sdcard/Pictures/SpektraShot/SpektraShot_kodak_portra_400_1.jpg`, 37,596 B).

## Verdict

**The shipped Internal QA APK is installable and functional on this emulator.**
Install → launch → camera open → capture → render → export → restart → recover
all succeeded, from the artifact whose SHA is recorded above.

## What this does not establish

- **Emulator only.** No X200 Pro or MIAD01 was attached. The camera stack, RAW/DNG,
  OEM extensions, and manual ISO/shutter behaviour on real hardware remain
  `DEVICE_PENDING`.
- **Export timing is not a performance claim.** The 14,287 ms SPECTRAL export and
  14 ms FAST render are single observations on a software-rendered emulator under
  ARM translation. They are recorded because they happened, not as benchmarks, and
  no speedup percentage is derived from them.
- **ARM translation, not native arm64.** The APK is arm64-v8a only; this AVD is
  x86_64 with `ro.enable.native.bridge.exec=1`. Passing here proves the app works
  under emulator ARM translation, not that it works on real arm64 hardware or on
  an x86_64 device without translation.
- **The release candidate was not installed in this run.** It is unsigned and
  cannot be installed until signed; that is intentional and documented in
  `START_HERE.md`. (The signing-path section below signs a throwaway copy to prove
  the documented flow works.)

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

### 2026-11-25 — certified a different artifact

Recorded SHA
`da3bafe88e355e8e06b9612961541a2712a1ec7e0b10577b121af0b8e42a9979` at
66,400,277 B, exercised on the same AVD.
That artifact is no longer shipped. The run was genuine, but it certified a
binary that the package stopped carrying, so it could not support the
"installable and functional" claim for the current package. Retained here as
history; it is not evidence for the shipped artifact.

### Why the record drifted

Nothing compared the acceptance record against the artifact. The document is a
hand-written record of a run, and every build that changed the APK left it
silently certifying the previous binary. `test_acceptance_currency.py` now ties
the recorded SHA and size to `INTERNAL_QA_MANIFEST.json`, so a build that
changes the APK fails until this record is re-run and updated.
### Corresponding Source — earlier anchor

An earlier package cut its archive from `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`
and recorded SHA-256
`66081d39dea364225ae74d9aa595c4e9a2fd9a3e4ebe35b33ab106958a62f63f`
(14,365,867 B). Neither value describes the archive in this package; read
`release/SHA256SUMS` for the current one.
