# SpektraShot RFC: Staged Rust Migration & FFI Contract

## 1. Context & Motivation

SpektraShot's rendering core currently relies on a hybrid stack:
- **UI / Orchestration**: Android Jetpack Compose + Kotlin Coroutines / WorkManager.
- **Native Rendering (SpektraLab)**: C++ (C++17) with Vulkan compute shaders and vendored `libjpeg-turbo`.
- **Database / Metadata**: Room (SQLite) with JSON recipe snapshots and file-backed assets.

While this architecture delivered the initial baseline, multiple critical defects have been observed on real devices (Issue #24):
1. **Unbounded Peak Memory & JNI Buffer Overheads (SPK-P0-001)**: Passing 12B/px raw float buffers through JNI generates ~572 MiB memory spikes on 50MP captures, easily triggering ART OutOfMemory errors.
2. **Process-Global JNI Slot Race Conditions (SPK-P0-002)**: Global static result slots in C++ JNI bridge lack transactional RAII encapsulation across multiple threads.
3. **Data Loss / State Corruption across Life Cycle Boundaries (SPK-P1-004, SPK-P1-009)**: Missing formal lifecycle proofs and atomic file commit semantics.

A complete, sudden rewrite of SpektraShot in Rust would disrupt active product development and introduce unpredictable build regressions. Therefore, this RFC defines an **incremental, staged migration strategy (R0 to R4)** with strict FFI contracts and verification gates at each stage.

---

## 2. Staged Migration Roadmap (R0 -> R4)

```mermaid
flowchart TD
    R0["R0: Baseline Stabilization<br/>Kotlin UI + C++ Vulkan<br/>Shared Serde Contract"] --> R1["R1: Pure-Domain Rust Core<br/>MemoryBudget + CropMath<br/>Job State Machine + Safe IO"]
    R1 --> R2["R2: FFI & Scheduler Bridge<br/>cargo-ndk + jni-rs/cxx<br/>Streaming Strip Exporter"]
    R2 --> R3["R3: Targeted GPU Compute POC<br/>Single Stage ash/wgpu<br/>Only if Profiling Proves Advantage"]
    R3 --> R4["R4: Cross-Platform Engine<br/>Stable Core + Adaptive UI<br/>Full Zero-Copy Pipeline"]
```

### Stage R0: Canonical Contract Freezing (Current Baseline)
- Maintain functioning Kotlin Compose UI and C++ SpektraLab Vulkan engine.
- Define platform-independent, versioned data contracts using Serde/JSON:
  - `RenderJob`: Unique transaction ID, roll ID, frame number, quality tier, backend mode.
  - `CropSpec`: Normalized coordinates, EXIF orientation, target aspect ratio, sensor geometry.
  - `FrameManifest`: Original URI, processed URI, SHA-256, byte length, dimensions, state.
  - `MemoryBudget`: Heap limits, max tile dimensions, concurrent allocation admission limits.
  - `FilmRecipe`: Immutable spectral simulation parameters, grain seed, tone curve.
  - `ErrorCode`: Strongly typed domain error enumerations without stringly-typed matching.

### Stage R1: Pure Rust Domain & Logic Core
- Implement platform-independent logic in a pure Rust crate (`spektra-core`):
  - `spektra-budget`: Checked integer arithmetic calculating peak allocation footprints; strict admission gate rejection before buffer allocation.
  - `spektra-crop`: Mathematical pixel-accurate crop and projection transforms with zero allocation.
  - `spektra-fsm`: Roll & Frame transactional state machine (`CAPTURED -> DURABLE_ORIGINAL -> ROOM_COMMITTED -> QUEUED -> DEVELOPING -> PROCESSED_STAGED -> VERIFIED -> PERSISTED -> PUBLISHED`).
  - `spektra-manifest`: Strict JSON serialization, SHA-256 hashing, and metadata parsing.
- Provide comprehensive unit tests (`cargo test`) and fuzzing harnesses.
- Kotlin accesses `spektra-core` via lightweight C ABI / JNI wrappers.

### Stage R2: FFI Pipeline & Streaming Scheduler
- Integrate build via `cargo-ndk` into Gradle (`Android.mk` or CMake `add_custom_command`).
- Replace Kotlin-managed full ARGB intermediate bitmaps with Rust-driven strip/tile streaming:
  - Stream image tiles into existing C++ Vulkan pipeline or vendored `libjpeg-turbo`.
  - Guarantee peak resident memory is bounded to `< 48 MiB` regardless of sensor MP (12MP, 50MP, 108MP).
- Evaluate JNI binding overheads vs `cxx` bridge.

### Stage R3: Targeted Vulkan Compute Stage Migration (Conditional)
- **Constraint**: Rust has no inherent GPU execution speed advantage over C++.
- Only after real-device GPU profiling (AGI / Perfetto on Dimensity 9400 / 7050) proves specific bottlenecks, conduct a single-stage POC (e.g. Spectral grain synthesis or post-print tone curve) using `ash` or `wgpu`.
- Preserve identical shader SPIR-V binaries and golden pixel accuracy (PSNR >= 45dB, perceptual diff < 0.1%).
- If no measurable latency or memory benefit is verified, remain on C++ Vulkan.

### Stage R4: Mature Cross-Platform Engine
- Retain Compose M3 UI for Android while providing clean C/Rust API for future target platforms.
- Complete rollback path preserved at all times.

---

## 3. Memory & Resource Budget Contract

| Component | Baseline Peak (Kotlin/C++) | Rust Target Peak | Enforcement Policy |
|---|---|---|---|
| 50MP ARGB Bitmap | ~200 MiB (ART Heap) | 0 MiB (No full ARGB heap allocation) | Direct strip/tile streaming |
| Spectral Float Buffer | ~572 MiB (12B/px) | Bounded Tile (~36 MiB) | `MemoryBudgetController` admission |
| Intermediate Preview | Unbounded dual preview | Single shared immutable texture | Texture caching with LRU |
| Contact Sheet Synthesis | Full roll bitmaps in memory | Bounded thumbnail stream | On-demand tile downsampling |

---

## 4. Dependencies & Licensing Matrix

| Library | Role | License | Integration Feasibility & Decision |
|---|---|---|---|
| `serde` + `serde_json` | Contract serialization | MIT / Apache 2.0 | Approved for R0/R1 |
| `image` / `zune-jpeg` | Pure Rust image decoding | MIT / Apache 2.0 | Evaluated for R2 strip decoding |
| `ash` | Thin Vulkan Rust wrapper | MIT / Apache 2.0 | Approved for R3 POC only |
| `libjpeg-turbo` | Native JPEG encoder | BSD-style / IJG | Vendored in C++, reuse via FFI; avoid duplicate decoders |
| `libvips` | Tiled memory processing | LGPL-2.1-or-later | Deferred: High NDK binary size overhead and license compliance constraints |

---

## 5. Verification & Rollback Policy

1. **No Speculative Performance Claims**: Rust migration must not be justified by theoretical speedups. Every PR must submit before/after profiling traces (`p50`, `p95`, peak RSS).
2. **Deterministic Output**: Output pixels from Rust modules must match C++ and Kotlin baselines with zero visual drift.
3. **Rollback Readiness**: The C++ and Kotlin implementation remains toggleable via build flags (`USE_RUST_CORE = false`) until R3 passes full physical device acceptance.
