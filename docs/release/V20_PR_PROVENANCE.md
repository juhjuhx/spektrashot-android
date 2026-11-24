# V20-08 — PR Provenance & Legacy Reconciliation

**Generated**: 2026-11-24T17:22:00+08:00
**Repository**: `juhjuhx/spektrashot-android` (private)
**Task**: V20-08 — RESEARCH + REPORT ONLY. No PR comment, close, approval, merge, push, or source-file edit was performed.
**Analysis HEAD**: `7e927dbc6efd5cc4420c229e0bf1611e07d5ea80` (local worktree). The V20-00 baseline was `e522158`; parallel work added V20-01 (`86ef28c`) and a follow-up (`7e927db`). The owner-stated PR #34 baseline head `0e38311c627d11006a1496cb1c7086f32fb91a16` remains an ancestor of HEAD.
**Main baseline**: `8e019467145844dc226699c2748bb3a4ead34100` (verified unchanged: `git rev-parse origin/main`).

> Machine-readable companion: [.agent-state/V20_PR_PROVENANCE.json](../../.agent-state/V20_PR_PROVENANCE.json)

---

## 1. Method (evidence first)

For every requested PR number the following were run, read-only:

1. `gh pr view <n> --repo juhjuhx/spektrashot-android --json number,title,state,isDraft,headRefName,headRefOid,baseRefName,reviewDecision,mergeable,url,body` (authenticated as `juhjuhx`; scopes `gist`, `read:org`, `repo`).
2. `git fetch origin` (exit 0), then verified `git rev-parse origin/<headRefName>` equals `headRefOid` for every existing PR — all 13 matched.
3. `git cherry HEAD origin/<headRefName>` — counts of `-` (patch-equivalent) and `+` (unique) commits.
4. `git merge-base HEAD origin/<headRefName>` then `git diff --stat <merge-base>...origin/<headRefName>` and `git diff --name-only <merge-base>...origin/<headRefName>`.
5. Added-file comparison against HEAD: `git cat-file -e HEAD:<path>` and blob-SHA comparison; plus `git grep` for distinctive class/function symbols in `app/src/main`, `app/src/test`, `app/src/androidTest`.
6. Cross-read of prior claims: `MERGE_MATRIX.md` "Patch-Parity Audit" and `docs/V18/V18_PR_REVIEW_MATRIX.md`, treating both as claims to verify, not truth.

**Interpretation rule applied**: `git cherry` reporting 0 patch-equivalent commits is *not* proof of unintegrated content. The V18 audit already recorded 0 for all 8 legacy branches; their work was folded into the #31 line by hand, so git still sees each commit as unique. Categorization therefore rests on changed-file sets and distinctive-symbol presence in HEAD, not on patch-equivalence alone.

**Literal failures recorded**: `gh pr view 24` and `gh pr view 27` both returned `[exit code: 1] ERROR: GraphQL: Could not resolve to a PullRequest with the number of N. (repository.pullRequest)`. No data was invented for those numbers.

---

## 2. Summary table

| PR | Title (short) | State / Draft | Head SHA (12) | Base | mergeable | patch-eq / unique commits | changed files | added files: identical / differ / absent in HEAD | Category | Covering PR | Confidence |
|----|---------------|---------------|---------------|------|-----------|---------------------------|---------------|--------------------------------------------------|----------|-------------|------------|
| #12 | R9.1 durable original asset storage | OPEN / draft | `8ebeb946` | main | CONFLICTING | 0 / 57 | 38 | 0 / 3 / 17 | NEEDS_HUMAN_DECISION | — | medium |
| #21 | R9.5-C1-S2 roll ownership | OPEN / — | `7a0e0539` | main | MERGEABLE | 0 / 19 | 57 | 25 / 8 / 8 | CLOSE_SUPERSEDED | #31 | high |
| #22 | R9.5-C2-A contact sheet multi-page | OPEN / — | `d9369796` | main | MERGEABLE | 0 / 9 | 12 | 0 / 1 / 4 | CLOSE_SUPERSEDED | #31 | high |
| #23 | F-05 JniTransactionLock | OPEN / — | `ea06d3d7` | main | MERGEABLE | 0 / 2 | 3 | 0 / 2 / 0 | CLOSE_SUPERSEDED | #31 | high |
| #24 | *(does not exist)* | — | — | — | — | — | — | — | NEEDS_HUMAN_DECISION | — | high |
| #25 | M3 adaptive UI + CropSpec | OPEN / — | `0d1478c7` | main | MERGEABLE | 0 / 17 | 88 | 34 / 13 / 19 | CLOSE_SUPERSEDED | #31 | high |
| #26 | R9.7 DSH builder harness | OPEN / — | `79496861` | main | MERGEABLE | 0 / 18 | 12 | 0 / 0 / 10 | NEEDS_HUMAN_DECISION | — | medium |
| #27 | *(does not exist)* | — | — | — | — | — | — | — | NEEDS_HUMAN_DECISION | — | high |
| #28 | T03 OOM memory budget | OPEN / — | `eff0d56d` | main | MERGEABLE | 0 / 19 | 60 | 25 / 10 / 8 | CLOSE_SUPERSEDED | #31 | high |
| #29 | T05 contact sheet + Room v4 | OPEN / — | `0fe221ad` | main | MERGEABLE | 0 / 35 | 60 | 27 / 7 / 9 | CLOSE_SUPERSEDED | #31 | high |
| #30 | TASK 09 integration gate | OPEN / — | `9239126b` | main | MERGEABLE | 0 / 10 | 18 | 2 / 7 / 3 | CLOSE_SUPERSEDED | #31 | medium |
| #31 | R9.7 integration recovery | OPEN / draft | `e66db8fa` | main | MERGEABLE | 0 / 0 | 0 | — | KEEP_ACTIVE | — | high |
| #32 | R9.8-C3 manual camera | OPEN / draft | `86dfcffd` | feat/r9-7-integration-recovery | MERGEABLE | 0 / 0 | 0 | — | KEEP_ACTIVE | — | high |
| #33 | R9.8-C4 upstream research | OPEN / draft | `e56b41db` | feat/r9-7-integration-recovery | MERGEABLE | 0 / 1 | 3 | 0 / 0 / 3 | KEEP_ACTIVE | — | high |
| #34 | R9.8-C4 export memory + pool reclaim | OPEN / draft | `0e38311c` | feat/r9-8-manual-camera | MERGEABLE | 0 / 0 | 0 | — | KEEP_ACTIVE | — | high |

**Category counts** (all 15 requested numbers): `MERGE_UNIQUE_CONTENT` = 0 · `CLOSE_SUPERSEDED` = 7 · `KEEP_ACTIVE` = 4 · `NEEDS_HUMAN_DECISION` = 4.

`reviewDecision` was empty on every existing PR — no review approval was found or claimed. No CI results were fetched or fabricated in this task.

---

## 3. Per-PR rationale

### Live stack — KEEP_ACTIVE (#31–#34)

**#31 / `feat/r9-7-integration-recovery`** — draft, base `main`, head `e66db8fa`. `git cherry HEAD origin/feat/r9-7-integration-recovery` is empty; the head is an ancestor of HEAD; `git diff --stat e66db8f...origin/feat/r9-7-integration-recovery` is empty. This is the integration foundation that absorbed #21–#29 by hand. Keep active; merge order main → #31 → #32 → #34.

**#32 / `feat/r9-8-manual-camera`** — draft, base `feat/r9-7-integration-recovery`, head `86dfcffd`. Ancestor of HEAD; `git cherry` empty; diff to its own tip empty. Adds manual camera control. Keep active, stacked on #31.

**#33 / `docs/r9-8-c4-upstream`** — draft, base `feat/r9-7-integration-recovery`, head `e56b41db`. `git diff --stat e66db8f...origin/docs/r9-8-c4-upstream` → `docs/research/C4_EVIDENCE_LEDGER.md` (411 lines), `C4_UPSTREAM_COMPATIBILITY.md` (162 lines), `C4_ENGINEERING_DECISIONS.md`, total 960 insertions. All three research docs are absent from HEAD; PR body states `app/` is untouched. Independent sibling of #32; keep active, mergeable at any time after review.

**#34 / `feat/r9-8-c4-engineering`** — draft, base `feat/r9-8-manual-camera`. Owner-directive head `0e38311c` is an ancestor of HEAD; `git rev-list --left-right --count HEAD...origin/feat/r9-8-c4-engineering` → `2 0` (only the local V20-00/V20-01 docs commits are ahead). `git cherry HEAD origin/feat/r9-8-c4-engineering` → 0 commits. Keep active as the top of the stack.

### Legacy — CLOSE_SUPERSEDED (#21, #22, #23, #25, #28, #29, #30)

All seven were verified against HEAD: their production symbols and behavior are present, while the files absent from HEAD are documentation/state/test artifacts or superseded tests. Their content was folded into the #31 integration line (and carried through #34), not merged commit-for-commit.

- **#21** — 57 files; 25 added files byte-identical in HEAD. `PendingCapturePolicy` present in 4 HEAD source files; `HEAD:app/src/test/java/com/spektrashoot/app/PendingCaptureTest.kt` supersedes the added `PendingCapturePolicyTest.kt`; `MIGRATION_3_4` and schema `4.json` present. 8 absent files are `SKILLS_MANIFEST.json`, `docs/engineering/SKILL_ROUTING_LOG.md`, five historical R95 docs, and the superseded test. Prior V18 audit: "None of the remaining gaps is production code."
- **#22** — 12 files. `ContactSheetSourcePolicy`, `pageUris`, `MIGRATION_3_4` present in HEAD. Added `RoomV4MigrationTest.kt` / `RoomV4MigrationInstrumentedTest.kt` superseded by `MigrationChainNonAsciiTest.kt`, `MigrationSchemaIndexContractTest.kt`, and `FilmRollRoomMigrationInstrumentedTest.kt` (all present in HEAD).
- **#23** — 3 files. `git show HEAD:app/src/main/java/com/spektrashoot/app/render/JniTransactionLock.kt` contains the full "F-05 fix — process-level JNI transaction lock" implementation; `JniTransactionLockTest.kt` present. No added file missing from HEAD.
- **#25** — 88 files; 34 added files byte-identical in HEAD; `CropSpec`, `LabeledValueSlider`, `CameraUiState` all present in HEAD source; the 19 absent files are docs/state/test only.
- **#28** — 60 files; `MemoryBudgetController.kt` and `MemoryBudgetControllerTest.kt` present in HEAD; 25 added files identical; absent files are the same shared docs/test artifacts as #21.
- **#29** — 60 files; `app/schemas/.../4.json`, `pageUris`, `ContactSheetRepository` present; 27 identical; 8 of 9 absent files are shared docs/test state, plus `.agent-state/R97_ENGINEERING_PREVIEW_DELIVERY.md`.
- **#30** — 18 files; `CropSpec`, `JniTransactionLock`, `MemoryBudgetController`, `CameraUiState` present; only `docs/agent-harness/README.md` (cosmetic gap noted in V18 matrix) and two superseded RoomV4 tests absent. Merging this integration-gate branch would replay superseded implementations on top of #31 — `MERGE_MATRIX.md` explicitly warns: "Do not mechanically merge #30→#31." Confidence medium because of the cosmetic README gap.

### NEEDS_HUMAN_DECISION

**#12 / `feat/r9-1-camera-roll-durable-darkroom`** — draft, base `main`, `mergeable=CONFLICTING`, 38 files (5740 insertions / 2178 deletions), 0 patch-equivalent / 57 unique commits. This is the parallel "Luna" R9.1 branch. All 7 added production classes (`BuildShaPolicy`, `OperationEventRingBuffer`, `OperationEventTrace`, `ContactSheetFramePolicy`, `RollOriginalExportPolicy`, `CaptureAspectRatio`, `PostPrintToneProcessor`) are absent from HEAD by name. However, `docs/R9_UNIFIED_INTEGRATION_REPORT.md` §1 records that PR #12 was used as a *selective source only* — two gaps (INT-01 durable asset storage, INT-03 tone curves) were ported into the mainline with no merge, and HEAD has equivalent implementations (`GitHeadReader.kt`, `OperationTrace.kt`, `ExportIdentityPolicy.kt`, `DurableAssetStore.kt` present-but-differing, `PostPrintTone.kt`). `AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/BRANCH_RELATIONSHIP.md`: "PR #12 (Luna) was used as a selective source only — never merged." Because named classes differ and an owner/ChatGPT authoritative-branch decision is historically recorded as pending (`docs/R9_1_ALPHA_ACCEPTANCE.md`, `docs/R9_FINAL_REPORT.md`), this PR must not be closed unilaterally. **Human decision required**: confirm the selective port is accepted as full coverage, or choose to preserve/cherry-pick the remaining named policies.

**#26 / `feat/r97-dsh-builder-harness-contract`** — 12 files (960 insertions), 0 patch-equivalent / 18 unique. All 10 added files are absent from HEAD, including `AGENT.md`, `docs/agent-harness/*` contract docs, `scripts/dsh_harness_router.py`, and its unit tests. Neither HEAD nor the #31 branch contains the router (both only have `docs/agent-harness/R97_AUTONOMOUS_TODO.md`). PR body records `NOT_RUN` Python tests and `NOT_DEPLOYED` DSH dispatch. This is unique *tooling/docs* content, not app source, and is independent of the C1/C2/UI line. It was not absorbed by #31. **Human decision required**: decide whether the DSH builder harness is still wanted (then keep/merge it explicitly) or formally deprecated (then close with that reason). Do not label it "superseded by #31" — the evidence does not support that claim.

**#24 and #27** — `gh pr view` returned the literal GraphQL "Could not resolve to a PullRequest" error. No PR object exists; nothing to categorize beyond recording the failure. Human may confirm these numbers were never intended (e.g. #24 is referenced as a linked issue in #26's body, not a PR).

### MERGE_UNIQUE_CONTENT

None. #33 carries unique research docs, but it is a live stack member and therefore categorized `KEEP_ACTIVE` by the task's exactly-one-category rule.

---

## 4. Recommended action plan (for human approval — no action taken)

| Step | Action | Applies to | Precondition / note |
|------|--------|-----------|---------------------|
| 1 | Record this provenance report and JSON as the evidence of record | V20-09 / V20-16 | No PR mutation performed. |
| 2 | Obtain independent review of the exact #34 baseline SHA `0e38311c` | #34 | Nothing merges before this (MERGE_MATRIX.md order 0). |
| 3 | Merge in corrected stack order: `main` → #31 (`e66db8fa`) → #32 (`86dfcffd`) → #34 (`0e38311c`, retargeted) | #31, #32, #34 | Respect branch protection and real CI; #33 independent, docs-only. |
| 4 | Merge #33 independently after review | #33 | Research docs only; `app/` untouched. |
| 5 | Human posts a `Superseded by #31 integration line (folded into #34; see V20_PR_PROVENANCE.md)` comment, then closes | #21, #22, #23, #25, #28, #29, #30 | Only after steps 2–4 succeed; #30 confidence medium (cosmetic README gap). |
| 6 | Human decides explicitly on #12 | #12 | Either accept selective port as complete and close with that reason, or keep for cherry-pick of named policies. Do not auto-close. |
| 7 | Human decides explicitly on #26 | #26 | Either keep/merge the DSH harness as wanted tooling, or close as deprecated. Do not claim #31 coverage. |
| 8 | Confirm #24/#27 are non-PR numbers; no action | #24, #27 | gh errors recorded verbatim. |
| 9 | Never mechanically merge #30 into #31 | #30 | Documented trap in MERGE_MATRIX.md. |

**Hard constraints observed**: no PR comments, closures, approvals, ready-for-review changes, merges, pushes, force-pushes, or `ci.yml` edits; no Kotlin/Java/C++/Gradle/manifest/file_paths/Room-schema changes; nothing deleted. All commands were read-only except writing the two deliverables (and temporary analysis artifacts under `.agent-state/v20-pr-work/`, which are working data, not source changes).

---

## 5. Evidence index

- Raw `gh pr view` JSON and literal stderr: `.agent-state/v20-pr-work/pr-<n>.json` / `.err`
- `git cherry` outputs: `.agent-state/v20-pr-work/analysis/cherry-<n>.txt`
- `git diff --stat` outputs: `.agent-state/v20-pr-work/analysis/diffstat-<n>.txt`
- Changed-file lists: `.agent-state/v20-pr-work/analysis/files-<n>.txt`
- HEAD-vs-branch name-status: `.agent-state/v20-pr-work/analysis/head-vs-<n>.txt`
- Structured analysis: `.agent-state/v20-pr-work/analysis/report.json`, `coverage.json`, `summary.json`
- Prior claims verified: `MERGE_MATRIX.md` (Patch-Parity Audit), `docs/V18/V18_PR_REVIEW_MATRIX.md`, `docs/R9_UNIFIED_INTEGRATION_REPORT.md`, `AUDIT_HANDOFF/R9_UNIFIED_INTEGRATION/BRANCH_RELATIONSHIP.md`
