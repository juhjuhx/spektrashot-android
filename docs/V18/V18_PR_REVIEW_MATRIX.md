# V18 PR Review Matrix

**Date**: 2026-11-17
**Repository**: `juhjuhx/spektrashot-android`
**HEAD under review**: `1263e0a9fda1b25f4c845e8cfc65766a11f3bf6b` on `feat/r9-8-c4-engineering`

---

## Headline

**No PR in this repository has been independently approved.** `reviewDecision` is empty on all thirteen of them. Nothing here is mergeable on the strength of this document alone — this document reports *state*, not *approval*.

---

## The stacked reality

The PRs are not a flat list against `main`. They form a chain:

```
main
 └── #31  feat/r9-7-integration-recovery        (draft, MERGEABLE)
      ├── #32  feat/r9-8-manual-camera          (draft, MERGEABLE)
      │    └── #34  feat/r9-8-c4-engineering    (draft, MERGEABLE)  ← current work
      └── #33  docs/r9-8-c4-upstream            (draft, MERGEABLE, independent)
```

`#33` is a sibling of `#32`, not a descendant, and can land independently.

### Branch / head / base

| PR | Head branch | Base | Head SHA | Draft | Mergeable | reviewDecision |
|----|-------------|------|----------|-------|-----------|----------------|
| #34 | `feat/r9-8-c4-engineering` | `feat/r9-8-manual-camera` | `1263e0a9` | yes | MERGEABLE | *(empty)* |
| #33 | `docs/r9-8-c4-upstream` | `feat/r9-7-integration-recovery` | `e56b41db` | yes | MERGEABLE | *(empty)* |
| #32 | `feat/r9-8-manual-camera` | `feat/r9-7-integration-recovery` | `86dfcffd` | yes | MERGEABLE | *(empty)* |
| #31 | `feat/r9-7-integration-recovery` | `main` | `e66db8fa` | yes | MERGEABLE | *(empty)* |

Note: `#34`'s remote head is `1263e0a9`, but the V18 recovery work (gate hardening, state files, this document set) is **local only** and not yet pushed at the time of writing. The remote head will advance on push; this matrix will then be stale by one commit and should be re-read from `gh pr view 34` rather than trusted from here.

---

## Legacy PRs — the mechanical-merge trap

PRs #21, #22, #23, #25, #26, #28, #29, #30 are all `base: main`, all OPEN, all MERGEABLE. It is tempting to merge them in sequence. **Do not.**

Their work was folded into the `feat/r9-7-integration-recovery` line by hand, not by merging. Verified with `git cherry HEAD origin/<branch>`, which reports whether a commit is patch-equivalent to something already in HEAD:

| PR | Branch | Patch-equivalent to HEAD | Unique commits | Verdict |
|----|--------|--------------------------|----------------|---------|
| #21 | `feat/r9-5-c1-s2-roll-ownership` | **0** | 19 | Not merged; carries unique work |
| #22 | `feat/r9-5-c2-a-contact-sheet` | **0** | 9 | Not merged; carries unique work |
| #23 | `feat/r9-5-c2-b-jni-serialization` | **0** | 2 | Not merged; carries unique work |
| #25 | `feat/r9-6-m3-adaptive-ui` | **0** | 17 | Not merged; carries unique work |
| #26 | `feat/r97-dsh-builder-harness-contract` | **0** | 18 | Not merged; carries unique work |
| #28 | `feat/r9-7-t03-oom-memory-budget` | **0** | 19 | Not merged; carries unique work |
| #29 | `feat/r9-7-t05-roll-develop-export` | **0** | 35 | Not merged; carries unique work |
| #30 | `feat/r9-7-integration-gate` | **0** | 10 | Not merged; carries unique work |

**Zero** patch-equivalent commits anywhere. Every legacy branch still holds commits that exist nowhere in HEAD. Merging them mechanically would re-introduce superseded implementations on top of the corrected ones — the exact failure mode the earlier merge plan risked.

### File-level parity

Measured as `git diff --name-only <merge-base>..origin/<branch>` compared against the same paths in HEAD:

| PR | Files touched | Identical in HEAD | Differing | Absent from HEAD |
|----|---------------|-------------------|-----------|------------------|
| #21 | 57 | 32 | 17 | 8 |
| #22 | 12 | 0 | 8 | 4 |
| #23 | 3 | 0 | 3 | 0 |
| #25 | 88 | 43 | 26 | 19 |
| #26 | 12 | 0 | 2 | 10 |
| #28 | 60 | 32 | 20 | 8 |
| #29 | 60 | 34 | 17 | 9 |
| #30 | 18 | 2 | 13 | 3 |

### Files that exist only on a legacy branch

From #21:
- `SKILLS_MANIFEST.json`
- `app/src/test/java/com/spektrashoot/app/library/PendingCapturePolicyTest.kt`
- `docs/R95_C1_FINAL_GATE_VERIFICATION.md`
- `docs/R95_C1_S2_ROLL_OWNERSHIP.md`
- `docs/R95_PR21_FINAL_CORRECTION.md`
- `docs/R95_PR21_INTEGRATION_CORRECTION.md`
- `docs/R95_PR21_REMEDIATION.md`
- `docs/engineering/SKILL_ROUTING_LOG.md`

From #30:
- `app/src/androidTest/java/com/spektrashoot/app/RoomV4MigrationInstrumentedTest.kt`
- `app/src/test/java/com/spektrashoot/app/RoomV4MigrationTest.kt`
- `docs/agent-harness/README.md`

### Where those are superseded in HEAD

| Legacy path | HEAD equivalent | Status |
|-------------|-----------------|--------|
| `.../library/PendingCapturePolicyTest.kt` | `app/src/main/java/com/spektrashoot/app/library/PendingCapturePolicy.kt` + `app/src/test/java/com/spektrashoot/app/PendingCaptureTest.kt` | Superseded — 13 tests |
| `.../RoomV4MigrationInstrumentedTest.kt` | `app/src/androidTest/java/com/spektrashoot/app/FilmRollRoomMigrationInstrumentedTest.kt` | Superseded |
| `.../RoomV4MigrationTest.kt` | covered by `MigrationChainNonAsciiTest` + `MigrationSchemaIndexContractTest` | Superseded |
| `docs/agent-harness/README.md` | `docs/agent-harness/R97_AUTONOMOUS_TODO.md` exists; README does not | Gap — cosmetic |
| the seven R95 docs | not reproduced | Gap — historical documentation only |
| `SKILLS_MANIFEST.json` | absent | Gap — tooling metadata |
| `docs/engineering/SKILL_ROUTING_LOG.md` | absent | Gap — historical log |

None of the remaining gaps is production code.

---

## Recommended merge order (when, and only when, approved)

1. **Independent review** of #34 by a reviewer other than the author. Until then: nothing merges.
2. **#31** → `main` (the integration-recovery foundation).
3. **#32** → `feat/r9-7-integration-recovery` (manual camera), then retarget to `main` after step 2.
4. **#34** → `feat/r9-8-manual-camera` (this work), then retarget upward.
5. **#33** independently — it is docs-only and does not depend on #32.
6. **#21–#30**: close, do not merge. Their content is superseded by the #31 line. Closing them is a maintainer decision, not an agent action.

Do **not** merge #30 into #31. They are separate branches whose integration work overlaps; the earlier plan that treated them as sequential was wrong.

---

## Conflict-risk zones

If any legacy branch is ever merged despite the above, these are the files where the merge will be manual:

- `app/src/main/java/com/spektrashoot/app/library/FilmRollRepository.kt`
- `app/src/main/java/com/spektrashoot/app/library/ContactSheetRepository.kt`
- `app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt`
- `app/src/main/java/app/spektralab/engine/SpektraLabEngine.java`
- `app/src/main/cpp/spektralab/jni/spektralab_jni.cpp`
- `app/build.gradle.kts`
- `app/src/main/java/com/spektrashoot/app/library/FilmRollDatabase.kt`
- `app/schemas/com.spektrashoot.app.library.FilmRollDatabase/4.json`

---

## Authorization state

| Action | Authorized? |
|--------|-------------|
| Push to `feat/r9-8-c4-engineering` | **Yes** |
| Open / update PRs | Yes |
| Merge any PR | **No** |
| Force push | **No** |
| Self-approve CODE_APPROVED | **No** |
| Edit `.github/workflows/ci.yml` | **No** |
| Delete user photos or uncommitted work | **No** |
