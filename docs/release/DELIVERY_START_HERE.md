# SpektraShot — V21 Delivery Package

**Verdict: CONDITIONAL RC / SIGNING_PENDING.** This is not a customer release.

## What is here

| Path | What it is |
|---|---|
| `app/release-candidate-UNSIGNED_SIGNING_READY.apk` | The release candidate. **Unsigned** — no production key exists. |
| `app/internal-qa-INTERNAL_TEST_ONLY.apk` | Debug-signed, installable now, distinct applicationId. Internal QA only. |
| `source/corresponding-source.tar.gz` | Full source for the certified commit. GPL-3.0 obligation. |
| `signing/` | Scripts to sign and verify once you have a key. |
| `licenses/` | GPL-3.0 text, third-party notices, CycloneDX SBOM. |
| `customer/` | User guide, supported devices, known limitations, update/recovery. |
| `release/` | Manifests, release notes, gate receipt, `SHA256SUMS`. |
| `engineering/` | Build instructions, architecture, engineering report, delivery acceptance. |
| `workspace/` | Workspace inventory, folder tree, worktree manifest, migration ledger, rollback steps, next-stage plan. |

Verify the package first:

```
sha256sum -c release/SHA256SUMS
```

## Try it now (Internal QA APK)

The QA APK is debug-signed and installs on any Android 11+ device or emulator:

```
adb install app/internal-qa-INTERNAL_TEST_ONLY.apk
adb shell pm grant com.spektrashoot.app.internalqa android.permission.CAMERA
adb shell pm grant com.spektrashoot.app.internalqa android.permission.READ_MEDIA_IMAGES
```

It has been installed and exercised on an API 34 emulator: camera open → capture →
render → darkroom → JPEG export → force-stop → relaunch, with the exported file
surviving the restart. See `engineering/V21_DELIVERY_ACCEPTANCE.md` for the exact
commands and outputs.

**It has never run on a physical device.** RAW/DNG, OEM extensions, manual
ISO/shutter on real hardware, and Vulkan performance are all unverified.

## Security notice

An earlier build of this package shipped a **live GitHub token** inside
`source/corresponding-source.tar.gz` — it was used as a "should be redacted"
fixture in `UiStateTest.kt`. That has been replaced with a fake all-zeros value
and the archive rebuilt.

**Revoke that credential if you have not already.** Removing it from the current
tree does not remove it from git history; only revocation makes the historical
copy inert.

## What is *not* established

1. **No independent review.** The engineering work was self-reviewed. `SELF_REVIEW_ONLY`
   is not `CODE_APPROVED`, and the merge to `main` is held until a real reviewer signs off.
2. **No physical device.** Emulator only.
3. **CI never ran.** GitHub Actions is blocked on billing and the token lacks `workflow`
   scope, so `engineering/ci.yml.ready` is provided but deliberately not applied.
4. **No production signature.** `SIGNING_PENDING`. The release candidate is unsigned by
   design; see `signing/SIGNING_GUIDE.md`.
5. **No performance claims.** Nothing was benchmarked on hardware, so nothing is claimed.
6. **Two profiles have unresolved licensing** (`cinestill_800t`, `fujifilm_neopan_acros_100_ii`).

## Release identity

- Product: SpektraShot
- versionName `R9.8.0-rc`, versionCode `14`, channel `COMMERCIAL_RC`
- Release candidate applicationId: `com.spektrashoot.app`
- Internal QA applicationId: `com.spektrashoot.app.internalqa`
- Product source commit: see `source/README.md`
- Gate: 6/6 PASS, JVM 1124/1124 executed, 0 skipped (`release/GATE_RECEIPT_OF_RECORD.json`)

## Next step

Obtain an independent review of the product source commit. If `CHANGES_REQUIRED`,
fix and re-gate. If `CODE_APPROVED`, merge to `main` fast-forward only, then re-run
the gate on `main` and record the merge receipt.
