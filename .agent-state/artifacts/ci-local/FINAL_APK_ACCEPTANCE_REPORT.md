# Final APK Acceptance Report — V18 (superseded)

This file previously carried the V18 APK acceptance record. It has been **superseded** by:

- **`docs/V18/V18_APK_ACCEPTANCE.md`** — current, with corrected evidence provenance
- **`docs/V18/V18_FINAL_ENGINEERING_REPORT.md`** — full engineering report

## Why it was replaced

The version of this file that lived here cited `ci-receipt-20261117-005816.json` and reported **"JVM 1066/1066 PASS"**. That receipt is now known to be invalid evidence: the `ci-local.sh` of that era ran `:app:testDebugUnitTest`, which Gradle marked `UP-TO-DATE`, so **zero tests executed** and the 1066 figure was parsed from stale JUnit XML. The gate script also verified zero Room schemas and signed a release APK from a four-hour-old build.

The current, executed figures are:

| Metric | Old (invalid) | Current (executed) |
|--------|---------------|--------------------|
| JVM tests | 1066 claimed, 0 executed | **1067 executed, 0 failures, 0 errors, 0 skipped** |
| Gate receipt | `ci-receipt-20261117-005816.json` | `ci-receipt-20261117-023527.json` |
| Room schema gate | passed while verifying nothing | passes with real column assertions |

Seven gate defects (V18-FIX-01 … V18-FIX-07) were found and fixed during recovery; all are documented in `.agent-state/V18_RECOVERY_RECEIPT.json`.

## What did not change

The APK bytes are identical (`d966f5d1…` debug, `27aa7106…` release), and the emulator install/launch evidence captured earlier still applies to those exact binaries. Camera-dependent flows remain **NOT TESTED** and **DEVICE_PENDING** — no physical device was ever attached.

Read `docs/V18/V18_APK_ACCEPTANCE.md` for the acceptance record of record.
