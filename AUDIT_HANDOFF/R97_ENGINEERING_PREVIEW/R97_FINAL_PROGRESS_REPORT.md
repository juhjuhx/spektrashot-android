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

---

## 12. V9 round — Final Acceptance Continuation (2026-11-15)

Reviewed HEAD at the start of this round was `58042beec55fde979c09a7cfdda72b910fe28f0e`.
Six slices landed on top of it, ending at `06262eb76e3ce6d37971202ef8712d7356883838`.

### 12.1 What each slice changed, and what proves it

| Slice | Commit | What changed | Proof |
|---|---|---|---|
| T1 F05-B pixel substitution | `3a3fc76` | `NativePixelSubstitutionInstrumentedTest` drives `SpektraLabEngine.Session` **directly**, bypassing the Kotlin `JniTransactionLock` that was hiding the native defect. Also found and fixed a double-close SIGABRT. | RED: removing the `g_result_owned_by` guard produces `round 0: A received B's pixels (hash=-8347619539296583707) — global slot not owned`, 2 of 6 fail. GREEN: OK (6). Double-close RED was `Process crashed.` |
| T2 crop pixel acceptance | `e583014` | `CropPixelAcceptanceInstrumentedTest` — coordinate-coded pixels through the real `OutputComposition` path | RED: restoring `0.01f` fails 4 at pixel level (`4030 x 4000: output width ... expected:<4000> but was:<4030>`). GREEN: OK (10) |
| T3 process death | `d4f72dc` | Two-phase: a writer dies inside `withPublishLock`, a **fresh process** verifies the OS reclaimed the lock | RED: restoring the tombstone behaviour fails 3 of 6. GREEN: phase 1 crashes as designed, phase 2 OK (6) |
| T4 ART OOM | `66c8aca` | `MemoryPressureInstrumentedTest` measures the real ART heap; `ART_OOM_DEVICE_PROTOCOL.md` written | RED: old pre-scale logic fails the long-edge assertion. GREEN: OK (6) |
| T5 review fixes | `2f0042c` | Unreachable `Thread.sleep` after `killProcess`; two unused shell variables | Two-phase script still passes; full suite still OK (79) |
| T6 state rebuild | `13093f5`, `06262eb` | Ledger to 25 defects, checkpoint re-measured, stale `0.01f` docs corrected | `scripts/resume_from_checkpoint.sh` → "OK: HEAD matches checkpoint exactly." |

### 12.2 F05-A and F05-B are reported separately, because they are different defects

This is the distinction the previous round recorded as a gap and this round closed.

| | F05-A | F05-B |
|---|---|---|
| Mechanism | **Interrupted copy** — A's copy is cut short or refused under contention | **Pixel substitution** — A receives B's pixels |
| Was it tested before V9? | Yes (`NativeSessionOwnershipInstrumentedTest`) | **No.** The ledger said so verbatim: "the pixel-substitution path has no direct test" |
| V9 test | `NativeSessionOwnershipInstrumentedTest` (unchanged, still passes) | `NativePixelSubstitutionInstrumentedTest`, 6 tests |
| RED proof | A returns `null` under contention | `A received B's pixels (hash=-8347619539296583707)` |
| State | `FIXED_AND_VERIFIED` | `FIXED_AND_VERIFIED` |

**Why the oracle is shaped the way it is.** The render pipeline is deliberately
stochastic: `film_render.overscan.camera_seed` / `frame_seed` inject seeded
grain, so two renders of the *same* session are never bit-identical. A naive
"hash must match" test would fail for a correct implementation. The oracle
therefore compares each session against **its own first render** and asserts
that under contention A's result is *either refused or equal to hashA, never
hashB*. `distinctInputs_produceDistinctFingerprints` proves the oracle can tell
the two inputs apart at all — without that, the main assertion would be vacuous.

**What is still not covered:** sustained heavy interleaving beyond 8 rounds, and
behaviour on the real-device Vulkan backend (`DEVICE_PENDING`).

### 12.3 Crop acceptance — geometry and pixels are both checked now

The previous round asserted the `CropRect`, which is the *input* to
`Bitmap.createBitmap`. That passes even if the arguments are swapped. V9 adds a
pixel-level oracle: every source pixel encodes its own coordinates as
`0xFF000000 | ((x & 0xFFF) << 12) | (y & 0xFFF)`, and after cropping the output's
four corners and centre must equal the source pixel at that position, with the
decoded X/Y matching. Any offset, flip or scale breaks the coordinates.

Covered: 4001×4000, 4030×4000, 4041×4000, 4000×4001, 4000×4030 at 1:1;
`FRAME_35MM` 1:1.5; `HALF_FRAME` 1:1.414; 4:3, 3:2, 16:9, 1:1 at 4000×3000;
portrait 3:2 and 16:9; `STOCK` returns the same instance.

Still `DEVICE_PENDING`: real-camera viewfinder guide versus exported frame.

### 12.4 ART OOM — explicitly still unverified

**SPK-P0-001 remains `IMPLEMENTED_UNVERIFIED`.** The original failure was an ART
OOM on a real device. Nothing this round changes that, and this report will not
claim otherwise.

What was measured is the emulator's ART heap:
`device=sdk_gphone64_x86_64 sdk=34 memoryClass=192MB largeMemoryClass=576MB
isLowRam=false maxHeap=192MB ceiling=128MB`. Six tests assert that every
resolution (12MP / 24MP / 50MP) gets a sample whose decoded size fits the budget,
that the sample can actually be allocated, that five consecutive allocations do
not leak, and that OOM tightening requires **two consecutive** OOMs with a
success in between breaking the chain.

The evidence rule is one-way and is written into the protocol document:
**emulator green is insufficient; emulator red is sufficient.** Promotion
requires the 3×4 matrix on an X200 Pro or MIAD01.

### 12.5 Process death — the failure mode that would have hung instead of failed

`withPublishLock` uses `channel.lock()`, which blocks forever. If the OS had not
released the lock after the writer died, a naive test would **hang**, which is
the worst possible failure mode for an unattended run. The test therefore first
probes with `tryLock()` and only then walks the real path.

Phase 1's `Process crashed.` is the evidence, not a failure. The orchestration
script exits non-zero if that line is absent, because a run that did not crash
proves nothing.

Still not covered: a process killed between rename and sidecar write, a process
killed during `fsync`, and multiple processes holding locks on different targets.

### 12.6 Measured at `13093f5` (the last commit that changed product code)

| Gate | Result | Log |
|---|---|---|
| JVM | **736 / 736 PASS**, 75 classes, 0 failures, 0 errors, 0 skipped | `/d/666/.spektrashot/logs/R97-V9-T6-gate.log` |
| Lint | PASS | same |
| Native build | PASS | same |
| assembleDebug | PASS | same |
| Android instrumentation | **OK (79 tests)** on emulator-5554 API 34 | `R97-V9-T4-instrument-full.log` |
| Process-death acceptance | phase 1 crash as designed → phase 2 **OK (6 tests)** | `R97-V9-T3-phase1.log`, `-phase2.log` |
| APK SHA-256 | `e0f416dbc510fa74fd595223433ea895a89ac0ecaceb9b967715993b50d8db66` | — |
| APK size | 90,294,905 bytes | — |
| Signing | debug, cert SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` | — |
| Status | `INTERNAL_TEST_ONLY` | — |

The previous checkpoint recorded 736/736 and 47 instrumentation tests. The JVM
number happens to be unchanged because the V9 slices added only instrumentation
tests and documentation; it was still **re-executed**, not carried forward.

**The APK is not byte-reproducible.** The same sources rebuilt at a different
time produced a different hash of the same size. The hash identifies a build,
not a source tree — do not use it to prove "same code".

### 12.7 Things I got wrong this round

1. **A 1:1.5 target crops the width, not the height.** I asserted the opposite
   in the crop test and it failed. 1:1.5 is portrait (1 wide × 1.5 tall), so a
   square source loses width. The product was right; the assertion was mine to
   fix.
2. **A single OOM must not tighten.** I asserted it should, and it failed —
   `OOM_TIGHTEN_THRESHOLD = 2` was declared but unused until R97-M01 made it
   real. My assertion encoded the old behaviour.
3. **The OOM RED proof reddened on a different assertion than I expected** —
   the long-edge cap rather than the byte budget. Both guard the same defect
   from different sides, and the commit message says so rather than implying the
   test failed where it was designed to.

### 12.8 Review status — unchanged and not mine to change

`CODE_APPROVED=NO / MERGE_HOLD` still stands. The review this round was a
**local self-review** of the V9 diff against `.opencodereview/rule.json` using
`ocr delegate` (the repo is private and no external LLM provider is configured
or approved, so `ocr review` was not used). It found two low-severity real
issues, both fixed in `2f0042c`. **This is not independent approval.**

### 12.9 V9 delivery block

| Field | Value |
|---|---|
| **HEAD** | `06262eb76e3ce6d37971202ef8712d7356883838` (local == remote, verified with `git ls-remote`) |
| **COMPLETED** | V9 T1 F05-B + double close (`3a3fc76`), T2 crop pixels (`e583014`), T3 process death (`d4f72dc`), T4 ART OOM protocol (`66c8aca`), T5 review fixes (`2f0042c`), T6 state + doc rebuild (`13093f5`, `06262eb`) |
| **JVM** | 736 / 736 PASS, 75 classes, 0 failures, 0 errors, 0 skipped — measured at `13093f5` |
| **ANDROID_TEST** | OK (79 tests) on emulator-5554, API 34, `sdk_gphone64_x86_64`; plus process-death acceptance OK (6) as a separate two-phase run |
| **NATIVE** | PASS; native backend genuinely runs on the emulator (`SpectralEngine.initialize()` returned `true`, `spectralSessionReadyStatus=PASS`). F05-A and F05-B both verified against real JNI sessions. |
| **APK_SHA256** | `e0f416dbc510fa74fd595223433ea895a89ac0ecaceb9b967715993b50d8db66`, 90,294,905 bytes, debug cert, INTERNAL_TEST_ONLY. Not byte-reproducible — the hash identifies a build, not a source tree. |
| **OCR** | Local Delegation Mode self-review of the V9 diff against `.opencodereview/rule.json`. Two low-severity findings fixed (`2f0042c`). **Not independent approval.** |
| **PR_VERDICT** | `CODE_APPROVED=NO / MERGE_HOLD` — unchanged. PR #31 OPEN, draft, MERGEABLE, `reviewDecision=""` |
| **DEVICE** | `DEVICE_PENDING` — no X200 Pro / MIAD01 attached. SPK-P0-001 stays `IMPLEMENTED_UNVERIFIED`; Vulkan perf `UNMEASURED`. |
| **CI** | `EXTERNAL / BLOCKED_BILLING` — the job is refused before it starts, so no test has ever run on GitHub. The missing `workflow` OAuth scope is a separate limitation that only blocks editing `ci.yml`. |
| **D666** | 11 worktrees untouched at original paths; dirty preserved (canonical 12, dsh-harness 2, h2-dsh 1, oom 1); backups 10/10 SHA-256 re-verified this round, 0 mismatches; index refreshed at `/d/666/SektraShot/INDEX.md`; relocation `PENDING_RELOCATION` |
| **NEXT_ACTION** | Independent review of PR #31 at `06262eb`. If the owner approves, merging is the owner's act — not mine. Nothing else is locally actionable: the remaining ledger entries are `DEVICE_PENDING`, `IMPLEMENTED_UNVERIFIED`-awaiting-device, `NOT_STARTED`-by-design, or `EXTERNAL`. |

### 12.10 What this round did not do

- Did not merge, force push, self-approve or release.
- Did not delete, move or clean any worktree or user photograph.
- Did not alter billing, permissions, `main`, or production signing.
- Did not claim a Vulkan performance number — none was measured.
- Did not claim CI green — CI has never run.
- Did not promote SPK-P0-001 to verified, even though the emulator tests are
  green, because the original failure was on a device.

---

## 13. V10 round — Native Closure & Integration Acceptance (2026-11-15)

Reviewed HEAD at the start of this round was `a792ee8588b322b0ff608a8b46bbfa60b94156b4`
(independent verdict `MERGE_HOLD`). Two commits landed on top of it:
`3e4548e` (the slice) and `bf1c3fb` (state only). Remote HEAD == local HEAD == `bf1c3fb`.

### 13.1 What each slice changed, and what proves it

| Slice | What changed | Proof |
|---|---|---|
| V10-P0-01 engine double close | `EngineInfo` registry (`openSessions` / `closing` / `destroyed`) under `g_engine_mutex`; only the caller that flips `closing` false→true may destroy; with sessions open the destroy is deferred to `engineReleaseSession()`. Java gains `AtomicBoolean closed` + `requireOpen()`. | RED: `Abort message: 'FORTIFY: pthread_mutex_lock called on a destroyed mutex (0x6ffe227d74a0)'`, `Fatal signal 6 (SIGABRT)`, `Process crashed.` after 1 of 9 tests started. GREEN: OK (9). |
| V10-P0-02 seven unguarded JNI methods | `SessionBusyGuard` now on `nativeProgressJson`, `nativeSetParams`, `nativeSetParamsWithInvalidation`, `nativeGetParams`, `nativeRenderToBuffer`, `nativeOverscanGeometry`, `nativeSolve` — 14 guard sites total. `SessionInfo` gained `engineHandle`. | RED: `AssertionError: progressJson() on a closed session must fail closed, not read a freed spk_session`, then `Process crashed.` GREEN: OK (11). |
| V10-P1-01 buffer bounds | `nativeRenderToBuffer` validated capacity against the **caller's** dimensions while memcpy used the **engine's** `result.width/height`. Bound now recomputed from the result; checked multiplication; `spk_result_free` on every path. | No RED possible — see 13.3. |

### 13.2 The defect that mattered, stated plainly

`if (handle != 0)` was being used as a liveness test. It is not one. A `jlong`
holding a freed `spk_engine*` or `spk_session*` is still non-zero, so every
"already closed?" check of that shape answers *alive* about memory that the
allocator has already reclaimed. Both P0 defects are the same mistake in two
places: the engine handle in `SpektraLabEngine.close()`, and the session handle
in the seven JNI methods that R97-03 missed. The fix in both cases is the same —
a registry that knows what is alive, consulted under a lock, instead of
interpreting a pointer value.

`renderEnd()` is a deliberate exception: it is a quiet no-op when closed rather
than a throw, because `SpectralSession.copyCurrentResultToBitmap` calls it from a
`finally` block and an exception there would replace the real failure with a
"session closed" message. That is documented in the method's KDoc so the next
reader does not "fix" it.

### 13.3 V10-P1-01 is `FIXED_BUT_DEAD_API`, and the ledger says so

`nativeRenderToBuffer` has **no caller**. It is declared `private static native`
at `SpektraLabEngine.java:360`, and `grep -rn "RenderToBuffer"` across the whole
worktree (excluding `build/`, `.cxx/`, `.git/`) returns only that declaration,
the JNI definition, and two APK binaries. `git log -S"renderToBuffer" --all`
returns nothing.

So the hardening is real but unexercised, and no test can be written that fails
before it and passes after. Recording it as `FIXED_AND_VERIFIED` would be a lie
of exactly the kind this project has been trying to stop telling. It is recorded
as `FIXED_BUT_DEAD_API` with removal as the follow-up; deleting a JNI entry
point is a wider change than this slice's mandate, so it was not done here.

### 13.4 Verification at `3e4548e`

| Gate | Result | Evidence |
|---|---|---|
| JVM | **736 / 736**, 0 failures, 0 errors, 0 skipped, 75 classes | `app/build/test-results/testDebugUnitTest/*.xml`, counted with a script — not from memory |
| Lint | PASS | `/d/666/.spektrashot/logs/R97-V10-gate.log` |
| Native | PASS (`libspektrafilm_engine.so`, 4 arm64-v8a `.so` in the APK) | same log |
| assembleDebug | PASS — full gate BUILD SUCCESSFUL 8m 16s, exit 0 | same log |
| Android instrumentation | **OK (99 tests)** on emulator-5554 API 34 | `/d/666/.spektrashot/logs/R97-V10-instrument-full.log` |

The V9 suites all still pass unchanged: F05-A interruption, F05-B pixel
substitution, double close, crop pixel acceptance, memory pressure. The
process-death classes are opt-in and are exercised by
`scripts/process-death-acceptance.sh`, not by the plain suite.

### 13.5 APK identity

| Field | Value |
|---|---|
| Source SHA | `3e4548ec96c062a7427871c5ef90a98f75d9509d` |
| SHA-256 | `9afea5a32a5932ec37ee77c4a05764cb9f8d9e7b91163ee161c464c52e256dff` |
| Size | 89,740,345 bytes |
| Package | `com.spektrashoot.app.debug` |
| Version | `R9.4.0-alpha` / versionCode 14 |
| Signing | debug cert, SHA-256 `9adcbaa9ff06e0cdccaab556278a1ddef4461a2c1dc9f453375581986129a487` |
| Status | **INTERNAL_TEST_ONLY** |

The size fell from 90,294,905 to 89,740,345 because native code changed. The APK
is not byte-reproducible; the hash identifies a build, not a source tree.

### 13.6 Review

`ocr` v1.13.9 has no LLM provider configured and this repository is private, so
review ran in Delegation Mode (`ocr delegate`) — no code left the machine.
`ocr delegate preview --from a792ee85 --to 3e4548ec` reported 4 reviewable files,
992 insertions, 47 deletions. The resolved rule groups were "project /
`**/cpp/**/*.cpp`" (Typos, Dead Code, Smart Pointer Usage, RAII) and "system /
`**/*.java`" (Typos, Dead Code, Logic Error Detection, Severe Performance).
Hand-review against those rules found **no Critical or High** findings and one
Low: the dead `nativeRenderToBuffer`, recorded above.

**Self-review is not independent approval.** `PR_VERDICT` remains
`CODE_APPROVED=NO / MERGE_HOLD`.

### 13.7 Delivery block

| Field | Value |
|---|---|
| **HEAD** | `bf1c3fb4e946b4587ba659b53150460839002865` (local == remote, verified) |
| **NEW_COMMITS** | `3e4548e` (slice, 4 files, +992/−47), `bf1c3fb` (state) |
| **JVM** | 736/736, 0 failures, 0 errors, 0 skipped, 75 classes |
| **JNI** | Native PASS; 14 `SessionBusyGuard` sites; engine + session registries; `libspektrafilm_engine.so` 4 arm64-v8a libs |
| **ANDROID_TEST** | OK (99 tests) on emulator-5554 API 34; process-death 2-phase script passes separately |
| **APK_SHA256** | `9afea5a32a5932ec37ee77c4a05764cb9f8d9e7b91163ee161c464c52e256dff`, 89,740,345 bytes, debug cert, INTERNAL_TEST_ONLY |
| **OCR** | Delegation Mode, 4 files / +992/−47, 0 Critical, 0 High, 1 Low (dead API) |
| **D666** | 11 worktrees untouched at original paths (canonical dirty 12, dsh-harness 2, h2-dsh 1, oom 1, rest 0); 10/10 backups re-verified, 0 mismatches; `PENDING_RELOCATION` |
| **OPEN_RISKS** | See 13.8 |
| **PR_VERDICT** | `CODE_APPROVED=NO / MERGE_HOLD` — PR #31 OPEN, draft, MERGEABLE, `reviewDecision=""` |
| **NEXT_ACTION** | Independent review of PR #31 at `bf1c3fb`. Merging is the owner's act, not mine. Nothing else is locally actionable. |

### 13.8 Open risks, stated rather than buried

1. **The CLOSING window is guarded but not directly tested.** `duringClose_operationsAreRejected`
   closes the session and *then* checks the methods; it does not catch a call
   landing inside the window between `beginClosing()` and `markClosed()`. The
   guard is exercised by the after-close tests. This is a coverage gap, not a
   known defect.
2. **Vulkan teardown is unproven on real hardware.** The engine no longer
   double-frees, but whether the Vulkan device is fully released is untested —
   no device attached.
3. **`nativeRenderToBuffer` is dead code carrying a security-shaped fix.**
   Either it gets a caller and a test, or it gets deleted.
4. **SPK-P0-001 (ART OOM) is still `IMPLEMENTED_UNVERIFIED`.** The emulator
   tests are green and that does not promote it; the original failure was on a
   real device.
5. **CI has never run.** Every `build` check run completes in ~2 s with zero
   steps and carries the annotation *"The job was not started because recent
   account payments have failed or your spending limit needs to be increased."*
   That is billing, not code. The token's missing `workflow` scope is a separate
   limitation that only blocks editing `ci.yml`.

### 13.9 What this round did not do

- Did not merge, force push, self-approve or release.
- Did not delete, move or clean any worktree or user photograph.
- Did not alter billing, permissions, `main`, or production signing.
- Did not claim CI green — CI has never run.
- Did not claim a Vulkan performance number — none was measured.
- Did not promote SPK-P0-001 or SPK-V10-P1-01 to verified.


---

## 14. V11 — Native Closure, Second Pass (2026-11-15)

Work order: *DSH Autonomous Engineering V11–V12*. Reviewed HEAD for this round
was `eb90d520eaceff41a4c0ef71b2881f71c8dada46`; the tree below is three commits
later and that is expected — see 14.5.

### 14.1 Slices delivered

| Slice | Defect | State |
|---|---|---|
| V11-P0-01 | Engine query use-after-free (check-then-deref) | FIXED_AND_VERIFIED |
| V11-P1-02 | Failed session open leaked the engine forever | FIXED_AND_VERIFIED |
| V11-P1-03 | Checkpoint/resume compared four SHAs to one value | FIXED_AND_VERIFIED |
| Review | Dead predicate left behind by the fix | FIXED_AND_VERIFIED |

### 14.2 V11-P0-01 — the check and the use were two steps

`engineIsUsable()` took the engine mutex, answered for one instant, released
the lock, and the caller then dereferenced the pointer. Four query methods had
that shape: `nativeMaxPlaneBytes`, `nativeDeviceProfile`, `nativeMemoryReport`,
`nativeCapabilities`. A concurrent `close()` could complete the destroy inside
that gap.

A boolean answer cannot survive the lock it was produced under. `EngineUseGuard`
makes the two steps one: `acquire()` registers the caller in
`EngineInfo::activeQueries` under the mutex and refuses if the engine is absent,
closing or destroyed. Destroy now consults `activeQueries` exactly as it
consults `openSessions`, so a query in flight defers the release the same way a
live session does. `spk_engine_destroy` still runs outside the mutex.

**RED evidence** (`/d/666/.spektrashot/logs/R97-V11-P0-01-red.log`): with the
lease kept and only the deferral condition reverted to `openSessions > 0`, the
process aborted with

```
Abort message: 'FORTIFY: pthread_mutex_lock called on a destroyed mutex (0x6ffda286f4d4)'
Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 9632 (Thread-4)
```

a query thread reading a freed engine. **My first RED attempt proved nothing**:
I removed the leases outright, so the tests failed with "查詢必須進入 native" —
they failed because their own observation hook was gone, not because of the
defect. The lesson is in the commit: revert the defect-causing line, keep the
observation.

### 14.3 V11-P1-02 — undoing a reservation is releasing the engine

`engineUnreserveSession()` decremented `openSessions` but never re-evaluated the
deferred destroy; only `engineReleaseSession()` did. The stranding sequence:

1. A: `openSession()` → reserve → `openSessions = 1`
2. B: `close()` → `closing = true`, count non-zero → **DEFERRED**
3. A: `spk_open` fails → unreserve → `openSessions = 0`
4. nobody re-runs the deferred destroy

The engine keeps its Vulkan device. Nothing fails at step 4; the symptom appears
hundreds of failed opens later as device exhaustion in an unrelated screen.

**RED evidence** (`R97-V11-P1-02-red.log`) with only the release check reverted:

```
{"registered":true,"closing":true,"destroyed":false,
 "usable":false,"openSessions":0,"activeQueries":0}
```

Zero sessions, closing set, and nothing will ever destroy it.

Reproducing this deterministically needed a second test hook,
`nativeSetOpenDelayMs`, which widens the reserve-to-`spk_open` window. Without
it the defect is only reachable by winning a scheduler race — which produces a
test that never goes red and therefore proves nothing. Both hooks default to 0
in shipped code.

### 14.4 V11-P1-03 — four SHAs that are supposed to differ

The resume script compared one recorded SHA to `HEAD` and warned on every
normal resume. It was conflating four roles:

| Role | Why it legitimately differs |
|---|---|
| Current head | where the worktree is now |
| Checkpoint gates | the SHA the gates were measured at |
| APK source | the SHA the APK was built from |
| Review head | the SHA the reviewer was asked to look at |

A checkpoint also cannot record its own commit, so exact equality is
unsatisfiable by construction. The script now prints all four and judges each by
its **relationship** to HEAD — commits ahead, and how many of those touched
non-state paths. State/doc-only commits do not invalidate a gate or an APK;
source commits do. A SHA that is not an ancestor still exits 3, verified by
forcing `reviewHead` to `0000000…` (`NEG_EXIT=3`) and restoring it (`exit 0`).

Also fixed: the objective printer raised `KeyError` on any entry lacking a
`next` key, which killed the whole report instead of printing the objectives.

### 14.5 Review finding — a dead predicate that was also a trap

Removing the four `engineIsUsable()` call sites left the function defined and
never called. That is dead code by the project rule, and by intent a trap: it is
a predicate that cannot survive the lock it was produced under, so keeping it
"for safety" invites the same use-after-free back. Deleted, with a comment
recording why it is gone rather than merely absent.

### 14.6 Measured gates at `89f60fa`

| Gate | Result |
|---|---|
| JVM | **736 / 736** (75 classes, 0 failures, 0 errors, 0 skipped) |
| Lint | PASS |
| Native (`externalNativeBuildDebug`) | PASS |
| assembleDebug | PASS |
| Full gate | BUILD SUCCESSFUL 34 s, exit 0 |
| Android instrumentation | **OK (109 tests)** on emulator-5554, API 34, `sdk_gphone64_x86_64` |

JVM counts were read from `app/build/test-results/testDebugUnitTest/*.xml`, not
recalled. 109 instrumentation tests = 99 from V10 + 6
`EngineQueryCloseRaceInstrumentedTest` + 4 `FailedSessionOpenInstrumentedTest`,
re-run on the final APK. `scripts/process-death-acceptance.sh` is deliberately
**not** folded into that number: its phase 1 is expected to report a process
crash.

### 14.7 APK

- Source SHA: `89f60fa4fbbac9ff92df8a2a71714bd5e683c725`
- SHA-256: `fadd58a799daa46d07c9ef5c0730c171d1c08d1b19e4c7fe8466902c09db3186`
- Size: 89,752,161 bytes
- Package `com.spektrashoot.app.debug`, R9.4.0-alpha, versionCode 14
- Signer: `C=US, O=Android, CN=Android Debug`, cert SHA-256 `9adcbaa9…a487`
- Status: **INTERNAL_TEST_ONLY**

The APK is not byte-reproducible across rebuilds of the same source; the hash
identifies a build, not a tree.

### 14.8 Ledger

31 defects: FIXED_AND_VERIFIED 26, IMPLEMENTED_UNVERIFIED 1 (SPK-P0-001 ART
OOM), DEVICE_PENDING 1 (SPK-P1-008 Vulkan), NOT_STARTED 1 (SPK-P2-010 Rust FFI),
ROOT_CAUSE_CONFIRMED_EXTERNAL 1 (SPK-BLOCK-011 CI billing), FIXED_BUT_DEAD_API 1
(SPK-V10-P1-01). Counts are machine-checked with `collections.Counter` and
asserted equal to a fresh recount, because hand-written summary counts have been
wrong before.

### 14.9 What this round did not do

- Did not merge, force push, self-approve or release.
- Did not add C3/C4 to this PR — R9.7 is frozen at `89f60fa`. V12-C3 needs a
  separate worktree, branch and stacked PR declaring its dependency on #31.
- Did not promote SPK-P0-001 or SPK-V10-P1-01.
- Did not claim CI green — CI has never run (billing, not code).
- Did not claim a Vulkan performance number — none was measured.

### 14.10 External gates (recorded, not retried)

| Gate | State |
|---|---|
| CI | `BLOCKED_BILLING` |
| `workflow` OAuth scope | `PERMISSION_PENDING` |
| Device acceptance (X200 Pro / MIAD01) | `DEVICE_PENDING` |
| Vulkan performance | `PERF_UNMEASURED` |
| PR #31 merge | `MERGE_HOLD` / `NOT_AUTHORIZED` |

---

## 15. R97-V11-P1-04 — the test hooks had the wrong scope

This slice was not planned. It was found by the build failing while the APK
install printed `Success`.

### 15.1 What happened

The `@After` cleanup added in the previous slice called
`SpektraLabEngine.setQueryDelayMsForTesting(0L)` as a static method. The hooks
were instance methods, so the Kotlin did not compile:

```
e: EngineQueryCloseRaceInstrumentedTest.kt:71:30 Unresolved reference 'setQueryDelayMsForTesting'
e: EngineQueryCloseRaceInstrumentedTest.kt:76:30 Unresolved reference 'setOpenDelayMsForTesting'
e: FailedSessionOpenInstrumentedTest.kt:61:30 Unresolved reference 'setQueryDelayMsForTesting'
e: FailedSessionOpenInstrumentedTest.kt:66:30 Unresolved reference 'setOpenDelayMsForTesting'
```

The dangerous part is what the shell printed next: `Success` for both
`adb install` calls, followed by `OK (109 tests)`. Those numbers were real —
they described the **previous** APK, which was still on disk because the build
had failed before it could be replaced. A green instrumentation run against a
stale artifact proves nothing about the tree under test.

### 15.2 Which side was wrong

The call sites, not the tests' intent. The delay they write is one
`std::atomic<jlong>` in the JNI layer:

```cpp
static std::atomic<jlong> g_query_delay_ms{0};
static std::atomic<jlong> g_open_delay_ms{0};
```

It is process-global. An instance method promises a per-engine scope the code
does not have, and two engines in one process would share one delay no matter
which instance set it. Making the methods `static` is the honest signature;
keeping them as instance methods and calling them on a throwaway engine would
have compiled and lied.

### 15.3 The fix

- `setQueryDelayMsForTesting` and `setOpenDelayMsForTesting` are `public static`.
- Both test classes gained an `@After` that zeroes both delays inside
  `try/catch`. An early failure must not leave a delay behind that slows down
  every later test in the same process — the failure would then be attributed
  to the wrong test.

### 15.4 Re-measured after the change

| Gate | Result |
|---|---|
| `./gradlew :app:testDebugUnitTest :app:lintDebug :app:externalNativeBuildDebug :app:assembleDebug --no-daemon` | `GRADLE_EXIT=0`, BUILD SUCCESSFUL 1m 28s |
| JVM (from `test-results/testDebugUnitTest/*.xml`) | 75 classes, **736 tests, 0 failures, 0 errors, 0 skipped** |
| Lint | PASS |
| Native | PASS |
| Android Instrumentation (emulator-5554, API 34) | **OK (109 tests)** |
| APK SHA-256 | `f0a63b9cff2b5a782f9e3f7bf87acf1d6be264c72b75ead48ec2f0a758cd9a35` |
| APK size | 89,752,161 bytes |
| Signing | `C=US, O=Android, CN=Android Debug`, cert SHA-256 `9adcbaa9…a487` |
| Status | `INTERNAL_TEST_ONLY` |

Logs: `/d/666/.spektrashot/logs/R97-V11-gate3.log`,
`/d/666/.spektrashot/logs/R97-V11-instrument-final3.log`.

### 15.5 Lesson worth keeping

`adb install` succeeds against whatever APK is on disk. The Gradle exit code
is the only thing that says whether that APK is the one you just changed. Every
step that reports "installed" and then "all tests pass" has to be read together
with the build result, or it is a measurement of the past.
