# INTEGRATION_DECISIONS — executed, with rationale

| Decision | Reason | Risk if wrong |
| --- | --- | --- |
| **Keep ONE `DurableAssetStore` (mainline contract).** | Luna `DurableAssetStore.kt` is a `class` returning `Result.Stored/Failed`; mainline is an `object` returning `DurableSaveResult.Success/Failure` and `FilmRollUseCase`/11 CI-verified tests depend on `canCommit(result, cacheRoot)`. Two stores would be a duplicate source of truth (m08000 §6, AGENTS.md §3/§4). | Porting Luna class would break frame commit gating and R9.1 P0-02. |
| **No `SCHEMA_VERSION` bump for RGB curves.** | `FilmRecipe.postPrintToneJson` is an opaque string; new rgb arrays live inside `PostPrintTone.toJsonString()` with `optJSONArray ?: emptyList()` defaults. Old recipes load neutral R/G/B. Bumping schema 6→7 would force a migration for no data-shape change. | Unnecessary Room/recipe migration; old recipes could fail to load. |
| **No second tone processor.** | m08000 §7: film edge/date/border are Output Composition, not a parallel Bitmap pipeline. `PostPrintToneRenderer.apply` → `PostPrintTonePolicy.applyToPixels` is the single pure tone math used by BOTH Darkroom preview and `BatchDevelopmentCoordinator` whole-roll export. | Duplicated math → preview/export drift, R8-F10-style global-result confusion. |
| **Base on live PR15 head `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e`.** | Directive baseline `71320ac` was stale by 2 commits (GATE `1f8dab9` + docs `18f5628`). Compare API confirmed `main→PR13→PR14→PR15` linear; `PR12→PR15` diverged ahead 14 / behind 57. | Rebuilding from stale SHA would discard the version-13 GATE and final docs. |
| **Do NOT push `.github/workflows/ci.yml`.** | `gho_` OAuth token scopes `gist, read:org, repo` — no `workflow`; API PUT of workflow path returns 404. Human chose to KEEP `BLOCKED_BY_PERMISSION` (m08036). | Claiming "workflow updated" while remote HEAD lacks the step is a false completion claim. |
| **Do NOT merge/close/force-push PR #12–15; do NOT rewrite main.** | m08000 §2/§13. Four PRs remain OPEN; main `31b6c2b3d` unchanged. | Destructive to the owner’s parallel work. |

## Self-reference handling (m08000 §14)
Two fields in `.agent-state/R9_RUN_STATE.json`:
`lastVerifiedCodeCommit=1f8dab9385504dcd48d06b3dcecc49c8ea358e20` (R9.3 GATE),
`handoffDocsCommit=18f5628b8b9a93cffe49a66319fe9cb16d49eb2e` (docs checkpoint). The integration code commit is
`integrationCodeCommit=0d2d180fc9f9e03a9e1a709a58b277badebdd16e`; `integrationHandoffCommit` is left as a status
marker rather than a fabricated self-referential SHA. No third commit is created merely
to record its own SHA.
