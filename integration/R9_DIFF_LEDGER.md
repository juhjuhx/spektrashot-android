# R9_DIFF_LEDGER — Unified Integration Incremental Plan

**PROJECT_ID=SPEKTRASHOT_ANDROID_R9** · **MISSION=SPEKTRASHOT_R9_UNIFIED_INTEGRATION**
Branch: `integration/r9-unified-owner-handover-20261105` (base = live PR15 head `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e`)
Generated: 2026-11-05 20:00 (+08:00)

## Gates (all resolved by human before any write)
| Gate | Status |
| --- | --- |
| Identity conflict (V3.2-A X200 vs SpektraShot) | RESOLVED — SpektraShot R9 integration is authoritative |
| `NO_MORE_WRITES` single-writer handoff | RESOLVED — user confirmed |
| `workflow` OAuth scope | **BLOCKED_BY_PERMISSION** — local YAML + Patch only, workflow NOT pushed |

## Machine-readable inventory
`D:/666/r9_integration_readonly/file_sets.json` (read-only snapshot of PR12/13/14/15 `/files` sets).
PR12=38, PR13=30, PR14=44, PR15=61 files. `PR12∩PR15`=17 shared, `PR12−PR15`=21 Luna-unique,
`PR15−PR12`=44 mainline-unique. Compare API: `main→PR13→PR14→PR15` linear (ahead 6/3/5);
`PR12→PR15` DIVERGED (ahead 14 / behind 57). PR12 is NOT an ancestor of #13–15.

## Classification (behavior-verified, not file-name-matched)
| ID | Feature | Class | Action |
| --- | --- | --- | --- |
| INT-01 | DurableAssetStore durability | **CONFLICTING_IMPLEMENTATION → SELECTIVE_PORT_REQUIRED** | Keep ONE mainline `object DurableAssetStore` + `DurableSaveResult` + `save()`. Selectively port Luna's temp-file + `fsync` + SHA-256 + source-length recheck + atomic rename + `filesDir` fallback INTO the mainline contract. 9 fault vectors as new TDD tests. Luna's class-based `Result.Stored/Failed` NOT adopted (would break `FilmRollUseCase` + 11 existing tests). |
| INT-02 | Film Roll transaction (DAO/Repo/UseCase/Screen/ViewModel) | **MAINLINE_SUPERSEDES** | No port. Mainline has P0-01 selected-roll fix, `withTransaction`, `FilmRollModePolicy`, restart recovery, instrumented regression. Luna's DAO/Repo are separate implementations. |
| INT-03 | Master + R/G/B Tone Curves | **SELECTIVE_PORT_REQUIRED (verified real gap)** | Extend mainline `finish/PostPrintTone.kt` data class with 3 channel curves + policy pixel math + UI channel selector. NO SCHEMA_VERSION bump (tone lives in opaque `postPrintToneJson`); NO second processor (Luna `PostPrintToneProcessor` is an incompatible Android Bitmap pipeline — explicitly forbidden by m08000 §7). Fixed-vector tests. |
| INT-04 | Contact Sheet frame policy | **ALREADY_IMPLEMENTED** | Mainline `ContactSheetRepository.kt` (6519B) already `processedAssetUri ?: originalAssetUri`, `associateBy { frameNumber }`, missing→null empty slot. No port. |
| INT-05 | Diagnostics consolidation | **DEFERRED** | Luna `OperationEventRingBuffer`/`OperationEventTrace`/`BuildShaPolicy` vs mainline `OperationTrace`/`DeviceDiagnostics`/`PerfLog`. One protocol only; `BuildShaPolicy` (short Git SHA) is a small gap but needs a contract decision — deferred to avoid two ring buffers. |
| INT-06 | Camera control parity | **MAINLINE_SUPERSEDES** | `CameraControlPolicy`/`AspectRatioPolicy`/`CaptureQueuePolicy`/`OutputFormatPolicy`/`MaxResolutionCapturePolicy`/`HighResCapabilityPolicy` all CI-verified. Luna `CaptureAspectRatio.kt` explicitly NOT to replace `AspectRatioPolicy`. No port unless a verified regression is found. |

## Preserved R9.3 features (m08000 §10 — MUST NOT regress)
`HighResCapabilityPolicy`, `MaxResolutionCapturePolicy` + `SENSOR_PIXEL_MODE` verification,
`OutputFormatPolicy` (Ultra HDR / RAW_JPEG honest gate), DNG capture with `image.format==RAW_SENSOR`,
`CameraCapabilityScanner` UHR probe, `DeviceCapabilityReport` schema 2. All untouched by INT-01/03.

## Work slices (TDD RED→GREEN, WIP<=2)
- **T1** `integration/R9_DIFF_LEDGER.md` (this file) + `integration/ci_androidtest_step.yml` + `.patch` (local only).
- **T2 INT-01** `DurableAssetStoreDurabilityTest.kt` RED → `DurableAssetStore.kt` GREEN → 11 existing tests still green.
- **T3 INT-03** `PostPrintToneRgbCurveTest.kt` RED → `PostPrintTone.kt` + `DarkroomScreen.kt` GREEN → `PostPrintToneRecipeTest`/Policy tests still green.
- **T4** Full verification matrix (`:app:testDebugUnitTest :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:lintDebug :app:externalNativeBuildDebug :app:assembleDebug` + APK SHA). `:app:clean` separate invocation.
- **T5** `AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/` inside repo + `RUN_STATE.json` two-field SHA (`lastVerifiedCodeCommit` + `handoffDocsCommit`).
- **T6** Commit → single push → DRAFT PR → CI GREEN → record APK SHA.
- **T7** Final §15 report + present files → ChatGPT external audit.

## Acceptance (m08000 §6/§7)
- INT-01: no unverified file written to Room; storage failure never increments roll frame count;
  durable original survives restart; failure safely retryable; existing JVM/Android tests still compile.
- INT-03: UI can operate Master/R/G/B; recipe round-trip preserves curves; old recipes load neutral RGB;
  Preview and JPEG Export use the SAME `PostPrintTonePolicy.applyToPixels` (no second renderer);
  tone-only change does NOT change `imagingFingerprint()`/`filmFingerprint()`; fixed test vectors pass.
- CI: `compileDebugAndroidTestKotlin` step restored in local YAML; workflow push BLOCKED_BY_PERMISSION,
  with web-UI instructions — remote HEAD must NOT be claimed as updated.

## Rulings (executing-plans "Rulings, not stalls")
- Ruling: base on live `18f5628`, not stale `71320ac` — re-verified via `/git/ref/heads/...`. Cost if wrong: rebuilding from an outdated tree silently drops GATE + docs commits.
- Ruling: keep mainline `DurableSaveResult` contract — cost if wrong: `FilmRollUseCase` + 11 data-correctness tests break, and two stores coexist (m08000 §6 forbids).
- Ruling: no SCHEMA_VERSION bump for RGB curves — cost if wrong: all saved recipes would need migration; tone JSON is opaque with `optJSONArray` defaults → backward compatible without migration.
- Ruling: do NOT push `.github/workflows/ci.yml` — cost if wrong: false "workflow updated" claim; token lacks `workflow` scope.
