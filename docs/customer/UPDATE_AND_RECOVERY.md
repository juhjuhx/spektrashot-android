# SpektraShot — Update & Recovery (R9.8.0-rc)

## Updating

- `versionCode` is monotonic (currently 14). Android will allow an in-place
  update when a higher-version APK with the same `applicationId`
  (`com.spektrashoot.app`) is installed with a matching signature. Because this
  RC is unsigned, it cannot overwrite a production-signed install; that is
  expected.
- Back up `Pictures/SpektraShot/` before uninstalling. App-internal fallbacks
  are removed on uninstall.

## Recovery

- **Interrupted export:** partial exports use a `.partial` file plus a sidecar
  JSON and are renamed atomically on success. On restart, `exportRoll` /
  `recoverRoll` reconcile orphans back into Room. `OrphanAssetReconciler` never
  deletes originals (`deleted` must always be 0).
- **Frame numbers:** a single successful exposure yields exactly one Photo and
  one Frame; concurrent shutters cannot overwrite an existing frame.
- **Roll browsing:** viewing roll B never changes the active shooting roll A.

If data appears missing, check `Pictures/SpektraShot/` and the diagnostics
export in the app before reinstalling.
