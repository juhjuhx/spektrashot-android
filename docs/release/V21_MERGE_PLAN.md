# SpektraShot V21 — Merge Execution Plan

> **Product source SHA for review: `e54d7ed0f12b406eeee0b2b513af9917e5b5d342`**
> This is the tree the gate certified and the APK and Corresponding Source were
> built from. The branch tip may advance with documentation-only commits; review
> and merge the product source tree.
>
> Branch: `feat/r9-8-c4-engineering`
> `main` baseline: `8e019467145844dc226699c2748bb3a4ead34100`
> Status: **MERGE HELD — real independent review required.**

## Why this file replaces `V20_MERGE_PLAN.md`

`V20_MERGE_PLAN.md` told the reader to merge `9d93b42` and expect main to become
`15b629d`. Both were true when written. Neither is true now: the token removal
changed product source, so `9d93b42` is a tree that ships a live credential. A
reviewer following the old plan would have merged the wrong commit — and the one
thing worse than no plan is a confident plan that is stale.

That file is kept for history. This one is authoritative.

## 1. Verified topology (git facts, 2026-11-25)

- `origin/main` = `8e019467` **is** an ancestor of the candidate. 219 commits sit
  between them.
- The candidate linearly contains, as ancestors: #31 head (`e66db8fa`), #32 head
  (`86dfcffd`), and the pre-V20 #34 head (`0e38311`). The product stack is already
  integrated; no cherry-pick or rebase of #31/#32/#34 content is needed.
- #33 (`docs/r9-8-c4-upstream`, `e56b41db`) is **not** an ancestor, but
  `git diff --name-status HEAD origin/docs/r9-8-c4-upstream --diff-filter=A` is
  **empty** — its three research documents were integrated at `4c4a76b`. Nothing
  from #33 remains to merge.
- The 7 legacy PRs (#21/#22/#23/#25/#28/#29/#30) were closed with per-branch
  evidence: each had 0 production files not already in HEAD.
- #12 (Luna) and #26 (DSH harness) remain open pending an owner decision.

## 2. Branch protection / checks

- `gh api .../branches/main/protection` → **403** "Upgrade to GitHub Pro or make
  this repository public". There is no protection rule to bypass; the gate is the
  owner's review requirement.
- GitHub Actions has **never run** (`BLOCKED_BILLING`). There is no required CI
  check to satisfy. `docs/release/ci.yml.ready` and `CI_WORKFLOW_READY.patch` are
  prepared and cannot be pushed: the token has `gist/read:org/repo`, not `workflow`.
- All four live PRs are marked Ready for Review. All show empty `reviewDecision`.

## 3. Merge sequence — run only after a real `CODE_APPROVED` on `e54d7ed`

The candidate already contains main plus every product change, so this is a single
fast-forward. Per-PR merges would be no-ops or duplicates.

```bash
# 0. Confirm review state and that the APK matches the receipt
gh pr view 34 --json reviewDecision,mergeable,headRefOid
#   reviewDecision must be APPROVED, mergeable MERGEABLE
python3 scripts/emit_release_manifest.py --check   # must print OK, exit 0

# 1. Fast-forward main to the reviewed candidate
git fetch origin
git checkout main && git pull --ff-only origin main
git merge --ff-only e54d7ed0f12b406eeee0b2b513af9917e5b5d342
#   expected: main HEAD == e54d7ed0f12b406eeee0b2b513af9917e5b5d342

# 2. Push and verify the remote tree matches
git push origin main
git rev-parse origin/main                          # must equal e54d7ed...
git diff --stat origin/main e54d7ed0f12b406eeee0b2b513af9917e5b5d342   # must be empty

# 3. Post-merge gate — the gate has only ever run on a branch.
#    A green receipt on main is a different claim and must be earned, not inherited.
bash scripts/ci-local.sh
```

Step 3 is not optional. Every receipt in this repository was produced on
`feat/r9-8-c4-engineering`; none describes `main`.

## 4. After the merge

| Step | Action |
|---|---|
| 4.1 | Close #34 with the merge commit SHA. |
| 4.2 | #12 (Luna) — owner decision: ported-and-closeable, or a missing behaviour? |
| 4.3 | #26 (DSH harness) — owner decision: does non-product tooling ship in this GPL repo? |
| 4.4 | Record the merge receipt in `.agent-state/` and update `PROJECT_STATUS.json`. |
| 4.5 | Rebuild the delivery package from `main`, not from the branch. |

## 5. What this plan deliberately does not do

- No force push. No history rewrite. No `--no-verify`.
- No self-approval. `SELF_REVIEW_ONLY` is not `CODE_APPROVED` and the audit that
  found 15 defects was a defect hunt, not an approval.
- No claim that the merge is safe because the gate is green. The gate proves what
  it tests; a physical device, a production signature, and CI execution are all
  still outstanding.
