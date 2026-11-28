# Claude → Astra independent review handoff — SpektraShot V20

> You are the independent reviewer (Astra / ChatGPT). Verify everything against the GitHub source directly; do not treat this document or the engineering agent's own reports as proof. This document is a review *request*, not an approval.

## 1. Owner goal & authorization

Owner directive (session 2026-11-24): complete **SpektraShot V20 — Commercial Release Closure & Autonomous Engineering**. North Star: a maintainable, formally-signed, legally-distributable Android digital-film camera product ready for customer acceptance. The engineering agent is authorized to implement, commit, push, open/update PRs, mark PRs Ready for Review, and merge — **but merge is gated on a real independent `CODE_APPROVED` from you**. The agent must not self-approve, fabricate review, bypass branch protection, mark unrun CI as PASS, use an unauthorized production key, or delete user photos/uncommitted work.

## 2. Review target (exact SHAs)

| Item | Value |
|------|-------|
| Repository | `juhjuhx/spektrashot-android` (private) |
| main baseline | `8e019467145844dc226699c2748bb3a4ead34100` |
| Candidate branch | `feat/r9-8-c4-engineering` |
| Product source SHA (review anchor) | `9d93b42abbadebcece92b1a5e55b65c8dd0fdf8f` — the exact tree the RC APK and Corresponding Source were built from; this is the immutable review target |
| Branch tip | `feat/r9-8-c4-engineering` tip may advance with documentation-only commits; review the product source SHA above, not a moving tip |
| PRs marked Ready for Review | #31 (e66db8fa), #32 (86dfcffd), #33 (e56b41db), #34 (head = candidate branch) |
| All PRs `reviewDecision` | empty — no independent approval exists yet |

Topology verified: `main → #31 → #32 → #34 → V20` is linear; the candidate already contains #31/#32/#34 heads as ancestors. #33 is independent upstream-research docs. Branch protection API returns 403 (free private tier) — no GitHub rule blocks merge; the gate is the owner's review requirement.

## 3. P0 changes to review

- **V20-02/03 signing + identity** (`app/build.gradle.kts`, `version.properties`, `signing/`): 3 build identities (debug/internalQa INTERNAL_TEST_ONLY; release UNSIGNED/SIGNING_PENDING unless external `SPEKTRASHOT_SIGNING_PROPERTIES`). versionName `R9.8.0-rc`, versionCode 14, `BuildConfig` fields GIT_SHA/PRODUCT_NAME/VERSION_CHANNEL/SIGNING_STATE. Check for: duplicate BuildConfig fields, release accidentally debug-signed, missing fields causing Kotlin runtime issues, versionCode monotonicity.
- **V20-04 security** (`AndroidManifest.xml`, `res/xml/file_paths.xml`, `res/xml/data_extraction_rules.xml`): FileProvider whole-tree roots narrowed to 9 explicit dirs; `allowBackup=false`; removed WRITE_MEDIA_IMAGES + BROWSABLE `image/*` VIEW filter. Check every `FileProvider.getUriForFile` caller is still covered by a narrowed path (a missing path = runtime crash), and that MediaStore save still works without WRITE_MEDIA_IMAGES.
- **V20-05 licensing** (`LICENSE`, `THIRD_PARTY_NOTICES.md`, `SBOM.cdx.json`): GPL-3.0-or-later, CC BY-SA 4.0 spectral profiles, 139-component CycloneDX SBOM. Check SHA/license authenticity, CC BY-SA attribution, Corresponding Source obligation, no private-repo-as-delivered-source error.
- **V20-06 CI** (`scripts/ci-local.sh`, `docs/release/ci.yml.ready`, `CI_WORKFLOW_READY.patch`): signature policy debug=required / release=optional; negative suite 9/9 fail closed. Actions cannot run (`BLOCKED_BILLING`, no workflow scope); local CI is the evidence source.
- **V20-07 product acceptance** (`docs/release/V20_PRODUCT_ACCEPTANCE.md`): emulator E2E minimum customer path, CONDITIONAL_PASS.
- **V20-08/09 provenance + merge** (`.agent-state/V20_PR_PROVENANCE.json`, `docs/release/V20_MERGE_PLAN.md`).

## 4. Evidence

- Local CI receipt of record: `.agent-state/artifacts/ci-local/ci-receipt-20261124-174337.json` — exit 0, 6 gates PASS, JVM 1080/1080 (0 fail/err/skip), native 4/4 symbols 20.7 MB, debug APK signed, release unsigned SIGNING_PENDING, negative suite 9/9.
- Product acceptance: `docs/release/V20_PRODUCT_ACCEPTANCE.md`, artifacts `artifacts/v20/v20_01_preview.png`, `v20_02_exported.jpg` (exported JPEG SOI/EOI valid, decodes 464x696 RGB, sha256 `09afe241aee064995084d57d5fb856a2a77a2eadfdf25fec4636cebde2cfa1c4`).
- Task ledger / plan: `.agent-state/V20_TASK_LEDGER.json`, `docs/superpowers/plans/V20_COMMERCIAL_CLOSURE.md`.
- Independent release-audit findings: appended by the release-audit subagent in this cycle (see review packet).

## 5. Open gaps you must weigh (do not treat as resolved)

- **SELF_REVIEW_ONLY**: no independent approval until you issue one.
- **DEVICE_PENDING**: no X200 Pro / MIAD01 physical device; RAW/DNG + true manual hardware untested.
- **UNMEASURED**: Vulkan/native perf, high-memory ART-OOM limits.
- **BLOCKED_BILLING**: GitHub Actions never ran; Local CI only.
- **SIGNING_PENDING**: no production key; release is unsigned; do not pass an internal-test APK as a customer release.

## 6. Exact review decisions requested

Return one of:
- `CODE_APPROVED` on product source SHA `9d93b42` (only if you verified the source and find no P0/P1 defect);
- `CHANGES_REQUIRED` — for each finding: `Finding / Source SHA / File:Line / Risk (P0/P1/P2) / Fix scope / Regression test`;
- `REVIEW_PARTIAL` — state exactly what you could not verify.

If evidence is insufficient, say so explicitly rather than granting unconditional approval. Fix-and-re-review will happen on the new SHA only.
