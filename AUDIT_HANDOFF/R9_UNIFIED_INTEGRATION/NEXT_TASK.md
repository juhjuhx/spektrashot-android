# NEXT_TASK — exact next action (hand to ChatGPT / owner)

## For the independent auditor (ChatGPT)
```sh
git fetch origin
git checkout integration/r9-unified-owner-handover-20261105
git diff 18f5628b8b9a93cffe49a66319fe9cb16d49eb2e..0d2d180fc9f9e03a9e1a709a58b277badebdd16e --stat
git diff 18f5628b8b9a93cffe49a66319fe9cb16d49eb2e..0d2d180fc9f9e03a9e1a709a58b277badebdd16e -- \
  app/src/main/java/com/spektrashoot/app/library/DurableAssetStore.kt \
  app/src/main/java/com/spektrashoot/app/finish/PostPrintTone.kt
```
Audit questions worth asking:
1. Does INT-01 keep `canCommit()` gating intact for ALL Frame Commit call sites?
   (FilmRollUseCase: `recordPhoto`, `captureWithoutDevelopment`, same-file dedup.)
2. Is the SHA-256 re-read + source-length recheck sufficient for the 9 fault vectors,
   or is there a filesystem race not covered?
3. Does INT-03 preserve old-recipe compatibility (`postPrintToneJson` without rgb arrays)?
   Is `SCHEMA_VERSION=6` still correct?
4. Do preview (`PostPrintToneRenderer.apply`) and export (`BatchDevelopmentCoordinator`)
   share the SAME `applyToPixels` so RGB curves cannot drift?
5. Did anything from R9.3 (`HighResCapabilityPolicy`, `MaxResolutionCapturePolicy`,
   `OutputFormatPolicy`, DNG path) regress?

## For the owner
1. **CI workflow (K-03)**: edit `.github/workflows/ci.yml` via GitHub web UI using
   `integration/ci_androidtest_step.patch`, OR supply a `workflow`-scoped PAT.
   Exact steps: `integration/CI_ANDROIDTEST_STEP_README.md`.
2. **Choose the authoritative R9.1 branch (K-05)**: PR #12 (Luna draft) vs PR #13.
   This integration deliberately merged NEITHER — PR #12 was a selective source only.
3. **Device acceptance (DEVICE_PENDING)**: install
   `dist/SpektraShot-R9-Integrated-debug.apk` on X200 Pro / MIAD01, run
   `docs/R9_3_ALPHA_ACCEPTANCE.md` §7 adb scripts, then re-classify `androidTest`.
4. **Merge order** (after independent review): R9.1 → R9.2 → R9.3 → this integration.
   Never force-push; `.github/workflows/ci.yml` change must land via the web-UI path.

## Backlog (R9.4 / later)
- INT-05 contract decision: `BuildShaPolicy` short SHA into `DeviceDiagnostics`;
  evaluate the 9 unevaluated Luna test files against the 281-test mainline suite.
- Multi-frame NR / HDR bracketing / super-resolution (capability-gated, never blocking
  normal capture); RAW+JPEG HAL path; measured VMA/libyuv evaluation.
- Real-process-death durability test for INT-01 on a device.
