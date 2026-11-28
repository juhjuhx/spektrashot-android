# SpektraShot — Known Limitations (R9.8.0-rc)

This package is an **INTERNAL engineering release candidate**, not a
customer-accepted commercial release. Read this before distributing.

## Release identity

- The APK in `app/` is **UNSIGNED** (`UNSIGNED_SIGNING_READY`,
  `SIGNING_PENDING`). No production signing key was supplied. It is NOT a
  production-signed artifact and must not be presented as one.
- GitHub Actions has never run for this source (`BLOCKED_BILLING`). All gate
  evidence comes from the local CI script; see `release/RELEASE_GATE.md`.

## Unverified / pending

- **DEVICE_PENDING:** no physical-device acceptance (X200 Pro / MIAD01).
- **RAW/DNG + manual hardware:** implemented but untested on real sensors.
- **Vulkan / ART-OOM performance:** UNMEASURED; no speed or memory percentages.
- **Independent review:** self-review only; no external CODE_APPROVED. Merge to
  `main` is held pending independent review.
- **Licensing residuals:** 4 assets are `LICENSE_PENDING` and 18/22 film profiles
  have stale content hashes (see `licenses/THIRD_PARTY_NOTICES.md` and
  `SOURCE_PROVENANCE.md`). Resolve or exclude before customer distribution.

## Behavior notes

- Contact Sheet export is multi-page for large rolls.
- "Recent photo" opens the Android system picker (GetContent), not an in-app
  gallery.
- If external storage is unavailable, originals fall back to app-internal
  storage; those files are shared via narrow FileProvider roots.
