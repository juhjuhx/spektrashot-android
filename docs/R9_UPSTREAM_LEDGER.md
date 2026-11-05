# R9 Open-Source Upstream Ledger

狀態以實際讀取的 commit、README、LICENSE 與列出的相關原始碼為準。空白或待查項目不得當成已核實授權；整合前需將每列更新為明確的 PORT、REUSE EXISTING 或 DEFER。

| ID | Repository | Required source / evidence | Commit | LICENSE | Initial disposition |
|---|---|---|---|---|---|
| A | [google/jetpack-camera-app](https://github.com/google/jetpack-camera-app) | README; LICENSE; FocusMetering.kt; ZoomControllerImpl.kt; CameraXCameraSystem.kt; CameraXCameraSystemRepository.kt; ImageCaptureLatencyBenchmark.kt | PENDING | PENDING | Focus future/result, zoom coalescing, benchmark and feature constraints |
| B | [android/camera-samples](https://github.com/android/camera-samples) | README; LICENSE; CameraXExposureController.kt; Camera2ManualControlsController.kt; CameraXZoomAndTorchController.kt; Camera2RawCaptureController.kt; CameraXRawCaptureController.kt; CameraXExtensionsController.kt | PENDING | PENDING | Public CameraX/Camera2 API behavior |
| C | [GrapheneOS/Camera](https://github.com/GrapheneOS/Camera) | README; LICENSE; ImageSaver.kt; ImageCapturer.kt; CapturedItems.kt; ExposureBar.kt; ZoomBar.kt | PENDING | PENDING | Durable save → thumbnail pipeline and capture-result handling |
| D | [thetechgeekko/Spektrafilm-android](https://github.com/thetechgeekko/Spektrafilm-android) | README; LICENSE; ToneCurve.kt; ContrastCurve.kt; ImagePipeline.kt; EditorSession.kt; RenderPublicationGate.kt; masks/MaskCompositor.kt; masks/MaskJson.kt | PENDING | PENDING | Post-Print tone model only; do not mix Native engine |
| E | [SAINTTaiYi/SpektraLab-Android](https://github.com/SAINTTaiYi/SpektraLab-Android) | README; LICENSE; v1.5.0e; patches/engine-android.patch; docs/tiling.md; JNI/raw JNI; DeviceProbe.kt; SpkError.kt | PENDING | PENDING | Delta audit only; reuse existing tiling/JNI where already present |
| F | [andrasulthan-alt/OmniCam](https://github.com/andrasulthan-alt/OmniCam) | README; LICENSE; ui/ExposureBar.kt; camera/CameraEngine.kt | PENDING | PENDING | Tap/drag EV alternative; integrate only if API adds value |
| G | [T8RIN/ImageToolbox](https://github.com/T8RIN/ImageToolbox) | README; LICENSE; Compose crop, EXIF, image edit source | PENDING | PENDING | Crop/EXIF reference; no broad dependency |
| H | [LineageOS/android_packages_apps_Aperture](https://github.com/LineageOS/android_packages_apps_Aperture) | README; LICENSE; camera capability/lens switching; identify CameraX artifacts | PENDING | PENDING | Capability reference; exclude preview-only AARs |
| I | [f0enix/motioncam](https://github.com/f0enix/motioncam) | README; LICENSE; RAW burst/frame-buffer source | PENDING | PENDING | Architecture reference only; repository age and APIs must be checked |
| J | [LibRaw/LibRaw](https://github.com/LibRaw/LibRaw) | README; LICENSE; Android/DNG decode and linear RGB source | PENDING | PENDING | R9.3 candidate; no dependency until decode gap proven |
| K | [GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator](https://github.com/GPUOpen-LibrariesAndSDKs/VulkanMemoryAllocator) | README; LICENSE; allocation/budget API and relevant commit | PENDING | PENDING | Defer unless measured Vulkan allocation bottleneck |
| L | [chromium.googlesource.com/libyuv/libyuv](https://chromium.googlesource.com/libyuv/libyuv) | README; LICENSE; YUV/RGB conversion, scale and ARM SIMD sources | PENDING | PENDING | Compare to existing preview conversion; defer unless benchmark wins |
| M | [opencamera.sourceforge.io](https://opencamera.sourceforge.io/) | README/source; license; Camera2 controls, bracketing, burst/RAW implementation | PENDING | PENDING | API reference only; license/source availability must be verified |

## Port Rules

- Record immutable upstream commit SHA and exact source path before copying or adapting code.
- Preserve each upstream copyright and license notice. Update `THIRD_PARTY_NOTICES.md` for any new distributed source or dependency.
- Record whether a feature already exists in SpektraShot; existing code is not a new upstream integration.
- Do not add large dependencies for reference code that can be selectively ported.
- Keep GPL, Apache, MIT/BSD, and CC BY-SA obligations distinct; do not infer a license from repository language or owner.
