# SpektraShot — User Guide (R9.8.0-rc)

SpektraShot is an offline digital-film camera and darkroom for Android. It
simulates analog film stocks (color negative, slide, B&W) on photos you take
with the in-app camera, then lets you re-adjust and export them.

## Quick start

1. **Grant camera access** on first launch. Photos are processed entirely on
   your device — no account, no network, no cloud.
2. **Choose a roll** (film stock + format, e.g. 135/36, 120/12). The current
   shooting roll is shown on the camera screen.
3. **Shoot.** Each exposure creates one frame on the current roll; frame numbers
   never repeat. Browsing another roll never changes the shooting roll.
4. **Develop** a finished roll to produce processed images and a multi-page
   contact sheet.
5. **Darkroom:** open any frame to re-adjust tone without touching the original.
   Every original is preserved; edits are non-destructive.
6. **Export** a JPEG to `Pictures/SpektraShot/` via the system share/save flow.

## Privacy & data

- No INTERNET permission. No analytics, no telemetry, no login.
- Originals are stored under `Pictures/SpektraShot/` (or the app's internal
  fallback when external storage is unavailable) and survive cache clearing.
- Backups/exports of app data are disabled by design (`allowBackup=false`).

## Known limits (see KNOWN_LIMITATIONS.md)

This is a release candidate, not a customer-accepted release. Production
signing is pending, and physical-device validation on X200 Pro / MIAD01 has not
been performed. RAW/DNG manual controls depend on your device's camera HAL.
