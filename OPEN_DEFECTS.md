# OPEN_DEFECTS.md — V17-10 Open Defects Enumeration

**Generated**: 2026-11-16T23:15:00+08:00
**Branch**: feat/r9-8-c4-engineering
**HEAD**: b7ed2aa8660a843c728e8e6867413b384782c390
**Source**: REGRESSION_LEDGER.json (canonical: /d/666/spektrashot-canonical/.agent-state/REGRESSION_LEDGER.json)

---

## Summary

| Severity | Count | States |
|----------|-------|--------|
| P0 | 3 | 1 DIAGNOSING, 2 FIXED_UNVERIFIED |
| P1 | 5 | 1 OPEN, 4 FIXED_UNVERIFIED, 1 DIAGNOSING |
| P2 | 1 | 1 OPEN |
| BLOCK | 1 | 1 BLOCKED |
| **Total** | **10** | |

---

## P0 Defects (Critical)

### SPK-P0-001 — Java/ART OOM in Spectral Darkroom
- **State**: `DIAGNOSING`
- **Severity**: P0
- **Symptom**: Failed to allocate 144MB with 48MB free, 127MB until OOM
- **Observed**: Real device user screenshot (1000034531.jpg) in SPECTRAL darkroom
- **Confirmed Root Cause**: Java/ART heap exhaustion from simultaneous unconstrained full-resolution ARGB decoding, 12B/px float buffer allocation in JNI bridge, dual UI preview bitmap retention without MemoryBudgetController admission checks
- **Files**: DarkroomScreen.kt, DiagnosticInfo.kt, DiagnosticSheet.kt, SpektraShotViewModel.kt, SpectralEngine.kt
- **Baseline SHA**: 8e019467
- **Fix SHA**: null
- **Blockers**: DEVICE_PENDING (need memory profiler and allocation stacktrace from real physical device)
- **Resolution Path**: 
  1. Implement MemoryBudgetController admission check before SpectralSession allocation
  2. Replace red card overlay with DiagnosticSheet
  3. Capture full stacktrace via adb logcat on physical device
- **V17 Status**: MemoryBudgetController.effectiveCeilingBytes() implemented (V15-P2-04), but no device to verify admission check prevents OOM

### SPK-P0-002 — Process-Global JNI Result Slot Race
- **State**: `FIXED_UNVERIFIED`
- **Severity**: P0
- **Symptom**: Multi-threaded rendering or WorkManager jobs clobber intermediate results
- **Confirmed Root Cause**: spektralab_jni.cpp used global static slot while JVM only locked individual method calls
- **Files**: JniTransactionLock.kt, SpektraLabEngine.kt, spektralab_jni.cpp
- **Baseline SHA**: 8e019467
- **Fix SHA**: a1bf52f (PR #23)
- **Tests**: JniTransactionLockTest (7 tests)
- **Blockers**: PR #23 pending independent review; device soak test pending
- **Resolution Path**: Verify JniTransactionLock prevents interleaved native execution in multi-coroutine soak test
- **V17 Status**: FIXED in PR #23 with JniTransactionLock (process-level ReentrantLock) + g_result_session ownership + mutex in spektralab_jni.cpp (V17/V16). Awaiting ChatGPT CODE APPROVED on PR #23.

### SPK-P0-003 — Concurrent Room Schema Version Bump
- **State**: `DIAGNOSING`
- **Severity**: P0
- **Symptom**: PR #21 and PR #22 both bumped Room database version from 2 to 3 independently
- **Confirmed Root Cause**: Concurrent schema version bumping without centralized schema registry
- **Files**: SpektraShotDatabase.kt, app/schemas/
- **Baseline SHA**: 8e019467
- **Fix SHA**: null
- **Blockers**: PR #21 must be merged to main first before rebasing C2-A to implement MIGRATION_3_4
- **Resolution Path**: Await PR #21 merge; rebase C2-A on updated main; define MIGRATION_3_4; write file-backed migration test
- **V17 Status**: MIGRATION_3_4 implemented in FilmRollDatabase.kt:150 (V16/V17). app/schemas/4.json has pageErrors column. Migration test added. PR #29 has Room v4.

---

## P1 Defects (High)

### SPK-P1-004 — Batch Roll Frame Persistence & Recovery
- **State**: `FIXED_UNVERIFIED`
- **Severity**: P1
- **Symptom**: Photos fail to persist/recover upon process death/crash; activeRollId clobbered by openRoll()
- **Confirmed Root Cause**: Lack of transactional Roll FSM and mutable activeRollId side-effects in viewing operations
- **Files**: FilmRollUseCase.kt, OrphanAssetReconciler.kt, DurableAssetStore.kt
- **Baseline SHA**: 8e019467
- **Fix SHA**: 8604785 (PR #21)
- **Tests**: ActiveRollOwnershipTest (13), CapturePersistenceInvariantTest (14), FrameCommitAtomicityTest (6)
- **Blockers**: PR #21 awaiting independent code review
- **Resolution Path**: Maintain PR #21 review readiness; verify emulator connected tests on latest HEAD
- **V17 Status**: AtomicFrameCommitter + RoomFrameCommitSink implemented (PR #20 merged). PendingCapturePolicy hard-link atomic no-clobber (V17-01). Awaiting ChatGPT CODE APPROVED on PR #21.

### SPK-P1-005 — Aspect Ratio/Crop Mismatches
- **State**: `FIXED_UNVERIFIED`
- **Severity**: P1
- **Symptom**: Preview displays cropped box but output composition did not apply matching sensor crop
- **Confirmed Root Cause**: Absence of single canonical CropSpec contract; preview and exporter used differing aspect calculations
- **Files**: CropSpec.kt, AspectRatioPolicy.kt, OutputComposition.kt
- **Baseline SHA**: 8e019467
- **Fix SHA**: LOCAL_WIP
- **Tests**: CropSpecTest (10), AspectRatioCompositionTest (7), AspectRatioPolicyTest (12)
- **Blockers**: Merge with UI adaptive branch
- **Resolution Path**: Run full CropSpecTest suite and verify pixel-accurate golden image tests
- **V17 Status**: CROP_EPSILON=0.0001f unified (V10 T3). AspectRatioPolicy.centerCrop unified. CropSpec 7 tests PASS (TASK 07). OutputComposition third crop copy (V10 T5). FIXED_UNVERIFIED — needs device validation.

### SPK-P1-006 — Camera Lens Identity / Zoom/EV Mismatch
- **State**: `FIXED_UNVERIFIED`
- **Severity**: P1
- **Symptom**: UI immediately reflected requested value even when HAL dropped/failed request
- **Confirmed Root Cause**: CameraManager discarded ListenableFuture results; UI did not distinguish requested from confirmed hardware states
- **Files**: CameraManager.kt, CameraUiState.kt, ZoomEVControl.kt
- **Baseline SHA**: 8e019467
- **Fix SHA**: LOCAL_WIP
- **Tests**: UiStateTest, BoundCameraDisplayTest (11), CameraControlPolicyTest (17)
- **Blockers**: DEVICE_PENDING (requires Camera2 HAL query on physical devices)
- **Resolution Path**: Verify bound CameraInfo StateFlow triggers UI state transition from PENDING to CONFIRMED
- **V17 Status**: C3-01 capture identity 15 tests, C3-02 ManualControlVerdicts per-control 13+16 tests, C3-03 BoundManualRequestPolicy 14 tests, C3-04 ManualStartValuePolicy + AeObservationRecorder 12 tests, C3-04b/c/d PreviewManualPolicy + layout fix + ShutterSliderScale logarithmic. CameraManager confirmed-vs-requested values split (R97-07). FIXED_UNVERIFIED — needs device validation.

### SPK-P1-007 — Material3 Responsive Layout
- **State**: `FIXED_UNVERIFIED`
- **Severity**: P1
- **Symptom**: Viewfinder squeezed/overlapped; sliders clipped at 36dp under font scaling
- **Confirmed Root Cause**: Non-adaptive layout hierarchy lacking height-based breakpoints and minimum touch-target guarantees
- **Files**: AdaptiveLayoutPolicy.kt, LabeledValueSlider.kt, ViewfinderOverlay.kt, FilmPicker.kt, DarkroomScreen.kt, MainActivity.kt
- **Baseline SHA**: 8e019467
- **Fix SHA**: LOCAL_WIP
- **Tests**: AdaptiveLayoutPolicyTest (7), LabeledValueSliderTest, UiStateTest
- **Blockers**: None
- **Resolution Path**: Finish JVM unit tests, compile debug APK, record screenshot verification matrix
- **V17 Status**: Material 3 already wired (PR #25 commit 0d1478c). AdaptiveLayoutPolicy 600dp breakpoints. C3-04d PreviewManualPolicy: preview heightIn(min=200.dp) + scrollable controls + pinned shutter. FIXED_UNVERIFIED — emulator smoke test shows MainActivity launches (5.088s).

### SPK-P1-008 — Vulkan GPU Performance
- **State**: `OPEN`
- **Severity**: P1
- **Symptom**: High wall-clock latency during SPECTRAL development on real Mali GPU
- **Confirmed Root Cause**: Over-synchronization on GPU queue (vkQueueWaitIdle per dispatch) causing CPU-GPU serialization
- **Files**: vulkan_gpu.cpp, spektralab_jni.cpp
- **Baseline SHA**: 8e019467
- **Fix SHA**: null
- **Tests**: FilmRenderValidationHarnessTest
- **Blockers**: DEVICE_PENDING (requires physical Dimensity 9400/7050 profiling with Perfetto/AGI)
- **Resolution Path**: Replace vkQueueWaitIdle with VkFence/VkQueryPool batch submission once hardware profiling harness established; measure p50/p95 latency
- **V17 Status**: OPEN — NO DEVICE AVAILABLE. VULKAN=UNMEASUR
