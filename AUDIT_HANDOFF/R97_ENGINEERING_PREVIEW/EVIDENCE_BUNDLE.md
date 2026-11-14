# R9.7 Engineering Preview — R97-11 Evidence Bundle

**Branch**: `feat/r9-7-integration-recovery`
**PR**: #31 (DRAFT — awaiting ChatGPT CODE APPROVED)
**HEAD at evidence capture**: d0356e8
**Capture time**: 2026-11-14 17:31 +08:00

## APK

| Field | Value |
|---|---|
| Path | `app/build/outputs/apk/debug/app-debug.apk` |
| SHA-256 | `6875cb3e2cfb6afcc947bc038cb6b6ab02e9d67d4c8c190aafa8bdb8a70e4092` |
| Size | 89,606,537 bytes |
| Signature | v2, debug key `C=US, O=Android, CN=Android Debug` |
| Cert SHA-256 | `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | **INTERNAL_TEST_ONLY** — debug-signed, not a release build |

## Test evidence (all executed, not inferred)

| Suite | Result | Log |
|---|---|---|
| JVM unit tests | **600 / 600 PASS** (0 failures, 0 errors, 0 skipped) | `R97-M01-gate.log` |
| Android Lint | **PASS** | `R97-M01-gate.log` |
| assembleDebug | **PASS** | `R97-M01-gate.log` |
| Instrumentation (emulator-5554) | **26 / 26 PASS** | `R97-11-instrument2.log` |
| App launch smoke test | **No crash**, UI renders | `R97-11-ui-launch.xml`, `R97-11-launch-ok.png` |

Gate command:
```
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
```

Instrumentation command (Gradle `connectedDebugAndroidTest` cannot attach; manual invocation is authoritative):
```
adb shell am instrument -w -r com.spektrashoot.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

## Environment

- Emulator: AVD `spektra_r95_test`, `emulator-5554`, API 34 / Android 14, `sdk_gphone64_x86_64`, 1080×1920
- JDK: 17.0.2 (`/c/Program Files/Java/jdk-17.0.2`)
- ANDROID_HOME: `$LOCALAPPDATA/Android/Sdk`

## Slice ledger (this session)

| Slice | Commit | Defect fixed |
|---|---|---|
| R97-C01 | ab649bb | Export preferred originalAssetUri over processedAssetUri for developed frames |
| R97-C02 | 489cc79 | Export publish was not atomic; sidecar JSON unescaped |
| R97-C03 | f3d786e | Export wrote `renderStatus="exported"`, conflating export state with development state |
| R97-C04 | 9431e20 | Stale `.partial` orphans survived process death |
| R97-C05 | 6c9adf9 | Contact Sheet page names used `System.currentTimeMillis()` → unmappable orphans |
| R97-C06 | 3252054 | `SpectralSession.close()` did not hold JniTransactionLock |
| R97-07 | 911a835 | Camera zoom/EV showed requested values as hardware-confirmed |
| R97-08 | 5d48477 | Two divergent crop implementations (0.0001f vs 0.001f epsilon) |
| R97-09 | 573a942 | Hard-link publish permanently failed on API 34 (SELinux EACCES) |
| R97-M01/M02 | bdb5108 | Memory budget ignored isLowRamDevice; OOM threshold unused; inSampleSize bypassed limits |

## Known gaps — stated honestly

1. **CI has never run.** Every run on PR #31 fails at job start with 0 steps. GitHub annotation: *"The job was not started because recent account payments have failed or your spending limit needs to be increased."* This is an account billing blocker, not a code or workflow defect.
2. **`.github/workflows/ci.yml` has no androidTest step.** The long-recorded "androidTest CI step blocked by workflow permission" item is stale — grep for `androidTest|connected|instrument` in ci.yml returns nothing.
3. **`workflow` OAuth scope is genuinely absent.** A one-line probe push to ci.yml was rejected: *"refusing to allow an OAuth App to create or update workflow `.github/workflows/ci.yml` without `workflow` scope."* Token scopes are `gist, read:org, repo`. Probe reverted.
4. **No real-device validation.** X200 Pro / MIAD01 remain DEVICE_PENDING. All device evidence is from an emulator.
5. **Native performance is unmeasured.** No Vulkan perf numbers exist; none are claimed.
6. **PR #31 is DRAFT** with no ChatGPT CODE APPROVED. No merge performed.

## APK distribution

The APK is **not** committed to the repository (86 MB binary; AGENTS.md forbids
large artifacts and secrets in version control). Reproduce it locally:

```
export JAVA_HOME="/c/Program Files/Java/jdk-17.0.2"
./gradlew :app:assembleDebug --no-daemon
sha256sum app/build/outputs/apk/debug/app-debug.apk
# expect 6875cb3e2cfb6afcc947bc038cb6b6ab02e9d67d4c8c190aafa8bdb8a70e4092
```

Debug builds are not byte-reproducible across machines (timestamps, debug
keystore), so the hash identifies *this* build, not any future one.
