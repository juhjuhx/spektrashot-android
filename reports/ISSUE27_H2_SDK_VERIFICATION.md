# Issue #27 — H2 SDK verification (R03, 2026-11-27)

## Result: H2 WAIT_EXTERNAL (runtime native binding unavailable)

R03 ONE_SHOT line 17 specifies the correct SDK usage. The earlier R02-round6
attempt used the wrong module name (`deepseek_harness_sdk`) and wrongly concluded
"no SDK"; this run corrects that.

### Verified facts (actual commands, no fabricated proof)

| Check | Result |
|---|---|
| Isolated venv (`python3 -m venv .venv_h2`) | OK — Python 3.13.14 (>=3.10) |
| `pip index versions --pre deepseek-harness-sdk` | Official index lists 0.2.2rc2 (and older prereleases) |
| `pip install deepseek-harness-sdk==0.2.2rc2` | OK — installed sdk + runtime-bin 0.2.2rc2, pydantic 2.14.4 |
| `from deepseek_harness import DeepSeekHarness` | OK — `<class 'deepseek_harness.api.DeepSeekHarness'>` (correct import, NOT `deepseek_harness_sdk`) |
| `DeepSeekHarnessConfig` signature | provider/model/reasoning_effort/profile='sdk'/cwd/dsh_home/... |
| Authorized exact model (live `list_subagent_models`) | provider `our-free-model`, model `minimaxai/minimax-m3.1-flash` (128K) |
| `h.start()` with default DSH_HOME | FAILED — `EPERM: mkdir C:\Users\USER\.dsh\profiles\sdk` (host profile dir not writable) |
| `h.start()` with isolated `dsh_home` (writable worktree) | FAILED — `dsh: host preparation failed: No usable native binding found for node-addon-require-builtin-win32-x64-msvc` |

### Root cause of the second failure

`deepseek_harness_runtime/runtime/win-x64/` in the installed wheel contains only
`downloads.json` — no `.node` native binding and no `node-addon-require-builtin`
package. The runtime boot therefore cannot prepare its host. This is a
distribution/runtime-environment defect, not a product-code defect and not
something the Builder may patch by hand (the work order forbids rewriting vendor
runtime internals and endless SDK diagnosis).

### Decision

Per R03 ONE_SHOT line 17 — "unavailable model => H2 WAIT_EXTERNAL, use ordinary
local DSH CLI/session as Builder; no endless SDK diagnosis" — H2 is honestly
marked **WAIT_EXTERNAL**. Bounded retry budget (one root-cause retry with an
isolated DSH_HOME) was spent. No tokens/provider secrets were logged; no `.venv`
or runtime files are committed.

### Carry-forward for the operator

1. Provide an official wheel whose `runtime/win-x64` includes the
   `node-addon-require-builtin-win32-x64-msvc` native binding (or a supported
   install step that fetches it), then re-run the `h.start()` probe above.
2. Provide a writable/authorized DSH profile dir with an `sdk` profile, or confirm
   that an isolated `dsh_home` is an accepted launch mode.
3. H3/H4 remain NOT_RUN (blocked on H2 per work order).

Builder continues all product work through the ordinary local DSH harness session,
which is fully functional; H2 is not a prerequisite for product delivery.
