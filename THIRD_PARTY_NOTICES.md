# SpektraShot — Third-Party Notices & Licensing

## Film Body (#43) delta

The app changes are original Kotlin/Compose work under the app license (Apache-2.0): finder/deck, Canvas dial marks, roll cards, sheet navigation, return handling, accessibility text, color values and tests. Shapes are drawn at runtime. Typography is Android's existing generic family and icons are from the existing Material dependency. No new SDK, fonts, icon packs, photographs, sounds, LUTs, profiles, spectral data or third-party source files are bundled. [Reference ledger](docs/FILM_BODY.md) lists design influences, not vendored packages. Existing native, data, attribution and integrated GPL distribution obligations below are unchanged. Keep the exact corresponding source, build scripts, license texts and modifications with any distributed binary.

> **Status:** COMMITTED (V20-05, 0cd2f8b); identity fields refreshed at V20-10 packaging. This document inventories every
> dependency, native library, profile, font and asset that is compiled into or
> packaged into the released APK. It preserves the original R5 notices
> (sections 1–7) verbatim and adds the V20 audited inventory (sections 8–13).
> Anything whose redistribution right cannot be confirmed is marked
> `LICENSE_PENDING` and must be excluded from the release candidate until
> resolved. No license ID or hash has been invented.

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

## 8. LibRaw (RAW image decoder)

- **Project**: LibRaw
- **Upstream Repository**: [https://www.libraw.org/](https://www.libraw.org/)
- **License**: GNU Lesser General Public License v2.1 (LGPL-2.1) / CDDL 1.0
- **Role in SpektraShot**: Native Bayer demosaic and DNG/TIFF RAW decoding into linear float buffers for the B1-RAW-LINEAR pipeline (`spektrashot_raw_ingress.cpp`). Pixels are never packaged — LibRaw reads DNG files at runtime; the native ingress wrapper degrades gracefully (returns no handle) when LibRaw is not linked, and callers fall back to the JPEG/BitmapFactory path honestly rather than pretending RAW support.
- **Note**: LibRaw is **not** GPL-3.0-or-later nor CC BY-SA; its terms are LGPL-2.1 / CDDL 1.0. Do not list it under the GPL or CC BY-SA sections.

---

## License Notice for Distributed APK

SpektraShot's app scaffolding and Compose UI are provided under the Apache License 2.0. By incorporating the SpektraLab C++ engine (`libspektrafilm_engine.so`), the compiled binary APK is distributed under the terms of the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**. Complete source code and build instructions are provided within the repository.

---

# V20 Audited Inventory (added this task)

## 8. Governing notices — read before distributing

### 8.1 The compiled APK is GPL-3.0-or-later

The APK links SpektraLab core (§1) and the SpektraLab-Android JNI bridge (§2),
both GPL-3.0-or-later, into a single `libspektrafilm_engine.so` that is
statically combined with libjpeg-turbo and Volk. The compiled program is
therefore conveyed as a whole under **GPL-3.0-or-later** (see root `LICENSE`).
The Apache-2.0 status of the app scaffolding/Compose UI does not change the
license of the combined work.

### 8.2 No closed-source exclusivity over GPL derivatives

> **Notice:** SpektraShot may be sold as a paid product, but nothing in this
> distribution grants, and no commercial license is offered that claims,
> closed-source exclusivity over GPL-3.0-or-later components or over any
> derivative work of them. Recipients have all GPL-3.0 rights, including the
> right to copy, modify, and redistribute the GPL-covered source under the same
> license. Any paid tier is for convenience, support, or branding only; it does
> not remove GPL obligations.

### 8.3 Corresponding Source obligation (GPL-3.0 §6)

When a compiled APK is conveyed, GPL-3.0 §6 requires that the recipient also
receive the **Corresponding Source** for every GPL-covered component — the
preferred form for modification — plus the scripts and build instructions to
rebuild it. **The private GitHub repository at `juhjuhx/spektrashot-android`
is NOT the delivered Corresponding Source** (it is private and not accessible
to the recipient). A separate, complete Corresponding Source Package must be
assembled and delivered to every recipient (V20-10). The mapping of upstream
source → use → local path → how Corresponding Source is supplied is in
`docs/release/SOURCE_PROVENANCE.md`.

### 8.4 CC BY-SA spectral data — separate attribution

The film/paper spectral profiles in §3 are **CC BY-SA 4.0** data, attributed to
Andrea Volpato / the spektrafilm project. They are licensed separately from the
GPL code and are NOT relicensed to GPL by being bundled. Every distribution
must retain author credit, the project link, the license notice, a note of
modifications, and the CC BY-SA 4.0 license reference. See §11 and
`docs/release/CUSTOMER_LICENSE_NOTICE.md`.

---

## 9. Audited build/dependency inventory (from source of truth)

Sources: `gradle/libs.versions.toml`, `app/build.gradle.kts`,
`app/src/main/cpp/CMakeLists.txt`. All Maven/AndroidX/Kotlin artifacts listed
below were checked against locally cached POM license metadata in
`~/.gradle/caches/modules-2/files-2.1` and declare **Apache-2.0**. Group/name/
version are taken verbatim from `libs.versions.toml`; a purl is given where the
coordinates are authoritative.

### 9.1 Gradle plugins / build toolchain (not packaged in APK, disclosed for completeness)

| Component | Version | License | Notes |
| --- | --- | --- | --- |
| Android Gradle Plugin (`com.android.application`) | 8.13.2 | Apache-2.0 | build-time |
| Kotlin Gradle plugins (`org.jetbrains.kotlin.android`, `org.jetbrains.kotlin.plugin.compose`) | 2.3.0 | Apache-2.0 | build-time |
| KSP plugin (`com.google.devtools.ksp`) | 2.3.0-1.0.29 | Apache-2.0 | declared in catalog; actual Room codegen uses KAPT per `app/build.gradle.kts` |
| Android NDK | 29.0.14206865 | (NDK / LLVM licenses) | build-time native toolchain |
| CMake | 3.22.1 | BSD-3-Clause | build-time |
| Gradle | 8.13 | Apache-2.0 | build tool |

### 9.2 Packaged JVM/Kotlin dependencies (`implementation` — shipped inside the APK)

| Component (Maven coordinates) | Version | License | purl |
| --- | --- | --- | --- |
| androidx.core:core-ktx | 1.13.0 | Apache-2.0 | `pkg:maven/androidx.core/core-ktx@1.13.0` |
| androidx.lifecycle:lifecycle-runtime-ktx | 2.8.2 | Apache-2.0 | `pkg:maven/androidx.lifecycle/lifecycle-runtime-ktx@2.8.2` |
| androidx.activity:activity-compose | 1.9.0 | Apache-2.0 | `pkg:maven/androidx.activity/activity-compose@1.9.0` |
| androidx.appcompat:appcompat | 1.7.1 | Apache-2.0 | `pkg:maven/androidx.appcompat/appcompat@1.7.1` |
| androidx.compose.ui:ui (Compose BOM 2024.10.00) | via BOM | Apache-2.0 | `pkg:maven/androidx.compose.ui/ui` |
| androidx.compose.ui:ui-graphics | via BOM | Apache-2.0 | `pkg:maven/androidx.compose.ui/ui-graphics` |
| androidx.compose.ui:ui-tooling-preview | via BOM | Apache-2.0 | `pkg:maven/androidx.compose.ui/ui-tooling-preview` |
| androidx.compose.material3:material3 | 1.3.0 | Apache-2.0 | `pkg:maven/androidx.compose.material3/material3@1.3.0` |
| androidx.compose.material3:material3-window-size-class | via BOM / material3 | Apache-2.0 | `pkg:maven/androidx.compose.material3/material3-window-size-class` |
| androidx.compose.material:material-icons-extended | via BOM | Apache-2.0 | `pkg:maven/androidx.compose.material/material-icons-extended` |
| androidx.fragment:fragment-ktx | 1.6.2 | Apache-2.0 | `pkg:maven/androidx.fragment/fragment-ktx@1.6.2` |
| androidx.exifinterface:exifinterface | 1.3.7 | Apache-2.0 | `pkg:maven/androidx.exifinterface/exifinterface@1.3.7` |
| io.coil-kt:coil-compose | 2.6.0 | Apache-2.0 | `pkg:maven/io.coil-kt/coil-compose@2.6.0` |
| androidx.navigation:navigation-compose | 2.7.7 | Apache-2.0 | `pkg:maven/androidx.navigation/navigation-compose@2.7.7` |
| androidx.camera:camera-core | 1.6.2 | Apache-2.0 | `pkg:maven/androidx.camera/camera-core@1.6.2` |
| androidx.camera:camera-camera2 | 1.6.2 | Apache-2.0 | `pkg:maven/androidx.camera/camera-camera2@1.6.2` |
| androidx.camera:camera-lifecycle | 1.6.2 | Apache-2.0 | `pkg:maven/androidx.camera/camera-lifecycle@1.6.2` |
| androidx.camera:camera-view | 1.6.2 | Apache-2.0 | `pkg:maven/androidx.camera/camera-view@1.6.2` |
| androidx.room:room-runtime | 2.8.5 | Apache-2.0 | `pkg:maven/androidx.room/room-runtime@2.8.5` |
| androidx.room:room-ktx | 2.8.5 | Apache-2.0 | `pkg:maven/androidx.room/room-ktx@2.8.5` |
| org.jetbrains.kotlinx:kotlinx-coroutines-android | 1.8.1 | Apache-2.0 | `pkg:maven/org.jetbrains.kotlinx/kotlinx-coroutines-android@1.8.1` |
| androidx.work:work-runtime-ktx | 2.10.1 | Apache-2.0 | `pkg:maven/androidx.work/work-runtime-ktx@2.10.1` |

Test-only (NOT packaged): junit 4.13.2 (EPL-1.0), org.json:json:20240303
(JSON license), kotlinx-coroutines-test 1.8.1, androidx.test core/runner/ext.junit/
espresso-core, androidx.room:room-testing 2.8.5 (all Apache-2.0). Build-only
annotation processors: androidx.room:room-compiler 2.8.5, KAPT (Apache-2.0).
These appear in `SBOM.cdx.json` with `scope` marked accordingly.

### 9.3 Packaged native libraries (compiled into `libspektrafilm_engine.so`)

| Component | Version | License | Source / location |
| --- | --- | --- | --- |
| SpektraLab core + Android port (§1, §2) | commit `445e314e` / `43ac3414` | GPL-3.0-or-later | `app/src/main/cpp/spektralab/` |
| libjpeg-turbo (`jpeg-static`) | 3.1.3 | IJG / Modified BSD / zlib (per `app/src/main/cpp/libjpeg-turbo/LICENSE.md`) | `app/src/main/cpp/libjpeg-turbo/`, vendored source tree |
| Volk | header version 341 (`volk.h`) | MIT (verified `third_party/volk/LICENSE.md`) | `app/src/main/cpp/spektralab/third_party/volk/` |
| stb (stb_image / stb_image_write / stb_truetype) | stb_image v2.30 | MIT or Public Domain (dual, `third_party/stb/LICENSE`) | `app/src/main/cpp/spektralab/third_party/stb/` |

Note: stb and the portable imprint fonts (§10) were discovered in this V20
audit and were **not** listed in the original R5 notices. They are added here
because CMake reads the TTFs at build time into `libspektrafilm_engine.so`
(`spk_imprint_fonts.hpp`) and stb headers are in `include_directories`. stb
being permissive does not change the combined work's GPL-3.0-or-later status.

---

## 10. Packaged fonts (embedded at build time into the native engine)

The three TTFs below are read byte-for-byte by `app/src/main/cpp/CMakeLists.txt`
(lines 14–21) and compiled into the native library as `spk_imprint_fonts.hpp`.
Their SHA-256 values were **verified on disk** with `sha256sum` and match the
values recorded in `app/src/main/cpp/spektralab/resources_product/fonts/README.md`.

| Font | Version | License (verified local license file) | Verified SHA-256 |
| --- | --- | --- | --- |
| LiberationSans-Regular.ttf | Liberation Fonts 2.1.5 | SIL OFL-1.1 (`fonts/LICENSE`, (c) 2010 Google / 2012 Red Hat, Reserved Font Name Liberation) | `76d04c18ea243f426b7de1f3ad208e927008f961dc5945e5aad352d0dfde8ee8` |
| LiberationSans-Bold.ttf | Liberation Fonts 2.1.5 | SIL OFL-1.1 (same license file) | `788abee4c806d660e8aee46689dd8540cd4bb98da03dcc9d171ce3efd99a9173` |
| DejaVuSansMono-Bold.ttf | DejaVu Fonts 2.37 | Bitstream Vera / DejaVu permissive license (`fonts/DejaVu-LICENSE`) | `bce60f1b4421acd9ea51ba6623d7024ecbe6817a953e3654df62a5e6bdf8f769` |

OFL-1.1 condition 2 requires that the copyright notice and license accompany
each bundled copy; they are retained at the paths above and must be included in
the Corresponding Source Package and the shipped notices.

---

## 11. Packaged assets — profiles, LUTs, shaders, ICC, test chart

All paths are under `app/src/main/assets/`. Counts and provenance below were
derived from `resources/profiles_manifest.json` plus per-file `metadata`
fields, and reconciled against the actual files on disk.

### 11.1 Spectral film/paper profile JSONs (`resources/profiles/`, 34 files)

- **CC BY-SA 4.0, Andrea Volpato / spektrafilm** (upstream commit `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc`):
  the film/paper profiles listed in §3's attribution plus these additional
  CC BY-SA files carrying the same license notice in their `metadata`:
  `fujifilm_xtra_400`, `kodak_kodachrome_64`, `kodak_portra_800`,
  `kodak_portra_800_push1`, `kodak_portra_800_push2`, `kodak_ultramax_400`,
  `kodak_verita_200d`, `kodak_vision3_200t`, `kodak_vision3_250d`,
  `kodak_vision3_500t`, `kodak_vision3_50d`, plus the paper profiles
  `kodak_ektacolor_edge` and `kodak_2393`.
- **GPL-3.0-or-later, from SpektraLab core** (source commit `445e314e28b9b455d2457471fadaffd28c07270b`, per manifest `classification: VERIFIED_PROFILE`):
  `ilford_hp5_plus_400`, `kodak_tri_x_400`, `kodak_tmax_100`,
  `ilford_multigrade_iv_rc`. (Also `scan_direct`, whose manifest asset path
  `resources/internal/direct_reversal_scan` is not present as a standalone
  packaged profile JSON — see §12.)
- **Derived profile, right inherited via CC BY-SA 4.0:** `cinestill_800t` —
  its `metadata` states "no array of the CC BY-SA profile is copied or derived
  here"; it loads `kodak_vision3_500t` (CC BY-SA 4.0) and overrides three
  `info` keys. Treated as a derivative of the CC BY-SA 4.0 profile; CC BY-SA
  attribution carried forward.
- **`LICENSE_PENDING`:** `fujifilm_neopan_acros_100_ii` — `metadata.license`
  reads only "Built from FUJIFILM data sheet AF3-0258E. See
  engine/resources_product/NOTICE.md", but that `NOTICE.md` is **not present**
  in this repository, and no explicit redistributable license for the traced
  data is stated. Its `metadata` describes tracing charts from a Fujifilm
  data sheet. Treat as `LICENSE_PENDING` pending owner/legal confirmation of
  the redistribution right for the derived numeric data; exclude from RC until
  resolved, or supply an explicit license determination.

> **Integrity note (not a license grant):** the `contentHashSha256` values
> recorded in `profiles_manifest.json` do **not** currently match the on-disk
> JSON files for 18 of the 22 profile entries verified, and 13 of the 34
> profile files are not enumerated in the manifest at all. This is a manifest
> accuracy defect to be reported, not a reason to assign a license. The
> per-file license metadata above was read directly from the packaged files.
> Only hashes actually verified on disk are recorded in `SBOM.cdx.json`.

### 11.2 Other packaged resources

| Asset | Verified SHA-256 | License / provenance |
| --- | --- | --- |
| `resources/spektrafilm_constants.bin` (9,450,196 bytes) | `f2c06600606fa169171f58b6639d2669f372a2b39ebe9c72e3edeff5f6d7d31d` | GPL-3.0-or-later; precalculated spectral constants from SpektraLab core (§1) |
| `resources/profiles_manifest.json` | `e06fcb286474d98b54e4867942f6a1919f932c36b8d5d3470dd65590cf970b3d` | GPL-3.0-or-later engine metadata; every hash inside is verified against the shipped bytes by `ProfileManifestIntegrityTest` (V21 RG21 asset integrity) |
| `resources/neutral_print_filters.json` | `8bbf8d8db76aecdc9e94bc0b1e31f3329553eeda56d210ab36294fa5e4bf3b13` | GPL-3.0-or-later engine data (enlargement filtration matrices) |
| `resources/print_luts.json` | `292b36e7e4a9a7555032cd565b180d0cf6c0da21c80f2210ccaaf9b77732c1dd` | GPL-3.0-or-later engine data (print LUT declarations) |
| `resources/io/sRGB.icc` | `8ab7f794a1130f30303b2aa4880e076708421b76cfa020debd395df31a24454f` | Generated by this project: `scripts/generate_assets.py` emits it from the IEC 61966-2-1 sRGB specification constants (Bradford-adapted D65→D50 primaries, exact sRGB transfer curve sampled at 1024 points). No third-party profile bytes are included. `AssetProvenanceTest` pins the hash. |
| `resources/vulkan/*.spv` (48 SPIR-V shaders) | each verified per-file in SBOM where practical | GPL-3.0-or-later; compiled Vulkan Compute kernels from SpektraLab core (§1). Example: `spk_cam16ucs_compress.spv` = `6e264e3640c0ab63a57cce96ae79e415aff7ee37ec865fd23c573d6616e706c7` |
| `test_chart/spectral_test_chart.png` / `.jpg` | `cfd7bc03659cea3eef860acf2037603b80ac6e70a3d8355ce09dfaf2c38cb9fa` / `eb846000e597e1ca6566e38b65ccdeac22c674bdc89f4487e9979c2aa401e23f` | Generated by this project: `scripts/generate_assets.py` draws a 768×512 sRGB test chart (12-step grayscale wedge, 9 colour patches, neutral field) from plain geometry. No third-party imagery. `AssetProvenanceTest` pins both hashes. |

---

## 12. `LICENSE_PENDING` summary — EXCLUDED from packaged assets

1. `fujifilm_neopan_acros_100_ii` profile — data-sheet-derived numeric data;
   referenced `NOTICE.md` absent; redistribution right unconfirmed (§11.1).
2. `cinestill_800t` profile — a derivation-only stock descriptor that loads
   `kodak_vision3_500t` whole; the rights chain over that composition needs owner
   confirmation before it ships as a first-class stock (§11.1).

**Status: EXCLUDED from the packaged APK as of V21.** The two JSON files remain in
the source tree with their provenance intact, but `androidResources.ignoreAssetsPattern`
in `app/build.gradle.kts` keeps them out of every variant, and
`profiles_manifest.json` records them as `EXCLUDED_LICENSE_PENDING` rather than
`LOADED_VALID` so diagnostics cannot claim a profile is loadable when it is not.

`ProfileManifestIntegrityTest.licencePendingProfilesAreExcludedFromPackaging`
enforces both halves of that contract: the status string and the packaging
exclusion must agree. Removing the exclusion without resolving the rights
question fails the build, and so does marking a pending profile loadable.

To re-enable one: obtain a verified licence determination, remove its `!<name>.json`
entry from `ignoreAssetsPattern`, and set `loadStatus` back to `LOADED_VALID`.

Resolved in V21 (RG21 asset integrity) — no longer `LICENSE_PENDING`:

- `resources/io/sRGB.icc` is now generated in-repo from the sRGB specification.
- `test_chart/spectral_test_chart.{png,jpg}` are now generated in-repo from geometry.
- `resources/profiles_manifest.json` hashes are verified against the shipped bytes
  by `ProfileManifestIntegrityTest`, and the Kotlin catalogue can no longer drift
  from the JSON asset.

Anything marked `LICENSE_PENDING` is **not** cleared for the paid/commercial
release candidate. Either obtain a verified license/source determination or
remove the asset from the packaged tree and record the removal. The machine
readable list is mirrored in `SBOM.cdx.json` via `LICENSE_PENDING` components.

---

## 13. What is NOT granted

- No closed-source exclusivity over GPL-3.0-or-later code or its derivatives (§8.2).
- No license to the CC BY-SA spectral data other than CC BY-SA 4.0; it is not
  sublicensed into a proprietary/exclusive license (§8.4).
- No trademark rights to Kodak, Fujifilm, Ilford, CineStill, or any film-stock
  brand; profile names are descriptive of the modeled stock.
- No permission to remove or alter license notices, attribution, or the
  Corresponding Source obligation in a distributed copy.

See `docs/release/CUSTOMER_LICENSE_NOTICE.md` for the customer-facing version,
`docs/release/SOURCE_PROVENANCE.md` for the source-to-delivery mapping, and
`SBOM.cdx.json` for the machine-readable component list.
