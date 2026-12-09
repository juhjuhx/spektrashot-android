# SpektraShot V21 — Engineering Report

Generated: 2026-11-26 · Candidate SHA `3d696fc72293cd60c76a65eb6caf620c7f695eb8` · build-certified SHA `09ddd1fbfacc678694619ae25be0b2bb09ddf7d4` · versionName `R9.8.0-rc` · versionCode `14`

This report follows the owner's 13-section schema. Several tables below still
record the **historical** V21 review state (commit `e54d7ed`, 1124 JVM tests,
an emulator run); those are kept as history. The **current** status is the
authoritative `## 2e. R9.9-A Camera Feature State Ownership` block added in
section 2, which supersedes 2d, which in turn superseded 2a/2b/2c. No number in
that block is claimed without an executed command recorded in the R9.9-A gate
receipt shipped at `release/GATE_RECEIPT_OF_RECORD.json` and the raw logs under
`evidence/`.

**Path convention.** Paths written `evidence/...`, `release/...` and `app/...` in
this file are relative to the root of the delivered package, not to this file's
own directory: this report ships as `A_product/engineering/V21_ENGINEERING_REPORT.md`,
so from here those are `../evidence/...`, `../release/...`, `../app/...`.

---

## 1. Product Identity

| Field | Value | Source |
|---|---|---|
| Product name | SpektraShot | `version.properties:2` |
| applicationId (production) | `com.spektrashoot.app` | `app/build.gradle.kts` |
| applicationId (debug) | `com.spektrashoot.app.debug` | `app/build.gradle.kts` |
| applicationId (internal QA) | `com.spektrashoot.app.internalqa` | `app/build.gradle.kts` |
| versionName | `R9.8.0-rc` | `version.properties:7` |
| versionCode | `14` (monotonic) | `version.properties:8` |
| Channel | `COMMERCIAL_RC` | `version.properties:9` |
| minSdk / targetSdk / compileSdk | 30 / 36 / 36 | `app/build.gradle.kts` |
| ABIs | arm64-v8a only (`abiFilters`, at `app/build.gradle.kts:144-145`) | `app/build.gradle.kts` |
| NDK | 29.0.14206865 | `app/build.gradle.kts` |

Signing identities are kept distinct so an internal build can never be mistaken
for a customer release:

| Variant | applicationId | Signer | State |
|---|---|---|---|
| debug | `…app.debug` | Android Debug | `INTERNAL_TEST_ONLY` |
| internalQa | `…app.internalqa` | Android Debug | `INTERNAL_TEST_ONLY` |
| release | `…app` | none present | `UNSIGNED_SIGNING_READY` / `SIGNING_PENDING` |

## 2. Delivery Status (historical, pre-R9.9 — superseded by 2e)

| Item | Status |
|---|---|
| **Read 2e for the current values.** This table is the R9.8 build and its digests are not the artifacts in this package. | |
| Source branch | `feat/r9-8-c4-engineering` |
| Product source SHA | `e54d7ed0f12b406eeee0b2b513af9917e5b5d342` |
| Gate receipt | `.agent-state/artifacts/ci-local/RECEIPT_OF_RECORD.json`, exit 0 |
| JVM tests | 1124 / 1124 executed (110 classes, 0 failures, 0 errors, 0 skipped) |
| Instrumentation | 135 tests / 134 pass / 0 fail / 1 skip (emulator-5554, API 34) |
| Process-death acceptance | PASS — phase 1 killed a lock-holding writer, phase 2 verified the OS reclaimed it (`OK (6 tests)`) |
| Android Lint | PASS |
| Native | PASS — `libspektrafilm_engine.so`, 20,700,752 B, 4/4 symbols |
| Debug APK | signed, 86,717,684 B |
| Internal QA APK | signed, 66,400,277 B, sha256 `da3bafe88e35…` |
| Release candidate APK | **unsigned**, 66,387,981 B, sha256 `3f2e0dd4c7bc…` |
| Delivery package | `SpektraShot-V21-REVIEW_READY.zip`, 48 entries, sha256 `fa236fd544b2…`, SHA256SUMS **38/38 OK** (reproducible: `scripts/build_delivery.py --check`) |
| Merge to `main` | **BLOCKED_EXTERNAL** — needs real independent review |
| Production signing | **SIGNING_PENDING** — no keystore |
| Physical device | **DEVICE_PENDING** — no X200 Pro / MIAD01 |
| GitHub Actions | **BLOCKED_BILLING** — never ran |

## 2a. V21-FC Closure Update (historical, 2026-11-26 — superseded by 2d)

The table above is the historical V21 review snapshot. The FC closure re-ran the
gate on the FC-04 code and rebound all evidence to the certified APKs. Identity
distinction, per the owner's rule:

| SHA kind | Value |
|---|---|
| `main` SHA (unchanged) | `8e019467145844dc226699c2748bb3a4ead34100` |
| Review target SHA (immutable, build-certified) | `959bc870d0a04e455ebae75c0ad1cb0d47e5e582` |
| Candidate branch | `feat/r9-8-c4-engineering` (tip advances with evidence-only commits; not self-referenced) |
| Build-certified SHA (`receipt.sourceSha`) | `959bc870d0a04e455ebae75c0ad1cb0d47e5e582` |
| Archive SHA | per package `release/SHA256SUMS`, key `source/corresponding-source.tar.gz` (not pinned in prose) |
| Independent review SHA | none — no `CODE_APPROVED` exists |

Verified this closure (all commands and full outputs in the review request):

| Check | Result (executed) |
|---|---|
| Delivery regression | 9/9 PASS (was 1P/7F) — every mutation now rejects |
| `ci-local-negative-test.sh` | 12/12 negative cases rejected; 0 fail-open |
| Gradle test+lint+assemble (JDK17) | BUILD SUCCESSFUL; 1132 tests / 0 failures, lint clean |
| Full `ci-local.sh` | ALL GATES PASSED; debug PASS signed correct identity+ABI; release PASS_UNSIGNED (SIGNING_PENDING) |
| FC-06 licensing tests | ProfileManifestIntegrityTest 5/5, AssetProvenanceTest 5/5 |
| Delivery package build + `--check` | `DELIVERY CHECK OK`, 40 entries, SHA256SUMS 0 FAILED |
| R9.9-C lifecycle instrumentation | 30-cycle test 1/1 PASS; found+fixed shutdown non-idempotence |
| Source archive verification | every tar member vs git blob OID/type/exec-bit/symlink; extra/missing/dup/unsafe rejected |

### R9.9 product slice (post-FC, same branch)

| Item | Status | Evidence |
|---|---|---|
| R9.9-A CameraScreen | `CODE_DONE` + gate green | CameraScreen + 4 camera-only helpers extracted from MainActivity (2252→1306 lines); behavior-preserving. Responsive matrix 320/360/393/411/600/840dp × fontScale × orientation added as 7 JVM decision-truth tests (`099c8db`); full suite 1139/0. CameraRoute/Feature state/events remain follow-up (Activity-coupled launchers). Real screenshot/UI golden tests need instrumentation device — `DEVICE_PENDING`. |
| R9.9-B Darkroom latest-wins | `CODE_DONE` + gate green | DarkroomPreviewTracker generation+sourceKey gate; stale callback dropped; RED→GREEN. |
| R9.9-C lifecycle/memory | instrumented PASS (emulator x86_64) | shutdown() on final clear + idempotence fix; 30-cycle instrumentation 1/1 PASS; thread/heap logged. PSS/Native alloc/CPU need Perfetto on real device — `DEVICE_PENDING`/`PERF_PENDING`. No perf % claimed. |
| R9.9-D physical device | `DEVICE_PENDING` | No X200 Pro / MIAD01; ARM64 ABI production preserved. |
| R10 C ABI/Rust | `ADR-007` Accepted (WATCH_LISTED) | `0980ab8`: no full rewrite, C ABI (33 `spk_*` entry points) unchanged; re-open only with measured Perfetto hotspot + single-module candidate. Native Engine stays C++20/Vulkan. |

Legacy PR closure (2026-11-26, evidence preserved, no code deleted):
- PR #12 closed as outdated draft — branch head `8ebeb946c2712ba785862b576a01bdf16ab294ef` + CI run 41981138513 kept; 7 unported production files tracked in new issue #35 (post-print tone, durable export, contact-sheet frame policy, diagnostics, capture aspect ratio). NOT declared superseded.
- PR #26 closed as outdated draft — branch head `794968610af242a162af404353219052c6d24709` kept; harness tools/tests/docs preserved, maintenance continues in issue #27 (H1–H4 gates). NOT declared TEST_PASS.
- Candidate branch tip at `0980ab8` (evidence-only commits since build-certified `959bc87`); remote branch matches, clean tree, `origin/main` is ancestor. Verified HANDOFF ZIP at anchor `2205acb` passes `build_delivery.py --check` again (DELIVERY CHECK OK, 40 entries, SHA256 `6589690381cb0c2eecccda63cff5b64d5665b9937f6684bd3992b805e83ced89`).

FC-01/02/03/05 fixed by `2ad4c7e`; FC-04 by `09ddd1f`; FC-05 docs by
`1024503`; FC-06 by `064d5c2` + `5c97e2b` (48 SPIR-V `.spv` binaries have no
GLSL sources in repo/history — provenance honestly marked `SOURCE_PENDING`);
FC-08 prepared in `46ab3ea` (ready-to-apply patch, **not applied**: no
`workflow` OAuth scope, Actions billing blocked). FC-07 remains an **owner
blocker**: the historical token must be revoked; no history rewrite, no token
output. Tracked files are clean of token patterns.

**Merge is blocked by two independent conditions**: no genuine `CODE_APPROVED`
and no token-revocation evidence. A REVIEW_READY package was produced; the agent
does not self-approve. PR #34 base is `feat/r9-8-manual-camera`, NOT `main` —
do not merge that PR.


## 2b. R02 Closure Update (historical, 2026-11-27 — superseded by 2d)

Formal work order: `03_DSH/ONE_SHOT.md` from `SpektraShot_PMO_R02_20261126.zip`
(SHA256SUMS verified 8/8). ChatGPT's new static review (SHA `7760447`, no Android
runtime) produced findings RG-FC04-A/B, RG-FC05, RG-FC08, RG-R99-01/02/03.

| SHA kind | Value |
|---|---|
| `main` SHA (unchanged) | `8e019467145844dc226699c2748bb3a4ead34100` |
| Build-certified anchor (`receipt.sourceSha`) | `717db240d228f02c99d380c70d72eec2bb0a8c91` |
| Review target SHA (immutable) | `717db240d228f02c99d380c70d72eec2bb0a8c91` |
| Review-ready ZIP anchor (evidence-only commits) | `30ad5cac8894748106c693d8eb974b466eeab143` |
| Archive SHA | `fda6657ac56558b873bbbd836a2f1cf5571146096ae192b25959c9e6a47d90de` |
| Gate receipt digest | `2df1a3a8e7413fe61553812eaeb5547a64cf12603a301d2f62d34f8427799a0f` |
| Release APK SHA | `46646c0d3fb0192b75a36db0129047a8e2c59af0ce140f14401d016d03ff3077` |
| Internal QA APK SHA | `4a8bfab22f60dec9af5386a8ee57ca557171877bfee9d67f5f4bb64d04a8f2ee` |
| Independent review SHA | none — no `CODE_APPROVED` exists |

| Finding | Commit | Fix + evidence |
|---|---|---|
| RG-FC04-A strict APK identity/structure | `941c1f3` | Real chunked AXML parse (no raw UTF-16 fallback), dex `dex
` / arsc `0x0002` / `.so` ELF magic, exact package+ABI, aapt authoritative, dup/unsafe paths rejected. 18 unit tests + 12/12 negative suite fail-closed. Real APKs verified (debug/internalQa VERIFIED pinned cert, release ABSENT). |
| RG-FC04-B signature fail-closed | `941c1f3` | Distinct ABSENT / INVALID / TOOL_ERROR / VERIFIED states; SHA-256 cert fingerprint pin (not DN), v2/v3 block detection, fail-closed on wrong cert / verifier error. |
| RG-R99-01 export data ownership | `8b061e1` | Immutable `ExportRequest.freeze()` at submit (photoId/sourceKey/recipe/frameRef/frameNo/output/displayName); async callback reads only snapshot. 4 tests RED→GREEN. |
| RG-R99-02 stale preview callbacks | `84b6002` | `DarkroomPreviewTracker.clear()` + centralized `onRetake()` + execution-time `accept()` on capture/import/darkroom callbacks; preview cancel only (durable export unaffected). 3 new tests. |
| RG-R99-03 lifecycle scope | `0b66b70` | Real ViewModelStore.clear() instrumentation (3 tests) + existing 30-cycle test; emulator 4/4. PSS/native/CPU stay PERF_PENDING/DEVICE_PENDING. |
| RG-FC08 CI signing runner | `717db24` | Proposal: manual workflow_dispatch gated on source SHA + SHA256, artifact download re-verified before key use; Internal QA artifact; pinned action SHAs; least privilege; always cleanup. Patch ready, NOT applied (workflow scope + billing). |
| RG-FC05 gate identity | `394a902`+`87ffd6b` | One fresh full gate on frozen anchor `717db24`; receipt committed first, manifests regenerated on clean tree with honest `dirty=false`; `emit_release_manifest --check` OK. |

Verified: Gradle full gate BUILD SUCCESSFUL 5m53s (1146 JVM tests/0 failures),
ci-local ALL GATES PASSED, 12/12 negative fail-closed, 18/18 APK unit tests,
emulator lifecycle 4/4, delivery check OK from empty extraction (39 SHA256SUMS OK,
40 ZIP entries, ZIP SHA256 `c5635a2d152a01f96960587b685db1021635d5bf6810da45073d85c9e25fc271`).
No self-approval; merge still blocked by no CODE_APPROVED + no token-revocation
evidence. PR #34 base != main — do not merge that PR.

## 2c. R03 Final Internal QA Update (historical, 2026-11-27 — superseded by 2d)

Formal work order: `03_DSH/ONE_SHOT.md` from `SpektraShot_PMO_R03_20261127.zip`
(SHA256SUMS verified 8/8, testzip None). ChatGPT re-based PR #34 to `main` and
posted the R02 incremental review at comment `7215310479`. Owner instruction:
Builder performs only necessary implementation/test/debug/commit/push/delivery;
independent verdict belongs to ChatGPT. Do not redo R02 self-review or repeat
blocked polling.

| SHA kind | Value |
|---|---|
| `main` SHA (unchanged) | `8e019467145844dc226699c2748bb3a4ead34100` |
| Frozen code anchor (R03 start) | `80d58e585aa75927b6185a4bb69d57705e54e0d5` |
| Build-certified anchor (`receipt.sourceSha`) | `cd6dc5f7ebbf969632ae7ff290576f2a9f484b10` |
| Review target SHA (immutable) | `cd6dc5f7ebbf969632ae7ff290576f2a9f484b10` |
| Candidate head (evidence-only commits beyond build) | `1c1536139455a544d61538b07ecdf48bd96b6132` |
| Archive SHA | `c0f9318f5d44c6bd31c6b35cc2eeaa372addee5cfa21700ec2442aa9c5ba68e4` |
| Gate receipt digest | `b5f96e7cbc91d515ec37057c3afc5439bc77afea775f019f5cce63e018d82a99` |
| Release (unsigned RC) APK SHA | `fe854c1e68c502149d352ba6a0d3528107a2a12a411c3008a1c325482528ce1a` |
| Internal QA APK SHA | `721d6e557fc0549a068f633098ac31227fa4129c6c3ab41c4919c725c0ebb25f` |
| Independent review SHA | none — no genuine `CODE_APPROVED` exists |

| Finding | Commit | Fix + evidence |
|---|---|---|
| R03-01 APK checker P0 | `70215d2` | RED: 12 new focused tests (5 errors + 5 accepting defects). GREEN: 30/30 checker tests + 12/12 negative suite; mandatory `AndroidManifest.xml`/`classes*.dex`/`resources.arsc`, real ELF class/machine (`arm64-v8a`=183) + required lib `libspektrafilm_engine.so`, exact version from `version.properties`, `--require-aapt`, explicit Internal QA gate with pinned debug cert. Real aapt 35.0.0 + apksigner validation: debug/QA VERIFIED, release ABSENT (no debug cert). |
| R03-02 CI proposal P0 (not activated) | `cd6dc5f` | Trusted-run artifact download (`actions:read` + `trusted_run_id`, conclusion/head_sha verified), explicit `sign.sh <out> <in>` input/output, pinned signed-cert check; QA vs production signing separated. YAML parses (3 jobs), `bash -n` clean, focused sign test passes. Patch at `artifacts/reviews/CI_WORKFLOW_READY.patch` (141 lines). No workflow scope/billing — NOT applied. |

Verified: `product_code_identical(80d58e5..cd6dc5f)=True` (script-only changes);
full Gradle gate BUILD SUCCESSFUL 7m15s (1146 JVM tests/0 failures, lint, native,
debug/QA/release assemble); ci-local ALL GATES PASSED with QA receipt VERIFIED
(`com.spektrashoot.app.internalqa`, debug-cert pin) and release PASS_UNSIGNED;
delivery check OK from empty extraction (39 SHA256SUMS OK, 40 ZIP entries).
Review-ready ZIP: `delivery/current/SpektraShot_cd6dc5f_REVIEW_READY.zip`,
SHA256 `24b6c6476849ba3b16ed643ff225df22ae2fe3ac12050cb31f6b45ac151f1fa0`.
Workspace inventory: `artifacts/reviews/R03_workspace/{CURRENT.json,FOLDER_TREE.txt,WORKTREE_REGISTRY.txt}`.
No self-approval; merge blocked by no `CODE_APPROVED`, no token-revocation
evidence, no valid CI gate, no production signing key / physical device.

## 2d. R06 Final-Main and R9.9 Integration Update (authoritative, 2026-11-28)

Formal work order: `SpektraShot_R06_VERIFIED_HANDOFF_20261128.zip` (SHA256
`f5ee268f8d1b9083291fedcd08eb428dfe9336fe57a8accad1e0fe052d8fe84d`,
67,225,134 B, 12 entries; SHA256SUMS 11/11 OK). This section supersedes 2c as the
current state. Sections 2a–2c are retained as history and still name the build
anchors that were authoritative when they were written.

| SHA kind | Value |
|---|---|
| `main` SHA (**still unchanged**) | `8e019467145844dc226699c2748bb3a4ead34100` |
| PR #34 head (still OPEN) | `d89c050a39d073db216853a03ee6bd7dfc2b0e61` |
| Integration branch | `feat/r06-r99-integration` (tip advances with evidence-only commits — **do not review or merge the tip**) |
| Build-certified anchor (`receipt.sourceSha`) | `eaa1ac986d196e8c2bbb1052156f0c41b5236aee` |
| Build tree | `1184a8ee75ac358433ec500781d3771d72097bf6` |
| Release (unsigned RC) APK SHA | `4adb4234f49374d698683c139b21545a04f28bfa49d7fcd537f645aefd639d2c` |
| Internal QA APK SHA | `1ecb0357a150e736ae87c94535bbfb6944caad9113d282f0bcf0ddb3c2ba034d` |
| Debug APK SHA | `970cfe87bd80165a63cd788568fc8dc5969433b27fb5152cc265ab6b42f3c649` |
| Independent review SHA | none — no `CODE_APPROVED` exists for this candidate |

**Hosted CI is disabled by owner decision.** `gh workflow disable 404744943`
turned `CI` from `active` to `disabled_manually`; YAML and run history are
preserved, nothing was re-run, no billing was touched. Last hosted run
`45988225060` remains `FAILURE` (quota exhausted). Every gate claim in this
section is Local CI, never hosted SUCCESS.

**`main` has not moved, so the merge is still not done.** PR #34 and PR #36 are
both OPEN. `8e019467` is an ancestor of the integration branch (298+ ahead, 0
behind), so a normal merge would be a fast-forward — but it stays on HOLD until
the owner's FC-07 token-revocation statement and an independent review both
exist. Archive and container digests are deliberately **not** listed here: this
report travels inside both the source archive and the delivery ZIP, so writing
their digests would change them. Those digests live in external `.sha256`
receipts next to the artifacts.

| Finding | Commit | Fix + evidence |
|---|---|---|
| R06-R99-01 camera duplicate initialization | `c5bb7b5` | New `CameraInitPolicy.shouldBind(providerReady, boundOwnerMatches, hasPendingBindReason)` gates the bind in `CameraManager.startCamera`; `boundOwner` recorded on success, cleared on BIND_FAIL and in `release()`. Re-entering the camera route with the same Activity no longer runs `unbindAll()` on a working preview, while a new owner / pending lens change / late permission grant still rebind. 8 tests (5 policy + 3 wiring), genuine RED first. |
| R06-R99-02 export busy race | `2133ba1` | The single `isExporting` boolean became an operation identity (`activeExportId: Long`, `@Volatile`, allocated per export). Admission refuses a second export; a completion releases busy only when its id matches the active one, so a stale completion cannot clear a newer export; retake is refused while exporting and the darkroom back button is disabled. 12 tests (6 guard + 4 wiring + 2 retake-reset). |
| R06-CI-01 gate built only debug+release | `d9340ef` | `ci-local.sh` validated an INTERNAL_QA APK it never assembled, so a clean checkout failed the gate for a reason unrelated to code quality. Fixed by assembling `:app:assembleInternalQa` in the gate — **not** by relaxing the missing-artifact check, which `test_ci_local_apk_gate` pins. |
| APK verifier fail-open | `d9340ef` | A configured verifier path that does not exist was classified `INVALID` ("verifier ran and rejected") instead of `TOOL_ERROR` ("no verifier"). `_tool_missing()` now fails closed before spawning. |
| Tooling suites never ran in the gate | `de0fc44` | `ci-local.sh` executed no `scripts/tests` at all, which is how a stale handoff shipped through a green gate: `build_delivery.py` verifies the handoff byte-for-byte against its own blob, so an internally consistent but factually false document always passed. New `tooling` gate (registered in `KNOWN_GATES`, so typos still fail closed) runs the whole suite — 51 tests. |
| Shipped handoff was factually stale | `eaa1ac9` | It named build `cd6dc5f`, `candidateSha: null`, and forbade merging "PR #34 (base != main)" — a precondition that had since become false, since PR #34's base IS main. A next agent would have refused the correct action. Rewritten, plus `test_handoff_currency.py` checks it against other committed evidence instead of against itself. |
| Handoff recorded digests of containers it lives inside | `eaa1ac9`, `f237c30` | It named the candidate ZIP's SHA256 and the source archive's SHA256 while shipping inside both; writing either changes the container. Both fields removed, digests moved to external receipts, and two tests now forbid them. The branch-tip field was removed for the same reason — naming the tip advances it. |
| `test_apk_artifact_check` leaked temp dirs | `de0fc44` | Each test left an `apkcheck-*` directory in the repo root (21 had accumulated), dirtying the tree on every gate run. Now cleaned up per test. |
| DarkroomRouteBoundaryTest asserted a shared prefix | `a9d24b0` | The old assertion matched MainActivity's two retained JSON shares as well, so it failed for the wrong reason and had stopped guarding the darkroom share. Now asserts the distinguishing payload (`image/jpeg`, `分享相片`, `SpektraShot 底片相片`). |

Verified on the integration branch: full Local CI **ALL GATES PASSED** (7/7 gates,
receipt `ci-receipt-20261128-064954.json`, `sourceSha eaa1ac9`, exit 0,
`treeStatus "0 uncommitted files"`), JVM **129 classes / 1207 tests / 0 failures /
0 errors / 0 skipped**, native `libspektrafilm_engine.so` 20,701,072 B with all
four required symbols, `emit_release_manifest --check` OK with `dirty=false`, and
`build_delivery --check` → `DELIVERY CHECK OK`.

Two honest notes about the gate tooling, recorded because they were real:
the apk-checker suite had never actually executed its verifier paths on this
host (its shebang bash stubs could not be spawned from native Python — `0xC0000142`),
so four tests were failing at baseline `d89c050` for host reasons, not as a
regression; and the candidate ZIP was not reproducible until each entry was
stamped with a fixed timestamp and mode, because `zipfile` otherwise records
wall-clock mtimes.

Not done, and not claimed: production signing (`SIGNING_PENDING`), physical
device validation (`DEVICE_PENDING`), reproducible provenance for the 48 SPIR-V
shaders (no `.comp`/`.glsl` sources or generator script in the repo), and the
licensing of `cinestill_800t` / `fujifilm_neopan_acros_100_ii`
(`EXCLUDED_LICENSE_PENDING` — excluded, not shipped).

## 2e. R9.9-A Camera Feature State Ownership (authoritative, 2026-12-09)

This section supersedes 2d as the current state of the tree. Sections 2a–2d are
retained as history and still name the anchors that were authoritative when they
were written.

R07 closed formally as
`R07_CLOSED_INTERNAL_QA_WITH_DOCUMENTED_LIMITATIONS` (ACP ruling:
<https://github.com/juhjuhx/spektrashot-android/pull/36#issuecomment-7275200370>,
`NEXT=R99A_RESUME_EXISTING_BRANCH`). The R07 FINAL_MAIN APK at `be9617f` remains
the stable delivery baseline and was **not** re-packaged, rebuilt, re-reviewed or
re-bound by this slice. R9.9-A builds on the existing branch rather than
rebuilding the same work.

| SHA kind | Value |
|---|---|
| `main` SHA (unchanged by this slice) | `be9617fa6fc284d5f293cdc88c1fc1ad5b26cf3a` |
| Gated tree / receipt of record (`receipt.sourceSha`) | `933b37ec4717fd142a9ebce3bef700a8867308b4` |
| Build-certified SHA (**the review target**) | `933b37ec4717fd142a9ebce3bef700a8867308b4` |
| PR | #38, base `main`, ready for review |
| Release (unsigned RC) APK SHA | `74396c33ee58436867b5b276c607ad4b8c8ec73a43549974ce5a74e0edfa2607` (66,420,045 B) |
| Internal QA APK SHA | `856bca2e5cd913b4d3c3e92e84a098f0c49b79beeee3b2b4be99b714adbbe11e` (66,432,345 B) |
| Independent review SHA | none — no `CODE_APPROVED` exists for this candidate |

**Why no "package contents" SHA is listed.** It cannot be stated without going
stale: assembling the package copies these documents, so the commit that carries
the package is always one past the commit the package describes. Earlier
revisions listed one anyway and were wrong within a single commit. The gated SHA
is the durable anchor; every commit after it in this branch touches only
`docs/`, `.agent-state/` and the manifests, which is checkable with
`git diff --name-only 933b37e..HEAD`.

**One SHA.** The gate built the APKs at `933b37e` and the receipt of record names
that commit, so the gated tree, the build anchor and the review target are the
same value. `BuildConfig.GIT_SHA` inside the shipped QA APK reads `933b37e…`,
which is checkable from the binary rather than asserted here.

Earlier revisions of this table carried two SHAs and a paragraph explaining that
they were the same product. That explanation was true but unnecessary: it existed
because the APK had been built at one commit and the record written at another.
The gate now builds at the commit it certifies, so the split is gone.

### B01 — `cameraRevision` reaches the consumer (DONE)

`CameraScreen` read six plain `var`s straight off `CameraManager` (`catalog`,
`activeLens`, `qualityDecision`, `currentLensFacing`, `currentFlashMode`,
`focusStatus`). None are observable, so `cameraRevision` was the only possible
recomposition signal — and `CameraRouteStateHolder` kept it in an internal
`remember` and never returned it. Lens switches, quality-mode changes and focus
updates therefore did not repaint whenever `manualState` happened to be unchanged.
Two chips even carried comments asserting "revision drives recomposition" while
reading nothing that revision could invalidate.

The holder now returns the revision as part of the route state, and the screen
consumes it. No second callback, no event bus, no compatibility shim, no extra
framework: the existing single owner simply hands over the one value it was
already computing.

### B02 — behavioural tests for this refactor (DONE)

The pre-existing seven JVM tests exercised policy functions that this slice did
not change; they were kept. New tests cover what the refactor actually altered:
state propagation through the holder, callback install/restore, lifecycle, and
stale results. JVM suite at the gated tree: **1264 tests / 0 failures / 0 errors**
across 134 test classes, from raw JUnit XML — not from Gradle's "actionable tasks"
line.

### B03 — camera state ownership (PARTIAL; "pure screen" still not claimed)

The state half is done. `CameraScreen` no longer reads any of the eight
non-observable camera fields directly: `qualityDecision`, `focusStatus`,
`currentState`, `currentZoomState()`, `currentEvUiState()`, `catalog`,
`activeLens`, `previewManualPlan`. Seven are projected into `CameraUiState` by
`CameraSnapshotPolicy.refresh()`; `previewManualPlan` is carried into
`ManualControlState.previewPlan`, which is the same context as `exposure` and
`focus` — the field answers "how will these numbers render", not "what is the
hardware doing". Both are refreshed from `CameraRoute` on every `cameraRevision`
change.

Verified on `emulator-5554` at APK `856bca2e…` — the build of the review target
`933b37e`, installed and pulled back off the device to be hashed — (crash buffer
empty, 0 `FATAL EXCEPTION`). `單一光學鏡頭 · 主鏡 35mm` renders, which requires
`lens.catalogReady == true` and a non-null `mainBackLensLabel` — both default to
false/null, so an unfilled `cameraUiState` cannot produce that string. Tapping to
focus flips `對焦就緒` → `本鏡頭不支援對焦` while `manualState` does not change,
which is the B01 defect itself: under the old code that label could only update by
coincidence. Evidence in `.agent-state/evidence/adaptive/r99a_b03_*` (UI XML,
screenshots, README).

That evidence records what it does **not** prove: no screenshot was viewed (the
running model declares no image input, so all claims come from the accessibility
tree), only the 411dp width was exercised, and rotation remains pinned to portrait
by `AndroidManifest.xml:35`, so the ≥600dp layout rows are unreachable on device.

The defect this closed was not a typo. `SpektraShotViewModel.refreshCameraUiState()`
had existed since R97-07 with the comment "now filled from the real CameraManager"
and **zero callers**, so `cameraUiState` never left its default constructor value.
Two layers each looked correct in isolation — a declared observable snapshot, and
a revision counter that fired — and nothing connected them. `CameraSnapshotPolicy`
is a pure function precisely so this connection is testable without an emulator;
a mutation test that deletes one field from the mapping fails two of its tests.

The event half is not done: the screen still invokes `cameraManager` commands and
still reads `viewModel` for recipe, roll and export state. It is therefore **not**
claimed as a pure screen. MainActivity, `CameraRoute` structure, Native, Room,
Gradle modules and the framework set were left untouched.

### F01 — a pending probe must not outlive ON_STOP (DONE)

`CameraRouteController.onLifecycleStop()` invalidated `manualState` but left the
in-flight probe round valid. `CameraManager` answers a capability probe through an
`Executor` plus `mainHandler`, so the response arrives after the caller has
already gone to the background and was applied to state nobody was watching. The
`stopped` flag existed and was consulted before *starting* a probe, but nothing
invalidated a round that had already started.

The fix reuses the mechanism the class already had. `probeRound` is bumped in
`onLifecycleStop()`, so a response carrying a stale round is discarded by the
guard that already existed for the restore path:

```kotlin
fun onLifecycleStop() {
    stopped = true
    // 讓飛行中的探測作廢：STOP 之後回來的結果不屬於任何還有效的 owner。
    probeRound += 1
    setManualState(ManualControlTransitions.invalidate(manualState()))
}
```

`probe()` keeps its `if (stopped) return`, so a revision bump during STOP does
not start a new round; `onLifecycleStart()` clears `stopped` and probes once,
which is the resumption. `restore()` still bumps `probeRound` as before. No event
bus, no lifecycle framework, no new abstraction — one counter that was already
load-bearing now covers the case it was missing.

Six controller tests pin the behaviour, all driving the real callbacks rather than
asserting on source text:

| Test | What it proves |
|---|---|
| `probeResultArrivingAfterStopIsIgnored` | pending probe → STOP → response leaves `manualState` untouched |
| `probeResultAfterStopDoesNotSendAManualRequest` | the stale response does not reach the host either |
| `cameraChangeWhileStoppedDoesNotProbe` | a revision bump during STOP starts no probe |
| `startAfterStopResumesExactlyOneValidProbe` | START issues exactly one probe |
| `probeFromBeforeStopCannotOverwriteTheResumedRound` | the pre-STOP response cannot overwrite the resumed round |
| `lifecycleStopInvalidatesManualState` | pre-existing invalidation contract still holds |

On device the contract is observable as probe counts: cold start 5, after
`KEYCODE_HOME` 0, after return 3. The transcripts are `05_cold.txt`,
`06_stopped.txt`, `07_resumed.txt` — in the repository under
`.agent-state/evidence/r99a_856bca2e/`, and in this package under
`evidence/adaptive/r99a_f02_*` — i.e. `../evidence/adaptive/` from this file (the packager only reads
`.agent-state/evidence/adaptive/`, so they are copied there under that prefix).
Only the zero is a contract; the resume count varies with how many bindings the
resumed session settles on.

### F02 — the acceptance validator skipped two rules it was given (DONE)

Verified independently of the gate that produced both: importing the shipped
`scripts/acceptance_record.py` and running it against the shipped document and
shipped QA manifest returns `ACCEPTED`, while `artifact_sha="0"*64` and a
`NOT_RUN` heading under a `PASS` table row are both rejected.

The three-way split of verification responsibility (historical runtime
acceptance / shipped-artifact integrity / source CI) was already in place and is
unchanged. What was missing is that the *shared validator* did not enforce two of
the rules the contract states, and the regression test only exercised fixture
strings, so neither hole was visible.

Probed rather than re-read, both reproduced:

1. **`artifact_sha` was accepted and never compared.** `validate(doc,
   artifact_sha='0'*64)` returned exactly what the real digest returned, so a
   record could name a genuine build that is not the artifact in the package.
2. **A `NOT_RUN` step passed as long as the `## Verdict` table still said
   `PASS`.** Only the `### <step> — <VERDICT>` headings were parsed, so flipping
   a heading left the validator green.

Both are now enforced in `scripts/acceptance_record.py`, which the real acceptance
run and the tests call through the same entry point:

```python
VERDICT_ROW_RE = re.compile(r"^\|\s*([^|]+?)\s*\|\s*(PASS|PARTIAL|FAIL|NOT_RUN)(?![A-Z_])",
                            re.MULTILINE)
```

The digest comparison reports `...the record describes a different build`, and a
table/heading disagreement reports `step '<name>' is <a> under Results but <b> in
the Verdict table; one of the two claims is false`.

Turning the second rule on immediately caught **the real document contradicting
itself**: `### Export artifact checks — FAIL` under Results while the Verdict table
read `PASS for structure`. The table was wrong and was corrected rather than
exempted; correcting it also surfaced three stale figures in the same table
(capture size, render time, export size) left over from an earlier run.

Regression coverage now drives the shared validator, not fixture text:

| Test | What it proves |
|---|---|
| `test_a_record_naming_the_shipped_artifact_is_accepted` | correct digest passes |
| `test_the_record_must_name_the_artifact_actually_shipped` | a real-but-not-shipped digest is rejected |
| `test_a_verdict_table_row_that_contradicts_its_step_is_rejected` | table/heading disagreement is rejected |
| `test_a_legitimate_not_run_is_accepted` | honest `NOT_RUN` still passes |

No `skip`, no swallowed error, no fake `PASS`, and no historical SHA was rebound:
the carried-forward observations keep the SHA and date they were measured under.

### C — the acceptance contract was conflating three different things (DONE)

`test_acceptance_currency.py` failed 2 of 5 in an isolated environment: the
acceptance document named SHA `667a9ad2` while the actual QA manifest named
`3c0e5912`. The root cause was not a stale hash; it was one document asserting
three unrelated contracts at once — a historical runtime acceptance of an APK that
was really measured, the integrity of the currently shipped artifact, and the
source CI of the tree. Any one of them moving invalidated all three.

The contract is now split:

- The historical runtime acceptance keeps its original APK, date and SHA. Those
  are facts about a measurement that happened and are not rewritten.
- A new version that has not been measured is marked `NOT_RUN`, not given the old
  verdict.
- A runtime acceptance may only claim `PASS` when it matches the actual APK.
- Artifact integrity checks the bytes actually packaged.
- Source CI does not depend on a final APK digest that does not exist yet.

Regression tests were added for both directions: a legitimate `NOT_RUN` must be
accepted, and an illegitimate `PASS` must be rejected. No `skip`, no swallowed
error, no fake pass, no SHA rebinding.

### Delivery evidence is now shipped, not summarised

The gate receipt used to summarise evidence it did not carry. `build_delivery.py`
now copies the gate log, the Lint text and XML reports, and every `TEST-*.xml`
into `evidence/`, and writes `evidence/EVIDENCE_MANIFEST.json` with each file's
`sha256` and size. The build **fails** if the gate log or any JUnit XML is
missing. `check()` verifies each evidence file against the digest in the manifest
rather than against the build directory, so an archived package can still be
verified after a rebuild. Five new probes pin this, including one that tampers
with a recorded digest to prove the check recomputes instead of trusting the file.

This is what `evidence/` in the package is: 134 raw JUnit XML files, the full gate
log, both Lint reports, and a manifest of their digests.

### Verification actually executed

| Gate | Result |
|---|---|
| NDK | PASS |
| Room schema | PASS |
| APK (QA + RC present, signature state, identity, ABI) | PASS |
| JVM | PASS — 1264 tests, 0 failures, 0 errors |
| Lint | PASS — 0 errors |
| Tooling (all `scripts/tests`) | PASS — 425 s, 101 tests / 0 failures / 1 skip |
| Native (`libspektrafilm_engine.so` symbols) | PASS |

Full Local CI at `933b37e`: **ALL GATES PASSED**, receipt exit code 0,
`gateLog ci-local-20261210-032548.log` (NDK 1 s, Room 1 s, APK 37 s, JVM 41 s,
Lint 30 s, native 22 s, tooling 425 s). Both manifests report `dirty: false` on
the committed tree — see the always-true defect below.
`build_delivery --check` → `DELIVERY CHECK OK — package agrees with
b721f0a33233 and its gate receipt`.

**Hosted CI is `BLOCKED`, not green.** Workflow `404744943` is
`disabled_manually` (confirmed via the API on 2026-12-09), so no hosted minutes
were consumed. Every gate claim above is Local CI and must never be reported as a
hosted SUCCESS.

### Two defects this round produced, and how they were caught

`dirty: true` in the release manifests — and the first explanation was wrong.
The initial reading was "the receipt was still uncommitted when the manifest ran",
fixed by committing it. That made the field false for one commit and it came back
true on the next green run, which is the tell: the value was **always** true.

`ci-local.sh` rewrites `RECEIPT_OF_RECORD.json` at the end of every green run, and
`emit_release_manifest.py` runs after that — yet the receipt was the one
gate-written file left out of the dirty check's exclusion list. The old comment
justified keeping it in, arguing that excluding it would hide tampering with the
manifest's own evidence source. The premise was false: the file is rewritten by
design on every run, so `dirty` could never be false and therefore carried no
information at all — it could not distinguish a clean tree from a dirty one, which
is its only job. Fixed in `1cabe2f` by excluding it, with tampering still covered
by `resolve_receipt()` (rejects a red receipt, requires a valid `sourceSha` anchor,
requires product-code identity with the review anchor) and by the package
builder's per-file `SHA256SUMS`. `1cabe2f` is the commit that fixed it, and the
report `dirty: false` on a genuinely clean tree.

The same reasoning was already recorded in
`scripts/tests/test_workspace_host_validation.py`: counting gate-written artifacts
in a cleanliness check makes the check circular. The lesson generalises — a
verification flag that cannot take both values is not a check, and the honest
response to finding one is to fix the check, not to keep a comment explaining why
the constant is acceptable.

A fixture that had been telling the truth. Making evidence mandatory broke nine
delivery-regression probes at once, all with
`the receipt does not name its gate log`. The fixture built a synthetic repo with
no gate log and no JUnit XML, so the new rule correctly refused it. The fixture was
fixed (it now writes the log and XML it claims), not the rule.

### Not done, and not claimed

Production signing (`SIGNING_PENDING` — no production key exists), physical-device
validation (`DEVICE_PENDING` — X200 Pro and MIAD01 were not attached; lens switch,
manual control, shutter, permissions and adaptive UI were exercised on the
emulator only), on-device export (`NOT_RUN` — `vkQueueWaitIdle` has no timeout
under SwiftShader, so the FAST fallback is unreachable and export blocks; this
reproduces on the unmodified base in AUTO mode, so it predates this slice),
reproducible provenance for the 48 SPIR-V shaders, licensing of `cinestill_800t`
and `fujifilm_neopan_acros_100_ii` (`LICENSE_PENDING` — excluded, not shipped),
and FC-07 historical token revocation (`BLOCKED` — requires an owner statement;
the Builder must not revoke credentials, rewrite history, or output any token).

`B03` above is the one item inside this slice's own scope that is explicitly
incomplete.

### Emulator acceptance of the delivered APK

The candidate APK was installed and exercised on `emulator-5554` (API 34,
x86_64 with ARM translation) in a single session: install, launch, camera open
→ `FRAME_RECEIVED`, lens switch, manual mode, capture (118,213 B), spectral
render (`SPECTRAL, 18787ms`), export (`SAVE_SUCCEEDED`, 94,645 B), and a
force-stop/relaunch with the file intact and `OrphanAssetReconciler` reporting
`deleted=0`. Full trace in `engineering/V21_DELIVERY_ACCEPTANCE.md`.

Two defects that run found, recorded rather than smoothed over:

**D1 — composition re-encode discards 4:4:4 chroma and the EXIF block.** The
native encoder writes both deliberately (`spektralab_jni.cpp:1395-1440`), and
the log says `Native 4:4:4 JPEG 輸出成功`. But `composeFileInPlace` decodes to a
`Bitmap` and re-encodes with `Bitmap.CompressFormat.JPEG`
(`SpektraShotViewModel.kt:1012`), which subsamples to 4:2:0 and writes no EXIF.
The delivered file confirms it: `SOF0` declares Y sampling `2×2`, `APP2` (ICC)
is present, `APP1` is absent. A default recipe always composes — `filmFormatMm`
defaults to `35.0` (`FilmRecipe.kt:25`) → `FRAME_35MM` at 1:1.5, and the
zero-cost early return requires `STOCK` — so this is the common case. Not fixed
here: it changes every exported byte and is outside the camera-state slice.

**D2 — `vkQueueWaitIdle` has no timeout** (`vulkan_gpu.cpp:1095`). It did not
reproduce this run (export took 6.9 s), so it is recorded as a latent hazard, not
a blocker. An earlier session on a different build blocked there for 30 minutes
with `state=S`, no CPU accumulation and no exception; the FAST fallback is
unreachable while blocked because it only runs after the native attempt returns.

## 3. Architecture

Layered, single-authority per concern. The rule throughout is that exactly one
component owns each kind of state, so two subsystems cannot disagree.

```
MainActivity (lifecycle, nav, permissions, intents)
  └── SpektraShotViewModel ............ UI state owner
        ├── CameraManager ............. hardware authority (only writer to Camera2/CameraX)
        ├── FilmRollRepository ........ data authority (only writer to Room)
        ├── RenderCoordinator ......... render scheduler (only caller into native render)
        │     └── SpectralSession ───── JniTransactionLock (process-wide, Render→Copy→End)
        └── BatchDevelopmentCoordinator  WorkManager multi-roll scheduling
```

- **UI state**: Compose + Material 3, state hoisted to the ViewModel. No composable
  owns camera or database state.
- **Data**: Room v4. Originals are never overwritten; publish is hard-link
  (`Files.createLink`) so a partial write cannot clobber an existing photo.
- **Render**: `RenderCoordinator` is the only path into the native engine. The
  native result slot is process-global, so `JniTransactionLock` serialises the
  whole Render → Copy → End transaction rather than just individual calls.
- **Memory**: `MemoryBudgetController` admits an export before decoding; an OOM
  tightens the budget for the next attempt rather than failing the user.

Codebase size at this commit: 118 Kotlin main files (27,737 lines), 109 JVM test
files, 22 instrumented test files, 63 native engine files (51,762 lines).

## 4. Frontend

Compose with Material 3, including the Expressive surface. Screens: camera
(preview + manual controls), darkroom (film/print/tone/detail tabs), film roll
list, contact sheet, settings.

Manual camera UI is driven by capability probing, not by assumptions: the panel
shows ISO, shutter, EV, focus and zoom only where the bound camera reports
support, and shows an explicit "not supported by this lens" message otherwise.
`ShutterSliderScale` maps the slider logarithmically in 1/3-stop steps, because a
linear map compressed 1/8000–1/60 into 5.5 % of the track.

Verdict states are three-valued — supported, unsupported, **inconclusive** — so an
unmeasurable control is never displayed as a failure.

## 5. Backend

There is no backend service. Everything is on-device and offline:

- No `INTERNET` permission in the manifest (asserted by `SecurityBoundaryV20Test`).
- No analytics, no cloud sync, no remote rendering, no login.
- Export writes to `MediaStore` and to app-scoped directories; sharing goes through
  a narrowly-scoped `FileProvider` (10 explicit subdirectory roots, no `path="."`).
- `allowBackup=false` plus `data_extraction_rules.xml` excluding all domains, so
  photos and the database are not swept into cloud backup or device transfer.

## 6. Module Matrix

| Module | Responsibility | Source Path | State Authority | Test | Device | Known Issues |
|---|---|---|---|---|---|---|
| Camera | Camera2/CameraX binding, capability probe | `app/src/main/java/com/spektrashoot/app/camera/` | sole hardware writer | JVM + 5 instrumented (skipped on emulator) | PENDING | OEM extensions unverifiable without hardware |
| Film Roll | Rolls, frames, photos, atomic commit | `…/library/` | sole Room writer | JVM (incl. concurrency) | — | — |
| Contact Sheet | Multi-page composition | `…/library/ContactSheetRepository.kt` | page state owner | JVM 20+ | — | — |
| Render | Preview/export scheduling | `…/render/RenderCoordinator.kt` | sole native caller | JVM + instrumented | PENDING | Vulkan path unmeasured |
| Native engine | Spectral film simulation | `app/src/main/cpp/spektralab/` | process-global result slot | native build + instrumented | PENDING | perf unmeasured |
| Export | JPEG/TIFF/DNG write, recovery | `…/finish/` | atomic publish owner | JVM | — | RAW/DNG unverified on hardware |
| Diagnostics | Build identity, capability report | `…/diagnostics/` | identity reader | JVM | — | — |
| UI | Compose screens, ViewModel | `…/ui/` | UI state owner | JVM | emulator only | — |

## 7. Integration

Ten pull requests were open at the start of V21. Rather than merge by number,
each was checked with `git diff --name-status HEAD origin/<branch> --diff-filter=A`:

| PR | Branch | Production files not in HEAD | Verdict |
|---|---|---|---|
| #21 | `feat/r9-5-c1-s2-roll-ownership` | 0 | closed, superseded |
| #22 | `feat/r9-5-c2-a-contact-sheet` | 0 (2 test files) | closed, tests recovered |
| #23 | `feat/r9-5-c2-b-jni-serialization` | 0 | closed, superseded |
| #25 | `feat/r9-6-m3-adaptive-ui` | 0 | closed, superseded |
| #28 | `feat/r9-7-t03-oom-memory-budget` | 0 | closed, superseded |
| #29 | `feat/r9-7-t05-roll-develop-export` | 0 | closed, superseded |
| #30 | `feat/r9-7-integration-gate` | 0 (1 test file) | closed, superseded |
| #31 | `feat/r9-7-integration-recovery` | 0, ancestor of HEAD | closed, integrated |
| #32 | `feat/r9-8-manual-camera` | 0, ancestor of HEAD | closed, integrated |
| #33 | `docs/r9-8-c4-upstream` | 0 after integrating 3 docs | closed, integrated |

27 branch-only test files were recovered and are now part of the suite. One file
(`ContactSheetSourcePolicyTest.kt`) was **deliberately rejected**: it asserts the
pre-F-03 behaviour (1 page for frames [1,3,5] at 2×2), which would silently revert
the Contact Sheet truncation fix. `ContactSheetPagingTest` asserts the corrected
behaviour and is the authority.

Two PRs remain open pending an owner decision, not an engineering one:
**#12** (R9.1 Luna, CONFLICTING — selective port already recorded in docs) and
**#26** (DSH builder harness — 10 files of tested non-product tooling; whether
developer tooling ships in the product repo is a policy question).

## 8. Build and Release

Build gate: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`
plus `scripts/ci-local.sh`, which adds NDK health, Room schema asset verification,
native symbol verification, per-variant signature policy and a JSON receipt.

Reproducibility: `source/corresponding-source.tar.gz` is a `git archive` of the
exact certified tree. Requirements: JDK 17, Android SDK platform 36, NDK
29.0.14206865, CMake. No secrets are needed to build; a production keystore is
needed only to sign.

The release path is deliberately unsigned by default. `signing/sign.sh` exits 2
when `SPEKTRASHOT_SIGNING_PROPERTIES` is unset, rather than falling back to the
debug key.

## 9. Security and Licensing

Security (audited, with the four findings fixed):

- `FileProvider` roots narrowed from whole-tree `.` to 10 explicit subdirectories.
  The audit caught that the internal-storage fallbacks
  (`SpektraShot/originals`, `/developed`, `/pending_captures`) had no root at all,
  so sharing a photo could throw and silently show a toast.
- `allowBackup=false`, `dataExtractionRules`, `fullBackupContent=false`.
- No `BROWSABLE` image VIEW intent — the handler it implied never existed, so it
  was dead untrusted-input surface.
- `WRITE_MEDIA_IMAGES` removed after confirming the MediaStore path does not need it.
- No `INTERNET` permission.

Licensing: GPL-3.0-or-later, because the upstreams are GPL (SpektraLab core,
SpektraLab-Android, darktable-spektrafilm) and the spectral profiles are CC BY-SA
4.0 (Andrea Volpato). `LICENSES/` carries the verbatim GPL text, a full
`THIRD_PARTY_NOTICES.md`, and a CycloneDX 1.5 SBOM with 139 components whose
hashes were computed from the files on disk.

Two profile entries remain `LICENSE_PENDING` (`cinestill_800t`,
`fujifilm_neopan_acros_100_ii`) pending a rights-chain confirmation. These need an
owner decision, not more code.

## 10. Local Workspace

`D:/666/SpectraShot` holds 14 worktrees (1 canonical at
`D:/666/spektrashot-canonical`, 13 linked), 150 MB of verified backups, 1.2 GB of
build artifacts, and the V21 delivery package.

Three worktrees carry pre-existing uncommitted changes and were left untouched:
`r97-dsh-harness` (2 files), `r97-h2-dsh-router` (1), `r97-oom-budget` (1). The
canonical repo has 8, including a modified `.github/workflows/ci.yml` — that is the
K-03 change that cannot be pushed (no `workflow` token scope), and it is preserved
rather than reverted.

Backups: 10 tar.gz in `D:/666/SektraShot/backups`, 10/10 SHA-256 verified against
`ROLLBACK_MAP.md`. No files were moved or deleted in V21.

## 11. Roadmap

| State | Items |
|---|---|
| Completed | R9.5 reliability, R9.7 export/recovery, R9.8 manual camera, C4 memory admission, V19 gate hardening, V20 commercial closure, V21 mainline consolidation |
| Current | V21-FC candidate `3d696fc`: all FC fixes implemented + gate green; awaiting genuine independent review and owner token revocation |
| Ready to proceed | R9.9-A/B/C from accepted `main` |
| Device pending | RAW/DNG capture, OEM extensions, manual ISO/shutter on hardware, Vulkan performance |
| Blocked external | Merge to `main` (needs review), CI (billing), production signing (needs key) |
| Deferred | Rust migration (architectural), Linux/cloud backend (out of scope) |

## 12. Independent Verdict

**No independent review has been performed.** The agent that wrote this code also
reviewed it; that is `SELF_REVIEW_ONLY` and it is not a substitute. For the FC
closure, a real `ocr delegate` review spec (open-code-review v1.14.4) was
generated into `artifacts/reviews/FINAL_FC_3d696fc/` for ChatGPT/RepoGuard;
that is an evidence handoff, **not** an approval. The candidate must not merge
until a genuine external `CODE_APPROVED` returns on SHA `3d696fc` and the owner
confirms historical-token revocation.

What is established by execution: the gate passes at `e54d7ed0f12b406eeee0b2b513af9917e5b5d342` with 1124 JVM
tests, lint clean, native symbols present, and both APKs signature-checked against
their intended policy. The end-to-end customer path was exercised on an emulator
(launch → camera → capture → develop → export → restart → recover), including one
real OOM-pressure export.

What is **not** established: physical-device behaviour, RAW/DNG correctness, OEM
extension support, Vulkan performance, CI execution, production signature, and
whether an external reviewer would accept the design.

Remaining risks, ranked: (1) emulator-only camera validation, (2) unsigned
release, (3) two unresolved profile licences, (4) unmeasured performance.

### A live credential was shipped in the Corresponding Source

`app/src/test/java/com/spektrashoot/app/ui/UiStateTest.kt:71` used a **real GitHub
token** as its "should be redacted" fixture. That file ships inside
`source/corresponding-source.tar.gz`, so every Corresponding Source release would
have published a working credential. It was introduced at `9d67d02` (#24), carried
through `fcfcee8`, and never reached `main`.

Removed at `e54d7ed` and replaced with an all-zeros fixture of the same shape; the
test still passes, because it asserts the pattern rather than the value. The token
was also stripped from `.git/config`.

**This does not undo the exposure.** It remains in the history of this branch and on
GitHub. Rewriting history requires a force push, which this project forbids, so the
only real remediation is revocation — recorded as the owner's highest-priority
action, above any remaining engineering work.

### An adversarial audit did run, and it found 15 defects

An independent read-only audit of commit `9011294` reported 15 findings, of which
three were P0 — each one a case where the gate reported green while verifying
nothing:

- a fully-skipped suite counted as PASS, and the manifest-binding suite could skip
  itself entirely on a tree with no APK;
- an unsigned APK reported `"overall": "PASS"`, because the release policy set
  `signing_ok = True` unconditionally;
- `--check` popped `dirty` before comparing, so a hand-edited `dirty:false` — or
  deleting the key, since popping a missing key is a no-op on both sides — passed
  silently.

All 15 are closed. Two further defects were found in my own fixes by testing them
rather than assuming they worked: a `pipefail`/`SIGPIPE` interaction that made
every unsigned APK read as INVALID, and a partial gate run that could overwrite
`RECEIPT_OF_RECORD.json` with a receipt certifying a single gate — which I
discovered by polluting it myself during a negative test.

This is worth stating plainly because it changes what the gate numbers mean: the
1124/1124 figure is the count *after* the tests that could silently skip were
made to fail instead.

## 13. Handoff

The next agent should:

1. Read `START_HERE.md` in the delivery package — it is written to be read cold.
2. Treat candidate `3d696fc72293cd60c76a65eb6caf620c7f695eb8` as the review
   anchor and `09ddd1fbfacc678694619ae25be0b2bb09ddf7d4` as the build-certified
   SHA (bridged by `product_code_identical` over real build inputs). The review
   request is at `artifacts/reviews/FINAL_FC_3d696fc/REVIEW_REQUEST.json`.
3. Not merge to `main` without a real `CODE_APPROVED`. The merge plan is written
   and ready (`docs/release/V20_MERGE_PLAN.md`); it is fast-forward-only and
   should be executed exactly as written.
4. Resolve the two `LICENSE_PENDING` profiles and obtain a production keystore
   before describing anything as a commercial release.

Machine-readable state: `.agent-state/V21_TASK_LEDGER.json`,
`.agent-state/PROJECT_STATUS.json`, `.agent-state/V21_HANDOFF.json`.
