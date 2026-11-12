# SpektraShot Component Contracts & State APIs

## 1. Observable State Contracts

### 1.1 `CameraUiState`
Located at `com.spektrashoot.app.ui.state.CameraUiState`.

```kotlin
data class CameraUiState(
    val zoom: ZoomState = ZoomState(),
    val exposure: EvState = EvState(),
    val lens: LensState = LensState(),
    val selectedAspectRatio: AspectRatioPolicy.Option = AspectRatioPolicy.Option.STOCK,
    val cropSpec: CropSpec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.STOCK),
    val activePreset: FilmPreset = FilmPresets.all.first(),
    val captureMode: CaptureMode = CaptureMode.SingleShot,
    val currentRoll: FilmRollEntity? = null,
    val qualityDecision: CaptureQualityDecision? = null,
    val flashMode: Int = 0,
    val captureFeedback: CaptureQueuePolicy.Feedback = CaptureQueuePolicy.Feedback.IDLE,
    val errorMessage: String? = null,
    val errorDiagnostic: DiagnosticInfo? = null,
    val showControlsSheet: Boolean = false,
    val showFilmSheet: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val showDiagnosticsSheet: Boolean = false
)
```

#### Hardware Truthfulness Invariants:
1. **Zoom Isolation**: `zoom.requestedRatio` reflects the slider's requested position; `zoom.confirmedRatio` reflects the value verified by `cameraControl.setZoomRatio()`'s `ListenableFuture` callback or `CameraInfo.zoomState`. The UI displays `confirmedRatio` on the viewfinder and marks `status = PENDING` until confirmed.
2. **Exposure Isolation**: `exposure.requestedIndex` vs `exposure.confirmedIndex` is maintained similarly via `cameraControl.setExposureCompensationIndex()`. When unsupported by hardware, `status = UNSUPPORTED` and no operable slider is shown.
3. **Lens Truthfulness**: `lens.requestedCameraId` reflects requested selection; `lens.confirmedCameraId` reflects the actual bound camera ID read from Camera2/CameraX interop. If fallback occurs, `confirmedCameraId` reflects the fallback lens.

---

### 1.2 `DarkroomUiState`
Located at `com.spektrashoot.app.ui.state.DarkroomUiState`.

```kotlin
data class DarkroomUiState(
    val currentStock: FilmStock = FilmStockCatalogue.all.first(),
    val availableStocks: List<FilmStock> = FilmStockCatalogue.all,
    val currentTab: Int = 0, // 0: Film, 1: Print, 2: Tone, 3: Detail
    val activeEngine: EngineType = EngineType.SPECTRAL,
    val lastRenderEngine: EngineType = EngineType.SPECTRAL,
    val lastRenderRoute: RenderCoordinator.RenderRoute = RenderCoordinator.RenderRoute.FULL_FILM_RENDER,
    val lastRenderElapsedMs: Long = 0L,
    val isProcessing: Boolean = false,
    val showOriginal: Boolean = false,
    val isControlsExpanded: Boolean = true,
    val recipe: FilmRecipe = FilmRecipe(),
    val photoResult: PhotoResult? = null,
    val errorMessage: String? = null,
    val errorDiagnostic: DiagnosticInfo? = null,
    val showDiagnosticsSheet: Boolean = false,
    val showRecipeDialog: Boolean = false,
    val showSaveNameDialog: Boolean = false
)
```

#### Darkroom Invariants:
1. **Zero-Render Navigation**: Switching `currentTab` (Film, Print, Tone, Detail) mutates only UI tab index. It does NOT trigger image re-decoding or full spectral compute.
2. **Before/After Memory Safety**: `showOriginal` references existing `photo.originalFile` via Coil/AsyncImage; it never allocates a full 50MP ARGB Bitmap on gesture touch down.

---

## 2. Reusable Component Contracts

### 2.1 `LabeledValueSlider`
- **Location**: `com.spektrashoot.app.ui.components.LabeledValueSlider`
- **Contract**:
  - `label: String`: Title text, allowed to wrap up to 2 lines, never clipped by fixed widths.
  - `value: Float`: Bound slider value, clamped to `valueRange`.
  - `onValueChange: (Float) -> Unit`: Instant update for preview adjustments.
  - `onValueChangeFinished: (() -> Unit)?`: Quality render trigger upon release.
  - `valueRange: ClosedFloatingPointRange<Float>`: Hardware or recipe bounds.
  - `valueDisplay: String`: Dedicated numeric readout (e.g. `+1.5 EV`, `2.7×`).
  - `enabled: Boolean`: Enables/disables interaction.
  - `disabledReason: String?`: Subtitle text when disabled.
  - `activeColor: Color?`: Tint color for track and thumb.

### 2.2 `ViewfinderOverlay`
- **Location**: `com.spektrashoot.app.ui.components.ViewfinderOverlay`
- **Contract**:
  - `cropSpec: CropSpec`: Authoritative crop specification.
  - `aspectOption: AspectRatioPolicy.Option`: Current aspect ratio option.
  - `confirmedZoomRatio: Float`: Real confirmed optical/digital zoom multiplier.
  - `tapFocusOffset: Offset?`: Focus/metering animation coordinate.

### 2.3 `CropSpec`
- **Location**: `com.spektrashoot.app.finish.CropSpec`
- **Contract**:
  - Pure function `calculate(sourceWidth, sourceHeight, targetOption, ...)` computes exact pixel integer rectangle and normalized `[0..1]` rectangle.
  - `requiresCrop`: boolean indicating if output dimensions deviate from source.
  - Center crop mathematical guarantee:
    - If `srcW / srcH > targetRatio`: crop left and right evenly.
    - If `srcW / srcH < targetRatio`: crop top and bottom evenly.
    - If `srcW / srcH == targetRatio`: cropRect equals source dimensions.
