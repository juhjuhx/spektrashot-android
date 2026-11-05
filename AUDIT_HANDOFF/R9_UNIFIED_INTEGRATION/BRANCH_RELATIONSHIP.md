# BRANCH_RELATIONSHIP — GitHub Compare API, read-only (re-verified 2026-11-05T20:51:00+08:00)

| Compare | status | ahead_by | behind_by | meaning |
| --- | --- | --- | --- | --- |
| main→PR13 | ahead | 6 | 0 | PR13 is a linear descendant of main |
| PR13→PR14 | ahead | 3 | 0 | PR14 stacks on PR13 |
| PR14→PR15 | ahead | 5 | 0 | PR15 stacks on PR14 (docs/GATE commits beyond stale baseline) |
| main→PR12 | ahead | 57 | 0 | PR12 is a **separate** branch from main |
| PR12→PR15 | **diverged** | 14 | 57 | PR12 is NOT an ancestor of PR15 |

Ruling 1 (m08000 §4): base the integration on the **live** PR15 head `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e`,
NOT the stale directive baseline `71320ac0808c`. Verified `git log --oneline -4`:
`18f5628 docs / 1f8dab9 GATE / 61fa6be Ultra HDR / 71320ac MaxRes`.

PR #12 (Luna) was used as a **selective source only** — never merged. All four PRs
remain OPEN against unchanged main `31b6c2b3d`; no unilateral merge, no force push.
