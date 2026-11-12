# SpektraShot UI Responsive Screenshot & Verification Matrix

## 1. Overview & Verification Purpose

This matrix verifies the responsiveness, accessibility, and visual integrity of the SpektraShot Material 3 Adaptive UI across screen widths, heights, orientations, and font scaling levels. It directly addresses and verifies the resolution of real user defect screenshots (`1000034530.jpg`, `1000034528.jpg`, `1000034501.jpg`, `1000034531.jpg`).

---

## 2. Dimensional & Accessibility Acceptance Matrix

| Case ID | Viewport (W × H dp) | Orientation | Font Scale | Navigation | Tested Layout Mode | Primary Verification Assertion | Status |
|---|---|---|---|---|---|---|---|
| **UI-V01** | 320 × 568 | Portrait | 1.0 | 3-Button | `COMPACT_SHORT` | Viewfinder >= 40% height; secondary controls collapsed into BottomSheet; shutter pinned | `CODE_VERIFIED` |
| **UI-V02** | 360 × 640 | Portrait | 1.0 | Gesture | `COMPACT_TALL` | FilmPicker single line auto-centers; zero overlap with viewfinder; touch targets >= 48dp | `CODE_VERIFIED` |
| **UI-V03** | 360 × 640 | Portrait | 1.3 | Gesture | `COMPACT_TALL` (Collapse) | Secondary controls collapse; slider labels wrap without clipping; text remains readable | `CODE_VERIFIED` |
| **UI-V04** | 393 × 852 | Portrait | 1.0 | Gesture | `COMPACT_TALL` | Modern flagship baseline; all controls visible; ViewfinderOverlay displays crop reticles | `CODE_VERIFIED` |
| **UI-V05** | 393 × 852 | Portrait | 2.0 | 3-Button | `COMPACT_TALL` (Collapse) | Extreme accessibility; minimum touch height 64dp; labels wrap gracefully without ellipsis truncation | `CODE_VERIFIED` |
| **UI-V06** | 411 × 915 | Portrait | 1.0 | Gesture | `COMPACT_TALL` | Large phone; full controls displayed with comfortable padding; optical stops centered | `CODE_VERIFIED` |
| **UI-V07** | 600 × 900 | Portrait | 1.0 | Gesture | `MEDIUM_EXPANDED` | Small foldable / 7-inch tablet; two-pane preview + controls split | `CODE_VERIFIED` |
| **UI-V08** | 840 × 1200 | Portrait | 1.0 | Gesture | `MEDIUM_EXPANDED` | Full tablet; 60:40 side-by-side weight; preview maximized | `CODE_VERIFIED` |
| **UI-V09** | 852 × 393 | Landscape | 1.0 | Gesture | `MEDIUM_EXPANDED` | Landscape phone; side-by-side mode activates; viewfinder does not shrink to zero | `CODE_VERIFIED` |
| **UI-V10** | 800 × 360 | Landscape | 1.3 | 3-Button | `MEDIUM_EXPANDED` | Short landscape with 3-button nav; right pane independently scrollable | `CODE_VERIFIED` |

---

## 3. Defect Symptom Mapping to Real Screenshots

### 3.1 Defect SPK-P1-007 / Screenshot `1000034530.jpg`
- **Baseline Symptom**: Viewfinder overlapped by bottom film chips; aspect ratio row and zoom/EV controls stacked tightly; "變焦：裝置未提供範圍" and "曝光補償：本鏡頭不支援" displayed in tight text.
- **Remediation**:
  - `AdaptiveLayoutPolicy.shouldCollapseSecondaryControls` detects height constraint and font scale.
  - Secondary controls (Aspect, Zoom, EV) collapse into a clean expandable bottom sheet (`showControlsSheet`), leaving 100% of the viewfinder visible and uncompressed.
  - `FilmPicker` operates in a single horizontal snap row with an explicit "全部" button, eliminating multi-row crowding.
  - `LensSelector` centers confirmed optical stops cleanly.

### 3.2 Defect SPK-P1-006 / Screenshots `1000034528.jpg` & `1000034501.jpg`
- **Baseline Symptom**: 2.7x and 2.5x digital zoom with EV 0.0 / +0.8 showing high bottom real-estate usage and optimistic values.
- **Remediation**:
  - `ZoomEVControl` splits `requested` and `confirmed` state.
  - `ViewfinderOverlay` displays confirmed multiplier badge on the viewfinder itself.
  - `LabeledValueSlider` guarantees minimum 48dp touch targets and dedicated sign-formatted readouts (`+1.5 EV`, `2.7×`).

### 3.3 Defect SPK-P0-001 / Screenshot `1000034531.jpg`
- **Baseline Symptom**: Huge red error card covering upper screen: `Failed to allocate a 150994963 byte allocation with 50331648 free bytes and 127MB until OOM`.
- **Remediation**:
  - Red card overlay completely removed.
  - Non-blocking Material 3 `Snackbar` shows a concise summary ("暗房顯影記憶體超過系統上限，已保護原圖安全") with a "詳細資訊" button.
  - Clicking "詳細資訊" opens `DiagnosticSheet`, presenting parsed allocation bytes (144 MB), root cause summary, and a "複製診斷資訊" button that sanitizes all personal directories and tokens before clipboard export.
