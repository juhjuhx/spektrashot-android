# Renderer Comparison — SpektraLab R6

## Sources reviewed

| Source | URL | License | SHA at review | Reusable scope |
|--------|-----|---------|---------------|----------------|
| SpektraLab (upstream) | https://github.com/JamesQiu2005/SpektraLab | GPL-3.0-or-later | main, 547 commits | C ABI (spk_engine.h), Metal/C++ render engine, film/paper profiles |
| SpektraLab-Android | https://github.com/SAINTTaiYi/SpektraLab-Android | GPL-3.0 | master, 52 commits | JNI bridge (spektralab_jni.cpp, spektralab_raw_jni.cpp), Vulkan Android port, export_metadata.hpp |
| vkdt | https://github.com/hanatos/vkdt | MIT | master | Vulkan processing node graph, raw photography |
| Halide | https://github.com/halide/Halide | MIT | master | DSL for portable data-parallel image computation |

---

## Code-level comparison

### 1. Spectral exposure method

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | C ABI `spk_solve(session, target)` computes print exposure and enlarger filter pack; film exposure passed via `spk_set_params` JSON | **ADOPT_NOW** — already integrated in local JNI (`nativeSolve`, `nativeSetParams`) |
| vkdt | Node graph with exposure module per node | AB_EXPERIMENT — not needed; SpektraLab C ABI already covers |
| Halide | DSL expression, not a completed exposure algorithm | REJECT — would rewrite the whole engine |

### 2. Negative development & print

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | `spk_open` + `spk_set_params` + `spk_render`; core/digital_intermediate.cpp, core/printing.cpp, core/print_lut.cpp | **ADOPT_NOW** — local C++ sources already compiled |
| vkdt | Vulkan compute node graph | DEFER — architectural inspiration only |
| Halide | Compute DSL | REJECT — not a finished film model |

### 3. 81-band spectral stages

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | core/spectral.cpp, core/colour.cpp, core/cam16.cpp | **ADOPT_NOW** — compiled into lokal `libspektrafilm_engine.so` |
| vkdt | Not spectral-band based | REJECT |
| Halide | Generic | REJECT |

### 4. Vulkan pipeline graph

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab-Android | gpu/vulkan_gpu.cpp, volk loader, storage buffers, SPIR-V shaders | **ADOPT_NOW** — already in local build |
| vkdt | Vulkan node graph | DEFER — reference only |
| Halide | No Vulkan | REJECT |

### 5. Shader fusion

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | Separate pipeline stages (blur, engine, imprint_raster, overscan, pipeline, scene_latitude, view_process) | AB_EXPERIMENT — fuse adjacent pointwise stages only with measured benefit |
| vkdt | Node graph fusion | DEFER |
| Halide | Automatic fusion via DSL | REJECT — would require full engine rewrite |

### 6. GPU resident buffers

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab-Android | `spk_max_plane_bytes()`, direct ByteBuffer upload, row_stride_px handling | **ADOPT_NOW** — already in JNI |
| vkdt | Vulkan buffers | DEFER |
| Halide | Host buffers | REJECT |

### 7. Native memory allocator

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | C++ std::vector, spk::core::blob | DEFER — profile first |
| vkdt | Vulkan memory | DEFER |
| Halide | Host buffers | REJECT |

### 8. Image tiling / banding

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab-Android | `docs/tiling.md` (referenced), `spk_overscan_geometry`, strip-based export in `nativeExportJpeg` | **ADOPT_NOW** — strip export already implemented; verify banding correctness |
| vkdt | Tile-based processing | DEFER |
| Halide | Tiling via DSL | REJECT |

### 9. Halation / Grain / Couplers

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | core/digital_intermediate.cpp, pipeline/blur.cpp | **ADOPT_NOW** — exposed via FilmRecipe |
| vkdt | Not film-specific | REJECT |
| Halide | Generic | REJECT |

### 10. CPU/GPU parity

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | Vulkan GPU path; no CPU fallback in engine | AB_EXPERIMENT — FAST path uses ColorMatrix CPU fallback |
| vkdt | GPU only | REJECT |
| Halide | CPU/GPU via DSL | REJECT |

### 11. GPU/CPU transfer

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab-Android | Direct ByteBuffer, `GetDirectBufferAddress`, row_stride_px copy | **ADOPT_NOW** — already in JNI |
| vkdt | Vulkan | DEFER |
| Halide | Host | REJECT |

### 12. Profile preparation

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | core/profile.cpp, resources_product | **ADOPT_NOW** — assets bundled in APK |
| vkdt | TOML/node config | DEFER |
| Halide | None | REJECT |

### 13. Reprint caching

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | `spk_reprint()` referenced in docs | AB_EXPERIMENT — implement profile/session cache in RenderCoordinator |
| vkdt | None | REJECT |
| Halide | None | REJECT |

### 14. Cancellation

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | Not explicit in C ABI | **ADOPT_NOW** — generation-ID cancellation already in RenderCoordinator |
| vkdt | None | REJECT |
| Halide | None | REJECT |

### 15. Precision contract

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab | FP32 pipeline, uint16 RGBA I/O | **ADOPT_NOW** — already in local JNI |
| vkdt | FP32 | DEFER |
| Halide | Tunable | REJECT |

### 16. Android GPU compatibility

| Source | Approach | Decision |
|--------|----------|----------|
| SpektraLab-Android | Adreno-tested patch; volk loader | **ADOPT_NOW** — MediaTek (X200 Pro) must be probed, not assumed |
| vkdt | Desktop Vulkan | DEFER |
| Halide | None | REJECT |

---

## Summary of decisions

| Category | Items adopted now | Items deferred | Items rejected |
|----------|-------------------|----------------|----------------|
| Spectral exposure | SpektraLab C ABI solve/set_params | — | Halide DSL |
| Negative/print | SpektraLab rendering core | vkdt node graph | Halide |
| 81-band spectral | SpektraLab spectral/colour core | — | Halide |
| Vulkan pipeline | SpektraLab-Android vulkan_gpu.cpp + volk | vkdt graph | Halide |
| Shader fusion | — | Adjacent pointwise fusion (measure-first) | Full Halide rewrite |
| GPU resident buffers | spk_max_plane_bytes + direct ByteBuffer | — | Halide |
| Native allocator | — | Profile first | — |
| Tiling/banding | Strip export + overscan geometry | vkdt tiling | Halide |
| Halation/Grain/Couplers | SpektraLab core + FilmRecipe | — | Halide |
| CPU/GPU parity | FAST ColorMatrix fallback | — | Halide |
| GPU/CPU transfer | Direct ByteBuffer JNI | — | Halide |
| Profile preparation | SpektraLab profile.cpp + bundled assets | — | Halide |
| Reprint caching | RenderCoordinator cache (measure-first) | — | Halide |
| Cancellation | Generation ID in RenderCoordinator | — | Halide |
| Precision | FP32 + uint16 RGBA | — | Halide |
| Android GPU | Probe, don't assume MediaTek | — | — |
