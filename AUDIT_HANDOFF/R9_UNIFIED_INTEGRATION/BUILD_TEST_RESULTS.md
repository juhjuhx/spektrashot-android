# BUILD_TEST_RESULTS — fresh evidence (Iron Law), 2026-11-05T20:51:00+08:00

## Commands actually run
```sh
# TDD RED
./gradlew :app:testDebugUnitTest --tests "*DurableAssetStoreDurabilityTest" \
  --tests "*PostPrintToneRgbCurveTest" --no-daemon --stacktrace
# → BUILD FAILED: No parameter with name appFilesRoot / copyFaultHook;
#   Unresolved reference redCurvePoints / greenCurvePoints / blueCurvePoints

# GREEN (focused)
./gradlew :app:testDebugUnitTest --tests "*DurableAssetStoreDurabilityTest" \
  --tests "*PostPrintToneRgbCurveTest" --no-daemon --stacktrace
# → BUILD SUCCESSFUL 1m23s; 19/19 tests pass

# AUTHORITATIVE FULL GATE (AGENTS.md §5)
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug \
  :app:compileDebugAndroidTestKotlin --no-daemon --stacktrace
# → BUILD SUCCESSFUL in 2m 40s (71 tasks: 33 executed, 38 up-to-date)
```

## Results
| Check | Result | Evidence |
| --- | --- | --- |
| TDD RED | CORRECT FAILURE | missing production API, not a broken test |
| Focused GREEN | **PASS** | 9 + 10 = 19 tests / 0 failures / 0 errors / 0 skipped |
| JVM tests (full XML, 30 classes) | **PASS** | `TESTS=281 FAILURES=0 ERRORS=0 SKIPPED=0` |
| Android Lint | **PASS** | `{"Warning": 86, "Hint": 3}` → **0 Error / 0 Fatal** |
| `compileDebugKotlin` | **PASS** | only 2 benign pre-existing warnings |
| `compileDebugAndroidTestKotlin` | **PASS** | instrumentation sources compile (NOT executed) |
| Native CMake `configureCMakeDebug[arm64-v8a]` + `buildCMakeDebug[arm64-v8a]` | **PASS** | 4 `.so` packaged incl. `libspektrafilm_engine.so` |
| `assembleDebug` / `packageDebug` | **PASS** | APK built |
| Integrated debug APK | **85,273,623 bytes** | SHA-256 `8792cdfb4851e2f18f13749aeb3651ff029257ca9a499169af3c3bc5bc7d4295` |
| CI run (DRAFT PR #16, code head) | **SUCCESS** | `42028971227` / job `127250220881` / 16/16 steps |
| CI run (DRAFT PR #16, final head) | **SUCCESS** | `42031926354` / job `127260283254` / 16/16 steps |
| Runner APK SHA-256 (code head) | `0d22fbe74bd0e385a662330a8f6c456e42dea4309a3e7d8cf7cb47c3f74a9a0a` | run `42028971227` |
| Runner APK SHA-256 (final head) | `75c8e7005fa74eb3799cb3ef03ce2f8de9ff8d3d36e515aa533152a5c03b4cd0` | run `42031926354` |
| Runner APK SHA-256 | two distinct values above | CI-built artifacts, distinct from the local build |

Local and Runner APKs are different builds (signer / timestamps / env); they are never
conflated with each other or with R7 `062f6ccd...`.

## NOT_RUN
- Connected Android tests / instrumentation execution: `RUN_PENDING` (no device/emulator).
- Any physical-device camera / RAW / tone validation: `DEVICE_PENDING`.
- Remote workflow edit: `BLOCKED_BY_PERMISSION` (see KNOWN_ISSUES.md K-03).
