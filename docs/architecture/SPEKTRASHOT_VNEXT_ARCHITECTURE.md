# SpektraShot vNext System Architecture Specification

## 1. Executive Summary & Design Principles

SpektraShot vNext (R9.6 / R9.7) unifies camera capture, durable persistence, spectral rendering, and adaptive Material 3 user experience into a resilient, verifiable architecture.

### Core Principles
1. **Zero Data Loss Guarantee**: Original photo bytes are flushed and committed before any UI state update or background worker execution. If a process crash occurs at any point, unindexed assets are recoverable.
2. **Explicit Memory Budgets**: Every allocation exceeding 8 MiB must pass admission control via `MemoryBudgetController`. No unbounded full-frame ARGB bitmaps in memory.
3. **Canonical Crop Contract**: A single versioned `CropSpec` governs camera viewfinder preview, CameraX viewport binding, composition, and final disk export.
4. **Observable Hardware Truth**: UI never displays optimistic hardware states. Zoom, EV, and active camera IDs require confirmation from Camera2/CameraX HAL before reflecting in UI.
5. **Adaptive M3 Ergonomics**: UI responds to viewport width, available height, safe insets, and accessibility font scaling without visual clipping or control overlap.

---

## 2. End-to-End Pipeline & Dataflow Lifecycle

```mermaid
flowchart TD
    subgraph Capture["1. Capture & Durability"]
        Lens["Camera2 / CameraX"] -->|"Shutter Click<br/>Freeze RecipeSnapshot"| Temp["Secure Temp File<br/>(filesDir/pending)"]
        Temp -->|"Atomic Rename<br/>+ SHA256 Check"| Orig["Durable Original Asset<br/>(originals/{uuid}.jpg)"]
        Orig -->|"Room Commit<br/>State: DURABLE"| DB[("Room Database v3/v4<br/>PhotoEntity + Roll")]
    end

    subgraph Admission["2. Memory & Render Admission"]
        DB -->|"Enqueue Job"| Queue["RenderCoordinator Queue<br/>Priority: UI > Background"]
        Queue -->|"Check Budget<br/>Source + Intermediate + Output"| Budget{"MemoryBudget<br/>Admission Check"}
        Budget -->|"Within Limit"| Lock["JniTransactionLock<br/>(Process-Global Atomicity)"]
        Budget -->|"Exceeds Limit"| Degrade["Apply Safe Tier Downscale<br/>Notify User via Diagnostics"]
    end

    subgraph Render["3. SpektraLab Native Core"]
        Lock -->|"Scoped RAII Begin"| JNI["spektralab_jni.cpp"]
        JNI -->|"Stream Tiles / Strips"| Vulkan["Vulkan Compute Engine<br/>Spectral Shaders / Fast CPU"]
        Vulkan -->|"Readback Staging"| OutputBuf["Output Buffer<br/>Scoped Lifetime"]
        OutputBuf -->|"Scoped RAII End"| Lock
    end

    subgraph Composition["4. Crop & Post-Processing"]
        OutputBuf -->|"Apply Canonical CropSpec"| Crop["OutputComposition<br/>CropMath (Source Pixel Space)"]
        Crop -->|"Vendored libjpeg-turbo<br/>Strip Compression"| FinalFile["Processed Asset Staging<br/>(.partial -> atomic rename)"]
        FinalFile -->|"Update Room<br/>State: PROCESSED_PERSISTED"| DB
    end

    subgraph UI["5. Adaptive UI Presentation"]
        DB -->|"StateFlow"| VM["SpektraShotViewModel"]
        VM -->|"CameraUiState / DarkroomUiState"| ComposeUI["Adaptive Compose M3<br/>Viewfinder + FilmPicker + DarkroomSheet"]
    end
```

---

## 3. Buffer Ownership & Resource Lifetime Matrix

| Buffer / Resource | Layer | Allocation Point | Peak Bound | Release / Recycling Trigger |
|---|---|---|---|---|
| Camera Preview Frame | Android HAL | CameraX Surface | 1 Frame (~8 MiB) | Hardware release per frame |
| Original Captured JPEG | Java/Disk | `filesDir/originals` | Disk only (No heap retain) | Streamed from disk on demand |
| Decoded Source Bitmap | Kotlin | `RenderCoordinator` | Tiers: Preview (4 MiB), Export (Strip) | Explicit `bitmap.recycle()` in `finally` |
| Spectral Input Float Buffer | C++ / JNI | `SpectralSession` | Bounded Tile (~36 MiB) | RAII `SpectralSession.close()` |
| Vulkan Staging SSBO | GPU Driver | `vulkan_gpu.cpp` | Max Stage Buffer (~48 MiB) | Destroyed on Session termination |
| Output Processed Bitmap | Kotlin | Exporter | Tile/Strip only | Flushed to disk immediately |
| Darkroom UI Preview | Compose | `DarkroomScreen` | Display resolution (~6 MiB) | Single instance, replaced on recipe update |

---

## 4. Roll & Frame Transaction State Machine (FSM)

Each frame transitions through strictly verified states:

```
[CAPTURED] 
    │
    ▼ (Disk flush + sync)
[DURABLE_ORIGINAL]
    │
    ▼ (Room transaction)
[ROOM_COMMITTED]
    │
    ▼ (Admission controller approval)
[QUEUED] ──► [DEVELOPING] ──► [PROCESSED_STAGED]
                                  │
                                  ▼ (Byte & Hash verification)
                             [VERIFIED]
                                  │
                                  ▼ (Atomic publish)
                             [PERSISTED]
                                  │
                                  ▼
                             [PUBLISHED]
```

- If cancelled mid-flight: transitions to `INTERRUPTED`. Original image is guaranteed intact.
- If render fails: transitions to `FAILED` with strongly-typed `DiagnosticInfo`. Never retries blindly without budget checks.
- If unindexed file detected: `OrphanAssetReconciler` reconciles into recovery roll without deleting source data.

---

## 5. Architectural Defect Resolution Matrix

| Defect ID | Architectural Root Cause | Resolution Strategy in vNext | Status |
|---|---|---|---|
| `SPK-P0-001` | Full 50MP ARGB decoding & 12B/px float buffer spike | `MemoryBudgetController` admission gate + strip streaming | `DIAGNOSING` |
| `SPK-P0-002` | Global static JNI result slot without transaction lock | `JniTransactionLock` scoped RAII across begin->copy->end | `FIXED_UNVERIFIED` (PR #23) |
| `SPK-P0-003` | Concurrent Room v2->v3 bumping on C1 & C2-A branches | Merge C1 v3 first; rebase C2-A to implement clean `MIGRATION_3_4` | `DIAGNOSING` |
| `SPK-P1-004` | Mutable `activeRollId` corrupted by roll browsing | `openRoll()` pure-read; explicit roll targeting in persistence | `FIXED_UNVERIFIED` (PR #21) |
| `SPK-P1-005` | Disjoint aspect ratio calculations across preview and export | Unified `CropSpec` pure math contract | `FIXED_UNVERIFIED` (UI branch) |
| `SPK-P1-006` | Optimistic UI feedback ignoring Camera2/CameraX HAL state | Typed `requested` vs `confirmed` hardware state in `CameraUiState` | `FIXED_UNVERIFIED` (UI branch) |
| `SPK-P1-007` | Non-adaptive vertical stacking squeezing viewfinder | `AdaptiveLayoutPolicy` + collapsible secondary controls + 48dp M3 touch targets | `FIXED_UNVERIFIED` (UI branch) |
| `SPK-P1-008` | `vkQueueWaitIdle` per dispatch creating pipeline bubbles | Batch submissions with `VkFence` / `VkQueryPool` (post-profiling) | `OPEN` |
| `SPK-P1-009` | Nullable sparse frame numbers and lost per-page export statuses | Non-null `Slot.expectedFrameNumber` + `ContactSheetExportResult` | `DIAGNOSING` (Commit 446590d) |
| `SPK-P2-010` | Monolithic C++ and Kotlin without modular contracts | Incremental Rust RFC (R0-R4) with serde contracts | `OPEN` (RFC Authored) |
| `SPK-BLOCK-011`| PAT lacks workflow scope preventing remote log reading | Offline build verification + local test parity | `BLOCKED` (Infra) |
