# SOURCE_PROVENANCE_MATRIX.md

**Generated**: 2026-11-16T23:05:00+08:00
**Branch**: feat/r9-8-c4-engineering
**HEAD**: b7ed2aa8660a843c728e8e6867413b384782c390
**Purpose**: Map every significant file/module to its origin (original R7/R8, R9.5-C1, R9.7-C2, C3, C4, V14-V17), with PR numbers and commit SHAs.

---

## Origin Legend

| Tag | Meaning |
|-----|---------|
| `R7/R8` | Original R7 Functional Alpha / R8 Full Engineering (merged via PR #2-#6 to main) |
| `R9.5-C1` | Film Roll reliability (PR #16, #17, #18, #19, #20, #21) |
| `R9.7-C2` | Contact Sheet multi-page + JNI ownership (PR #22, #23, #29, #31) |
| `C3` | Camera manual controls (PR #32, V14, V15) |
| `C4` | SpektraLab/darkroom integration (V14, V15, V16) |
| `V14` | C3-04c log-shutter + C3-04d inconclusive-is-not-failure (commit 165c628) |
| `V15` | Export memory admission + C3/C4 lifecycle (commits e4bf113, bed0667, ed4e09e) |
| `V16` | Engineering completion & quality (commits 442ac54, 8fc8aed, 94ce7c9, adbd4da) |
| `V17` | Engineering preview hardening (commits b7ed2aa) |

---

## Core Architecture Modules

### Camera Layer
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `CameraManager.kt` | R7/R8 + C3 | #17, #32 | R8 M3, C3 manual controls, V15-P1-01 |
| `CameraSelectionPolicy.kt` | R7/R8 | #17 | R8 M3 |
| `CaptureQualityPolicy.kt` | R7/R8 | #17 | R8 M3 |
| `CameraCatalog.kt` | R7/R8 | #17 | R8 M3 |
| `CameraControlPolicy.kt` | R7/R8 + C3 | #17, #32 | |
| `CameraSkinCatalog.kt` | R8 M5 | #6 | R8 M5 |
| `ManualCameraCapabilities.kt` | C3 | #32 | V15-C3-05 |
| `ManualControlState.kt` | C3 | #32 | V15-C3-05 UNSUPPORTED |
| `ManualCapturePlanner.kt` | C3 | #32 | |
| `DngCaptureSession.kt` | R8 M4 | #17, #18 | |
| `RawInputModule.kt` | R8 M4 | #17, #18 | |

### Film Roll (R9.5-C1)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `FilmRollRepository.kt` | R7/R8 + R9.5-C1 | #16, #17, #20, #21 | AtomicFrameCommitter, RoomFrameCommitSink |
| `FilmRollDao.kt` | R7/R8 + R9.5-C1 | #16, #21 | REPLACE → atomic upsert |
| `FilmRollUseCase.kt` | R7/R8 + R9.5-C1 | #16, #21 | millisecond timestamp → UUID |
| `AtomicFrameCommitter.kt` | R9.5-C1 | #20 | NEW |
| `RoomFrameCommitSink.kt` | R9.5-C1 | #20 | NEW |
| `PendingCapturePolicy.kt` | R9.5-C1 | #21 | Hard-link atomic no-clobber |
| `ActiveRollOwnershipTest.kt` | R9.5-C1 | #21 | 13 tests |

### Contact Sheet (R9.7-C2)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `ContactSheetRepository.kt` | R7/R8 + R9.7-C2 | #17, #22, #29, #31 | mergeByPageIndex, recalcOverallStatus |
| `ContactSheetDao.kt` | R7/R8 + R9.7-C2 | #29, #31 | pageErrors column (v4) |
| `ContactSheetSourcePolicy.kt` | R9.7-C2 | #22, #31 | planPages by max frameNumber |
| `ContactSheetPagingTest.kt` | R9.7-C2 | #22, #31 | |
| `ContactSheetUpsertTest.kt` | R9.7-C2 | #31 | 22 tests |
| `ContactSheetPageJsonTest.kt` | R9.7-C2 | #31 | 14 tests |
| `ContactSheetResultConsistencyTest.kt` | R9.7-C2 | #31 | |

### Render / SpektraLab (C4, V14-V16)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `RenderCoordinator.kt` | R7/R8 + C4 + V15 | #17, #23, V15 | persistentSession, existingSessionActive |
| `SpectralSession.kt` | R7/R8 + R97-03 | #23, V16 | SessionBusyGuard RAII |
| `RenderExportAwait.kt` | R7/R8 + C4 | #23 | |
| `ExportSessionPolicy.kt` | C4 + V15 | V15-P1-01 | decide() with existingSessionActive |
| `MemoryBudgetController.kt` | C4 + V15 | V15-P2-04 | effectiveCeilingBytes |
| `NativePoolTrimPolicy.kt` | V15-P2-04 | V15 | spk_trim_pool wiring |
| `SpektraLabEngine.java` | R7/R8 + R97-03 | #23, V16 | nativeCopyArgbRange sessionHandle |
| `spektralab_jni.cpp` | R7/R8 + R97-03 | #23, V16 | g_result_session ownership, mutex |
| `engine.cpp` | R7/R8 + V15 | V15-P2-04 | spk_trim_pool, CopyScratchGuard |

### JNI Transaction Lock (R9.7-C2 F-05)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `JniTransactionLock.kt` | R9.7-C2 | #23 | Process-level ReentrantLock |
| `JniTransactionLockTest.kt` | R9.7-C2 | #23 | 7 tests |

### Export / Recovery (R97-05)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `FilmRollRepository.exportRoll()` | R97-05 | #31 | .partial→rename atomic + sidecar JSON |
| `FilmRollRepository.recoverRoll()` | R97-05 | #31 | orphan reconciliation |
| `BatchDevelopmentCoordinator.kt` | R7/R8 + R97-05 | #31 | caller updated |

### Manual Camera Controls (C3, V14-V15)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `ManualStartValuePolicy.kt` | C3 | #32 | MEASURED/DEFAULT/CAPABILITY_FLOOR |
| `ManualControlVerdictsTest.kt` | C3 | #32 | 16 tests |
| `BoundManualRequestPolicy.kt` | C3 | #32 | 14 tests |
| `PreviewManualPolicy.kt` | C3 | #32 | preview heightIn + scrollable controls |
| `ShutterSliderScale.kt` | C3-04c | V14 | STEPS_PER_STOP=3 log mapping |
| `InconclusiveIsNotFailureTest.kt` | C3-04d | V14 | 15 tests |
| `ControlStatus.kt` | C3-04d | V14 | INCONCLUSIVE added |
| `ManualControlLifecycleAcceptanceTest.kt` | V15-C3-05 | V15 | 13 tests |

### UI / ViewModel (V14-V16)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `MainActivity.kt` | R8 M5 | #6, V16 | Material 3 already wired |
| `SpektraShotViewModel.kt` | R7/R8 | #17 | |
| `FilmRollScreen.kt` | R7/R8 | #17 | |
| `DarkroomScreen.kt` | R7/R8 + C4 | #17, #23 | |
| `ApplyManualOutcomeTest.kt` | C3 | V15 | 13 tests |
| `ManualControlDisplayTest.kt` | C3 | V15 | 13 tests |

### Database / Room (R9.7-C2, V16)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `FilmRollDatabase.kt` | R7/R8 + R9.7-C2 | #17, #29, #31 | MIGRATION_3_4 pageErrors |
| `app/schemas/4.json` | R9.7-C2 | #29, #31 | pageErrors column |
| `FilmRollRoomMigrationInstrumentedTest.kt` | R9.7-C2 | #31 | migration test |

### Diagnostics / Git (V16, V17)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `GitHeadReader.kt` | V16 + V17 | #34, V17 | worktree-aware, findRefsDir() |
| `GitHeadReaderTest.kt` | V16 | V16 | 6 tests |
| `WorktreeGitHeadTest.kt` | V17 | V17 | 1 test |
| `DeviceDiagnostics.kt` | R7/R8 | #17 | |
| `BuildIdentityPolicy.kt` | R7/R8 | #17 | |

### CI / Build (V16, V17)
| File/Module | Origin | PR | Key Commits |
|-------------|--------|----|-------------|
| `scripts/ci-local.sh` | V16 + V17 | #34, V17 | local CI gate |
| `build.gradle.kts` | R7/R8 + V16 | #34 | gitHeadSha() worktree-aware |
| `V17_CHECKPOINT.json` | V17 | V17 | task tracking |

---

## PR Integration Map

| PR | Title | Base | Head | Status | Key Deliverables |
|----|-------|------|------|--------|------------------|
| #16 | R9.1-R9.3 | main | - | MERGED | Film Roll foundation |
| #17 | R9.4-A1/A2 | main | - | MERGED | RAW/DNG, multi-lens |
| #18 | R9.4-B | main | - | MERGED | Batch development |
| #19 | Handoff docs | main | - | MERGED | Documentation |
| #20 | AtomicFrameCommitter | main | 7a2f496 | MERGED | R9.5-C1 F-01 |
| #21 | F-01/F-02/F-04 | main | - | OPEN | Film Roll atomic + browse/capture separation |
| #22 | Contact Sheet multi-page | feat/r9-7-integration-recovery | - | OPEN | R9.7-C2 F-03 |
| #23 | JNI JniTransactionLock | feat/r9-7-integration-recovery | - | OPEN | R9.7-C2 F-05 |
| #25 | UI ViewModel wiring | feat/r9-7-integration-recovery | 0d1478c | OPEN | Material 3 |
| #26 | DSH Harness contract | feat/r9-7-integration-recovery | - | OPEN | model_profiles.local.json |
| #28 | MemoryBudgetController | feat/r9-7-integration-recovery | - | OPEN | wired RenderCoordinator+ViewModel |
| #29 | Contact Sheet Room v4 | feat/r9-7-integration-recovery | 5311613 | OPEN | JVM 477/477 |
| #30 | Integration | feat/r9-7-integration-recovery | 9239126 | OPEN | 18-file incomplete |
| #31 | Integration Recovery | feat/r9-7-integration-recovery | 8850cf3 | OPEN | JVM 487/487, PR #31 |
| #32 | C3 Manual Camera | feat/r9-8-manual-camera | - | OPEN | C3-01 to C3-05 
