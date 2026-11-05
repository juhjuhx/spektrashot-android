# BASELINE_MANIFEST — verified 2026-11-05T20:51:00+08:00

## Session identity (fresh `pwd -P` + `git remote -v`)
- `pwd -P` = `/d/666/spektrashot-canonical` (Windows host, D: drive)
- `git remote origin` = `https://x-access-token:***@github.com/juhjuhx/spektrashot-android.git` (credential redacted)
- Repo markers present: `settings.gradle.kts`, `app/build.gradle.kts`, `AGENTS.md`
- Rust/Slint/X200 markers ABSENT: `Cargo.toml`, `SPEC.md`, `PLAN.md`
- `/Users/huang/Desktop/X200 Pro camera App` ABSENT on this host
- local branch: `integration/r9-unified-owner-handover-20261105`

## Ref SHAs
| Ref | SHA |
| --- | --- |
| main | `31b6c2b3d9e89ae7d0420dfba5f431768639f744` |
| PR12 (Luna, draft) | `8ebeb946c2712ba785862b576a01bdf16ab294ef` |
| PR13 (R9.1) | `a6a73c0365c287bb3adc47b639756442842ddc8a` |
| PR14 (R9.2) | `90a3287a950126d1101a6a1e9f44942fff42f646` |
| PR15 live head (integration base) | `18f5628b8b9a93cffe49a66319fe9cb16d49eb2e` |
| **Commit A (code+tests+ledger)** | `0d2d180fc9f9e03a9e1a709a58b277badebdd16e` |
| **Commit B (this audit+state+report)** | see `git log -1` on the branch (self-referential SHA is intentionally NOT hardcoded; m08000 §14) |
| DRAFT PR | https://github.com/juhjuhx/spektrashot-android/pull/16 |
| CI run / status | `42028971227` SUCCESS (code head `0d2d180`) + `42031926354` SUCCESS (final head `99fbe2f`) |

`INTEGRATION_DECISIONS.md` §Self-reference: two-field SHA in R9_RUN_STATE.json =
`lastVerifiedCodeCommit=1f8dab9385504dcd48d06b3dcecc49c8ea358e20` (R9.3 GATE, product/build)
and `handoffDocsCommit=18f5628b8b9a93cffe49a66319fe9cb16d49eb2e` (docs checkpoint). The integration commits are
recorded separately (`integrationCodeCommit`, `integrationHandoffCommit`) so the
handoff never needs a third self-referential commit.

## Pre-existing uncommitted files (preserved, NOT committed)
```
 M .github/workflows/ci.yml            (workflow-scope blocked; never staged)
?? SPEKTRASHOT_R8_建制報告.md          (legacy report; not part of R9)
```

## Version
`app/build.gradle.kts:19-20` → `versionCode = 13`, `versionName = "R9.3.0-alpha"`.
The integration is additive; no version bump was required for INT-01/03.
