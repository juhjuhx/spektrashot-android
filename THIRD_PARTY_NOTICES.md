# SpektraShot R5 — Third-Party Notices & Licensing

SpektraShot integrates open-source components, mathematical spectral models, and image processing libraries. This document records all upstream sources, commit SHAs, license terms, and modifications in accordance with GPL-3.0, CC BY-SA 4.0, and Apache-2.0 requirements.

---

## 1. SpektraLab Core Engine

- **Project**: SpektraLab
- **Upstream Repository**: [https://github.com/JamesQiu2005/SpektraLab](https://github.com/JamesQiu2005/SpektraLab)
- **Commit SHA**: `445e314e28b9b455d2457471fadaffd28c07270b`
- **License**: GNU General Public License v3.0 or later (GPL-3.0-or-later)
- **Role in SpektraShot**:
  - Core C++20 spectral development and print simulation engine (`spk_engine.h`).
  - SPIR-V Vulkan Compute shaders for nonlinear film density response, characteristic curves, and dye coupling.
  - Optical halation, stochastic silver grain layers, and enlarger glare kernels.
  - Precalculated spectral constants table (`spektrafilm_constants.bin`).

## 2. SpektraLab for Android (Port & JNI Bridge)

- **Project**: SpektraLab-Android
- **Upstream Repository**: [https://github.com/SAINTTaiYi/SpektraLab-Android](https://github.com/SAINTTaiYi/SpektraLab-Android)
- **Commit SHA**: `43ac34145996574ff5365fe0793a46ff556953b4`
- **License**: GNU General Public License v3.0 or later (GPL-3.0-or-later)
- **Role in SpektraShot**:
  - Android Vulkan driver compatibility patches (handling `row_stride_px` RGBA16 alignment, IIR Gaussian dispatch segmentation, and storage buffer boundary checks).
  - JNI C ABI bridge (`spektralab_jni.cpp`) binding Android runtime to `spk_engine.h`.
  - Direct ARGB row copying mechanism avoiding redundant full-frame host heap allocation.
  - Streaming 4:4:4 chroma JPEG encoder with embedded sRGB ICC profile and EXIF metadata.

## 3. Spektrafilm Spectral Profile Measurements

- **Project**: spektrafilm
- **Upstream Repository**: [https://github.com/andreavolpato/spektrafilm](https://github.com/andreavolpato/spektrafilm)
- **Author**: Andrea Volpato
- **Commit SHA**: `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`
- **License**: Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)
- **Attribution Notice**:
  The spectral film and paper profiles utilized in SpektraShot (`kodak_portra_400`, `kodak_gold_200`, `kodak_ektar_100`, `fujifilm_c200`, `fujifilm_pro_400h`, `kodak_portra_160`, `kodak_portra_800`, `ilford_hp5_plus_400`, `kodak_tri_x_400`, `kodak_ektachrome_100`, `fujifilm_velvia_100`, `fujifilm_provia_100f`, `kodak_endura_premier`, `kodak_portra_endura`, `fujifilm_crystal_archive_typeii`, `ilford_multigrade_iv_rc`, `kodak_2383`) are based on laboratory spectral data processed by Andrea Volpato under CC BY-SA 4.0.
- **Modifications**: Integrated into the app's offline assets directory (`assets/resources/profiles/`) and unpacked dynamically into internal storage for SpektraLab C++ access.

## 4. darktable-spektrafilm

- **Project**: darktable-spektrafilm
- **Upstream Repository**: [https://github.com/darktable-org/darktable-spektrafilm](https://github.com/darktable-org/darktable-spektrafilm)
- **Commit SHA**: `b15cfe18fb35ec15084f78c986b0ebc730338e6e`
- **License**: GNU General Public License v3.0 or later (GPL-3.0-or-later)
- **Reference**: Reference implementation for darkroom enlargement simulation and filtration matrices.

## 5. PhotonCamera

- **Project**: PhotonCamera
- **Upstream Repository**: [https://github.com/bjzhou/PhotonCamera](https://github.com/bjzhou/PhotonCamera)
- **Commit SHA**: `aa9d8a26e7b2fbaee9841e5e54e8d3c698f28ad7`
- **License**: Apache License 2.0
- **Reference**: Reference architectural patterns for non-blocking camera preview, touch-to-focus/meter, and offscreen render scheduling.

## 6. libjpeg-turbo

- **Upstream**: [https://github.com/libjpeg-turbo/libjpeg-turbo](https://github.com/libjpeg-turbo/libjpeg-turbo)
- **License**: IJG License / Modified BSD / zlib License
- **Role in SpektraShot**: Built statically (`jpeg-static`) inside NDK CMake build to provide 4:4:4 high-fidelity chroma subsampling, custom EXIF marker insertion, and sRGB ICC profile streaming.

## 7. Volk (Vulkan Meta-Loader)

- **License**: MIT License
- **Role in SpektraShot**: Idempotent meta-loader dynamically resolving Android `libvulkan.so` runtime entry points without hardcoding vendor-specific libraries.

---

## License Notice for Distributed APK

SpektraShot's app scaffolding and Compose UI are provided under the Apache License 2.0. By incorporating the SpektraLab C++ engine (`libspektrafilm_engine.so`), the compiled binary APK is distributed under the terms of the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**. Complete source code and build instructions are provided within the repository.
