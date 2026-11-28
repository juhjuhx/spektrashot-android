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

---

# Signing path acceptance

`SIGNING_PENDING` states that no production key exists. It does **not** state that
the signing path works — and until this run, the happy path had never executed.
`sign.sh` had only ever been observed taking its `exit 2` branch.

## Procedure

A throwaway RSA-2048 self-signed key was generated **outside the repository**
(`D:/Temp/sigtest/`), with a DN that cannot be mistaken for production:

```
CN=THROWAWAY TEST KEY - NOT PRODUCTION, OU=Engineering, O=SpektraShot Test, L=NA, ST=NA, C=TW
```

Then the documented flow was run verbatim against the **delivery copy** of the
unsigned release candidate:

```
export ANDROID_HOME=/c/Users/USER/AppData/Local/Android/Sdk
export SPEKTRASHOT_SIGNING_PROPERTIES=D:/Temp/sigtest/signing.properties
bash signing/sign.sh D:/Temp/sigtest/rc-signed.apk
```

## Results

| Step | Result |
|---|---|
| `sign.sh` | exit 0 — `SIGNED: D:/Temp/sigtest/rc-signed.apk` |
| Unsigned input | 66,387,977 B |
| Signed output | 66,442,354 B (the signature block adds 54,377 B) |
| Signed APK SHA-256 | `8d327085275cb3820b887b205a36eb1ff3785151eb1fb9801ec23ca5cd3ac693` |
| `verify.sh` | exit 0 — `Signature state: SIGNED` |
| Certificate DN | `CN=THROWAWAY TEST KEY - NOT PRODUCTION, …` |
| Certificate SHA-256 | `d359344eb0b47091663a32ecebb09cc3cf9b4a62421e4a4269218606317559d2` |
| Install | `Success` (applicationId `com.spektrashoot.app`, the production package) |
| Launch | `Status: ok`, TotalTime 3786 ms |
| Camera | `CAMERA_OPENED` → `FRAME_RECEIVED`, no error state |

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

The first assembled package shipped a source archive produced by `git archive HEAD`
at `9af4fff`, which is one commit past the review anchor `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`. Product
code was byte-identical (`git diff f43ab2c..9af4fff -- app/src/main app/src/main/cpp
app/build.gradle.kts gradle/ version.properties` is empty), but the package README
claimed the archive was "the exact commit the gate certified", and that sentence was
not literally true.

Regenerated from the anchor itself:

| Property | Value |
|---|---|
| Command | `git archive --format=tar e54d7ed0f12b406eeee0b2b513af9917e5b5d342 \| gzip -9` |
| Size | 14,365,867 bytes |
| SHA-256 | `66081d39dea364225ae74d9aa595c4e9a2fd9a3e4ebe35b33ab106958a62f63f` |

The GPL obligation is to ship the source of the binary, so "nearly the same commit"
is not good enough when an exact one is available.

---

# Corresponding Source actually builds

Shipping a tarball satisfies nothing by itself. The GPL obligation is to ship the
source *from which the binary can be produced*, so the archive was extracted into a
clean directory with no git history and built from scratch.

## Procedure

```
tar xzf source/corresponding-source.tar.gz     # 1,269 files, no .git
printf 'sdk.dir=C:/Users/USER/AppData/Local/Android/Sdk\n' > local.properties
export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"
./gradlew :app:assembleDebug --no-daemon
```

`local.properties` is gitignored by design — it holds a machine-specific SDK path —
so a recipient must create it. That is normal for an Android project and is
documented in `engineering/BUILDING.md`.

## Result

```
BUILD SUCCESSFUL in 7m 23s
41 actionable tasks: 41 executed
```

Produced `app/build/outputs/apk/debug/app-debug.apk`, 85,217,274 B,
sha256 `c4539b1781f4e0628e8ff3fa2d01dccbd50ac5faae4b0916cb0d650cf255c8bb`.

## One expected difference, and why it is harmless

The extracted tree has no `.git`, so `gitHeadSha()` in `app/build.gradle.kts:57`
finds no repository and returns the empty string:

```
public static final String GIT_SHA = "";
```

It degrades to empty rather than throwing — which is the correct behaviour for a
source archive, and it is why the released APK's embedded `GIT_SHA` is only
meaningful when built from a checkout. A recipient building from the archive gets a
working APK with an empty build stamp; that is stated in `BUILDING.md` rather than
left for them to discover.

## What this establishes

The Corresponding Source is complete enough to reproduce a working debug APK on a
clean machine, not merely an archive that contains source files.

## What it does not establish

- **Byte-identical reproduction was not attempted.** The build is not reproducible
  bit-for-bit (timestamps, R8/AGP nondeterminism); the claim is "builds and runs",
  not "reproduces the shipped bytes".
- **Only `assembleDebug` was run from the archive.** `assembleRelease` and the
  instrumentation suite were exercised in the development worktree, not here.
