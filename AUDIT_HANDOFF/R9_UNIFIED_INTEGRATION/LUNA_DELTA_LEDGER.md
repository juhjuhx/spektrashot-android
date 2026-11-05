# LUNA_DELTA_LEDGER — behavior-verified classification (EXECUTED)

Machine-readable raw sets: `D:/666/r9_integration_readonly/file_sets.json`.
Counts: PR12=38 / PR13=30 / PR14=44 / PR15=61 files. `PR12∩PR15` = **17 shared**,
`PR12−PR15` = **21 Luna-unique**, `PR15−PR12` = **44 mainline-unique**.
Full plan with T1–T7 slices and 4 rulings: `integration/R9_DIFF_LEDGER.md`.

| ID | Feature | Class | Executed outcome |
| --- | --- | --- | --- |
| INT-01 | DurableAssetStore | SELECTIVE_PORT_REQUIRED | **DONE** — mainline `object DurableAssetStore` + `DurableSaveResult.Success/Failure` + `save()` contract KEPT. Ported: temp-file in same dir, 128KB stream copy, `FileOutputStream.fd.sync()`, SHA-256 digest during copy + `MessageDigest.isEqual` re-read, source-length recheck, atomic `renameTo`, per-root failure loop, `appFilesRoot` (filesDir) fallback. Luna class-based `Result.Stored/Failed` NOT adopted (would break FilmRollUseCase + 11 existing tests). 9 new fault-vector tests. |
| INT-02 | Film Roll transaction (DAO/Repository/UseCase/Screen/ViewModel) | MAINLINE_SUPERSEDES | **NO PORT** — mainline R9.1 P0-01 selected-roll fix + `withTransaction` + restart recovery kept. |
| INT-03 | Post-Print RGB curves | SELECTIVE_PORT_REQUIRED | **DONE** — extended mainline `finish/PostPrintTone.kt` with `redCurvePoints`/`greenCurvePoints`/`blueCurvePoints` beside Master `curvePoints`; old tone JSON loads neutral; `applyToPixels` = Master LUT → per-channel LUTs; `PostPrintTab` Master/R/G/B selector. **NO SCHEMA_VERSION bump** (tone lives inside opaque `postPrintToneJson`), **NO second processor** (Luna `PostPrintToneProcessor` is an incompatible Android Bitmap pipeline forbidden by m08000 §7). 10 fixed-vector tests. |
| INT-04 | Contact Sheet frame policy | ALREADY_IMPLEMENTED | **NO PORT** — mainline `ContactSheetRepository` already `processedAssetUri ?: originalAssetUri` + `associateBy { it.frameNumber }` + missing→null empty slot. |
| INT-05 | Diagnostics consolidation | DEFERRED | **NO PORT** — one event protocol only (mainline `OperationTrace` opt-in/redacted/128-entry). Luna `BuildShaPolicy` short-hex SHA is a small genuine gap but needs a contract decision; not ported this slice. 9 Luna test files unevaluated (mainline has 281 JVM tests). |
| INT-06 | Camera control parity | MAINLINE_SUPERSEDES | **NO PORT** — R9.3 `HighResCapabilityPolicy`/`MaxResolutionCapturePolicy`/`OutputFormatPolicy`, `SENSOR_PIXEL_MODE` verification and DNG path all preserved. |

## Verified gaps and their disposition
1. **R/G/B independent tone curves** — was real (mainline Master-only). **CLOSED** by INT-03.
2. **CI `compileDebugAndroidTestKotlin` step** — real (PR12 ci.yml has it, PR15 does not).
   **NOT CLOSED on remote**: `integration/ci_androidtest_step.yml` + `.patch` generated,
   status `BLOCKED_BY_PERMISSION` (workflow scope absent). Local full verification
   DID run `:app:compileDebugAndroidTestKotlin` successfully (see BUILD_TEST_RESULTS.md).

## Selective-port summary
`SELECTIVELY_PORTED=2` (INT-01, INT-03) · `ALREADY_IMPLEMENTED=1` (INT-04) ·
`MAINLINE_SUPERSEDES=2` (INT-02, INT-06) · `DEFERRED=1` (INT-05).
