# R9-30 — Opt-in Perf Trace + Bounded Thumbnail Cache

**Status:** CODE_DONE / CI_VERIFIED / MERGED
**Branch:** `feat/r9-perf-opt-in` · **Base:** `5a4003746` (R9-12 merge)
**PR:** https://github.com/juhjuhx/spektrashot-android/pull/11 · **Commit:** `e0d3422`
**PR CI:** `41873427298` SUCCESS (12/12, job 126726375858) ·
**Runner APK SHA:** `76930f6e2a30f493d9802c677fc6a4d4398c885b5ac4fc7bb0ced49f476f6f6b`
**Merge:** `31b6c2b3d9e89ae7d0420dfba5f431768639f744` (main tree `b2faa2ce…` == PR head tree)
**Main push CI:** `41874808913` (watching)
**Slice:** 2 pure-Kotlin policies + 3 wiring points. No new dependency, no Room
schema change, no JNI change, no fabricated performance numbers.

## Why (real defects, not style)

1. **Unbounded always-on trace.** `PerfLog` used a
   `ConcurrentLinkedQueue<JSONObject>` that appended on every capture for the
   whole process lifetime, with no way for the user to turn it off. Long
   sessions grew memory without limit and every capture allocated JSON even
   when nobody ever exported a trace.
2. **Unbounded thumbnail cache.** `ContactSheetRepository.materializeContentUri`
   copied each distinct `content://` URI into `filesDir/sheet_sources` and
   reused it by name — but nothing ever removed files, so the directory grew
   once per distinct source URI until the app was uninstalled.

## TDD (test-driven-development, RED → GREEN)

- **RED** `./gradlew :app:testDebugUnitTest --tests '*PerfTraceBufferTest' --tests '*ThumbnailCachePolicyTest'`
  → `BUILD FAILED`, `Unresolved reference 'PerfTraceBuffer'` /
  `'ThumbnailCachePolicy'` (both classes did not exist).
- **GREEN** after implementing both → `BUILD SUCCESSFUL` (13 new tests pass).

New tests: `app/src/test/java/com/spektrashoot/app/PerfTraceBufferTest.kt` (6)
and `ThumbnailCachePolicyTest.kt` (7). Both policies are pure Kotlin (no
Android classes) so the whole behaviour is JVM-verifiable.

## What changed

| File | Change |
| --- | --- |
| `app/.../perf/PerfTraceBuffer.kt` (new) | opt-in flag (default OFF), bounded ring of `maxEntries`, honest `droppedCount()`, `dumpJsonArray()`, `clear()`. Single lock guards state. |
| `app/.../perf/PerfLog.kt` | delegates to `PerfTraceBuffer(256)`. `setEnabled()` is the only opt-in entry. `mark`/`recordImage` return immediately when disabled (zero allocation). `dumpJson()` now emits `enabled`, `maxEntries`, `droppedEntries`, `traceTruncated` so an exported trace is never mistaken for a complete one. |
| `app/.../library/ThumbnailCachePolicy.kt` (new) | deterministic `prunePlan(entries, maxEntries=64, maxBytes=16MiB)`: sorts oldest→newest by `(lastModified, name)`, evicts until BOTH budgets are met, **always keeps at least the newest file**. Returns `keep`/`delete`/`byteReduction`. |
| `app/.../library/ContactSheetRepository.kt` | after each materialization, `pruneThumbnailCache(dir)` applies the plan; deletes are cache-only (originals/developed files live in a different persistent dir via `CaptureAssetPolicy`). Failures are logged, never thrown. |
| `app/.../ui/MainActivity.kt` | restores opt-in from `SharedPreferences("spektrashoot_settings")` in `onCreate`; `setPerfTracing()` persists + syncs `PerfLog`; `DiagnosticsDialog` gains an explicit **效能追蹤** Switch (OFF by default) with honest on/off text. |

## Verification (real Gradle)

```
./gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:lintDebug :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace
  → BUILD SUCCESSFUL 1m35s
./gradlew :app:clean :app:assembleDebug --no-daemon --stacktrace
  → BUILD SUCCESSFUL 1m50s (44 tasks, native CMake arm64-v8a)
./gradlew :app:testDebugUnitTest :app:lintDebug --no-daemon
  → BUILD SUCCESSFUL
```

- **98 JVM tests / 0 failures / 0 errors / 0 skipped** (85 R9-12 → +13 R9-30)
- Lint 0 errors (80 Warning + 2 Hint, all pre-existing)
- clean APK `dist/SpektraShot-R9-PerfOptIn-debug.apk` = 84,232,177 bytes,
  **SHA-256 `ca55ad5c837136c6d20113cdfe6a9cb401d8dccbea79ca4bfdf4202494e487d1`**
- `:app:clean` kept as a SEPARATE invocation (combining it with test/lint/
  assemble deadlocks Gradle — R9-12 lesson).

## Honesty / DEVICE_PENDING

- No before/after speed or memory % is claimed: no device measurement was run.
- Instrumented E2E (`RUN_PENDING`) and X200 Pro real-device verification
  remain `DEVICE_PENDING`.
- Opt-in default OFF means existing users see no behaviour change until they
  explicitly enable tracing in Diagnostics.
