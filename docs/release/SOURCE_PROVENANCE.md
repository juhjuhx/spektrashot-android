# SpektraShot — Source Provenance & Corresponding Source Mapping

> **Status:** COMMITTED (V20-05, 0cd2f8b); identity fields refreshed at V20-10 packaging. This document maps every upstream
> source used by SpektraShot to (a) what was used, (b) where it lives in this
> repository, (c) its source URL, (d) its license, and (e) how the GPL/CQA
> Corresponding Source will be delivered. No SHAs or URLs are invented — all
> SHAs below come from `THIRD_PARTY_NOTICES.md` or `profiles_manifest.json`.

## Governing rule

The compiled APK is **GPL-3.0-or-later**. Under GPL-3.0 §6, every recipient of
the compiled work must also receive the **Corresponding Source**: the preferred
form of the work for modification, together with the scripts and build
instructions to regenerate it. **The private GitHub repository
`https://github.com/juhjuhx/spektrashot-android` is NOT the delivered
Corresponding Source** — recipients cannot access it. A separate, complete
Corresponding Source Package (CSP) must be built and handed to each recipient
(see §"Corresponding Source Package" below and V20-10 packaging).

---

## Upstream source map

| # | Upstream | Source URL | Commit / version | License | What was used | Where in this repo | Corresponding Source delivery |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SpektraLab (core) | https://github.com/JamesQiu2005/SpektraLab | `445e314e28b9b455d2457471fadaffd28c07270b` | GPL-3.0-or-later | C++20 spectral engine (`spk_engine.h`), core/pipeline/GPU sources, SPIR-V Vulkan kernels, `spektrafilm_constants.bin` | `app/src/main/cpp/spektralab/` (core, gpu, pipeline, io); `app/src/main/assets/resources/spektrafilm_constants.bin`; `app/src/main/assets/resources/vulkan/*.spv` | CSP includes the vendored upstream tree at the exact commit above plus all local patches and CMake files. Note: the 48 SPIR-V `.spv` kernels are shipped as binaries; no GLSL/compute-source files exist in this repository or its git history (verified 2026-11-26). Shader-source provenance is therefore `SOURCE_PENDING`: obtain/confirm the generating sources from upstream before claiming a complete source-for-the-binaries; do not mark resolved without that evidence |
| 2 | SpektraLab-Android (port + JNI) | https://github.com/SAINTTaiYi/SpektraLab-Android | `43ac34145996574ff5365fe0793a46ff556953b4` | GPL-3.0-or-later | Android Vulkan compatibility patches, JNI C ABI bridge (`spektralab_jni.cpp`), streaming 4:4:4 JPEG encoder | `app/src/main/cpp/spektralab/jni/`, `app/src/main/cpp/spektralab/gpu/`, `app/src/main/cpp/spektralab/io/` | CSP includes port source at exact commit plus local modifications |
| 3 | spektrafilm (spectral profiles) | https://github.com/andreavolpato/spektrafilm | `3bb2c2d2801ff68b92019cf1dbcbb133d60832bc` | CC BY-SA 4.0 (author Andrea Volpato) | Spectral film and paper measurement profiles, derived data sheets | `app/src/main/assets/resources/profiles/*.json`; manifest `app/src/main/assets/resources/profiles_manifest.json` | CC BY-SA data is not GPL code; ship the profile JSONs plus attribution, project link, license notice, modification notes; upstream source link given so recipients can obtain the same data |
| 4 | darktable-spektrafilm | https://github.com/darktable-org/darktable-spektrafilm | `b15cfe18fb35ec15084f78c986b0ebc730338e6e` | GPL-3.0-or-later | Reference implementation for darkroom enlargement/filtration matrices — **no code compiled into APK** | Not vendored; referenced only in `THIRD_PARTY_NOTICES.md` §4 | Not part of the compiled work; no CSP obligation for it, but attribution retained |
| 5 | PhotonCamera | https://github.com/bjzhou/PhotonCamera | `aa9d8a26e7b2fbaee9841e5e54e8d3c698f28ad7` | Apache-2.0 | Reference architectural patterns (preview, touch focus/meter, offscreen scheduling) — **no code compiled into APK** | Not vendored; referenced only in `THIRD_PARTY_NOTICES.md` §5 | Not part of the compiled work; attribution retained |
| 6 | libjpeg-turbo | https://github.com/libjpeg-turbo/libjpeg-turbo | `3.1.3` (from `CMakeLists.txt:17`) | IJG / Modified BSD / zlib (per `app/src/main/cpp/libjpeg-turbo/LICENSE.md`) | `jpeg-static` built into `libspektrafilm_engine.so` | `app/src/main/cpp/libjpeg-turbo/` (full vendored source tree) | CSP includes the complete vendored source tree at this version and the CMake build files |
| 7 | Volk | https://github.com/zeux/volk | `VOLK_HEADER_VERSION 341` (`volk.h:22`) | MIT (`third_party/volk/LICENSE.md`, © 2018-2026 Arseny Kapoulkine) | Vulkan meta-loader compiled into `libspektrafilm_engine.so` | `app/src/main/cpp/spektralab/third_party/volk/` (`volk.c`, `volk.h`) | CSP includes the vendored `volk.c`/`volk.h` and the MIT license text |

---

## Newly disclosed components (found in V20 audit, not in original 7 notices)

| Component | Source / version | License | Where | Corresponding Source handling |
| --- | --- | --- | --- | --- |
| stb (stb_image v2.30, stb_image_write, stb_truetype) | https://github.com/nothings/stb ; `stb_image.h:1` = v2.30 | MIT **or** public domain (dual, `third_party/stb/LICENSE`) | `app/src/main/cpp/spektralab/third_party/stb/` | Permissive; include headers + license in CSP |
| Liberation Sans 2.1.5 (regular, bold) | https://github.com/liberationfonts/liberation-fonts/releases/tag/2.1.5 | SIL OFL-1.1 (`fonts/LICENSE`) | `app/src/main/cpp/spektralab/resources_product/fonts/` | CSP includes TTFs + OFL-1.1 license; embedded via CMake at build time |
| DejaVu Sans Mono Bold 2.37 | https://github.com/dejavu-fonts/dejavu-fonts/releases/tag/version_2_37 | Bitstream Vera / DejaVu permissive (`fonts/DejaVu-LICENSE`) | `app/src/main/cpp/spektralab/resources_product/fonts/` | CSP includes TTF + license; embedded via CMake at build time |

**Note on AndroidX / Kotlin / Maven dependencies:** these are distributed under
Apache-2.0 (verified from locally cached Maven POMs). Their compiled bytecode is
shipped inside the APK; their source is publicly available from Maven Central
at the coordinates in `SBOM.cdx.json`. In a GPL-3.0 work, they are treated as
separate, independent modules — providing the Maven coordinates and upstream
URLs in the SBOM satisfies notice requirements; bundling their sources into the
CSP is optional but harmless. Test-only dependencies (JUnit, androidx.test,
espresso, room-testing, org.json) are **not** packaged in the APK.

---

## Corresponding Source Package (CSP)

**Build (done by V20-10, not by the private repo alone):**

1. Assemble a single archive containing:
   - the complete SpektraShot source tree needed to rebuild (all Kotlin/Compose
     sources, resources, `app/src/main/cpp/`, `gradle/`, build scripts),
   - the full vendored `libjpeg-turbo`, `volk`, and `stb` sources with their
     license files,
   - the embedded fonts with their license files,
   - all profile JSONs, the 48 SPIR-V `.spv` binaries and resource data, plus
     any shader-generating sources obtainable from upstream (currently
     `SOURCE_PENDING` — none exist locally; record this honestly rather than
     asserting source completeness),
   - the exact upstream commit snapshots (or unified diffs from those commits)
     for SpektraLab and SpektraLab-Android,
   - the build scripts from `docs/release/BUILD_INSTRUCTIONS.md`.
2. Record the exact commit SHA of the source tree and the exact `GIT_SHA`
   embedded in the APK (`BuildConfig.GIT_SHA`) so source and binary are tied.
3. Produce `SHA256SUMS` for the archive.
4. Deliver the CSP to the recipient by the same transaction as the APK (a
   download link with stable URL, or on the same medium). A mere pointer to the
   private GitHub repo is **not** sufficient.

**Reference build:** `docs/release/BUILD_INSTRUCTIONS.md` (path-independent,
uses repo-relative paths).

---

## Asset integrity caveats (carried into the CSP, not hidden)

- `app/src/main/assets/resources/profiles_manifest.json` records
  `contentHashSha256` values that **do not match** 18 of 22 checked profile
  files, and 13 of 34 profile files are not enumerated in the manifest at all.
  The CSP must carry the actual on-disk files (hashes verified in
  `SBOM.cdx.json`), and the manifest accuracy defect must be reported — not
  silently trusted.
- `fujifilm_neopan_acros_100_ii.json` cites an `engine/resources_product/NOTICE.md`
  that is **not present** in this repository. Rights for the data-sheet-derived
  numeric data are unconfirmed → `LICENSE_PENDING`.
- `resources/io/sRGB.icc` and `test_chart/spectral_test_chart.{jpg,png}` have no
  in-repo license/source notice → `LICENSE_PENDING`.

Every item above is mirrored in `THIRD_PARTY_NOTICES.md` §12 and in
`SBOM.cdx.json`. `LICENSE_PENDING` items must be resolved or removed before
the release candidate is assembled (V20-10).
