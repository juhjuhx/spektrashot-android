# R9-12: Instrumented E2E Scaffold + NEW-roll exposure fix

**Branch:** `feat/r9-instrumented-e2e` (from `main 01106bc43` = R9-20 merge)
**Date:** 2026-11-05
**Status:** CODE_DONE / CI_VERIFIED (compile + JVM) — **RUN_PENDING / DEVICE_PENDING**
(no emulator or X200 Pro attached here).

## What this slice actually does

### 1. Real functional bug fixed (TDD RED → GREEN)

Tracing the exact user path "create roll → shoot → add frame → develop →
contact sheet" exposed a **silent failure**: `FilmRollRepository.createRoll()`
persists `status = NEW`, but `FilmRollStatus.canExpose()` only accepted
`LOADED`/`EXPOSING`, and **no UI calls `loadRoll()` / `startExposing()`** — so
`FilmRollUseCase.captureWithoutDevelopment()` hit `repository.canExpose() ==
false` and returned `null` for every newly created roll. The DAO's
`incrementExposedCount` already contains `WHEN status = 'NEW' THEN 'EXPOSING'`,
which proves NEW-direct-to-EXPOSING was the original design intent.

- RED: `FilmRollStatusTest.kt` → `java.lang.AssertionError at
  FilmRollStatusTest.kt:20` (`a freshly created NEW roll can be exposed`),
  4 tests / 1 failed.
- GREEN: `FilmRollEntity.kt:272` `fun canExpose(status: String): Boolean =
  status == NEW || status == LOADED || status == EXPOSING` (+ KDoc explaining
  why). 4/4 pass.
- Three sibling tests pin that LOADED/EXPOSING stay exposable, all 8 terminal
  states stay non-exposable, and `isActive` is unchanged.

### 2. Instrumented E2E scaffold (compiles, not run here)

`app/src/androidTest/java/com/spektrashoot/app/FilmRollJourneyInstrumentedTest.kt`
— `@RunWith(AndroidJUnit4::class)`, in-memory Room DB + app external files dir
(never touches the user's real rolls). One test covers the whole journey:

1. `repo.createRoll(...)` → assert `NEW`, `remainingCount = 3`.
2. assert `FilmRollStatus.canExpose(NEW)` and `repo.canExpose(rollId).first`
   (the regression gate).
3. `FilmRollUseCase.captureWithoutDevelopment(stagedCacheJpeg, recipe)` →
   assert frame 1 reserved.
4. assert photo + roll_frame exist, `renderStatus = "raw_only"`, and the
   persisted original **exists outside cacheDir** (the M4-A P0 data-loss fix).
5. `repo.startDevelopment` → `commitDevelopedFrame` (the M1-B Room
   `withTransaction` path) → assert both `photos.processedAssetUri` and
   `roll_frames.processedAssetReference` updated atomically →
   `completeDevelopment` → `DEVELOPED`.
6. `ContactSheetRepository.createSheet(...)` → assert the `contact_sheets`
   record exists with `status = "pending"` (no spectral re-develop).

`./gradlew :app:compileDebugAndroidTestKotlin --no-daemon` → **BUILD SUCCESSFUL
in 29s** (33 tasks). CI's `lintAnalyzeDebugAndroidTest` also compiles it.

**RUN_PENDING:** the R9 CI workflow runs `:app:testDebugUnitTest` (JVM),
`:app:lintDebug`, native CMake, and `:app:assembleDebug` — it does not execute
connected tests. On a device/emulator run
`./gradlew :app:connectedDebugAndroidTest`. No fake "E2E passed" claim.

## Verification (real Gradle, separate invocations)

```
./gradlew :app:clean :app:assembleDebug --no-daemon
  → BUILD SUCCESSFUL (44 tasks, native CMake arm64-v8a)
  → APK 84,215,793 bytes, SHA-256 8c573564e264fc0ae62c5391ef286f710a631f74809a63787e63ee1f95dbf85f
./gradlew :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon
  → BUILD SUCCESSFUL (50 tasks)
  → 85 JVM tests / 0 failures / 0 errors / 0 skipped
  → Lint 0 errors
```

⚠️ **Lesson:** combining `:app:clean` with `:app:testDebugUnitTest` /
`:app:lintDebug` / `:app:assembleDebug` in ONE invocation deadlocks Gradle
(`java.lang.IllegalStateException: Unable to make progress running work. There
are items queued for execution but none of them can be started`) because clean
deletes outputs other tasks depend on. Run `clean` separately, as in R9-20.

## Honesty notes

- APK size is unchanged from R9-20 (84,215,793 bytes) — only a status check,
  a KDoc, a JVM test and an androidTest file changed; the androidTest class is
  NOT packaged into the main APK. The SHA differs because of build time/signer.
  Local `8c573564…` / R9-20 `819e6fef…` / Runner / R7 `062f6ccd…` are all
  distinct by design.
- No speed/performance claims. No fabricated "device verified".
- No new dependency: `androidTestImplementation` for core/runner/ext-junit/
  espresso-core was already declared in `app/build.gradle.kts:77-80`.
- No Room schema change, no JNI change, no `MainActivity` change.
