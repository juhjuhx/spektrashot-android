# KNOWN_ISSUES — 2026-11-05T20:51:00+08:00

| ID | Severity | Issue | Status / Evidence |
| --- | --- | --- | --- |
| K-01 | ~~P0~~ **RESOLVED** | Identity conflict (X200 Rust vs SpektraShot Kotlin). | Human chose **SpektraShot R9 整合** (m08036); X200 directive retracted for this session. |
| K-02 | ~~P0~~ **RESOLVED** | `NO_MORE_WRITES` gate. | Human confirmed Luna handoff; single-writer established (m08036). |
| K-03 | P1 **OPEN** | Workflow push `BLOCKED_BY_PERMISSION`. | `gho_` OAuth scopes `gist, read:org, repo`, no `workflow`. `.github/workflows/ci.yml` PUT → 404. Human chose to keep blocked. Local `integration/ci_androidtest_step.yml` + `.patch` provided; exact GitHub web-UI steps in `integration/CI_ANDROIDTEST_STEP_README.md`. One-time re-auth (m04701) available, non-blocking. |
| K-04 | ~~P1~~ **RESOLVED** | Stale PR15 baseline `71320ac`. | Integration based on live `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e`. |
| K-05 | P1 **OPEN** | Parallel-work overlap. | PR #12 (draft, Luna) / #13 / #14 / #15 all OPEN against unchanged main `31b6c2b3d`. Owner/ChatGPT must choose the authoritative R9.1 branch. No unilateral merge. |
| K-06 | P2 **PARTIAL** | Two genuine gaps: RGB curves + CI androidTest step. | RGB curves **CLOSED** (INT-03). CI step **OPEN on remote** (K-03), locally verified. |
| K-07 | P2 **OPEN (intentional)** | Two pre-existing uncommitted local files preserved. | ` M .github/workflows/ci.yml`, `?? SPEKTRASHOT_R8_建制報告.md` — untouched, not cleaned (m08000 §3 / V3.2-A §3). |
| K-08 | P2 **NEW** | `INT-05 DEFERRED`: Luna `BuildShaPolicy` short-hex Git SHA + 9 Luna test files unevaluated. | One event protocol only (mainline `OperationTrace`); needs a separate contract decision. |
| K-09 | P2 **NEW** | `copyFaultHook` test seam exists in production `save()` signature. | Default `null`, never set outside JVM tests; documented as test-only. No behavior change in production. |

## Explicitly NOT done (no false completion claims)
- No merge/close/force-push of PR #12–15; main NOT rewritten.
- Remote CI workflow NOT updated; no claim of `DEVICE_VERIFIED`.
- No Luna class/processor copied wholesale; no second tone/Bitmap pipeline.
- No fabricated performance numbers.
