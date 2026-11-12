# SpektraShot Master Regression Verification Matrix

## 1. Overview & Verification Policy

In accordance with the SpektraShot Autonomous Engineering Standard, **no defect may be marked `VERIFIED` based solely on unit tests or agent self-reporting**. A defect transitions through strict states:

`OPEN` ➔ `DIAGNOSING` ➔ `FIXED_UNVERIFIED` ➔ `VERIFIED` (Only with independent real device/profiling evidence)
*(or `BLOCKED` / `REGRESSION`)*

---

## 2. Master Regression Acceptance Matrix

| Issue ID | Severity | Description | Automated Tests | Emulator Gate | Real Device / Profiling Gate | Current Status |
|---|---|---|---|---|---|---|
| **SPK-P0-001** | P0 | Java/ART OOM in spectral darkroom (~144MB alloc) | `UiStateTest` | Low-RAM AVD (1GB heap) | Vivo X200 Pro / MIAD01 MemProfiler | `DIAGNOSING` |
| **SPK-P0-002** | P0 | Process-global JNI result slot race condition | `JniTransactionLockTest` | Multi-coroutine soak test | Native thread sanitizer / Perfetto | `FIXED_UNVERIFIED` |
| **SPK-P0-003** | P0 | C1/C2-A Room schema v2->v3 collision | `MigrationChainNonAsciiTest`, `RecipeSnapshotMigrationConsistencyTest` | File-backed close->reopen test | Device upgrade test (v2➔v3➔v4) | `DIAGNOSING` |
| **SPK-P1-004** | P1 | Roll frame persistence & orphan recovery | `ActiveRollOwnershipTest`, `CapturePersistenceInvariantTest` | Process-kill recovery test | Power-cut / force-stop physical test | `FIXED_UNVERIFIED` |
| **SPK-P1-005** | P1 | Canonical aspect ratio & crop consistency | `CropSpecTest`, `AspectRatioCompositionTest` | UI screenshot golden test | EXIF / Pixel ruler evaluation | `FIXED_UNVERIFIED` |
| **SPK-P1-006** | P1 | Lens identity & zoom/EV observable states | `BoundCameraDisplayTest`, `UiStateTest` | Camera2 basic emulator test | Physical multi-lens Camera2 HAL readout | `FIXED_UNVERIFIED` |
| **SPK-P1-007** | P1 | Material 3 adaptive layout & slider accessibility | `AdaptiveLayoutPolicyTest`, `LabeledValueSliderTest` | Multi-display/fontScale matrix | Physical screen touch target check | `FIXED_UNVERIFIED` |
| **SPK-P1-008** | P1 | Vulkan GPU sync & dispatch performance | `FilmRenderValidationHarnessTest` | N/A (GPU-specific) | Dimensity 9400 / 7050 AGI trace | `OPEN` |
| **SPK-P1-009** | P1 | Sparse Contact Sheet page & index mapping | `ContactSheetRollOwnershipTest` | 12/36/72 roll pagination test | Physical photo album export check | `DIAGNOSING` |
| **SPK-P2-010** | P2 | Staged Rust migration architecture & FFI contract | `cargo test` (spektra-core) | JNI boundary benchmark | Memory footprint comparative trace | `OPEN` |
| **SPK-BLOCK-011** | BLOCK | GitHub CI before-step failure (infra) | Local Gradle parity suite | N/A | GitHub runner token verification | `BLOCKED` |

---

## 3. Real Device Evidence Baseline

The following user-provided screenshots form the regression golden baseline:

1. **`1000034531.jpg` (SHA-256: `b35bb86ab1e4c0c9c16c60d88216d52d605c7d914a9a63b70b37974ac78605f2`)**:
   - Defect: Darkroom SPECTRAL OOM error card (`Failed to allocate a 150994963 byte allocation...`).
   - Resolution Gate: Zero full-screen red cards; non-blocking Snackbar with anonymized copyable diagnostics (`DiagnosticSheet`); `MemoryBudgetController` prevents allocations exceeding available heap headroom.
2. **`1000034530.jpg` (SHA-256: `103cf387b6e83f75f1fedf65a00490cd0fcddad9ab70de66c0da580a673f2938`)**:
   - Defect: Viewfinder overlapping bottom film selector; controls squeezed vertically; sliders unreadable; "變焦：裝置未提供範圍".
   - Resolution Gate: Viewfinder occupies >= 40% height; secondary controls collapse into bottom sheet on short screens or fontScale >= 1.3; slider height >= 48dp; optical lens buttons centered.
3. **`1000034528.jpg` & `1000034501.jpg` (SHA-256: `48325ac5...`, `673f98b7...`)**:
   - Defect: Squeezed 2.5x / 2.7x zoom controls and EV 0.0 / +0.8 displays.
   - Resolution Gate: ViewfinderOverlay displays confirmed zoom multipliers; slider text wraps without truncation; clear distinction between requested and HAL-confirmed settings.
