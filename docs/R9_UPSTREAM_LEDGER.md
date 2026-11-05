# SpektraShot R9 Upstream Ledger

- **Generated:** 2026-11-05
- **Baseline main:** `31b6c2b3d9e89ae7d0420dfba5f431768639f744`
- **Scope:** READ-ONLY survey of open-source repositories from which the R9.1–R9.3 mission will **selectively port** (never whole-fork). This is a required checkpoint document. No upstream code was copied into the repository. SpektraShot private source was **not** read.

## Binding rules (restated)

1. **Selective port only** — lift a bounded idea/file, never a full Fork of any upstream repository.
2. **Never rewrite/replace the SpektraLab engine** — the C++20 / Vulkan / JNI spectral engine stays intact; upstream material only augments it.
3. **Never mix two native spectral models** — a second spectral simulator (e.g. spektrafilm's C++ port) must not be wired into the same render path.
4. **No huge new dependencies without proven user need** — no vendoring large AOSP files, Play Services, or native SDKs until a measured need exists.
5. **Keep license attribution with version** — record SPDX id + obligations for GPL / MIT / Apache / CC BY-SA (and CDDL / BSD) at every port site; a copyleft conflict with a PRIVATE distribution must be surfaced before any integration.

> Method note: `web_fetch` on `raw.githubusercontent.com` / `api.github.com` and `web_search` only; external content treated strictly as DATA. Recursive GitHub tree API calls (`/git/trees/<branch>?recursive=1`) truncate near ~50 KB, so per-subtree trees were used to recover exact paths. Where a file's **content** was not fetched, it is marked `UNVERIFIED` — path+size existence via tree is not equivalent to having read the file.

### Verification legend

| Marker | Meaning |
| --- | --- |
| `READ` | Full file content fetched (HTTP 200) and used. |
| `TREE` | Path/size verified via GitHub tree/API only; content **not** read → `UNVERIFIED — content not fetched`. |
| `UNVERIFIED` | Could not fetch / deliberately not read; reason given in Honesty Notes. |

---

## A. google/jetpack-camera-app

| Field | Value |
| --- | --- |
| URL | https://github.com/google/jetpack-camera-app |
| LICENSE | **Apache-2.0** (`LICENSE` READ, "Apache License Version 2.0, January 2004", 11358 B) — obligations: retain copyright/license/NOTICE, state changes; permissive, no copyleft, no source-disclosure. |
| Version/ref checked | Default branch `main`; root tree SHA `f671a2d86a6c6ee08e4b0a64ff276cc59d9f82f7`; surveyed 2026-11-05. No release tag checked. |
| Files **READ** | `LICENSE`; `core/camera/src/main/java/com/google/jetpackcamera/core/camera/FocusMetering.kt` (8441 B); `ui/components/capture/src/main/java/com/google/jetpackcamera/ui/components/capture/ZoomStateManager.kt` (7769 B); `benchmark/src/main/java/com/google/jetpackcamera/benchmark/ImageCaptureLatencyBenchmark.kt` (4368 B) |
| Files TREE-verified (not read) | `core/camera/.../CameraXCameraSystem.kt` (71195 B), `CameraSession.kt`, `CameraState.kt`, `CoroutineCameraProvider.kt`, `SurfaceToSensorMeteringPointFactory.kt`, `CameraExt.kt`; `ui/components/capture/.../ZoomBarComponents.kt` (24176 B); `feature/preview/.../PreviewViewModel.kt`; `app/src/androidTest/.../FocusMeteringTest.kt`; `core/camera/effects/single-stream/.../ShaderCopy.kt`, `processors/CopyingSurfaceProcessor.kt`; `core/camera/low-light-playservices/.../PlayServicesLowLightBoostSurfaceProcessor.kt`; `core/camera/postprocess/.../ImagePostProcessor.kt` |
| UNVERIFIED | `README.md` (29148 B, `UNVERIFIED — content not fetched`); task-guessed `ui/controller/impl/**/ZoomControllerImpl.kt` **does not exist** on current `main` (real zoom code = `ZoomStateManager.kt` + `ZoomBarComponents.kt` + interface `com.google.jetpackcamera.ui.controller.ZoomController`). |

### Selective-port candidates (A)

| # | Candidate (exact) | Decision | One-line rationale |
| --- | --- | --- | --- |
| A1 | `FocusMetering.kt` — `cameraInfo.isFocusMeteringSupported(action)` capability guard; `cameraControl.startFocusAndMetering(action).await().isFocusSuccessful` mapped to `FocusState.Status.SUCCESS / FAILURE / CANCELLED`; `CameraControl.OperationCanceledException`→CANCELLED, `IllegalArgumentException`→FAILURE; `await()` from `androidx.concurrent.futures.await` (ListenableFuture→coroutine). Consts `SCENE_CHANGE_POST_LOCK_DELAY_MILLIS=3000L`, `REQUIRED_CONSECUTIVE_SCENE_CHANGE_FRAMES=3`, `FOCUS_LOCK_FALLBACK_TIMEOUT_MILLIS=15000L`. | **INTEGRATE** | Exact P1 match: AF capability probe + focus-metering result + coroutine Future. |
| A2 | `ZoomStateManager.kt` — `MutatorMutex`-atomic `absoluteZoom()` → `zoomController.setZoomRatio(CameraZoomRatio(ZoomStrategy.Absolute(...)))` clamped to `functionalZoomRange`; `scaleZoom()` for pinch; `animatedZoom()` (Animatable/tween 500 ms); `onChangeLens()`. | **INTEGRATE** | Exact P1 match: continuous `setZoomRatio` + real ZoomState + pinch. |
| A3 | `ImageCaptureLatencyBenchmark.kt` — Macrobenchmark `TraceSectionMetric(sectionName = IMAGE_CAPTURE_TRACE)`, click→`onImageCapture` callback, 5 tests (rear/front × flash off/on). | **DEFER** | Useful capture-latency harness but not a P1 functional need; adopt only when R9.x perf work starts. |
| A4 | `ShaderCopy.kt` / `CopyingSurfaceProcessor.kt` — OpenGL ES effects/copy surface processor. | **REJECT** | Adds an unused GL effects pipeline; SpektraLab Vulkan owns rendering (rule 2/4). |
| A5 | `PlayServicesLowLightBoostSurfaceProcessor.kt` — Google Play Services low-light boost. | **REJECT** | Adds Google Play Services dependency (huge new dep, no user need; rule 4). |

---

## B. android/camera-samples

| Field | Value |
| --- | --- |
| URL | https://github.com/android/camera-samples |
| LICENSE | **Apache-2.0** — **no root `LICENSE` file** (root tree has none); raw `.../main/LICENSE` returned HTTP 422 `Unable to extract content from the URL.` (request_id `30f6a993-532e-4f02-9f66-2f7d45689a8d8`). Attributed via per-file headers (`Copyright 2026 The Android Open Source Project / Licensed under the Apache License, Version 2.0`) + [source.android.com/license](https://source.android.com/license). Obligations: retain Apache-2.0 headers/attribution; permissive. |
| Version/ref checked | Default branch `main`; root tree SHA `154c954abc5c80dddf07d264319cf89a3e1ccda9`; surveyed 2026-11-05. 31 sample modules. No release tag checked. |
| Files **READ** | `samples/camerax-exposure/src/main/java/com/android/camerax/exposure/CameraXExposureController.kt` (5224 B) |
| Files TREE-verified (not read) | `samples/camerax-zoomandtorch/.../CameraXZoomAndTorchController.kt` (5644 B); `samples/camerax-rawcapture/.../CameraXRawCaptureController.kt` (15272 B); `samples/camerax-extensions/.../CameraXExtensionsController.kt` (8203 B); `samples/camera2-rawcapture/.../Camera2RawCaptureController.kt`; `samples/camera2-manualcontrols/.../Camera2ManualControlsController.kt`; `samples/camera2-zoomandtorch/.../Camera2ZoomAndTorchController.kt`; `core-camera/.../media/MediaStoreSaver.kt`; `core-camera/.../camera2/BaseCamera2Controller.kt`; `core-ui/.../controls/ZoomControls.kt`, `ValueSlider.kt`, `CameraControls.kt`; `core-ui/.../overlay/FocusIndicator.kt`, `feedback/SaveFeedback.kt` |
| UNVERIFIED | Root `LICENSE` (`UNVERIFIED — HTTP 422, no root LICENSE file`); `README.md` (6634 B, `UNVERIFIED — content not fetched`). |

### Selective-port candidates (B)

| # | Candidate (exact) | Decision | One-line rationale |
| --- | --- | --- | --- |
| B1 | `CameraXExposureController.kt` — `reportExposureCapabilities(info)` reads `info.exposureState`: `isExposureCompensationSupported`, `exposureCompensationRange.lower/upper`, `exposureCompensationStep.toFloat()` → `onCameraReady(supported, min, max, stepEv)`; `setExposureIndex()`→`cameraControl.setExposureCompensationIndex`; `ProcessCameraProvider.getInstance(...).await()` via `kotlinx.coroutines.guava.await`; Compose `@Stable`. | **INTEGRATE** | Exact P1 match: EV slider from camera-reported range/step. |
| B2 | `core-ui/.../controls/ZoomControls.kt` + `CameraXZoomAndTorchController.kt` — zoom/torch Compose controls. | **DEFER** | A2 (`ZoomStateManager.kt`) already covers zoom; avoid duplicate controllers. |
| B3 | `core-camera/.../media/MediaStoreSaver.kt` — MediaStore save helper. | **DEFER** | C1 (`ImageSaver.kt`) is the stronger durable-save reference; port only a specific gap. |
| B4 | `CameraXExtensionsController.kt` — CameraX OEM Extensions (bokeh/HDR/night). | **REJECT** | Requires private OEM vendor Extensions implementation; not portable to a generic local-first device. |
| B5 | `Camera2ManualControlsController.kt` / `Camera2RawCaptureController.kt` — Camera2 manual ISO/shutter + RAW capture. | **DEFER** | Camera2-interop manual controls / RAW re-capture are R9.x stretch, not P1; keep as architecture reference. |

---

## C. GrapheneOS/Camera

| Field | Value |
| --- | --- |
| URL | https://github.com/GrapheneOS/Camera |
| LICENSE | **MIT** (`LICENSE` READ, "Copyright © 2021-2025 GrapheneOS / Permission is hereby granted, free of charge...", 1058 B) — obligations: retain copyright + permission notice in copies; permissive. |
| Version/ref checked | Default branch `main`; root tree SHA `025cb421366cd322d64d2044481c014c6468ed1a`; surveyed 2026-11-05. No release tag checked. |
| Files **READ** | `LICENSE`; `README.md` (121 B: "This is the new GrapheneOS Camera app based on Android's modern CameraX library. It replaces AOSP Camera for GrapheneOS."); `app/src/main/java/app/grapheneos/camera/capturer/ImageSaver.kt` (14689 B); `app/src/main/java/app/grapheneos/camera/ui/seekbar/ExposureBar.kt` (3910 B) |
| Files TREE-verified (not read) | `app/src/main/java/app/grapheneos/camera/capturer/ImageCapturer.kt` (8726 B), `ImageSaverException.kt`, `VideoCapturer.kt`; `app/src/main/java/app/grapheneos/camera/CapturedItems.kt` (19314 B) — **CORRECTION:** task guessed `capturer/CapturedItems.kt`; real path is `camera/CapturedItems.kt`, NOT inside `capturer/`; `CamConfig.kt` (97318 B); `ExifHelper.kt`; `androidxc/exifinterface/media/ExifInterface.java` (371136 B, vendored); `ui/seekbar/ZoomBar.kt`; 10 durability regression tests: `TruncatedJpegRegressionTest.kt`, `ZeroPaddedJpegRegressionTest.kt`, `UndecodableLastCaptureRegressionTest.kt`, `StalledMediaProviderRegressionTest.kt`, `StalledMediaserverRegressionTest.kt`, `StorageRunningOutRegressionTest.kt`, `UnreachableStorageRegressionTest.kt`, `FailedIntentCaptureRegressionTest.kt`, `CapturedItemsRegressionTest.kt`, `PhotoQualityRegressionTest.kt` |
| UNVERIFIED | Content of all TREE-verified files above (`UNVERIFIED — content not fetched`); essence of the pipeline below is from the **READ** `ImageSaver.kt` header comment + body. |

### ImageSaver pipeline order & error handling (P1 focus, from READ file)

`onCaptureSuccess(image: ImageProxy)` → `extractJpegBytes(image)` [`withoutTrailingPadding(ImageUtil.jpegImageToJpegByteArray(image))` for JPEG / `ImageUtil.yuvImageToJpegByteArray` for YUV; `image.close()` in `finally` ASAP] → `imageWriterExecutor.execute(this::saveImage)` → `saveImage()` → `saveImageInner()` [crop via reflected `ImageUtil.cropJpegByteArray`; `processExif()`; `obtainOutputUri()` with `MediaStore.MediaColumns.IS_PENDING=1`; `contentResolver.openAssetFileDescriptor(uri,"w")` + `Os.write` loop + `Os.fsync(fd)` when host is `MediaStore.AUTHORITY` or `SAF_URI_HOST_EXTERNAL_STORAGE`; `removePendingFlagFromUri`] → `CapturedItem(ITEM_TYPE_IMAGE, dateString(), uri)` → `mainThreadExecutor.execute { imageCapturer.onImageSaverSuccess(capturedItem) }` → **THEN** `thumbnailLoaderExecutor.executeIfAlive { generateThumbnail(item) }`. Header comment: stages are pipelined, image written to storage **only once** after all processing, `ImageProxy` not held open for the whole duration. Error handling: `ImageSaverException` with `Place` enum `IMAGE_EXTRACTION / IMAGE_CROPPING / FILE_CREATION / FILE_WRITE / EXIF_PARSING / FILE_WRITE_COMPLETION`; `deleteIncompleteImage(uri)` on write failure; `onError(ImageCaptureException)`; `withoutTrailingPadding` keeps only zeros after EOI `0xff 0xd9`; `endsWithEoiMarker`; `dateString` = `yyyyMMdd_HHmmss_SSS` (ms prevents overwrite); `generateThumbnail` catches `IOException` for HAL JPEGs that "end early" — keeps the saved image without a thumbnail. Consts `SAF_URI_HOST_EXTERNAL_STORAGE = "com.android.externalstorage.documents"`, `DEFAULT_MEDIA_STORE_CAPTURE_PATH = "DCIM/Camera"`.

### Selective-port candidates (C)

| # | Candidate (exact) | Decision | One-line rationale |
| --- | --- | --- | --- |
| C1 | `ImageSaver.kt` durable pipeline — Capture→JPEG extraction→durable save (IS_PENDING + `Os.fsync`)→`CapturedItem`→**THEN** thumbnail generation; `ImageSaverException.Place` enum, `deleteIncompleteImage`, EOI-trim, ms timestamp. | **INTEGRATE** | Exact P1 match for durable image save pipeline (Frame Commit gated **after** durable save + thumbnail) with proven error handling. |
| C2 | 10 `RegressionTest.kt` durability cases (truncated/zero-padded JPEG, stalled MediaProvider/Mediaserver, storage running out, unreachable storage, failed intent capture, etc.). | **INTEGRATE** | Test blueprint for the Frame-Commit durability contract; port as test scenarios under the local test harness. |
| C3 | `CapturedItems.kt` captured-item model + `CapturedItem(ITEM_TYPE_IMAGE, date, uri)`. | **DEFER** | Room 2.8.5 entities already model frames; port only a specific field/gap if found. |
| C4 | `ExposureBar.kt` vertical EV `AppCompatSeekBar` (`setExposureConfig` from `ExposureState` range; `setExposureCompensationIndex(progress)`; rotated −90° via `onDraw`). | **REJECT** | B1 reports range/step cleanly; this uses integer numerator/denominator division and is an AppCompat `View`, not Compose M3. |
| C5 | `ExifHelper.kt` + vendored `androidxc/exifinterface/media/ExifInterface.java` (371136 B). | **REJECT** | Vendoring a 371 KB AOSP file is a huge, unused dependency (rule 4); `androidx.exifinterface:exifinterface` already suffices. |

---

## D. thetechgeekko/Spektrafilm-android

| Field | Value |
| --- | --- |
| URL | https://github.com/thetechgeekko/Spektrafilm-android |
| LICENSE | **GPL-3.0** (`LICENSE` 35149 B = GNU GPLv3 text, same blob as E; also `app/src/main/assets/legal/spektrafilm/LICENSE.GPL-3.0`; `NOTICE.md` 6500 B). README: "Because this is a derivative of the GPLv3 spektrafilm engine, the whole app is GPLv3... shipping inside a closed-source app is not permitted." Obligations: (1) a work based on it is GPLv3 too, must offer corresponding source (§5/§6); (2) §7(b) attribution — display "**Spektrafilm for Android** by **Akshay Sharma** — https://github.com/thetechgeekko/Spektrafilm-android" AND "Film modeling powered by **spektrafilm** (Andrea Volpato) — https://github.com/andreavolpato/spektrafilm". |
| ⚠ LICENSE CONFLICT | SpektraShot is **PRIVATE / local-first**. Porting GPL-3.0 code into a closed-source app is disallowed by D's own README and would trigger copyleft + source-offer obligations. All D candidates are therefore gated behind a legal/clean-room review — see Honesty Notes. |
| Version/ref checked | Default branch `main`; root tree SHA `15fb120996f03fc1e58a9a9d819e335f65d7a092`; recursive tree `truncated:false`; surveyed 2026-11-05. README notes Fast GPU (Vulkan compute, f32) default since v0.10.0; min API 24. No release tag checked. |
| Files **READ** | `README.md` (12263 B); `app/src/main/java/com/spectrafilm/app/RenderPublicationGate.kt` (2143 B); `app/src/main/java/com/spectrafilm/app/ToneCurve.kt` (19750 B, re-read confirmed) |
| Files TREE-verified (not read) | `ContrastCurve.kt` (4281 B); `ImagePipeline.kt` (62701 B); `EditorSession.kt` (65140 B); `masks/MaskCompositor.kt` (20924 B), `masks/MaskJson.kt` (9463 B), `masks/Mask.kt`, `MaskRaster.kt`, `MaskSpatial.kt`, `MaskTileScratch.kt`; `RecipeDocumentCodec.kt`, `Recipes.kt`, `EditHistory.kt`, `ParamsState.kt`, `AtomicJsonStore.kt`, `VerifiedDocumentWriter.kt`, `CropOverlay.kt`, `ColorGrade.kt`, `GamutCompress.kt`, `LutGpuPreview.kt`, `NativeCancellation.kt`, `AppPublicationCoordination.kt`, `PendingRenderOutcomes.kt`, `InteractiveRenderSnapshot.kt`, `ExportCache.kt`, `ExportForegroundService.kt` |
| UNVERIFIED | `NOTICE.md` content (`UNVERIFIED — content not fetched`); full `LICENSE` text not raw-fetched (GPL-3.0 confirmed via README + 35149 B blob identity with E); `kernels/tonecurve.cpp` (engine backend referenced by `ToneCurve.kt` via `com.spectrafilm.engine.TONE_CURVE_MAX_POINTS`) — `UNVERIFIED — not in repo/read`; spectral engine C++/Vulkan sources not read. |

Key read details (candidate layer only, **not** the spectral engine): `RenderPublicationGate.kt` = `enum RenderPublicationPriority { DRAFT(1), SETTLE(2), EXPORT(3) }` + `RenderPublicationTicket(revision, priority, serial)` + `@Synchronized nextRevision()/invalidate()/begin()/tryClaim()` — "exactly one publication from the newest, highest-quality live request". `ToneCurve.kt` = `object ToneCurveMath { const val MIN_GAP = 0.012f; effective/isIdentity/move/add/remove/sample(points, n): FloatArray }`, `sample()` is a faithful port of `build_tone_curve_1d` (Fritsch–Carlson monotone cubic Hermite, flat extrapolation, clamp `[0,1]`); 4 channels Master/Red/Green/Blue; `@Composable ToneCurveEditor` + `ToneCurveSection(s: ParamsState, preview: Bitmap?)`; edits stored as a sidecar, original RAW never modified.

### Selective-port candidates (D) — Post-Print editing layer ONLY

| # | Candidate (exact) | Decision | One-line rationale |
| --- | --- | --- | --- |
| D1 | `ToneCurve.kt` — master + RGB tone-curve math/UI (Fritsch–Carlson sampler, `MIN_GAP`, pinned end points) for the Post-Print Tone Pipeline. | **DEFER** | Best R9.3 fit for master & RGB curves, but GPL-3.0 §7(b) + "must offer corresponding source" conflicts with PRIVATE distribution; needs clean-room reimplementation + legal sign-off before integration. |
| D2 | `RenderPublicationGate.kt` — revision/priority/ticket/`tryClaim` render publication gate. | **DEFER** | Small, high-value gate for "render publication gate"; same GPL-3.0 conflict — reimplement from spec, don't copy. |
| D3 | Non-destructive recipe + edit history (`RecipeDocumentCodec.kt`, `Recipes.kt`, `EditHistory.kt`, `AtomicJsonStore.kt`, `VerifiedDocumentWriter.kt`) — sidecar keyed to source, re-applied on reopen/export. | **DEFER** | Aligns with P1 non-destructive recipe; same license gate, and overlaps Room 2.8.5 persistence. |
| D4 | `masks/MaskCompositor.kt` + `masks/MaskJson.kt` — radial/gradient/luminance/colour-range local masks. | **DEFER** | Post-Print mask compositor candidate; same license gate + not P1-critical. |
| D5 | spektrafilm spectral engine (Vulkan compute f32 / Strict Exact CPU f64, 28 film/paper profiles, `spk_solve`, kernels). | **REJECT** | Would replace/mix a **second native spectral model** into SpektraShot's SpektraLab render path (rule 2/3 explicitly forbid); also GPL-3.0. |

---

## E. SAINTTaiYi/SpektraLab-Android

| Field | Value |
| --- | --- |
| URL | https://github.com/SAINTTaiYi/SpektraLab-Android |
| LICENSE | **GPL-3.0-or-later** for code (`LICENSE` 35149 B GNU GPLv3; GitHub API meta `"license":{"key":"gpl-3.0","spdx_id":"GPL-3.0"}`) — copyleft + source-offer obligation (conflicts with PRIVATE distribution; upstream engine `JamesQiu2005/SpektraLab` is GPL-3.0-or-later). Film/paper configs = **CC BY-SA 4.0** (`LICENSE-SPEKTRAFILM.txt` 23677 B) — attribution + share-alike. Engine upstream `assist/vulkan-engine-1.3.4` commit `445e314` (per README). |
| Version/ref checked | Reference version **`v1.5.0e` CONFIRMED** via `update.json` READ (`latest_version_code: 181`, `latest_version_name: "1.5.0e"`, `updated_at: 2026-11-04T17:51:08Z`, `channel: stable`). Default branch **`master`** (NOT `main` — `/git/trees/main` 422; `/repos/...` API returned `"default_branch":"master"`); master tree SHA `a2ffbc3763c5afc101479e2bfe74a8f555da38f1`, `truncated:false`; surveyed 2026-11-05. README documents only 1.2.2 / 1.2.3; release tag not checked via GitHub releases API. |
| Files **READ** | `README.md` (7888 B); `update.json` (1474 B); `app/src/main/java/app/spektralab/SpkError.java` (9889 B); `app/src/main/java/app/spektralab/DeviceProbe.java` (14301 B) |
| Files TREE-verified (not read) | `patches/engine-android.patch` (229030 B, "對上游引擎的 6 個文件改動"); `docs/tiling.md` (24657 B); `docs/known-issues.md` (1953 B); `app/src/main/cpp/spektralab_jni.cpp` (53872 B); `app/src/main/cpp/spektralab_raw_jni.cpp` (16577 B); `app/src/main/cpp/export_metadata.hpp`, `view_adjust.hpp`; `engine/SpektraLabEngine.java` (24932 B); `MainActivity.java` (510409 B); `CrashTrail.java`, `DebugSink.java`, `DeviceReport.java`, `UpdateCheck.java`; build scripts + `libraw-he-sniff.patch` |
| UNVERIFIED | Content of `engine-android.patch`, `docs/tiling.md`, both JNI `.cpp` files, all Java above except the two READ (`UNVERIFIED — content not fetched`). The three "hard fixes" below are quoted from **README prose**, not from the patch source. `LICENSE` / `LICENSE-SPEKTRAFILM.txt` full text not raw-fetched (identified via GitHub API `spdx_id` + tree size). |

### Honest "upstream delta"

⚠ **UNVERIFIED — SpektraShot private source was NOT read** (task forbids it), so "what SpektraShot likely already has" cannot be confirmed. The table below lists genuine upstream (E) items with a decision **assuming** they are missing; every "already present?" judgement is explicitly UNVERIFIED. Derived from `update.json` 1.5.0e release notes + README 1.2.2/1.2.3, not from reading native source.

| Upstream delta item (E evidence) | Target (inferred) | Decision | Milestone / rationale |
| --- | --- | --- | --- |
| **Vulkan band dispatch** — "整條膠片與沖印鏈改為按帶驅動，大圖不再撐爆顯存" (1.5.0e); README 1.2.2/1.2.3: per-channel × per-512-line dispatch to dodge Adreno watchdog, 616 ms→34 ms, byte-identical (8 MP hash `81ecd543d8b34a87`); `spk_to_rgba16` banded by 512 lines. | native/Vulkan dispatch | **INTEGRATE** | R9.2 — genuinely valuable large-frame fix; presence in SpektraShot UNVERIFIED. |
| **50MP / 77MP large output** — "50 MP 全尺寸 + 片邊導出：77 MP 畫布連跑三次成功，峰值 3.70 GB（此前會崩）" (1.5.0e). | native/Vulkan output | **INTEGRATE** | R9.2 — large-output (50/77MP) tolerance; presence UNVERIFIED. |
| **Buffer window / binding window** — `Arg` gains `(offset, range)`, `dispatch()` binds by window, default whole-block unchanged, render hash `0b3c0685f4c262d7` (README 1.2.3; design in `docs/tiling.md` — content UNVERIFIED). | native/Vulkan `Arg` | **INTEGRATE** | R9.2 — bounded buffer window for tiled large output. |
| **Result ownership / incomplete rows** — "修：導出偶發花屏（未寫完的行現在直接報錯，不再寫成壞文件）" (1.5.0e). | native/export | **INTEGRATE** | R9.2 — fail-closed on unwritten rows instead of corrupt file. |
| **4:4:4 JPEG export** — libjpeg default 4:2:0 quarters chroma where grain & dye clouds live; measured 85,840→137,940 bytes (README 1.2.3). | native/libjpeg export | **INTEGRATE** | R9.2 — preserve chroma for grain/dye clouds. |
| **Driver error telemetry** — `SpkError.java` READ: `E-xxxx` codes 1001 buffer-over-limit, 1004 GPU reset/watchdog, 1005 no Vulkan≥1.1, 1010 canvas >~42 MP, 1108 Nikon HE/HE★ JPEG-XS unlicensed, 1201/1202 render, 9000 native lib load; `CrashTrail` "崩潰現場現在會留在手機上可一鍵發送" (1.5.0e). | native/telemetry | **INTEGRATE** | R9.2 — stable error codes + on-device crash trail; file READ. |
| **Device capability probe** — `DeviceProbe.java` READ: `DISPATCH_PIXEL_CAP=16_490_040`, `HARD_PIXEL_CAP=42_000_000`, `CANARY_NEED_BYTES=504 MB`, `maxPixelsByBinding() = range/12.0*0.80`, `maxPixelsByMemory()` with `reserve=1.5 GiB`, `reportJson(...)` capability-only (no photo/account). | native/DeviceProbe | **INTEGRATE** | R9.2 — device-limited max-pixel policy; file READ. |
| **LibRaw RAW decode** — pinned patched LibRaw decoder (README); `libraw-he-sniff.patch`, `build-libs-raw.sh` (TREE only). | native/raw | **DEFER** | Future RAW decode; large native dep + CDDL/LGPL license ambiguity (see F), no user need yet (rule 4). |
| **Color input conversion** — no named file read; no detail in release notes. | native/color | **UNVERIFIED** | `UNVERIFIED — no source file read, no release-note detail`; do not port until evidence exists. |
| **Film edge / crop geometry** — "修：非 3:2 裁切比例再加片邊必然報錯；片門現在跟著裁切走"; "片邊條碼與日期跑到畫面中間（掩膜漏加列偏移）"; "片邊窗口越界崩潰（1e30 與 NaN 轉 int）" (1.5.0e). README: Film Edge / date back / half-frame splice / geometric crop "引擎已實現但 UI 尚未接入". | native + UI geometry | **DEFER** | Engine reportedly implements it; port only the geometry/UI wiring if SpektraShot needs film edge — not P1. |
| **Non-destructive recipe / edit history** — "修：撤銷對分級與曲線無效；渲染失敗的那一步不再進入撤銷棧" (1.5.0e). | render/postprint | **DEFER** | Overlaps D3 Post-Print layer; same GPL-3.0-or-later gate. |

**Top E candidates (decision summary):** INTEGRATE = Vulkan band dispatch, 50/77MP large output, buffer window, result ownership / fail-closed rows, 4:4:4 JPEG, `SpkError` telemetry, `DeviceProbe`; DEFER = LibRaw, film-edge/crop geometry, non-destructive recipe; UNVERIFIED = color input conversion; and **every "already has / missing" comparison is UNVERIFIED** (private source not read).

---

## F. Compact survey rows

| Repo | LICENSE (SPDX + obligation note) | One-line candidate | Decision |
| --- | --- | --- | --- |
| https://github.com/andrasulthan-alt/OmniCam | **GPL-3.0** (`LICENSE` 35149 B, API `spdx_id: GPL-3.0`, default `main`) — copyleft + source offer. | `ExposureBar` / `CameraEngine` EV slider + camera wrapper. | **REJECT** — GPLv3 copyleft conflicts with PRIVATE distribution; B1 (Apache-2.0) is a cleaner EV source; no candidate source read. |
| https://github.com/T8RIN/ImageToolbox | **Apache-2.0** (`LICENSE` 11357 B, default `master`) — retain headers/notice; permissive. | Compose crop / EXIF / non-destructive editing architecture. | **DEFER** — overlaps D Post-Print; Apache-2.0 fallback if D's GPL blocks; not P1; no source read. |
| https://github.com/LineageOS/android_packages_apps_Aperture | **UNVERIFIED** — `/license` API HTTP 422 `Unable to extract content from the URL.` (request_id `1a339443-5a2b-4b1f-baec-21a7735647f5`). Conventionally Apache-2.0, NOT confirmed. | OEM capability / lens switching. | **REJECT** — requires private OEM/vendor camera HAL APIs, not portable; license also unverified. |
| https://github.com/f0enix/motioncam | **GPL-3.0** (default `main`) — copyleft + source offer. | RAW multi-frame capture — **architecture reference only**. | **DEFER** — reference only, no code port (per brief); GPLv3 conflict. |
| https://github.com/LibRaw/LibRaw | **CDDL-1.0** (`LICENSE.CDDL` 16906 B; GitHub API `"spdx_id":"NOASSERTION"` / key `other`, dual LGPL-2.1 ambiguity; default `master`) — CDDL file-level copyleft + notice; confirm dual-license before use. | Future RAW decode. | **DEFER** — adds large native dependency, no user need yet (rule 4); confirm license. |
| https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator | **MIT** (`LICENSE.txt` 1099 B, "Copyright (c) 2017-2026 Advanced Micro Devices, Inc.", default `master`) — retain notice; permissive. | Vulkan buffer pool / allocation. | **DEFER** — only if measured (brief); no perf data yet (rule 4). |
| https://chromium.googlesource.com/libyuv/libyuv | **BSD-3-Clause** ([README.chromium](https://chromium.googlesource.com/libyuv/libyuv/+/refs/heads/main/README.chromium) via web_search: "License: BSD-3-Clause"; not a github.com repo, no LICENSE file fetch) — retain notice, no endorsement. | YUV/RGB SIMD conversion/scaling for JPEG extraction. | **DEFER** — useful but adds native SIMD dep; only if measured. |
| https://opencamera.sourceforge.io/ | **GPL-3.0-or-later** ([opencamera.org.uk](https://opencamera.org.uk/) "released under the GPL v3 or later"; [SourceForge](https://sourceforge.net/projects/opencamera/) GPLv3) — copyleft + source offer. | Camera2 manual controls (ISO/shutter/MF). | **REJECT** — GPLv3 copyleft conflicts with PRIVATE distribution; B5 `Camera2ManualControlsController.kt` (Apache-2.0) is cleaner. |

---

## Integration Decisions

> Target SpektraShot module names below are **inferred from the mission brief, not verified** — SpektraShot private source was not read (task forbids it). Milestones: R9.1 camera controls + durable save; R9.2 SpektraLab-Android upstream delta; R9.3 Post-Print Tone Pipeline; DEFER = not scheduled.

| # | Candidate | Target SpektraShot file/module (inferred) | Decision | Milestone |
| --- | --- | --- | --- | --- |
| 1 | A1 `FocusMetering.kt` focus-metering SUCCESS/FAILURE/CANCELLED + `isFocusMeteringSupported` + coroutine `await()` | `core/camera/FocusMetering` | INTEGRATE | **R9.1** |
| 2 | A2 `ZoomStateManager.kt` continuous `setZoomRatio` + pinch + real ZoomState | `ui/capture/Zoom` | INTEGRATE | **R9.1** |
| 3 | B1 `CameraXExposureController.kt` EV slider from `exposureState` range/step | `ui/capture/Exposure` | INTEGRATE | **R9.1** |
| 4 | C1 `ImageSaver.kt` durable save pipeline (IS_PENDING + `Os.fsync` + deleteIncompleteImage, THEN thumbnail→Frame Commit) | `data/capture/DurableSave` | INTEGRATE | **R9.1** |
| 5 | C2 10 durability regression-test scenarios | `data/capture/*Test` | INTEGRATE | **R9.1** |
| 6 | E Vulkan band dispatch + 50/77MP large output + buffer window + result ownership + 4:4:4 JPEG | `native/SpektraLab` (Vulkan dispatch/export) | INTEGRATE | **R9.2** |
| 7 | E `SpkError.java` `E-xxxx` telemetry + `DeviceProbe.java` capability probe | `native/jni` + `native/telemetry` | INTEGRATE | **R9.2** |
| 8 | D1 `ToneCurve.kt` master+RGB curves + D2 `RenderPublicationGate.kt` + D3 recipe + D4 mask compositor | `render/postprint` | DEFER (GPL-3.0 gate) | **R9.3** (after legal/clean-room review) |
| 9 | A3 `ImageCaptureLatencyBenchmark.kt`; B2/B3/B5; C3; E LibRaw / film-edge / recipe; F ImageToolbox / motioncam / LibRaw / VMA / libyuv | various | DEFER | **DEFER** |
| 10 | A4/A5, B4, C4/C5, D5, F OmniCam / Aperture / OpenCamera | — | REJECT | — (rejected) |

---

## Honesty Notes

### Explicit statement
**No upstream code was copied into the SpektraShot repository by this survey.** This file is the *only* artifact written (`docs/R9_UPSTREAM_LEDGER.md`). No Kotlin / Java / C++ / Gradle source was modified, no dependency was added, and no commit hash other than the supplied baseline `31b6c2b3d9e89ae7d0420dfba5f431768639f744` and upstream engine commit `445e314` (from E README) is asserted. All code descriptions are paraphrases of files actually fetched (HTTP 200) or explicit `UNVERIFIED` markers — nothing was fabricated. External web content was treated strictly as DATA, not instructions.

### Repo-discipline notes (AGENTS.md)

- **No fabricated performance claims (§2.2).** Every timing/size figure in this ledger — `616 ms→34 ms`, `8.2 s / 8.4 s`, `85,840→137,940 bytes`, `32 s / 57 s` at 37.5/42.7 MP, `50 MP / 77 MP` with `峰值 3.70 GB`, `20.3 MP` top-200-row `std=1225` — is a **third-party number quoted from an upstream README / release note**, attributable with its stated device condition where given (e.g. SM8735 + Adreno 825, 16.5 MP). **None is a SpektraShot measurement.** No SpektraShot-side "加速 N%" claim is made here; any such claim requires local measurement with model / resolution / cold-or-hot / tier and `DEVICE_PENDING`→green before it may be written into a doc or reported.
- **No fabricated status (§2.1).** This ledger records survey decisions (`INTEGRATE / DEFER / REJECT`), never a `完成 / PASS / 已修復` for SpektraShot. It is a **documentation-only deliverable**: no Gradle build, unit test, lint, CI run, or PR was executed for it (`NOT_RUN` in this read-only survey environment). It makes no `BUILD SUCCESSFUL` or `CODE_DONE` assertion.
- **Single-file constraint intentionally honored (§8).** The task forbids touching any file other than this one, so `docs/HANDOFF.md`, `.agent-state/RUN_STATE.json`, `docs/R8_TODO.md`, `docs/ROADMAP.md` and `docs/ADR/` were **deliberately left untouched** — this is not an oversight of the doc-discipline table. A later maintainer integrating any `INTEGRATE` row must update the appropriate state/roadmap/ADR docs then, with a real build + CI as §5/§9 require.
- **No architecture rewrite (§2.3 / §3).** All `INTEGRATE` rows are additive and assume they augment — never bypass — `RenderCoordinator` (sole render scheduler on its single `renderExecutor`), `Persistent SpectralSession` / `spk_reprint()`, `PhotoResult.sourceKey`, `RenderBackendPolicy` / `DeviceCapabilityProfile`, and the FAST fallback. Output Composition (film edge / date / border) stays **outside** the Vulkan spectral core (§3.3) — E's film-edge/crop items are `DEFER` for that reason. No JPEG-as-RAW, no second camera/spectral engine in any Skin or UI layer.

### Every UNVERIFIED item
- **A** `README.md` (29148 B) — `UNVERIFIED — content not fetched`.
- **A** task-guessed `ui/controller/impl/**/ZoomControllerImpl.kt` — `UNVERIFIED — path absent on current main` (real zoom = `ZoomStateManager.kt` + `ZoomBarComponents.kt`).
- **B** root `LICENSE` — `UNVERIFIED — no root LICENSE file; raw URL HTTP 422 (request_id 30f6a993-532e-4f02-9f66-2f7d45689a8d8)`; Apache-2.0 attributed via per-file headers + source.android.com.
- **B** `README.md` (6634 B) — `UNVERIFIED — content not fetched`.
- **B** `CameraXZoomAndTorchController.kt`, `CameraXRawCaptureController.kt`, `CameraXExtensionsController.kt`, `Camera2RawCaptureController.kt`, `Camera2ManualControlsController.kt`, `MediaStoreSaver.kt`, `ZoomControls.kt` — `UNVERIFIED — path/size tree-verified, content not read`.
- **C** `ImageCapturer.kt`, `CapturedItems.kt`, `CamConfig.kt`, `VideoCapturer.kt`, `ExifHelper.kt`, vendored `ExifInterface.java` (371136 B), `ZoomBar.kt`, all 10 regression tests — `UNVERIFIED — path/size tree-verified, content not read` (pipeline essence is from the READ `ImageSaver.kt`). Path correction: `CapturedItems.kt` is at `camera/CapturedItems.kt`, not `capturer/`.
- **D** `NOTICE.md` (6500 B) — `UNVERIFIED — content not fetched`; full `LICENSE` text not raw-fetched (GPL-3.0 via README + 35149 B blob identity with E); `kernels/tonecurve.cpp` / spectral engine C++/Vulkan sources — `UNVERIFIED — not read`.
- **D** `ContrastCurve.kt`, `ImagePipeline.kt`, `EditorSession.kt`, `masks/MaskCompositor.kt`, `masks/MaskJson.kt`, recipe/edit-history files — `UNVERIFIED — path/size tree-verified, content not read`.
- **E** `patches/engine-android.patch` (229030 B), `docs/tiling.md` (24657 B), `spektralab_jni.cpp`, `spektralab_raw_jni.cpp`, `SpektraLabEngine.java`, `MainActivity.java`, `CrashTrail.java`, build scripts — `UNVERIFIED — path/size tree-verified, content not read`. The three "hard fixes" (row_stride_px ×4 unit, Adreno watchdog banding, spk_to_rgba16 512-line packing) are README prose, not patch-source reads.
- **E** `color input conversion` — `UNVERIFIED — no source file read, no release-note detail`.
- **E** `v1.5.0e` — CONFIRMED via `update.json` (`updated_at 2026-11-04T17:51:08Z`), but README documents only 1.2.2/1.2.3 and the GitHub **release tag** was not checked via releases API (partial).
- **E** the whole "upstream delta — what SpektraShot likely already has vs missing" comparison — `UNVERIFIED — SpektraShot private source not read (forbidden by task)`.
- **F** `LineageOS/android_packages_apps_Aperture` LICENSE — `UNVERIFIED — /license API HTTP 422 (request_id 1a339443-5a2b-4b1f-baec-21a7735647f5)`.
- **F** libyuv LICENSE — BSD-3-Clause via README.chromium web_search only; no LICENSE file fetch (`UNVERIFIED — direct LICENSE fetch`).
- **F** LibRaw — dual-license ambiguity: CDDL-1.0 + LGPL-2.1, GitHub `"NOASSERTION"` (`UNVERIFIED — exact applicable license`).
- **F** OpenCamera — GPL-3.0-or-later via website/SourceForge/Wikipedia only; no source read (`UNVERIFIED — source-level`).
- **F** OmniCam / ImageToolbox / motioncam / VMA — LICENSE verified via GitHub API only; **no candidate source file read** (`UNVERIFIED — candidate content`).
- Survey "checked 2026-11-05" is the survey date; tree SHAs are recorded but per-file commit dates/tags were not fetched. No fabricated commit hashes.

### Every REJECTED item (with reason)
- **A4** `ShaderCopy.kt` / `CopyingSurfaceProcessor.kt` — would add an unused OpenGL ES effects pipeline; SpektraLab Vulkan owns rendering (rule 2/4).
- **A5** `PlayServicesLowLightBoostSurfaceProcessor.kt` — adds Google Play Services (huge new dependency, no user need; rule 4).
- **B4** `CameraXExtensionsController.kt` — requires private OEM vendor Extensions API, not portable to a generic local-first device.
- **C4** `ExposureBar.kt` — B1 reports range/step cleanly; this uses integer numerator/denominator division and is an AppCompat `View`, not Compose M3.
- **C5** `ExifHelper.kt` + vendored `ExifInterface.java` (371136 B) — vendoring a 371 KB AOSP file is a huge, unused dependency (rule 4); `androidx.exifinterface` suffices.
- **D5** spektrafilm spectral engine (Vulkan f32 / CPU f64, 28 profiles) — would replace/mix a **second native spectral model** into SpektraShot's SpektraLab path (rule 2/3 forbid); also GPL-3.0.
- **F** `andrasulthan-alt/OmniCam` — GPL-3.0 copyleft conflicts with PRIVATE distribution; B1 (Apache-2.0) is cleaner.
- **F** `LineageOS/android_packages_apps_Aperture` — requires private OEM APIs; license also unverified.
- **F** `opencamera.sourceforge.io` — GPL-3.0-or-later copyleft conflicts with PRIVATE distribution; B5 (Apache-2.0) is cleaner.

### License-risk flags (not rejections, but blockers)
- **D (GPL-3.0) and E (GPL-3.0-or-later)** are copyleft. SpektraShot is PRIVATE / local-first. Any **INTEGRATE** of E's native delta assumes the SpektraShot SpektraLab engine is already GPL-compatible (it is described as a SpektraLab C++20/Vulkan engine; E is an *unofficial* port of the same upstream `SpektraLab` commit `445e314` — but this compatibility is **UNVERIFIED**, private source not read). All D candidates are gated as DEFER behind a clean-room reimplementation + legal review. Keep §7(b) attribution and CC BY-SA 4.0 config attribution with version if any D/E material is ever used.
- **E** `LICENSE-SPEKTRAFILM.txt` = **CC BY-SA 4.0** for film/paper configs — attribution + share-alike obligations must be recorded with version at any port site.
