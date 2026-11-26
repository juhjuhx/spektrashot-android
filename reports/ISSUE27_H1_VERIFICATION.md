# Issue #27 — H1 verification on the real Windows DSH host

Status: `IMPLEMENTED_AND_VERIFIED` (harness contract only; no production APK change)
Verified: 2026-11-27 (Asia/Taipei)
Worktree: `D:/666/SpectraShot/worktrees/r97-dsh-harness`
Branch: `feat/r97-dsh-builder-harness-contract`
HEAD at verification: `794968610af242a162af404353219052c6d24709`

## Purpose

Close the H1 gate from Issue #27 with **real host evidence** (not a pasted summary):
Python 3.10+ unittest suite, fail-closed route on an unavailable/stale model,
a successful route from a freshly validated exact provider/model catalog, and a
checkpoint/resume round-trip with content digest + real Git HEAD.

## Commands actually executed and results

1. Offline contract suite (actual host, Python 3.13.14):
   `python3 -m unittest discover -s scripts/tests -v`
   → `Ran 10 tests ... OK` (10/10, 2.060s). No test failure to repair.

2. Fail-closed route with the stale worktree-root catalog
   (`model_profiles.local.json`, `checkedAt=2026-11-12`, alias model `combo:1`):
   `choose_model(task, local_catalog)`
   → `ContractError: ROUTING_BLOCKED: no fresh, eligible, quota-ready exact provider/model`.
   This is correct: a >24h-old catalog and an alias (not an exact `provider/model`) must not route.

3. Successful route from a freshly validated catalog. Exact model IDs were obtained
   from the live DSH model catalog this session (`list_subagent_models`,
   provider `our-free-model`), e.g. `our-free-model/minimaxai/minimax-m3.1-flash`
   (128K context). With `checkedAt = now`, `health=ready`, `quota=ok`:
   → route winner `our-free-model/minimaxai/minimax-m3.1-flash`, tier 2, `maxSlices=1`.

4. Checkpoint/resume round-trip with the **real worktree HEAD**
   (`794968610af2...`):
   `checkpoint(handoff, store)` → `resume(store, taskId)`
   → `headSha` preserved, `sourceCheckpointSha256 == sha256(canonical_bytes(payload))`,
     `requiresBootReconcile=true`, and a second `resume` is byte-identical
     (deterministic across a simulated fresh DSH session).

## Hygiene fix committed with this report

`.gitignore` now also excludes the worktree-root `/model_profiles.local.json`.
The file is operator-local (no credentials, but exact model routes and a freshness
timestamp) and was previously untracked-but-visible; adding the rule is defense in
depth so a future `git add -A` cannot commit it. The `.agent-state/harness/...`
runtime exclusions remain unchanged.

## Gate verdict

H1 = `IMPLEMENTED_AND_VERIFIED` for the routing/checkpoint contract on this host.
H2/H3/H4 (official DSH SDK one-shot, long-cycle rotation, memory durability) remain
`NOT_RUN` pending an operator-configured exact model + `DSH_HOME`; this report does
not claim them. No production APK, no main merge, no self-approval.

## Next exact action (H2)

An operator supplies a validated exact `provider/model/reasoningEffort` and explicit
`DSH_HOME`; then run ONE real one-shot coding task through the official SDK in an
isolated worktree and verify the committed code with its focused tests.
