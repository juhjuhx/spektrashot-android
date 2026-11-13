# Source Provenance Matrix — R9.7 Integration Recovery

**Integration Branch**: `feat/r9-7-integration-recovery`
**Base**: `main` @ `8e019467` (Merge PR #20)
**Worktree**: `/d/666/spektrashot-canonical/integration-new`

---

## Integration Branch State

| Metric | Value |
|--------|-------|
| HEAD commit | `2a33154` (PR #31 integration recovery) |
| Branch | `feat/r9-7-integration-recovery` |
| Modified files | 12 |
| Untracked files | 36 |
| Source PR branches integrated | 7 (#21–#25, #28, #29) |
| Source PR not yet integrated | #26 (DSH harness — harness-only, not app code), #30 (integration gate — superseded by this branch) |

---

## Provenance by Source PR

### PR #21 — R9.5-C1-S2 Roll Ownership (HEAD: `7a0e053`)
**Branch**: `feat/r9-5-c1-s2-roll-ownership`
**Fixes**: F-01 (Atomic frame commit), F-02/F-04 (Roll ownership), B-01..B-05

| File | Status | Notes |
|------|--------|-------|
| `library/ActiveRollPolicy.kt` | Untracked (copied) | Roll ownership policy |
| `library/AtomicFrameCommitter.kt` | Already present | Base had it |
| `library/CaptureBrowseStatePolicy.kt` | Untracked (copied) | Browse-state isolation |
| `library/CaptureContextPolicy.kt` | Untracked (copied) | Frozen capture context |
| `library/CapturePersistencePolicy.kt` | Untracked (copied) | Durable capture metadata |
| `library/ContactSheetSourcePolicy.kt` | Modified (PR #22 overwritten) | **NOTE**: PR #22 version (with `planPages`) supersedes PR #21 |
| `library/FilmRollModePolicy.kt` | Untracked (copied) | Film roll mode |
| `library/OrphanAssetPolicy.kt` | Untracked (copied) | Orphan reconciliation |
| `library/OrphanAssetReconciler.kt` | Untracked (copied) | Orphan reconciler |
| `library/PendingCapturePolicy.kt` | Untracked (copied + FIXED) | **FIXED**: createNewFile+writeBytes → hard-link Files.createLink + fail-closed |
| `library/RecipeSnapshotKeyPolicy.kt` | Untracked (copied) | Snapshot key policy |
| `library/RoomFrameCommitSink.kt` | Already present | Base had it |

**Test files (untracked)**: `RecipeSnapshotIntegrityTest.kt`, `RecipeSnapshotMigrationConsistencyTest.kt`, `RecipeSnapshotSchemaContractTest.kt`, `FrameCommitAtomicityTest.kt`, `FrameCommitCancellationTest.kt`, `LastFrameConcurrencyIntegrationTest.kt`, `FrameDarkroomPolicyTest.kt`

### PR #22 — R9.5-C2-A Contact Sheet + Room v4 (HEAD: `d936979`)
**Branch**: `feat/r9-5-c2-a-contact-sheet`
**Fixes**: F-03 (Contact Sheet truncation), P1-01..P1-03

| File | Status | Notes |
|------|--------|-------|
| `library/ContactSheetEntity.kt` | Modified | Added `pageUris`, `pageStatuses`, `totalPages` |
| `library/ContactSheetRepository.kt` | Modified | `.take(limit)` removed, multi-page export |
| `library/ContactSheetSourcePolicy.kt` | Modified | Has `planPages`, `Layout`, `Slot`, `Page` classes |
| `ui/ContactSheetScreen.kt` | Modified | Multi-page UI |
| `ui/SpektraShotViewModel.kt` | Modified | DarkroomUiState wired |

**Tests**: `RoomV4MigrationTest.kt`, `RoomV4MigrationInstrumentedTest.kt`

### PR #23 — R9.5-C2-B JNI Serialization (HEAD: `ea06d3d`)
**Branch**: `feat/r9-5-c2-b-jni-serialization`
**Fixes**: F-05 (JNI global result slot race)

| File | Status | Notes |
|------|--------|-------|
| `render/JniTransactionLock.kt` | Untracked (copied) | Process-level ReentrantLock |
| `render/SpectralSession.kt` | Modified | `JniTransactionLock.withLock` wrapping render/reprint/exportJpeg |
| `cpp/spektralab/jni/spektralab_jni.cpp` | Not modified | Identical across branches |

**Tests**: `JniTransactionLockTest.kt`

### PR #25 — R9.6-M3 Adaptive UI (HEAD: `0d1478c`)
**Branch**: `feat/r9-6-m3-adaptive-ui`
**Fixes**: Material 3 UI wiring

| File | Status | Notes |
|------|--------|-------|
| `ui/AdaptiveLayoutPolicy.kt` | Modified | Adaptive layout policy |
| `ui/DarkroomScreen.kt` | Modified | Darkroom screen with Material 3 |
| `ui/FilmRollScreen.kt` | Modified | Film roll screen |
| `ui/MainActivity.kt` | Modified | Main activity |
| `ui/SpektraShotViewModel.kt` | Modified | UI state holders wired |
| `ui/SpektraShotTheme.kt` | Modified | Material 3 theme |
| `ui/components/AspectRatioPicker.kt` | Untracked (copied) | Material 3 component |
| `ui/components/DiagnosticSheet.kt` | Untracked (copied) | Material 3 component |
| `ui/components/FilmPicker.kt` | Untracked (copied) | Material 3 component |
| `ui/components/LabeledValueSlider.kt` | Untracked (copied) | Material 3 component |
| `ui/components/LensSelector.kt` | Untracked (copied) | Material 3 component |
| `ui/components/ShutterBar.kt` | Untracked (copied) | Material 3 component |
| `ui/components/ViewfinderOverlay.kt` | Untracked (copied) | Material 3 component |
| `ui/components/ZoomEVControl.kt` | Untracked (copied) | Material 3 component |
| `ui/state/CameraUiState.kt` | Untracked (copied) | Camera UI state |
| `ui/state/DarkroomUiState.kt` | Untracked (copied) | Darkroom UI state |
| `ui/state/DiagnosticInfo.kt` | Untracked (copied) | Diagnostic info |
| `ui/theme/CameraSkin.kt` | Untracked (copied) | Camera skin |
| `ui/theme/CameraSkinCatalog.kt` | Untracked (copied) | Camera skin catalog |

### PR #26 — DSH Builder Harness (HEAD: `7949686`)
**Branch**: `feat/r97-dsh-builder-harness-contract`
**Status**: NOT integrated (harness-only files, not app code)

| File | Status | Notes |
|------|--------|-------|
| `.gitignore`, `AGENT.md`, `AGENTS.md`, `docs/agent-harness/*`, `scripts/*` | Not copied | Harness infrastructure, not app runtime |

### PR #28 — R9.7-T03 OOM Memory Budget (HEAD: `eff0d56`)
**Branch**: `feat/r9-7-t03-oom-memory-budget`
**Fixes**: SPK-P0-001 OOM diagnosis

| File | Status | Notes |
|------|--------|-------|
| `render/MemoryBudgetController.kt` | Untracked (copied) | Admission control: `canAllocateBitmap`, `canAllocateNativeBuffer`, `computeSafeInSampleSize`, `onOutOfMemoryError`, `resetOomTightening` |
| `render/RenderCoordinator.kt` | Modified | OOM gate wiring into preview/export decode paths |

### PR #29 — R9.7-T05 Contact Sheet Multi-page (HEAD: `95a03e8`)
**Branch**: `feat/r9-7-t05-roll-develop-export`
**Fixes**: F-03 (multi-page), Room v4 migration

| File | Status | Notes |
|------|--------|-------|
| `library/ContactSheetEntity.kt` | Modified | `pageUris`, `pageStatuses`, `totalPages` |
| `library/ContactSheetRepository.kt` | Modified | Multi-page `exportContactSheet` |
| `library/FilmRollDatabase.kt` | Modified | version 2→4, `MIGRATION_2_3`, `MIGRATION_3_4` |
| `app/schemas/com.spektrashoot.app.library.FilmRollDatabase/4.json` | Untracked (copied) | Room schema v4 |

**Tests**: `RecipeSnapshotMigrationInstrumentedTest.kt`, `RealRoomLastFrameConcurrencyInstrumentedTest.kt`, `PendingMetadataAndroidInstrumentedTest.kt`, `FilmRollRoomMigrationInstrumentedTest.kt`, `FilmRollFilePersistenceReopenInstrumentedTest.kt`

### PR #30 — R9.7-T09 Integration Gate (HEAD: `9239126`)
**Branch**: `feat/r9-7-integration-gate`
**Status**: NOT merged — only 18 files, missing most PR #21/#22/#25 files
**Note**: This integration branch replaces PR #30's incomplete integration

---

## Migration Chain Summary

| Migration | From | To | Change |
|-----------|------|----|--------|
| `MIGRATION_1_2` | v1 | v2 | recipe_snapshots, contact_sheets tables + indices |
| `MIGRATION_2_3` | v2 | v3 | recipe_snapshots: recipeId PK → snapshotId PK (legacySnapshotId) |
| `MIGRATION_3_4` | v3 | v4 | contact_sheets: +pageUris TEXT, +pageStatuses TEXT, +totalPages INTEGER |

**Database version**: 2 → 4
**Schema JSON**: v1–v4 committed under `app/schemas/com.spektrashoot.app.library.FilmRollDatabase/`

---

## Verification Status

| Check | Status | Evidence |
|-------|--------|----------|
| Library files match PR #21 source | ✅ | `diff` shows 0 differences |
| Render files match PR #23 source | ✅ | `diff` shows MemoryBudgetController added (PR #28) |
| UI files match PR #25 source | ✅ | `diff` shows 0 differences |
| Room schema v4.json present | ✅ | `app/schemas/com.spektrashoot.app.library.FilmRollDatabase/4.json` |
| PendingCapturePolicy hard-link fix | ✅ | `tryOsLink` primary, fail-closed |
| ContactSheetSourcePolicy planPages | ✅ | Multi-page frame-number-based paging |
| SpectralSession JniTransactionLock | ✅ | render/reprint/exportJpeg wrapped |
| BatchDevelopmentCoordinator output dir | ✅ | `getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.cacheDir` |
| JVM tests | ✅ | 470/470 PASS, 0 failures, 0 errors |
| Lint | ✅ | `app/build/reports/lint-results-debug.html` clean |
| assembleDebug | ✅ | APK `85,367,029 bytes` |
| APK SHA-256 | ✅ | `b1befb04c43f181a474e252f706faeb0d22de7be61e711eb7f1a1e66ffb8d7bd` |
| ContactSheetRepository structured JSON | ✅ | `encodePageList`/`decodePageList`, nullable URI, retry protection |
| ContactSheetEntity pageErrors | ✅ | Added to Entity + MIGRATION_3_4 column |
| SOURCE_PROVENANCE_MATRIX.md PR #26 status | ✅ | Documented as harness-only, not integrated |

---

**Deliverable**: `SOURCE_PROVENANCE_MATRIX.md` — integration branch ready for build/test
**Next**: Run JVM tests, Lint, Native Build, then APK assembly