# Corresponding Source

This archive is the complete source code corresponding to the release candidate
APK shipped in `../app/`.

- **Product source commit**: `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`
- **Archive**: `corresponding-source.tar.gz`
- **SHA-256**: `9db0d8c0a6d7ee42b0073e8293dd9a5aa4df26d6bddb723bbe31527768e7d4d5`
- **Size**: 14,386,388 bytes
- **Produced by**: `git archive --format=tar e54d7ed | gzip -9`

## Why this commit

`e54d7ed` is the exact tree the gate certified — the same commit recorded in
`../release/RELEASE_MANIFEST.json` as `source.commit` and in
`../release/GATE_RECEIPT_OF_RECORD.json` as `sourceSha`. The APK and this archive
therefore describe the same code.

This commit is also the first one that does **not** contain a live GitHub token in
`app/src/test/java/com/spektrashoot/app/ui/UiStateTest.kt`. Earlier archives of
this package shipped one. See `../engineering/V21_DELIVERY_ACCEPTANCE.md`.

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
