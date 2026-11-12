# SpektraShot Material 3 Adaptive Layout Specification

## 1. Overview & Problem Definition

In previous versions (R9.5 / installed APK baseline), several critical UI regressions were observed on real devices (as documented in user screenshots `1000034530.jpg`, `1000034528.jpg`, `1000034501.jpg`, `1000034531.jpg` and tracked in GitHub Issue #24):
1. **Viewfinder Squeeze & Control Overlap (`1000034530.jpg`)**: Camera controls (FilmPicker, AspectRatio row, Optical lens stops, Digital zoom slider, EV slider, and Shutter bar) were vertically stacked below the viewfinder inside a simple `Column`. On devices with shorter viewports or landscape orientations, this created severe vertical pressure, causing the viewfinder to be squashed or overlapping controls.
2. **Hardcoded Slider Heights & Text Truncation (`1000034530.jpg`)**: Sliders used a hardcoded row height of 36dp with a fixed label width of 68dp and single-line restriction. Under font scaling (fontScale 1.3 or 2.0) or long Chinese strings (e.g., "光學邊緣光暈", "色調曲線"), text was clipped or overlapped. Touch targets were under 48dp, violating Material 3 accessibility guidelines.
3. **Disruptive Full-Screen Error Overlays (`1000034531.jpg`)**: When an error occurred in the darkroom (such as Java/ART OutOfMemory during SPECTRAL development), a large red card overlay was positioned at the top of the screen, obscuring the image preview and lacking copyable, sanitized diagnostic information.
4. **Optimistic Hardware Control Feedback**: Zoom and exposure compensation values were optimistically reflected in the UI upon touch before receiving confirmation from the Camera2/CameraX HAL, causing UI display mismatches.

This specification defines the unified Material 3 Adaptive Layout architecture for SpektraShot R9.6/R9.7.

---

## 2. Adaptive Layout Hierarchy & Breakpoints

SpektraShot adapts dynamically based on three orthogonal dimensions:
- **Available Width**: WindowWidthSizeClass (`Compact < 600dp`, `Medium 600..839dp`, `Expanded >= 840dp`).
- **Available Height**: `COMPACT_SHORT (< 640dp)` vs `COMPACT_TALL (>= 640dp)`.
- **System Font Scale**: `1.0×`, `1.3×` (Accessibility standard), and `2.0×` (Maximum accessibility).

### Breakpoint Matrix

| Device Profile | Width (dp) | Height (dp) | Font Scale | Layout Mode | Viewfinder Behavior | Secondary Controls |
|---|---|---|---|---|---|---|
| Compact Short Phone | 320–393 | < 640 | 1.0–2.0 | `COMPACT_SHORT` | Max available height, aspect-bounded | Collapsed into BottomSheet (`showControlsSheet`) |
| Standard Portrait Phone | 360–411 | 640–915 | 1.0 | `COMPACT_TALL` | Bounded BoxWithConstraints | Pinned bottom controls row |
| Standard Phone (A11y Font) | 360–411 | 640–915 | >= 1.3 | `COMPACT_TALL` (Collapsing) | Bounded BoxWithConstraints | Collapsed into BottomSheet to prevent text clip |
| Foldable Unfolded / Tablet | 600–840 | >= 600 | 1.0–2.0 | `MEDIUM_EXPANDED` | Left Pane (60% width) | Right Pane (40% width, scrollable) |
| Landscape Phone | 640–915 | < 500 | 1.0–2.0 | `MEDIUM_EXPANDED` | Left Pane (60% width) | Right Pane (40% width, scrollable) |

---

## 3. Camera Screen Layout Architecture

### 3.1 Scaffolding & Window Insets
- The camera screen uses Compose `Scaffold` with `contentWindowInsets = WindowInsets(0, 0, 0, 0)` to prevent duplicate insets.
- Top control strip handles `WindowInsets.statusBars` and `WindowInsets.displayCutout`.
- Bottom shutter area handles `WindowInsets.navigationBars`.
- System bars and cutouts never overlap touchable camera controls.

### 3.2 Viewfinder Area (`ViewfinderOverlay`)
- Viewfinder is hosted in a flexible `Box` with `weight(1f)` and `contentAlignment = Alignment.Center`.
- Aspect ratio is calculated from `CropSpec`:
  - Portrait preview uses `1f / ratio` as `height / width`.
  - PreviewView maintains `ScaleType.FIT_CENTER`.
- `ViewfinderOverlay` draws:
  - Semi-transparent scrim outside the active crop rectangle if `CropSpec.requiresCrop` is true.
  - Precise corner alignment reticles at `CropSpec.normalizedCropRect`.
  - Upper-left aspect ratio label (e.g. `4:3`, `3:2`, `1:1`, `16:9`, `原始比例`).
  - Confirmed zoom badge (`1.0×`, `2.7×`, etc.) when non-default.
  - Tap-to-focus and metering circle animation.
- When `shouldCollapseSecondaryControls` is active (in `COMPACT_SHORT` or `fontScale >= 1.3`), an unobtrusive floating button `比例/變焦 ›` is placed at the bottom-right of the viewfinder to expand the controls sheet.

### 3.3 Film Picker (`FilmPicker`)
- Horizontal `LazyRow` with `rememberLazyListState`.
- Automatic centering upon preset change via `LaunchedEffect(selectedId)`.
- Minimum touch target 48dp.
- "全部" (All) entry chip opens a `ModalBottomSheet` displaying full catalogue descriptions.

### 3.4 Shutter Bar (`ShutterBar`)
- Three-slot pinned row:
  - Left: Recent photo thumbnail (52dp circle with border, opens gallery on tap).
  - Center: Large shutter button (78dp circle with tactile feedback, haptics, and queue progress spinner).
  - Right: Camera lens flip button (52dp circle).
- Always visible and never obscured by bottom sheets or scrolling panels.

---

## 4. Darkroom Screen Layout Architecture

### 4.1 Preview & Control Split
- Tablet / Landscape (`isSideBySide = true`, width >= 600dp):
  - Left Pane: Image preview (60% width), maintaining `ContentScale.Fit`.
  - Right Pane: Control panel (40% width), independently scrollable, top rounded corners.
- Phone Portrait (`isSideBySide = false`, width < 600dp):
  - Top: Preview occupies remaining flexible height.
  - Bottom: Control panel height capped by `AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(heightDp)` (between 45% and 70% based on height).

### 4.2 Slider Standardization (`LabeledValueSlider`)
- All tabs in Darkroom (Film, Print, Tone, Detail) use `LabeledValueSlider`.
- Sizing rules:
  - Minimum touch target: 48dp (fontScale 1.0), 52dp (fontScale 1.3), 64dp (fontScale 2.0).
  - Two-line flexible text label with `TextOverflow.Ellipsis`.
  - Dedicated numeric readout formatted with signs (e.g. `+1.5 EV`, `2.7×`, `0.85`).
  - Disabled state displays explanation (e.g. `disabledReason = "硬體不支援"`).

### 4.3 Error Handling & Diagnostics (`DiagnosticSheet`)
- Red error box covering preview is completely eliminated.
- When `errorMessage != null`:
  - A clean Material 3 `Snackbar` appears at the bottom with a "詳細資訊" (Details) action button.
  - Clicking "詳細資訊" opens `DiagnosticSheet`, presenting title, summary, memory allocation numbers (for OOM), technical details, and a sanitized stack trace.
  - "複製診斷資訊" (Copy diagnostics) button copies an anonymized report to clipboard.
