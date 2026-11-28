> **SUPERSEDED — do not execute this file.** It targets `9d93b42` and expects
> main to become `15b629d`. The token removal moved the product source; `9d93b42`
> ships a live credential. Use `docs/release/V21_MERGE_PLAN.md`.
> Kept for history only.

# SpektraShot V20 — Merge Execution Plan & Review Packet

> Product source SHA for review (immutable APK/CSP source): **9d93b42abbadebcece92b1a5e55b65c8dd0fdf8f**
> Branch tip may advance with documentation-only commits; review/merge the product source tree.
> Branch: `feat/r9-8-c4-engineering` (pushed, 0/0 sync)
> main baseline: `8e019467145844dc226699c2748bb3a4ead34100`
> Status: **MERGE HELD — independent review (Astra/ChatGPT) required.**
> Owner authorized merge, but explicitly gated it on real independent review with no fabricated `CODE_APPROVED`. In this harness the review channel is unavailable (`SELF_REVIEW_ONLY`), so the merge is recorded as `BLOCKED_EXTERNAL_REVIEW`, not skipped and not self-approved.

## 1. Verified topology (git facts, 2026-11-24)

- `main` = 8e019467 is an ancestor of the candidate HEAD.
- The candidate contains, as ancestors: #31 head `feat/r9-7-integration-recovery` (e66db8fa), #32 head `feat/r9-8-manual-camera` (86dfcff), and the pre-V20 #34 head (0e38311). So the live product stack is already linearly integrated in the candidate — no cherry-pick or rebase of #31/#32/#34 content is needed.
- #33 (`docs/r9-8-c4-upstream`, e56b41db) is independent upstream research documentation, NOT an ancestor of HEAD. Its 3 research docs (~960 insertions) are the only live PR content not in the candidate.
- The 7 legacy PRs (#21/#22/#23/#25/#28/#29/#30) have their production content present in HEAD; `.agent-state/V20_PR_PROVENANCE.json` categorizes them CLOSE_SUPERSEDED. #12 (Luna) and #26 (DSH harness) need explicit human decisions.

## 2. Branch protection / checks reality

- `gh api .../branches/main/protection` → **403** "Upgrade to GitHub Pro or make this repository public". There is no branch protection to bypass; the gate is the owner's review requirement, not a GitHub rule.
- GitHub Actions has never run (`BLOCKED_BILLING`). There is no required CI check to satisfy; `docs/release/ci.yml.ready` + `CI_WORKFLOW_READY.patch` are prepared but cannot be pushed (gh token scopes: gist/read:org/repo, no `workflow`).
- All four live PRs were marked **Ready for Review** this cycle (reversible). All still show empty `reviewDecision`.

## 3. What has been done this cycle (authorized, reversible)

- Pushed V20 code to `feat/r9-8-c4-engineering` (HEAD 15b629d, 0/0 vs origin).
- Marked #31, #32, #33, #34 Ready for Review.
- Produced the review packet below and the Claude→Astra handoff (`docs/handoff/CLAUDE_TO_ASTRA_V20.md`, built in V20-16).

## 4. Merge sequence — to be executed by a human/Astra after CODE_APPROVED on 15b629d

Because the candidate already linearly contains main→#31→#32→#34 plus V20 work, the safe sequence is a single fast-forward of main to the candidate, not per-PR merges (per-PR merges after the fact would be no-op or duplicate). Execute only after an independent CODE_APPROVED on the exact SHA:

```
# 0. Verify review + gate state
gh pr view 34 --json reviewDecision,mergeable,headRefOid   # reviewDecision must be APPROVED
sha256sum <candidate APK>                                  # must match receipt of record

# 1. Fast-forward main to the reviewed candidate
git fetch origin
git checkout main && git pull --ff-only origin main
git merge --ff-only 9d93b42abbadebcece92b1a5e55b65c8dd0fdf8f
# expected main HEAD after merge == 15b629d650a205b9d07986bd18f0e629d207dee1

# 2. Verify remote main tree == candidate tree
git push origin main
git rev-parse origin/main                                   # must equal the reviewed commit
git diff --stat origin/main 15b629d                         # must be empty

# 3. Post-merge gate (Local CI, since Actions can't run)
bash scripts/ci-local.sh                                    # ALL GATES PASSED expected

# 4. Close superseded PRs with a comment (do not delete branches)
#    #21 #22 #23 #25 #28 #29 #30 -> "Superseded by V20 integration on main (15b629d)"
#    #12 / #26 -> explicit human decision only

# 5. #33 (independent research docs) -> separate human decision / independent PR to main
```

## 5. Review packet contents (for Astra/ChatGPT)

- Candidate SHA / base / full V20 diff: this document + `.agent-state/V20_TASK_LEDGER.json`.
- P0 evidence: Local CI receipt of record `ci-receipt-20261124-174337.json` (JVM 1080/1080, native 4/4 symbols, debug signed, release unsigned SIGNING_PENDING, negative suite 9/9).
- Product acceptance: `docs/release/V20_PRODUCT_ACCEPTANCE.md` (CONDITIONAL_PASS, emulator E2E).
- Signing/licensing: `signing/SIGNING_GUIDE.md`, `docs/release/ci.yml.ready`, `LICENSE`, `SBOM.cdx.json`, `THIRD_PARTY_NOTICES.md`.
- Provenance: `.agent-state/V20_PR_PROVENANCE.json` + `docs/release/V20_PR_PROVENANCE.md`.
- Independent release-audit findings: to be appended by the release-audit subagent (this cycle).

## 6. What this plan does NOT establish

- No independent `CODE_APPROVED` exists yet; the merge is deliberately not executed.
- GitHub Actions has not run; CI status stays `BLOCKED_BILLING`.
- Physical device acceptance (X200 Pro / MIAD01) is `DEVICE_PENDING`.
- RAW/manual hardware and Vulkan/ART-OOM performance are `UNMEASURED`.
- This is an INTERNAL engineering candidate; no customer release is claimed.
