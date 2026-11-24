# SpektraShot — Build Instructions

> **Status (V20-05):** DRAFT, not committed. These instructions are
> **path-independent**: every command is run from the repository root and uses
> repo-relative paths. Do **not** hardcode an absolute checkout path from any
> particular machine. Replace only the two environment-specific
> values described in §1. These instructions are the build companion to the
> Corresponding Source Package (see `docs/release/SOURCE_PROVENANCE.md`).

---

## 1. Prerequisites (version-accurate)

| Tool | Required version | Source of truth |
| --- | --- | --- |
| JDK | **17** (`JAVA_HOME` must point to a JDK 17 installation) | `app/build.gradle.kts` sets `sourceCompatibility`/`targetCompatibility` to `JavaVersion.VERSION_17` and Kotlin `jvmTarget = JVM_17` |
| Android SDK | `compileSdk 36`, `minSdk 30`, `targetSdk 36` | `app/build.gradle.kts` |
| Android NDK | **29.0.14206865** | `app/build.gradle.kts` (`ndkVersion`) |
| CMake | **3.22.1** | `app/build.gradle.kts` (`externalNativeBuild`) |
| Gradle | **8.13** (wrapper) | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | 8.13.2 | `gradle/libs.versions.toml` |
| Kotlin | 2.3.0 | `gradle/libs.versions.toml` |
| ABI | `arm64-v8a` only | `app/build.gradle.kts` (`abiFilters`) |

The C++ engine is C++20 (`app/src/main/cpp/CMakeLists.txt`:
`CMAKE_CXX_STANDARD 20`) and links libjpeg-turbo statically plus Volk.

---

## 2. One-time local configuration

Gradle needs the SDK location via a local, untracked `local.properties` file in
the repository root:

```properties
# local.properties  (NEVER commit this file)
sdk.dir=/absolute/path/to/your/Android/Sdk
```

- On Windows, escape backslashes or use forward slashes, e.g. `sdk.dir=C\:/Users/you/AppData/Local/Android/Sdk`.
- `local.properties` is intentionally **not** in Git (do not add it).
- Set `JAVA_HOME` to a JDK 17 home before running Gradle, e.g.:
  - POSIX/macOS/Linux: `export JAVA_HOME=/path/to/jdk-17`
  - Windows Git Bash: `export JAVA_HOME="/c/Program Files/Java/jdk-17"`

No other machine-specific paths are required. NDK and CMake are resolved by
version through the SDK / Gradle.

---

## 3. Build from the repository root

All commands below assume the current directory is the repository root.

```sh
# Verify JDK (must be 17)
java -version

# Show the wrapper version (should be Gradle 8.13)
./gradlew --version

# Full local verification gate (authoritative local check)
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --no-daemon
```

A successful run ends with `BUILD SUCCESSFUL`, 0 test failures, and 0 lint
errors. In a restricted sandbox where the Gradle daemon cannot start, the
fallback `python scripts/kotlin_check.py` + `python scripts/bracecheck.py` are
**only auxiliary type checks** — they do not prove an APK was built, and the
result must be recorded as `BUILD_PENDING`, not "built".

### Build outputs

- Debug APK: `app/build/outputs/apk/debug/` — `INTERNAL_TEST_ONLY`
  (Android debug keystore, applicationId `com.spektrashoot.app.debug`).
- Internal QA APK: `app/build/outputs/apk/internalQa/` — `INTERNAL_TEST_ONLY`
  (debug keystore, applicationId `com.spektrashoot.app.internalqa`).
- Release: `./gradlew :app:assembleRelease` produces
  `app/build/outputs/apk/release/app-release-unsigned.apk` — an **unsigned**
  Release Candidate (`BuildConfig.SIGNING_STATE = SIGNING_PENDING`). It is a
  legitimate review artifact but is **not installable** and **not** a customer
  release. No production key is stored in this repo, and there is no debug
  keystore fallback for production.

Production signing requires a separately supplied external key (see
`signing/SIGNING_GUIDE.md`). With `SPEKTRASHOT_SIGNING_PROPERTIES` pointing at
an external config file, `./gradlew :app:assembleRelease` yields a signed
`app-release.apk`; `bash signing/sign.sh` signs the unsigned RC explicitly and
`bash signing/verify.sh <apk> <receipt.json>` verifies and records the cert
fingerprint. Never present the internal-test or unsigned APK as a customer
release.

---

## 4. Reproducibility notes (tie binary to source)

- The APK embeds its source commit in `BuildConfig.GIT_SHA`, read from the real
  Git HEAD at configure time (`app/build.gradle.kts` `gitHeadSha()`). A value of
  `UNKNOWN`/empty means the source commit could not be determined — do not ship
  such a build as a traced release artifact.
- Keep the source tree identical to the `GIT_SHA` reported by the APK. The
  Corresponding Source Package must be built from that exact commit.
- Verify any delivered APK with `scripts/verify-apk.sh` (signature, SHA-256,
  size, embedded `GIT_SHA`) once that script is present in the source package.

---

## 5. Native build details (informational)

`app/src/main/cpp/CMakeLists.txt`:

- reads three TTF fonts at configure time and generates `spk_imprint_fonts.hpp`,
- adds the vendored `libjpeg-turbo` (`jpeg-static`) with shared libs, tools and
  tests disabled,
- compiles `libspektrafilm_engine.so` from the SpektraLab core/pipeline/GPU/IO
  sources plus `volk.c`, linking `jpeg-static`, `log`, `android`, `jnigraphics`,
  `m`, `dl`.
- SPIR-V shaders (`app/src/main/assets/resources/vulkan/*.spv`) and the profile
  data (`app/src/main/assets/resources/`) are packaged as APK assets; no
  network download occurs at build or runtime.

---

## 6. License / source accompaniment

When distributing a build, include with it:

- `LICENSE` (full GPL-3.0 text),
- `THIRD_PARTY_NOTICES.md`,
- `SBOM.cdx.json`,
- `docs/release/CUSTOMER_LICENSE_NOTICE.md`,
- `docs/release/SOURCE_PROVENANCE.md`,
- the complete Corresponding Source Package with `SHA256SUMS`.

Resolve or remove every `LICENSE_PENDING` asset listed in
`THIRD_PARTY_NOTICES.md` §12 before assembling the release candidate.
