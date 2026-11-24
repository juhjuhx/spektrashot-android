# V20 Commercial Release Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn R9.8 Engineering Preview into a commercially distributable, signed, legally compliant SpektraShot Release Candidate with a clean main branch and a consolidated workspace.

**Architecture:** Independent slices (signing, version identity, security, licensing, local CI, PR provenance, workspace) are prepared in parallel in separate worktrees; the product-source slices (V20-02/03/04) are single-writer on `app/build.gradle.kts`, `AndroidManifest.xml`, and `file_paths.xml` so they are sequenced. Integration into main (V20-09) happens last, only after local gates and an honest review status. Signing stays `SIGNING_PENDING` until the owner supplies a production key — no production key is ever generated or committed.

**Tech Stack:** Kotlin 2.3.0 / Compose Material 3 / AGP 8.13.2 / Room 2.8.5 / CameraX 1.6.2 / C++20 + Vulkan / Gradle 8.13 / local `scripts/ci-local.sh` gate.

**Baselines (verified this session):** main `8e019467145844dc226699c2748bb3a4ead34100`; #31 `e66db8fa`; #32 `86dfcffd`; #33 `e56b41db`; #34 `0e38311c` (= current HEAD, clean, 0/0 with origin); built source `680854f9`.

---

## Owner authorization & hard boundaries

Authorized: fix confirmed defects, complete features + commercial tooling, commit/push, create/update PRs, mark gated PRs Ready for Review, merge per real dependencies, reconcile superseded PRs, update main, consolidate D:/666, continue in-product development.

Forbidden (invariant, never waive by self-authorization): fabricate independent review approval (`CODE_APPROVED`); bypass branch protection; mark CI as PASS when GitHub Actions never ran (it is `BLOCKED_BILLING`); use an unauthorized production signing key; delete user photos or uncommitted work; reset --hard / clean -fdx another worktree; claim unmeasured performance; edit `.github/workflows/ci.yml` without workflow scope; add INTERNET permission / analytics / cloud sync; add a real keystore, token, password or private photo to Git.

## Skill availability (checked this session)

- Present and used: `using-superpowers`, `writing-plans`, `verification-before-completion`.
- Present, load on demand: `subagent-driven-development`, `executing-plans`, `using-git-worktrees`, `systematic-debugging`, `test-driven-development`, `receiving-code-review`, `finishing-a-development-branch`, `open-code-review`, `addy-spec-driven-development`, `addy-incremental-implementation`, `addy-context-engineering`, `addy-code-review-and-quality`, `addy-ci-cd-and-automation`, `addy-git-workflow-and-versioning`, `addy-planning-and-task-breakdown`.
- Not in this harness: `agent-control-plane/agent-control`, `agent-control-plane/repoguard-gdad`, `codex-engineering-guardrails/code-work`, `codex-engineering-guardrails/code-verification` — **SKILL_UNAVAILABLE**, use equivalent local discipline (RepoGuard findings are treated as the review input document, never as a live tool).

---

## File structure (planned)

Product source (single-writer, on `feat/r9-8-c4-engineering` or its integration child):
- Modify `app/build.gradle.kts` — signing configs (debug / releaseCandidate / production with `SIGNING_PENDING`), version identity from a single source, BuildConfig fields.
- Create `app/signing/signing-config.example.properties` — template only, no real secrets.
- Create `scripts/sign-and-verify.sh` — takes keystore path/password/alias via env or prompt, signs unsigned RC, verifies with apksigner, emits fingerprint receipt; refuses if inputs missing.
- Create `scripts/verify-apk.sh` — signature + SHA-256 + size + embedded GIT_SHA check for any APK.
- Modify `app/src/main/res/xml/file_paths.xml` — narrow to explicit shared-output subdirectories.
- Modify `app/src/main/AndroidManifest.xml` — `allowBackup="false"`, tighten VIEW intent, keep legal image import/share.
- Create `LICENSE`, `THIRD_PARTY_NOTICES.md` (expand), `SBOM.cdx.json`, `docs/release/SOURCE_PROVENANCE.md`, `docs/release/CUSTOMER_LICENSE_NOTICE.md`.
- Create `docs/release/RELEASE_MANIFEST.json`, `docs/release/RELEASE_NOTES.md`, `docs/release/RELEASE_GATE.md`, `docs/release/SHA256SUMS`.
- Create `.agent-state/PROJECT_STATUS.json` — single machine-readable state source; other docs generated from it.
- Create `.agent-state/V20_TASK_LEDGER.json` — the machine-readable task ledger for this plan.
- Create `docs/reports/V20_ENGINEERING_REPORT.md`, `docs/reports/REPORT_TEMPLATE.md`, `docs/architecture/architecture.json`, `docs/architecture/architecture.mmd`, `docs/handoff/CLAUDE_TO_ASTRA_V20.md`.
- Create `CI_WORKFLOW_READY.patch` + `docs/release/ci.yml.ready` if workflow scope is insufficient.

Workspace (D:/666, no product-source writes):
- `D:/666/SpectraShot/` target tree per owner section 12; outputs `WORKTREE_MANIFEST.json`, `MIGRATION_LEDGER.json`, `RELOCATION_ROLLBACK.md`, `FOLDER_TREE.txt`, `INDEX.md`.

---

## Execution tasks

Task packets are in `.agent-state/V20_TASK_LEDGER.json`. Each has taskId, priority, targetOutcome, repository, branch, baseSha, dependsOn, allowedPaths, riskLevel, assignedRole, implementation, acceptanceCriteria, validation, evidenceRefs, nextExactAction.

### V20-00 Restore authoritative state (P0, L2) — IN PROGRESS
- [x] Verify worktree HEAD `0e38311`, clean, 0/0 with origin
- [x] Verify all 5 baseline SHAs are real commits; main = `8e019467`
- [x] Verify required source docs exist; read AGENTS.md / build.gradle.kts / manifest / file_paths / notices
- [x] Recreate durable goal; load required skills
- [ ] Write this plan + `V20_TASK_LEDGER.json`
- [ ] Commit plan + ledger

### V20-01 Product acceptance scope (P0, L2) — depends 00
- [ ] Write `docs/release/V20_ACCEPTANCE_SCOPE.md`: must-have / must-not / external gates, from owner sections 6–16 and AGENTS.md. No new features beyond owner scope.

### V20-02 Release signing architecture (P0, L4) — depends 01
See section 6 of owner directive. Acceptance: three named variants; production signing reads only external config; no secrets in Git; missing key => `SIGNING_PENDING` + unsigned RC + INTERNAL_TEST_ONLY debug APK; scripts executable and actually run; fingerprint receipt produced from a real sign operation using a throwaway test key (generated in /tmp, never committed) to prove the script works; the throwaway key is deleted after the test.

### V20-03 Version / build identity (P0, L3) — depends 01
- [ ] Replace `versionName = "R9.4.0-alpha"` with a single source of truth (`version.properties` or Gradle constant) producing a consistent identity across BuildConfig, APK filename, RELEASE_MANIFEST.json, UI About. `versionCode` monotonic from 14 — increment only with owner-approved release identity; default keep 14 and record `VERSION_PENDING_OWNER` if a bump is required.
- [ ] Unit test asserts BuildConfig identity fields match the manifest source; detached HEAD / plain repo / linked worktree SHA cases already covered by `GitHeadReaderTest` + `BuildConfigGitShaTest` — extend only if a gap is found.

### V20-04 Security boundary (P0, L4) — depends 01
- [ ] RG-08: narrow `file_paths.xml` from `"."` to the concrete share directories actually used. Grep all `FileProvider.getUriForFile` / `content://` callers first; do not break image share.
- [ ] RG-09: `allowBackup="false"`; keep `android:exported="true"` only on the LAUNCHER activity; for the BROWSABLE VIEW intent add a size/format-aware import path or remove BROWSABLE if no safe implementation exists. No INTERNET permission.
- [ ] Focused JVM tests for any new URI/path validation; run full local gate.

### V20-05 Licensing / SBOM (P0, L3) — depends 01
- [ ] Expand `THIRD_PARTY_NOTICES.md` from the existing 7 entries; add `LICENSE` (GPL-3.0-or-later text or exact SPDX reference with full text), `SBOM.cdx.json` (CycloneDX), `docs/release/SOURCE_PROVENANCE.md`, corresponding-source instructions, customer license notice. Mark any asset whose commercial redistribution right cannot be confirmed as `LICENSE_PENDING` and exclude it from the RC. Do not treat the private repo as delivered Corresponding Source.

### V20-06 Local CI / Actions (P0, L2) — depends 02,03
- [ ] Harden `scripts/ci-local.sh` path detection (no hardcoded user paths), identity checks, separate debug vs production signature acceptance, reject stale APKs, unified JVM/instrumentation counts, nonzero exit on failure, skip != pass.
- [ ] Attempt `gh` workflow scope check once. If insufficient, generate `CI_WORKFLOW_READY.patch` + `docs/release/ci.yml.ready` and record `CI_EXTERNAL_BLOCKED`. Never re-run an Actions job that is rejected before start.

### V20-07 Product flow acceptance (P0, L3) — depends 02,03,04
- [ ] On emulator, run minimum customer path: Launch → Camera → Capture → Roll → Develop → Darkroom → Export → Restart → Recover. Fix only confirmed defects found on that path. Keep `DEVICE_PENDING` for RAW / manual hardware / Vulkan.

### V20-08 PR provenance & legacy reconciliation (P0, L3) — depends 00
- [ ] Fetch all PR states; categorize #12/#21–#30 as covered/superseded/needed using `gh pr view`, `git cherry`, patch-id and changed-file diff against HEAD. Post `Superseded by ...` comments and close only those with evidence that their acceptance is covered by #31–#34. Never close one whose unique content is not integrated.

### V20-09 Integrate #31–#34 into main (P0, L4) — depends 06,07,08
- [ ] Choose shortest traceable strategy preserving #34 ancestry (`#34` already contains `#32` which contains `#31` per owner). Prefer merging the integration candidate to main over replaying stacked commits.
- [ ] Step A: reconcile legacy PRs. Step B: build candidate. Step C: obtain real independent review from Astra/ChatGPT on an exact SHA — until then `SELF_REVIEW_ONLY`, no self-approval. Step D: if branch protection / required checks demand GitHub CI success and CI is `BLOCKED_BILLING`, do **not** bypass; record exact blocker and keep the RC as candidate. If protection allows local CI + independent review per owner authorization, merge normally and verify expected HEAD, remote main SHA, and main tree == candidate tree. Record merge receipts.
- [ ] Owner already authorized merge; do not ask again. Missing review / check is a blocker, not a question.

### V20-10 Commercial candidate package (P0, L2) — depends 05,09
- [ ] Build `SpektraShot-Commercial-RC/` per owner section 16 with correct APK naming (`UNSIGNED_SIGNING_READY` / `INTERNAL_TEST_ONLY` / `PRODUCTION_SIGNED`), receipts, guides, licenses, SBOM, manifest, SHA256SUMS. Mark `CONDITIONAL_RC` or `SIGNING_PENDING` if any formal-acceptance gap remains; never claim `COMMERCIAL_RELEASE_ACCEPTED`.

### V20-11 D:/666 physical consolidation (P0, L3) — depends 00
- [ ] Inventory first (`git worktree list --porcelain`, sizes, dirty files, writers). Preserve all dirty/untracked content and backups with verified SHA-256. Use `git worktree move`/repair; never force-delete. Target tree per owner section 12, adjusted to what actually exists — no empty shell folders. Output the 5 required manifest files. If a move is risky, leave the original path and record why.

### V20-12 Post-migration build path acceptance (P0, L2) — depends 11
- [ ] Re-run local CI from the consolidated path; verify signing scripts no longer depend on old absolute paths; verify DSH can resume from the new path.

### V20-13–V20-18 (P1) — after all P0
- [ ] 13 product status + architecture single-source docs (`PROJECT_STATUS.json` as source for roadmap/defects/merge matrix/build index/progress/handoff).
- [ ] 14 cohesion/coupling improvements limited to confirmed lifecycle/resource issues; no rewrite.
- [ ] 15 OpenCodeReview on final diff if a provider exists; else `SELF_REVIEW_ONLY` with rule file + SHA saved.
- [ ] 16 Claude→Astra handoff prompt (`docs/handoff/CLAUDE_TO_ASTRA_V20.md`).
- [ ] 17 engineering report + report template + architecture.json/.mmd + delivery index.
- [ ] 18 next-stage autonomous TODO (only after 17).

---

## Verification economy

Focused test + commit per small slice; full `scripts/ci-local.sh` only at cross-module milestones and formal RC. Never re-run the same full gate on the same SHA twice without new product change. Formal RC requires real artifact + source SHA + signature status + functional acceptance.

## Self-review (writing-plans)

Every owner section 6–19 maps to a task above. No TBD placeholders in executable steps; the detail for signing/scripts/security is specified in owner sections reproduced in V20-01 scope doc and expanded at implementation. Types/names: `SIGNING_PENDING`, `INTERNAL_TEST_ONLY`, `UNSIGNED_SIGNING_READY`, `PRODUCTION_SIGNED`, `PROJECT_STATUS.json` used consistently. External gates remain open until evidence exists.
