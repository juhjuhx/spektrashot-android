# SpektraShot R9.8.0-rc — Release Notes

**Status:** INTERNAL engineering release candidate (`CONDITIONAL_RC`).
**Not** a customer-accepted commercial release.

## Product

Offline Android digital-film camera + darkroom. Film simulation via the
SpektraLab C++20/Vulkan engine with a FAST ColorMatrix fallback. Manual camera
controls, multi-format film rolls, multi-page contact sheets, non-destructive
re-editing and atomic export with orphan reconciliation.

## What is included in this RC

- R9.5/R9.7 reliability: atomic frame commit, single successful exposure → one
  Photo + one Frame, no duplicate frame numbers, browsing vs shooting roll
  separation, full-roll export/recovery (originals never overwritten).
- R9.8 manual camera: AF/AE/EV, continuous zoom/lens selection, logical/physical
  camera distinction, Camera2 RAW/DNG capability gating, OEM extension probing,
  manual ISO/shutter/focus, inconclusive-is-not-failure verdicts.
- C4 darkroom: session-scoped native JNI ownership (no cross-session result
  bleed), memory admission control, native pool trim / copy-scratch guards.
- V19/V20 hardening: negative-path CI (9/9 fail-closed), BuildConfig GIT_SHA
  provenance, reproducible release build, signing architecture with distinct
  debug/internalQa/release identities.
- V20 commercial: GPL-3.0-or-later license + CycloneDX SBOM, third-party notices,
  narrowed FileProvider roots, no-backup/data-extraction rules, single-source
  version identity.

## Gate evidence

Local CI receipt `GATE_RECEIPT_OF_RECORD.json`, source commit `f43ab2c38599`,
exit code 0: JVM **1123/1123** (110 classes, 0 failures, 0 errors, 0 skipped),
native 4/4 symbols (20,700,752 B), lint PASS, debug and Internal QA APKs signed
with the Android Debug certificate, release candidate **unsigned**
(`UNSIGNED_SIGNING_READY`), negative-path suite 9/9. Verify with
`sha256sum -c SHA256SUMS` from the package root.

## What is NOT established

- Production signing (no key supplied) — see `signing/SIGNING_GUIDE.md`.
- Physical-device acceptance (X200 Pro / MIAD01) — `DEVICE_PENDING`.
- GitHub Actions CI — `BLOCKED_BILLING`; never run.
- Independent code review — `SELF_REVIEW_ONLY`; merge held.
- Vulkan/ART-OOM performance — `UNMEASURED`; no percentage claims.
