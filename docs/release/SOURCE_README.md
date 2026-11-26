# Corresponding Source

This archive is the complete Corresponding Source for the release candidate APK
shipped in `../app/`. It is produced with `git archive`, so it contains exactly
the tracked tree of one commit — no untracked build output, no `.git` directory,
no local secrets.

## Which commit / which archive

The exact build commit is **not pinned in this text** — pinning a hash here is
how earlier packages drifted out of truth. It is recorded, per package, in:

- `../release/RELEASE_MANIFEST.json` → `source.commit` and
  `gateReceipt.sourceSha` (the code commit the gate actually certified), and
- `../release/GATE_RECEIPT_OF_RECORD.json` → `sourceSha`.

The archive's SHA-256 and byte size for **this** package are in
`../release/SHA256SUMS` (key `source/corresponding-source.tar.gz`), which is
recomputed from the archive bytes at packaging time. Verify with:

```
sha256sum -c release/SHA256SUMS
```

The build_delivery packaging step does not trust this README: it re-verifies
every archive member against the git object database of the commit above,
including content (git blob OID), type, executable bit and symlink target, and
rejects any extra, missing, duplicate or unsafe path. A stale claim in prose can
therefore never certify a different archive.

This code line does **not** contain the historical GitHub token that earlier
archives shipped in `app/src/test/java/com/spektrashoot/app/ui/UiStateTest.kt`.
See `../engineering/V21_DELIVERY_ACCEPTANCE.md`. If you find a credential in any
archive, treat it as revoked and report it — do not reuse it.

## Building it

The archive contains no `.git` directory, so `BuildConfig.GIT_SHA` will be empty.
That is expected: it is a build-identity string, not a functional input.

Minimum: JDK 17, Android SDK with platform 36, NDK 29.0.14206865.

```
# after extracting
printf 'sdk.dir=C\:/Users/<you>/AppData/Local/Android/Sdk\n' > local.properties
./gradlew :app:assembleDebug --no-daemon
```

On Windows the drive-letter colon **must be backslash-escaped** (`C\:`), not
written as plain `C:/...`. This is not cosmetic: `./gradlew :app:lintDebug` aborts
the whole build with

```
local.properties:1: Error: Windows file separators (\) and drive letter separators
(':') must be escaped (\) in property files; use C\:/Users/... [PropertyEscape]
```

An unescaped path can appear to work on a machine that has already built once,
because existing `app/build/intermediates/lint-*` caches skip the check. It fails on
a clean checkout — which is the only checkout a recipient has.

## Licence

GPL-3.0-or-later. See `../licenses/LICENSE` and `../licenses/THIRD_PARTY_NOTICES.md`.
This archive is the Corresponding Source required by that licence: a private
GitHub repository is **not** a substitute for shipping it.
