# R97 Final Progress Report — SpektraShot R9.7 Engineering Preview

**Report date**: 2026-11-15 02:52 +08:00 (V8 revision)
**Mode**: DSH Recovery & Autonomous Completion V7 + V8 Independent Review Repair —
IMPLEMENTATION_FIRST / LONG_CYCLE / SILENT_BY_DEFAULT / SELF_RESUME
**Role of this agent**: builder/supervisor. Reviewer is ChatGPT, independently.
**Status line**: `R9.7_ENGINEERING_PREVIEW_VERIFIED_ON_EMULATOR` +
`DEVICE_ACCEPTANCE_PENDING` + `VULKAN_PERF_UNMEASURED`.
**Not claimed**: production ready, merged, released, approved, CI green.

---

## 1. Repository, branch, PR

| Item | Value |
|---|---|
| Repository | `juhjuhx/spektrashot-android` (private) |
| Base | `main` @ `8e019467145844dc226699c2748bb3a4ead34100` (unchanged this round) |
| Branch | `feat/r9-7-integration-recovery` |
| Local HEAD | `cf5587710ae2cb3fb567b5b84fbf0c2ba1cf3c35` |
| Remote HEAD | `ca3c4a206691ff6e6dd3867400c45b0a57ef9343` (verified via `git ls-remote`) |
| Worktree | `D:/666/spektrashot-canonical/integration-new` |
| Working tree | clean |
| PR | [#31](https://github.com/juhjuhx/spektrashot-android/pull/31) |
| PR state | `OPEN`, `isDraft=true`, `mergeable=MERGEABLE` |
| PR review decision | **empty — no approving review** |
| PR size | 61 commits, 119 files, +20,352 / −1,659 |

Merge has **not** been performed and will not be performed by this agent.
Self-approval and self-merge are forbidden by the operating contract, and
INT-02 (independent verdict) is owned by ChatGPT.

---

## 2. What was delivered this round

Five slices, each RED-first, each a separate commit:

| Slice | Commit | Defect closed |
|---|---|---|
| R97-QA-01 Publish ownership protocol | `38c92ec` | A writer stalled past the 60s metadata lease could unconditionally overwrite the writer that took over |
| state sync | `1a4ce94` | Run state rebuilt from measured evidence |
| R97-QA-02 Product regression | `efe2bff` | Whole-roll export/recovery had never been exercised on a real Android filesystem |
| APK receipt + state | `ca3c4a2` | APK identity at the new HEAD; TODO board rebuilt |

Earlier in the R97 series (already on the branch, listed for provenance):
`ab649bb` C01, `489cc79` C02, `f3d786e` C03, `9431e20` C04, `6c9adf9` C05,
`3252054` C06, `911a835` R97-07, `5d48477` R97-08, `573a942` R97-09,
`bdb5108` M01, `9ec121d` P0-01+P0-03, `eb7ec11` P0-02, `705db05` P1-01,
`c97408b` P1-03, `2b75621` P1-02, `6c5a608` P0-04, `1405a55` QA-01 bundle,
`dfa3509` OCR-02.

### 2.1 R97-QA-01 — publish ownership protocol

`publishByExclusiveCreateThenRename` claimed the target with
`createNewFile()` (O_CREAT|O_EXCL) and then renamed over it with
`Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`. `REPLACE_EXISTING` does not ask
who owns the file it replaces. The reproducible failure: A claims the
0-byte placeholder, stalls past `PLACEHOLDER_STALE_AFTER_MS` (60 s), B
judges it crashed residue, reclaims it and publishes, A wakes and
overwrites B. There was no in-process serialization either — no
`synchronized`, no `ReentrantLock` anywhere in the file.

The 60 s lease exists *because* Android freezes background processes for
tens of seconds under memory pressure, so two coexisting writers is a
designed-for situation, not a pathological one.

Fix: ownership is proven by file identity (inode / `fileKey`), never by
path existence and never by elapsed time. `canCompletePublish` fails closed
— an unprovable claimed identity is `LOST_OWNERSHIP`. `targetFile` is
deleted only when its identity is still our own.

`linkUnavailableForTesting` was added because JVM tests run on NTFS where
`Files.createLink` succeeds, so they would never reach the fallback path —
which is the **only** path a real device executes (API 34 SELinux denies
`linkat` in the app data dir with EACCES).

Test: `PublishOwnershipPolicyTest`, 12 tests.
RED proof: ownership check reverted to unconditional publish →
`stalledWriterDoesNotOverwriteTheWriterThatTookOver` FAILED, 1 of 12, exit 1
(`/d/666/.spektrashot/logs/R97-QA-01-red.log`).

### 2.2 R97-QA-02 — on-device product regression

JVM tests run on NTFS against a fake filesystem. They cannot prove that
`getExternalFilesDir(DIRECTORY_PICTURES)` exists and is writable on the
target device, that 12/36/72-frame export does not drop frames to real I/O,
or that an app restart recovers from disk facts rather than memory.

`ProductRegressionInstrumentedTest`, 8 tests, file-backed Room + the real
external files dir, own `rollId` per test, own artefacts deleted on teardown:

| Test | What it proves |
|---|---|
| `fullRoll_12_36_72_allFramesExported` | Every frame present, SOI/EOI intact, no `.partial` survives |
| `reexport_isIdempotent_andNeverRewritesOutput` | Second export changes neither bytes, nor length, nor mtime |
| `restart_recoveryFindsEveryExportedFrameOnDisk` | DB closed, new repository opened, `recoverRoll` reports `allComplete` |
| `recovery_reExportsFramesWhoseOutputWasLost` | Delete frame 3 → exactly 1 missing, not complete; re-export restores only it |
| `export_neverTouchesOriginalCaptureBytes` | Originals byte-identical after export+recovery; `renderStatus` stays `developed`; `processedAssetUri` never replaced by an export path |
| `export_usesDevelopedFrameNotTheOriginalRaw` | Exported bytes equal the developed frame, not the original capture |
| `undevelopedFrame_isNotExportedAndIsReported` | `raw_only` frames are ineligible, not failures, produce no output |
| `developedFast_isExportedToo` | `developed_fast` is terminal and exports |

RED proof: reverting `selectExportSource` to
`photo.originalAssetUri ?: photo.processedAssetUri` fails 3 of 8
(`export_usesDevelopedFrameNotTheOriginalRaw`,
`restart_recoveryFindsEveryExportedFrameOnDisk`,
`recovery_reExportsFramesWhoseOutputWasLost`), then 8/8 pass restored
(`/d/666/.spektrashot/logs/R97-QA-02-red.log`).

---

## 3. Verification results (measured at `efe2bff`)

| Gate | Command | Result | Log |
|---|---|---|---|
| JVM unit tests | `./gradlew :app:testDebugUnitTest` | **717 / 717 PASS**, 0 failures, 0 errors, 0 skipped | `R97-FINAL-jvm.log` |
| Lint | `./gradlew :app:lintDebug` | **PASS**, 0 errors | `R97-QA-02-gate.log` |
| Native CMake | `:app:externalNativeBuildDebug` | **PASS** — `libspektrafilm_engine.so` 4,742,104 bytes | `R97-QA-01-full-gate.log` |
| assembleDebug | `./gradlew clean :app:assembleDebug` | **BUILD SUCCESSFUL in 2m 27s**, 44 tasks all executed | `R97-QA-02-cleanbuild.log` |
| assembleDebugAndroidTest | `./gradlew :app:assembleDebugAndroidTest` | **PASS** | `R97-QA-02-gate.log` |
| Emulator instrumentation | `adb shell am instrument -w -r …` | **OK (34 tests)** | `R97-QA-02-clean-instrument.log` |

717 is measured from `app/build/test-results/testDebugUnitTest/*.xml`, not
quoted from a commit message. Per-class counts are in that XML and in the
log above. 34 instrumentation tests = 26 pre-existing + 8 new.

The emulator run was executed **on the clean-built APK** after
`am force-stop`, so it is evidence about that artifact, not about a
previously installed one.

---

## 4. APK identity

| Field | Value |
|---|---|
| Source SHA | `efe2bff9986c80c062e84cbb0564b4138b8a528d` |
| Build | `./gradlew clean :app:assembleDebug --no-daemon` |
| Path | `app/build/outputs/apk/debug/app-debug.apk` |
| Archived copy | `AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/artifacts/R9.7-efe2bff/app-debug-efe2bff.apk` (gitignored) |
| SHA-256 | `e0b672143f67e214672efdaa080a9dea3fa30cedac106831e5409304d7ee5cbb` |
| Size | 84,969,575 bytes |
| Package | `com.spektrashoot.app.debug` |
| versionName / versionCode | `R9.4.0-alpha` / `14` |
| minSdk / targetSdk / compileSdk | 30 / 36 / 36 |
| Signing | debug key `C=US, O=Android, CN=Android Debug` |
| Cert SHA-256 | `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Native libs | 4 × arm64-v8a (`libspektrafilm_engine.so` 4,742,104 B) |
| Status | **INTERNAL_TEST_ONLY** |

Same byte size as the `7794fff` APK but a different hash: this round changed
test sources plus internal logic in `PendingCapturePolicy.kt`, so the
`assembleDebug` input set did not change while the content did. Full detail
in `APK_RECEIPT.md` §7.

---

## 5. OCR review — findings and disposition

Tool: `ocr` (OpenCodeReview) v1.13.9 at `/d/Node/npm_global`, invoked as
`ocr delegate` — no LLM provider is configured and the repository is
private, so no code was sent to any third-party endpoint.

Project rules: `.opencodereview/rule.json`, 12 rules, all matching
(`ocr rules check`). Scope: `origin/main..HEAD`, 67 reviewable files.

| ID | Finding | Severity | Disposition |
|---|---|---|---|
| F1 | Contact Sheet page reuse checked only `exists() && length() > 0` — the truncated-file defect on a second path, harder to notice because a sheet is one composited image | Critical | **FIXED** `dfa3509` — `ContactSheetPageReusePolicy.isReusablePage` reads header + tail window. RED: 4 failures |
| F2 | Contact Sheet frame source still `processedAssetUri ?: originalAssetUri` — the RAW-as-JPEG defect on a second path | Critical | **FIXED** `dfa3509` — `ContactSheetSourceSelection.sourceUriFor` delegates to `ExportStatePolicy.exportSourceFor` and does not accept an original URI at all. RED: 2 failures |

No Critical or High finding was left open without a fix.

---

## 6. D:/666 consolidation

**Nothing was moved, deleted, reset or cleaned.** Consolidation is an
**index + verified backup**, not a relocation; relocation remains
`PENDING_RELOCATION` by design, because moving live git worktrees would
break every `git worktree` path the repository currently records.

### 6.1 Backups — 10/10 SHA-256 verified

| Archive | SHA-256 (first 16) | Match |
|---|---|---|
| `spektrashot-c2-a-d936979.tar.gz` | `12e99c906853fe3e` | ✓ |
| `spektrashot-c2-b-ea06d3d.tar.gz` | `6992103cfdc59245` | ✓ |
| `spektrashot-canonical-4e524df.tar.gz` | `2f5ae718ff272c7c` | ✓ |
| `spektrashot-dsh-harness-7949686.tar.gz` | `845f824cfa636cb8` | ✓ |
| `spektrashot-h2-dsh-d04665e.tar.gz` | `a3927a8a3df9dcab` | ✓ |
| `spektrashot-integration-9239126.tar.gz` | `999a620b58bc205e` | ✓ |
| `spektrashot-oom-eff0d56.tar.gz` | `01aeb068213c26af` | ✓ |
| `spektrashot-r95-7a0e053.tar.gz` | `0fe76d21d46cf706` | ✓ |
| `spektrashot-roll5-5ede8ba.tar.gz` | `83d9aacaf6657231` | ✓ |
| `spektrashot-ui-0d1478c.tar.gz` | `f1597b2da66cd026` | ✓ |

All ten match `ROLLBACK_MAP.md`. Rollback path:
`/d/666/SektraShot/{backups,rollback/ROLLBACK_MAP.md}`.

### 6.2 Worktrees — 11, all reachable, none dirty-destroyed

| Worktree | HEAD | Branch | Uncommitted |
|---|---|---|---|
| spektrashot-canonical | 4e524df | docs/r9-4-final-handoff | 12 |
| **spektrashot-canonical/integration-new** | **ca3c4a2** | **feat/r9-7-integration-recovery** | **0** |
| spektrashot-c2-a | d936979 | feat/r9-5-c2-a-contact-sheet | 0 |
| spektrashot-c2-b | ea06d3d | feat/r9-5-c2-b-jni-serialization | 0 |
| spektrashot-dsh-harness | 7949686 | feat/r97-dsh-builder-harness-contract | 2 |
| spektrashot-h2-dsh | d04665e | h2/dsh-router-one-shot | 1 |
| spektrashot-integration | 9239126 | feat/r9-7-integration-gate | 0 |
| spektrashot-oom | eff0d56 | feat/r9-7-t03-oom-memory-budget | 1 |
| spektrashot-r95 | 7a0e053 | feat/r9-5-c1-s2-roll-ownership | 0 |
| spektrashot-roll5 | 0fe221a | feat/r9-7-t05-roll-develop-export | 0 |
| spektrashot-ui | 0d1478c | feat/r9-6-m3-adaptive-ui | 0 |

Five worktrees carry uncommitted work, recorded as `PRESERVE_UNCOMMITTED`.
None were cleaned, reverted, stashed or overwritten. `canonical`'s
`M .github/workflows/ci.yml` could not be pushed anyway — the token lacks
`workflow` scope.

### 6.3 Disk footprint

| Path | Size | Classification |
|---|---|---|
| `D:/666/spektrashot-canonical` (incl. integration-new) | 1.9 G | **formal workspace** |
| `D:/666/spektrashot-{c2-a,c2-b,dsh-harness,h2-dsh,integration,oom,r95,roll5,ui}` | 2.3 G | sibling worktrees (live) |
| `D:/666/SektraShot/worktrees/` | 4.3 G | verified copies (rollback material) |
| `D:/666/SektraShot/backups/` | 1.5 G | verified archives |
| `D:/666/SektraShot/{archives,docs,rollback}/` | ~4.5 M | archives, historical logs, rollback map |

Not touched: unrelated projects in `D:/666` (60+ directories — IDM, DaVinci,
GenshinImpact, WSL, etc.), and no user photographs.

---

## 7. External blockers — none of these are mine to clear

| ID | Blocker | What is needed | Consequence if unresolved |
|---|---|---|---|
| **INT-02 / CI-03** | ChatGPT has not returned CODE APPROVED on PR #31 | Owner obtains the independent review | PR #31 stays an open draft; nothing merges |
| **R97-10 / CI-01** | **Confirmed root cause** (from the GitHub check-run annotation, not inferred): `The job was not started because recent account payments have failed or your spending limit needs to be increased.` | Owner restores Actions billing | CI never runs — the job completes in 2 s with zero steps; local gates are the only evidence, and are labelled as such |
| **CI-02** | `gh` token lacks `workflow` OAuth scope (verified: `gist`, `read:org`, `repo` only) | Owner re-authorises with `workflow` | `ci.yml` cannot be edited or fixed by this agent — a separate limitation from the billing failure, and not the cause of it |
| **TASK 08** | No X200 Pro / MIAD01 attached | Owner attaches hardware | `VULKAN_PERF_UNMEASURED` stands; no percentage will be claimed |
| **Level B** | Same | Same | `DEVICE_ACCEPTANCE_PENDING` stands |

Marked `EXTERNAL_PENDING`. None of them blocked the work above.

---

## 8. Remaining work

| Task | State | Next exact action |
|---|---|---|
| REC-03 checkpoint / auto-resume | **NEXT** | Create `.agent-state/CHECKPOINT.json` + resume script reading it |
| INT-01 final provenance | **NEXT** | `SOURCE_PROVENANCE_MATRIX.md` for PR #31, per-commit provenance |
| INT-02 independent verdict | **EXTERNAL** | Owner obtains ChatGPT CODE APPROVED |
| TASK 08 Vulkan perf | **DEVICE_PENDING** | Attach hardware; measure; only then state numbers |
| Level B acceptance | **DEVICE_PENDING** | Attach hardware |
| Relocation of `D:/666` | **PENDING_RELOCATION** | Deliberately not done; would break recorded worktree paths |

---

## 9. NextExactAction

```
REC-03: create .agent-state/CHECKPOINT.json capturing
  {schemaVersion, taskId, baseSha: ca3c4a2, branch, worktree, localHead,
   remoteHead, gates:{jvm:717,lint:PASS,instrumentation:34},
   apkSha256: e0b67214…ee5cbb, openObjectives, externalBlockers}
plus a resume script that reads it, verifies git HEAD matches baseSha,
and reports the first unfinished objective. Then INT-01
SOURCE_PROVENANCE_MATRIX.md for PR #31.
```

---

## 10. Honest limits of this report

- Every number here was measured in this session; none is carried over from
  a previous agent's claim. Where an earlier commit message quoted a test
  count that does not match the XML, the XML wins — those commits are pushed
  and force-push is forbidden, so the correction lives in the documents.
- Emulator verification is **not** device acceptance. `sdk_gphone64_x86_64`
  on API 34 exercises real SELinux and real filesystem behaviour, which is
  why it found defects JVM could not — but it has no X200 Pro sensor stack,
  no MIAD01 hardware, and no measurable Vulkan path.
- No performance claim is made anywhere in this document.
- No merge, no release, no approval is claimed.

---

## 11. V8 round — Independent Review Repair (2026-11-15)

Reviewed HEAD at start of this round was `11d17e354b80586867d3f9ad37d1369e61194b1d`
with verdict `CODE_APPROVED=NO / MERGE_HOLD`. Four slices landed on top of it.

| Task | Commit | What changed | Proof |
|---|---|---|---|
| T1 metadata TOCTOU | `d739e42` | `withPublishLock` — process-local `ReentrantLock` keyed by canonical path plus a cross-process `FileLock` on `<target>.lock`; covers stale reclamation and publication together; fails closed; new `faultInjectionBeforeMove` seam after the ownership check | RED: removing the lock fails 2 tests. `PublishOwnershipPolicyTest` 15, +5 API 34 instrumented |
| T2 real-JNI two-session | `efd003c` | `NativeSessionOwnershipInstrumentedTest` against actual Vulkan sessions, not mocks | 6 tests pass on emulator-5554 API 34. RED: removing `JniTransactionLock` from `renderTierToBitmap` fails the pollution test |
| T3 crop authority | `da05c7e` | `OutputComposition.cropToAspect` no longer keeps a third geometry at epsilon `0.01f`; delegates to `centerCropForAspect` | `CropAuthorityBoundaryTest` 16 tests. RED: `0.01f` back fails 3, two behavioural |
| T5 OCR rule review | `20028ae` | `CROP_EPSILON` collapsed to one constant in `AspectRatioPolicy`; `OutputComposition` reads it | Local `ocr delegate` mode; no external provider used |

### Measured at `20028ae`

| Gate | Result |
|---|---|
| JVM | **736 / 736 PASS**, 0 failures, 0 errors, 0 skipped |
| Lint | PASS |
| Native build | PASS |
| assembleDebug | PASS |
| Android instrumentation | **OK (47 tests)** on emulator-5554 API 34, `sdk_gphone64_x86_64` |
| Native backend on emulator | **AVAILABLE** — `SpectralEngine.initialize()` returned `true`, `spectralSessionReadyStatus=PASS` |
| APK SHA-256 | `43c5d901b7d4444abc74f812517b51d3ec56de1d88031eaa427eeecdcf82d026` |
| APK size | 85,547,033 bytes |
| Signing | debug, cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | `INTERNAL_TEST_ONLY` |

The previous checkpoint recorded 717/717 and 34 instrumentation tests. Both were
**re-executed**, not carried forward, because product code changed in between.

### Two things I got wrong and corrected with measurement

1. **A false F-05 positive.** I first asserted that a session's consecutive
   renders produce identical pixels, and reported "cross-session pollution" when
   they differed. `NativeDeterminismProbe` then measured three different
   fingerprints from three renders of the *same* session, while two different
   sessions' *first* renders agreed exactly — the pipeline carries seeded
   grain/glare noise (`film_render.overscan.camera_seed` / `frame_seed` in
   `app/src/main/cpp/spektralab/core/params.cpp:154-155`). The corrected test
   compares first-render-without-competition against
   first-render-with-competition, which is the only comparison the pipeline makes
   stable.

2. **The crop divergence band is 1%, not one pixel.** I wrote a test asserting
   4030×4000 at 1:1 exceeded both epsilons. It does not: the gap is 0.0075,
   under `0.01f`. The failing assertion produced the right number, and the test
   now records that 4041×4000 is the first width where both implementations agree.

3. **A leaked lock hold count.** My first reprint test called
   `JniTransactionLock.tryAcquire()` without releasing, which blocked a later
   `close()` and made two unrelated tests fail. Replaced with a `withLock` block
   that throws, so the lock is exercised and released.

### Residual gaps kept explicit

- The T2 RED failure mode is "A returns null under contention" (interrupted
  copy), not "A receives B's pixels". Both are F-05 but different mechanisms; the
  pixel-substitution path has no direct test.
- T3 asserts the crop rectangle, which is the input to `Bitmap.createBitmap`,
  not the resulting pixels. Comparing exported pixels against the overlay needs a
  device.
- Process death mid-write is covered by `FileLock` semantics and by
  `publishLock_androidFS_lockFileLeftBehindDoesNotBlockFuturePublishes`, but no
  test actually kills a process during the write.

### Review status

`CODE_APPROVED=NO / MERGE_HOLD` still stands. The OCR pass in this round was
**local Delegation Mode self-review** against `.opencodereview/rule.json`, not
independent approval — no external LLM provider is configured or approved for
this private repository, so `ocr review` (which requires one) was not used.
Independent approval remains EXTERNAL.

### V8 delivery block

| Field | Value |
|---|---|
| **HEAD** | `cf5587710ae2cb3fb567b5b84fbf0c2ba1cf3c35` (local == remote, verified with `git ls-remote`) |
| **COMPLETED** | V8 T1 metadata TOCTOU (`d739e42`), T2 real-JNI two-session (`efd003c`), T3 crop authority (`da05c7e`), T5 OCR rule review + single epsilon (`20028ae`), T5 state documents (`cf55877`) |
| **JVM** | 736 / 736 PASS, 0 failures, 0 errors, 0 skipped — measured at `20028ae`; `cf55877` changed only docs/state (verified with `git diff --name-only 20028ae..cf55877`) |
| **ANDROID_TEST** | OK (47 tests) on emulator-5554, API 34, `sdk_gphone64_x86_64` |
| **NATIVE** | PASS; the native backend genuinely runs on the emulator — `SpectralEngine.initialize()` returned `true`, `spectralSessionReadyStatus=PASS` |
| **APK_SHA256** | `43c5d901b7d4444abc74f812517b51d3ec56de1d88031eaa427eeecdcf82d026`, 85,547,033 bytes, INTERNAL_TEST_ONLY |
| **OCR** | Local Delegation Mode self-review against `.opencodereview/rule.json`. No external provider configured or approved for this private repo, so `ocr review` was not used. Found and fixed one real issue (duplicate `0.0001f` literal). **This is not independent approval.** |
| **PR_VERDICT** | `CODE_APPROVED=NO / MERGE_HOLD` — unchanged. PR #31 is OPEN, draft, MERGEABLE, `reviewDecision=""` (no approving review), 129 files, +22987/−1672 |
| **DEVICE** | `DEVICE_PENDING` — no X200 Pro / MIAD01 attached |
| **CI** | `EXTERNAL` — Actions quota/billing exhausted; the job is refused before it starts, so no test has ever run on GitHub. Separately the `gh` token lacks the `workflow` OAuth scope, which only blocks editing `ci.yml` |
| **D666** | 11 worktrees untouched at original paths; dirty files preserved (canonical 12, dsh-harness 2, h2-dsh 1, oom 1); backups 10/10 SHA-256 re-verified this round; relocation `PENDING_RELOCATION`; index refreshed at `/d/666/SektraShot/INDEX.md` |
| **NEXT_ACTION** | Independent review of PR #31 at `cf55877`. If approved by the owner, merge is the owner's act — not mine. Nothing else is locally actionable: the remaining ledger entries are DEVICE_PENDING, IMPLEMENTED_UNVERIFIED-on-device, NOT_STARTED-by-design, or EXTERNAL. |

### What this round did not do

- Did not merge, did not force push, did not self-approve, did not release.
- Did not delete, move or clean any worktree or user photograph.
- Did not alter billing, permissions, `main`, or production signing.
- Did not claim a Vulkan performance number — none was measured.
- Did not claim CI green — CI has never run.
