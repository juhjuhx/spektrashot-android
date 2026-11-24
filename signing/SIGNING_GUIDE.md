# SpektraShot Signing Guide (V20-02)

## Three signing identities — keep them separate

| Build type | applicationId suffix | Keystore | Signing state | Use |
|-----------|---------------------|----------|---------------|-----|
| `debug` | `.debug` | Android debug keystore | `INTERNAL_TEST_ONLY` | Developer / emulator |
| `internalQa` | `.internalqa` | Android debug keystore | `INTERNAL_TEST_ONLY` | Internal QA distribution only |
| `release` | (none, production ID) | none by default | `SIGNING_PENDING` → `UNSIGNED` | Release candidate handed for review |
| `release` + external key | (none) | external secure key | `PRODUCTION_SIGNED` | Customer distribution |

**There is no debug-keystore fallback for production.** A missing production key means the release APK is unsigned and `BuildConfig.SIGNING_STATE = SIGNING_PENDING`.

## Current state (this cycle)

No production signing key has been supplied by the owner. Therefore:

- `./gradlew :app:assembleRelease` produces `app-release-unsigned.apk` — a legitimate **Release Candidate** (`SIGNING_PENDING`), not an installable customer artifact.
- An installable internal-test APK is `app-debug.apk` (`com.spektrashoot.app.debug`, `INTERNAL_TEST_ONLY`).
- **Never present the internal-test APK as a customer release**, and never rename the unsigned RC as if it were production-signed.

## Producing a production-signed build (when the owner supplies a key)

1. Obtain the release keystore and passwords from the owner through a secure channel. They must live **outside** this repository.
2. Copy `signing/signing-config.example` to a path outside the repo (e.g. `/secure/spektrashot/signing.properties`) and fill in the four values.
3. Either let Gradle sign at build time:
   ```bash
   export SPEKTRASHOT_SIGNING_PROPERTIES=/secure/spektrashot/signing.properties
   ./gradlew :app:assembleRelease    # produces signed app-release.apk
   ```
   or sign the unsigned RC explicitly:
   ```bash
   ./gradlew :app:assembleRelease
   bash signing/sign.sh              # signs app-release-unsigned.apk → app-release.apk
   ```
4. Verify and produce a fingerprint receipt:
   ```bash
   bash signing/verify.sh app/build/outputs/apk/release/app-release.apk signing-receipt.json
   ```

## Security rules

- No key, store password, key password, alias, or token may be committed to Git or written into any receipt/manifest.
- `SPEKTRASHOT_SIGNING_PROPERTIES` must point outside the repository. The example file contains placeholders only.
- `BuildConfig.SIGNING_STATE` reports the state honestly; `app/build.gradle.kts` embeds no secret.
- The certificate fingerprint receipt (`signing/verify.sh <apk> <receipt.json>`) is safe to share — it records identity, not secret material.

## Key custody

The owner retains sole custody of the production keystore and credentials. This project holds **no** production key. Version `versionCode` is monotonic (currently 14); each production release must increment it. A signed release with an unchanged versionCode cannot upgrade an installed build.

## AAB / store publishing

An AAB flow may be prepared but **no store publishing** is performed in this cycle. Store upload requires the production key and owner authorization.
