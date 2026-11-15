# Source Provenance Matrix — R9.7 Engineering Preview (PR #31)

**Rebuilt 2026-11-15 01:12 +08:00 from `git log`, `git rev-parse` and the
JUnit XML — not from an earlier version of this document.**

The previous revision of this file recorded HEAD `2a33154` and "470/470
JVM tests". Both were true at the time they were written and are wrong now:
the branch has advanced 55 commits and the suite has grown to 717 tests.
This revision replaces them with measured values at the current HEAD.

| Field | Value |
|---|---|
| Repository | `juhjuhx/spektrashot-android` |
| Integration branch | `feat/r9-7-integration-recovery` |
| Worktree | `D:/666/spektrashot-canonical/integration-new` |
| Base | `main` @ `8e019467145844dc226699c2748bb3a4ead34100` |
| HEAD | `ca3c4a206691ff6e6dd3867400c45b0a57ef9343` |
| Commits ahead of base | 61 |
| Files changed vs base | 119 (+20,352 / −1,659) |
| PR | [#31](https://github.com/juhjuhx/spektrashot-android/pull/31) — `OPEN`, `isDraft=true`, `mergeable=MERGEABLE`, `reviewDecision=""` |

---

## 1. Where the code came from

The branch was assembled by integrating seven sibling worktrees, then
corrected in place. Provenance is therefore **two-layered**: the original
source of each subsystem, and the commit on this branch that currently owns
it.

### 1.1 Integrated source worktrees

| Source | Worktree | Head at integration | Contributed |
|---|---|---|---|
| PR #21 | `spektrashot-r95` | `7a0e053` | Roll ownership (F-01/F-02/F-04), `ActiveRollPolicy`, `CaptureBrowseStatePolicy`, `CaptureContextPolicy`, `CapturePersistencePolicy`, `FilmRollModePolicy`, `OrphanAssetPolicy`, `OrphanAssetReconciler`, `RecipeSnapshotKeyPolicy`, `AtomicFrameCommitter`, `RoomFrameCommitSink` |
| PR #22 | `spektrashot-c2-a` | `d936979` | Contact Sheet multi-page (F-03), `ContactSheetSourcePolicy.planPages`, `ContactSheetEntity.pageUris/pageStatuses/totalPages` |
| PR #23 | `spektrashot-c2-b` | `ea06d3d` | `JniTransactionLock` (F-05 Kotlin side) |
| PR #25 | `spektrashot-ui` | `0d1478c` | Material 3 UI, `AdaptiveLayoutPolicy`, `ui/components/*`, `ui/state/*`, `ui/theme/*` |
| PR #28 | `spektrashot-oom` | `eff0d56` | `MemoryBudgetController` |
| PR #29 | `spektrashot-roll5` | `0fe221a` | Contact Sheet multi-page export, Room v4, `app/schemas/…/4.json` |
| PR #26 | `spektrashot-dsh-harness` | `7949686` | **Not integrated** — harness files (`AGENTS.md`, `docs/agent-harness/*`, `scripts/*`), not app runtime |
| PR #30 | `spektrashot-integration` | `9239126` | **Not merged** — 18 files only, missing most of #21/#22/#25; superseded by this branch |

### 1.2 Per-commit provenance on this branch

Every commit on the branch, in order, with what it owns. `state:` rows are
run-state sync commits — they change `.agent-state/R95_RUN_STATE.json` only
and carry no product code.

| # | Commit | Date | Owns |
|---|---|---|---|
| 1 | `587dd8e` | 11-13 | Branch creation: first integration of the seven sources |
| 2 | `757bd76` | 11-13 | Structured JSON `pageUris`/`pageStatuses`/`pageErrors` + retry protection |
| 3 | `2a33154` | 11-13 | `MIGRATION_1_2` param rename `database`→`db` to match Room supertype |
| 4 | `cd7effe` | 11-13 | Paging tests, structured JSON page results, JNI slot tests |
| 5 | `8850cf3` | 11-13 | `pageIndex` merge, real JSON, `filesDir` fallback |
| 6 | `90b36df` | 11-13 | Native F-05: process-level mutex around static `g_result` |
| 7 | `65bde40` | 11-13 | `state:` |
| 8 | `216a1c5` | 11-13 | Native F-05: session ownership of the result slot |
| 9 | `3ed0389` | 11-13 | Contact Sheet upsert data-consistency (`insertContactSheet` on first create) |
| 10 | `74f71f6` | 11-13 | R9.7 completion plan + autonomous TODO + state |
| 11 | `c69cc61` | 11-13 | R97-01 Contact Sheet retry atomic page state |
| 12 | `183dff3` | 11-13 | `state:` |
| 13 | `e90af0e` | 11-13 | R97-02 Contact Sheet first-export/retry consistency |
| 14 | `c11c4f5` | 11-13 | `state:` |
| 15 | `116680d` | 11-13 | R97-03 Native session lifecycle guard (`SessionBusyGuard`) |
| 16 | `c837c21` | 11-13 | `state:` |
| 17 | `3dec85b` | 11-13 | R97-04 Room v3→v4 migration test |
| 18 | `07fefff` | 11-13 | `state:` |
| 19 | `c0c05ed` | 11-13 | R97-05 Full roll export / recovery |
| 20 | `fd40c68` | 11-13 | `state:` |
| 21 | `68790c6` | 11-13 | R97-06 Memory budget JVM tests |
| 22 | `5093310` | 11-13 | `state:` |
| 23 | `9caad45` | 11-14 | R97-CTL-01 fix trailing comma breaking `R95_RUN_STATE.json` |
| 24 | `a4cde6d` | 11-14 | R97-FIX-01 safe-fail when external storage missing (no `cacheDir` fallback) |
| 25 | `5a6a766` | 11-14 | R97-FIX-02 separate file I/O from DB transactions |
| 26 | `ab649bb` | 11-14 | R97-C01 export source selection prefers `processedAssetUri` |
| 27 | `489cc79` | 11-14 | R97-C02 durable atomic export + valid sidecar JSON |
| 28 | `f3d786e` | 11-14 | R97-C03 separate export state from development state (`ExportStatePolicy`) |
| 29 | `9431e20` | 11-14 | R97-C04 clean stale `.partial` on recovery |
| 30 | `6c9adf9` | 11-14 | R97-C05 deterministic Contact Sheet page files (`ContactSheetOutputNaming`) |
| 31 | `3252054` | 11-14 | R97-C06 `close()` must hold `JniTransactionLock` (`SessionClosePolicy`) |
| 32 | `df82d28` | 11-14 | `state:` |
| 33 | `911a835` | 11-14 | R97-07 separate requested from confirmed camera control values |
| 34 | `3a0105f` | 11-14 | `state:` |
| 35 | `5d48477` | 11-14 | R97-08 single crop authority — `CropSpec` delegates to `AspectRatioPolicy` |
| 36 | `50fa67b` | 11-14 | `state:` |
| 37 | `573a942` | 11-14 | R97-09 metadata publish on real Android FS + nullable cursor helpers |
| 38 | `32a619c` | 11-14 | `state:` |
| 39 | `bdb5108` | 11-14 | R97-M01/M02 device-aware memory budget + `inSampleSize` fix |
| 40 | `a6058f9` | 11-14 | `state:` |
| 41 | `d0356e8` | 11-14 | `state:` CI root cause corrected to Actions billing |
| 42 | `ff316bc` | 11-14 | R97-11 evidence bundle for R9.7 Engineering Preview |
| 43 | `9514183` | 11-14 | R97-12 verify `D:/666` consolidation without destroying anything |
| 44 | `9ec121d` | 11-14 | R97-P0-01 + R97-P0-03 export source integrity + asset identity (`ExportStatePolicy`, `ExportIdentityPolicy`) |
| 45 | `7143a4f` | 11-14 | `state:` |
| 46 | `eb7ec11` | 11-14 | R97-P0-02 reclaim stale metadata placeholders (`placeDisposition`) |
| 47 | `705db05` | 11-14 | R97-P1-01 `deriveExportResult` single Contact Sheet result source |
| 48 | `2d3b54a` | 11-14 | `state:` |
| 49 | `c97408b` | 11-14 | R97-P1-03 strict metadata types/ranges (`MetadataValidation`) |
| 50 | `de9b649` | 11-14 | `state:` |
| 51 | `2b75621` | 11-14 | R97-P1-02 reject truncated JPEG (`JpegIntegrity`) |
| 52 | `6c5a608` | 11-14 | R97-P0-04 fault-injection regression (`ExportFaultInjectionTest`) |
| 53 | `72b1ce1` | 11-14 | `state:` |
| 54 | `1405a55` | 11-14 | R97-QA-01 regression evidence bundle |
| 55 | `dfa3509` | 11-14 | R97-OCR-02 two Critical Contact Sheet findings (`ContactSheetPageReusePolicy`, `ContactSheetSourceSelection`, `.opencodereview/rule.json`) |
| 56 | `7794fff` | 11-14 | `state:` |
| 57 | `1f39b47` | 11-14 | R97-APK-01 APK build receipt at `7794fff` |
| 58 | `38c92ec` | 11-15 | R97-QA-01 explicit publish ownership protocol (`PublishVerdict`, `fileIdentityOf`) |
| 59 | `1a4ce94` | 11-15 | `state:` |
| 60 | `efe2bff` | 11-15 | R97-QA-02 on-device product regression (`ProductRegressionInstrumentedTest`) |
| 61 | `ca3c4a2` | 11-15 | R97-QA-02 APK receipt + run state |

---

## 2. Current file ownership (blob SHAs at HEAD)

A blob SHA pins the exact content, which is what a reviewer actually needs —
a filename alone cannot tell you whether the file still holds the fix.

`ADDED` means the file did not exist in `main` @ `8e019467` and was created
on this branch. `PRE-BASE` means the file already existed in `main` and this
branch only modified it — verified with `git merge-base --is-ancestor`.

| File | Blob at HEAD | Origin | Last touched on branch |
|---|---|---|---|
| `library/FilmRollRepository.kt` | `b22b0a969e2c` | PRE-BASE (`fa9e6ec`) | `2b75621` |
| `library/PendingCapturePolicy.kt` | `f0e005368e56` | ADDED `587dd8e` | `38c92ec` |
| `library/ExportStatePolicy.kt` | `ba001550e712` | ADDED `f3d786e` | `9ec121d` |
| `library/ExportIdentityPolicy.kt` | `5722c86031e7` | ADDED `9ec121d` | `9ec121d` |
| `library/JpegIntegrity.kt` | `6bef3089f723` | ADDED `2b75621` | `dfa3509` |
| `library/MetadataValidation.kt` | `ab323bb35754` | ADDED `c97408b` | `c97408b` |
| `library/ContactSheetRepository.kt` | `6577fb14c3bc` | PRE-BASE (`bfead24`) | `dfa3509` |
| `library/ContactSheetPageReusePolicy.kt` | `bcc46e7fcaff` | ADDED `dfa3509` | `dfa3509` |
| `library/ContactSheetSourceSelection.kt` | `7fc231a2cd7c` | ADDED `dfa3509` | `dfa3509` |
| `library/ContactSheetSourcePolicy.kt` | `6ea8a7bb84f5` | ADDED `587dd8e` | `6c9adf9` |
| `library/FilmRollDatabase.kt` | `ea37d82cd23d` | PRE-BASE (`bfead24`) | `3dec85b` |
| `render/JniTransactionLock.kt` | `1fdd1476d413` | ADDED `587dd8e` | `3252054` |
| `render/SessionClosePolicy.kt` | `3d4ce40fb1ad` | ADDED `3252054` | `3252054` |
| `render/MemoryBudgetController.kt` | `1a2b05e41dda` | ADDED `587dd8e` | `bdb5108` |
| `camera/CameraManager.kt` | `18a0d8b5e1b8` | PRE-BASE (`fa9e6ec`) | `911a835` |
| `camera/CameraControlStatePolicy.kt` | `523da9a705c2` | ADDED `911a835` | `911a835` |
| `cpp/spektralab/jni/spektralab_jni.cpp` | `4bc256322793` | PRE-BASE (`d8daedf`) | `116680d` |
| `.opencodereview/rule.json` | `e22749bf7116` | ADDED `dfa3509` | `dfa3509` |

---

## 3. Migration chain

| Migration | From → To | Change |
|---|---|---|
| `MIGRATION_1_2` | v1 → v2 | `recipe_snapshots`, `contact_sheets` tables + indices |
| `MIGRATION_2_3` | v2 → v3 | `recipe_snapshots`: `recipeId` PK → `snapshotId` PK (`legacySnapshotId`) |
| `MIGRATION_3_4` | v3 → v4 | `contact_sheets`: `+pageUris TEXT`, `+pageStatuses TEXT`, `+pageErrors TEXT`, `+totalPages INTEGER` |

Database version: 2 → 4. Schema JSONs v1–v4 committed under
`app/schemas/com.spektrashoot.app.library.FilmRollDatabase/`.
`MIGRATION_3_4` intentionally leaves the new columns NULL for pre-existing
rows; the instrumentation helper was corrected to stop coercing NULL to
`""`/`0` because that hid the real legacy state.

---

## 4. Verification at this HEAD

| Check | Result | Evidence |
|---|---|---|
| JVM unit tests | **717 / 717 PASS**, 0 failures, 0 errors, 0 skipped | `app/build/test-results/testDebugUnitTest/*.xml`; `/d/666/.spektrashot/logs/R97-FINAL-jvm.log` |
| Lint | **PASS** | `R97-QA-02-gate.log` |
| Native build | **PASS** — `libspektrafilm_engine.so` 4,742,104 B, 4 × arm64-v8a | `R97-QA-01-full-gate.log` |
| `assembleDebug` | **PASS** — clean rebuild, 44 tasks executed | `R97-QA-02-cleanbuild.log` |
| `assembleDebugAndroidTest` | **PASS** | `R97-QA-02-gate.log` |
| Emulator instrumentation | **OK (34 tests)** on emulator-5554, API 34, `sdk_gphone64_x86_64` | `R97-QA-02-clean-instrument.log` |
| APK SHA-256 | `e0b672143f67e214672efdaa080a9dea3fa30cedac106831e5409304d7ee5cbb`, 84,969,575 B, debug key, INTERNAL_TEST_ONLY | `APK_RECEIPT.md` §7 |

CI has **not** run: the `gh` token lacks the `workflow` OAuth scope and the
account's Actions quota is exhausted. Local gates are the evidence, and they
are labelled as local gates.

---

## 5. What is deliberately not integrated

| Item | Why |
|---|---|
| PR #26 harness files | Infrastructure (`AGENTS.md`, `docs/agent-harness/*`, `scripts/*`), not app runtime. Integrating them would mix tooling provenance into a product PR |
| PR #30 | Superseded — only 18 files, missing most of #21/#22/#25 |
| `OutputComposition.cropToAspect` | Holds a third copy of crop geometry (0.01f epsilon). `CropSpec` and `AspectRatioPolicy` were unified first; touching the composition path without a device to verify output framing would be an unverified change |
| `D:/666` relocation | Moving live git worktrees breaks every path `git worktree` records. Index + verified backups exist instead; state is `PENDING_RELOCATION` |

---

## 6. How to reproduce this matrix

```bash
cd /d/666/spektrashot-canonical/integration-new
git rev-parse HEAD
git rev-list --count 8e019467145844dc226699c2748bb3a4ead34100..HEAD
git diff --stat 8e019467145844dc226699c2748bb3a4ead34100..HEAD | tail -1
git log --reverse --pretty=format:'%h %ad %s' --date=short \
  8e019467145844dc226699c2748bb3a4ead34100..HEAD
git rev-parse HEAD:app/src/main/java/com/spektrashoot/app/library/FilmRollRepository.kt
python3 -c "import glob,xml.etree.ElementTree as E; \
  print(sum(int(E.parse(p).getroot().get('tests',0)) for p in glob.glob('app/build/test-results/testDebugUnitTest/*.xml')))"
```

If the numbers above stop matching that output, this document is stale —
regenerate it rather than trusting it.

## V8 round — commits 62–71 (2026-11-15)

Regenerated at HEAD `20028ae1b840570df4f4560338aff4891bb68424`.
The 61-commit table above remains accurate for the commits it lists; this
section records what the V8 round added. Regenerate rather than trust if
`git rev-list --count 8e019467..HEAD` no longer returns 71.

| # | Commit | Owns | State row? |
|---|---|---|---|
| 62 | `d739e42` | V8 T1: `withPublishLock` in `library/PendingCapturePolicy.kt`, `faultInjectionBeforeMove` seam, `PublishOwnershipPolicyTest` +3, `PendingMetadataAndroidInstrumentedTest` +5 | no |
| 63 | `efd003c` | V8 T2: `NativeSessionOwnershipInstrumentedTest`, `NativeDeterminismProbeInstrumentedTest` | no |
| 64 | `da05c7e` | V8 T3: `OutputComposition.centerCropForAspect`, `CropAuthorityBoundaryTest` | no |
| 65 | `20028ae` | V8 T5: `AspectRatioPolicy.CROP_EPSILON` single constant, `OutputComposition` reads it | no |

### Blob SHAs at `20028ae`

| File | Blob |
|---|---|
| `app/src/main/java/com/spektrashoot/app/library/PendingCapturePolicy.kt` | `73cb6549cee2` |
| `app/src/main/java/com/spektrashoot/app/finish/AspectRatioPolicy.kt` | `6b2033b9e896` |
| `app/src/main/java/com/spektrashoot/app/finish/OutputComposition.kt` | `1d13f83a397e` |
| `app/src/main/java/com/spektrashoot/app/finish/CropSpec.kt` | `171871a448a7` |
| `app/src/androidTest/java/com/spektrashoot/app/NativeSessionOwnershipInstrumentedTest.kt` | `cca4ae4b5582` |

Note: `PendingCapturePolicy.kt` and `OutputComposition.kt` are PRE-BASE files
(they existed before `8e019467`); the V8 commits modified them, they did not
introduce them. `AspectRatioPolicy.kt`, `CropSpec.kt` and the new
instrumented tests were added on this branch.

### How to reproduce

```bash
git rev-parse HEAD:<path> | cut -c1-12      # blob SHA
git rev-list --count 8e019467..HEAD          # commit count
```

## R97-V11 (2026-11-15)

| Commit | Owns |
|---|---|
| `7bd14dc` | V11-P0-01 `EngineUseGuard` (engine query lease) + V11-P1-02 `engineUnreserveSession` release check; two inert test hooks `nativeSetQueryDelayMs`, `nativeSetOpenDelayMs`; `EngineQueryCloseRaceInstrumentedTest`, `FailedSessionOpenInstrumentedTest` |
| `89f60fa` | V11-P1-03 four-SHA resume script; dead `engineIsUsable()` removed; ledger 31 defects |

Blob SHAs at `89f60fa`:

| File | Blob |
|---|---|
| `app/src/main/cpp/spektralab/jni/spektralab_jni.cpp` | `2d44d164c03d` |
| `app/src/main/java/app/spektralab/engine/SpektraLabEngine.java` | `81069a6150e9` |
| `scripts/resume_from_checkpoint.sh` | `407256f25cdb` |

Reproduce this section with:

```bash
git log --oneline eb90d520..89f60fa
git rev-parse 89f60fa:app/src/main/cpp/spektralab/jni/spektralab_jni.cpp
```

If these numbers stop matching, regenerate rather than trust the text.
