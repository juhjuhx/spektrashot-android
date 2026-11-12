# SpektraLab Vulkan & Render Benchmark Baseline

## 1. Hardware Profiling Targets & Environments

To prevent unverified performance claims or device hallucinations, SpektraShot benchmarks are tied strictly to physical hardware specifications:

| Device Profile | SoC | CPU Architecture | GPU & Driver | RAM / Limits | Target OS |
|---|---|---|---|---|---|
| **Vivo X200 Pro** | MediaTek Dimensity 9400 | 1× Cortex-X925 @ 3.63GHz + 3× Cortex-X4 + 4× Cortex-A720 | Immortalis-G925 MC12 (Vulkan 1.3) | 16 GB LPDDR5X | OriginOS 5 (Android 15) |
| **MIAD01** | MediaTek Dimensity 7050 | 2× Cortex-A78 @ 2.6GHz + 6× Cortex-A55 @ 2.0GHz | Mali-G68 MC4 (Vulkan 1.2/1.3) | 8 GB LPDDR4X | Stock Android 13/14 |

---

## 2. Profiling Methodology & Metrics Specification

All benchmark runs must execute under identical input conditions:
- **Input Test Fixtures**: Identical 12MP (4032×3024) and 50MP (8192×6144) uncompressed source frames.
- **Recipe Parameter**: Standardized "Portra 400" film recipe snapshot with fixed grain seed.
- **Repetitions**: 10 warm-up runs, followed by 20 measured executions.
- **Reporting Metrics**:
  - Wall-clock total duration: `p50`, `p90`, `p95` (milliseconds).
  - CPU Command Recording time: `p50` (ms).
  - GPU Execution time: measured via `VkQueryPool` (timestamp queries).
  - Host Staging Upload & Readback time: `p50` (ms).
  - Queue Submissions (`vkQueueSubmit` count).
  - Synchronization Waits (`vkQueueWaitIdle` count).
  - Peak Resident Set Size (RSS) and Native Heap High Water Mark (MiB).

---

## 3. Current Baseline (R9.5 Baseline: PERF_UNMEASURED / DEVICE_PENDING)

> [!WARNING]
> Because physical devices are currently pending lab attachment (`DEVICE_PENDING`), the baseline is recorded as unmeasured rather than hallucinating synthetic numbers.

```
Status: DEVICE_PENDING
Baseline Commit: 8e019467 (main)
Backend: Vulkan (C++) / CPU Fast Fallback
```

### Suspected Synchronization Inefficiencies (`vulkan_gpu.cpp`)
Inspection of native source reveals:
1. `submit_sync()` invokes `vkQueueWaitIdle(queue_)` after **every** `vkQueueSubmit()`.
2. `dispatch_once()` repeatedly invokes `submit_sync()`, serializing every individual compute shader stage.
3. Memory barriers frequently use `VK_PIPELINE_STAGE_ALL_COMMANDS_BIT`, flushing the entire GPU execution pipeline.

---

## 4. Optimization Slice Plan (Phase 5)

1. **Slice P5-A (Trace Instrumentation)**:
   - Add Vulkan timestamp query pools without altering shader math or output pixels.
   - Record exact microsecond timing per pipeline stage.
2. **Slice P5-B (Batch Command Buffer Submission)**:
   - Combine multiple compute dispatches into a single command buffer with proper `VkSubpassDependency` or explicit pipeline barriers.
   - Replace `vkQueueWaitIdle` with `VkFence` per frame completion.
3. **Slice P5-C (Staging Memory Reuse)**:
   - Allocate persistent host-visible staging buffers with ring-buffer suballocation instead of reallocating buffers per frame.
4. **Acceptance Gate**:
   - Zero perceptual color drift (PSNR >= 45 dB vs baseline).
   - Minimum 20% reduction in `p50` wall-clock render latency on Immortalis-G925.
