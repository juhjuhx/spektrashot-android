package com.spektrashoot.app.perf

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import com.spektrashoot.app.render.RenderBenchmarkFixture
import java.io.File

/**
 * D1-PERFORMANCE：誠實的裝置/程序記憶體探測。
 *
 * 為什麼需要它：[PerfLog] 舊的 `peakMemBytes` 只是 Java heap used
 * （`Runtime.totalMemory()-freeMemory()`），不是 RSS、也不是 native/GPU 峰值。
 * 沒有這個區分，任何「記憶體下降 X%」的宣稱都無法被驗證。
 *
 * 這裡只讀公開 API / 本程序自己的 `/proc/self/status`：
 *  - Java heap：`Runtime`
 *  - native heap：`Debug.getNativeHeapAllocatedSize()` / `Debug.getNativeHeapSize()`
 *  - RSS / 峰值 RSS（VmHWM）：`/proc/self/status`
 *  - PSS：`Debug.getMemoryInfo(MemoryInfo)`
 *  - thermal：`PowerManager.currentThermalStatus`（需要 Context；API 29+，minSdk 30）
 *  - GPU 記憶體：Android 公開 API 沒有可靠的 per-process 查詢 → 明確標
 *    `UNAVAILABLE_PUBLIC_API`，不猜、不捏造。
 */
object DeviceMemoryProbe {

    private const val STATUS_PATH = "/proc/self/status"

    /**
     * P01: aggregate multiple snapshots into per-field maxima. Each metric
     * stays separate (Java/native/PSS/RSS/VMHWM); thermal is the highest
     * reported status, never invented when unknown. GPU stays UNAVAILABLE.
     */
    fun peak(profiles: List<RenderBenchmarkFixture.MemoryProfile>): RenderBenchmarkFixture.MemoryProfile {
        if (profiles.isEmpty()) return RenderBenchmarkFixture.MemoryProfile.EMPTY
        return RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = profiles.maxOf { it.javaHeapUsedBytes },
            javaHeapMaxBytes = profiles.maxOf { it.javaHeapMaxBytes },
            nativeHeapAllocatedBytes = profiles.maxOf { it.nativeHeapAllocatedBytes },
            nativeHeapSizeBytes = profiles.maxOf { it.nativeHeapSizeBytes },
            rssBytes = profiles.maxOf { it.rssBytes },
            vmHwmBytes = profiles.maxOf { it.vmHwmBytes },
            totalPssBytes = profiles.maxOf { it.totalPssBytes },
            nativePssBytes = profiles.maxOf { it.nativePssBytes },
            dalvikPssBytes = profiles.maxOf { it.dalvikPssBytes },
            thermalStatus = profiles.mapNotNull { it.thermalStatus }.maxOrNull(),
            gpuMemory = "UNAVAILABLE_PUBLIC_API",
            source = "peak(max) over ${profiles.size} snapshots; " + RenderBenchmarkFixture.MemoryProfile.DEFAULT_MEMORY_SOURCE
        )
    }

    fun snapshot(context: Context? = null): RenderBenchmarkFixture.MemoryProfile {
        val runtime = Runtime.getRuntime()
        val javaUsed = runtime.totalMemory() - runtime.freeMemory()
        val javaMax = runtime.maxMemory()

        val nativeAllocated = runCatching { Debug.getNativeHeapAllocatedSize() }.getOrDefault(0L)
        val nativeSize = runCatching { Debug.getNativeHeapSize() }.getOrDefault(0L)

        val status = runCatching { File(STATUS_PATH).readText() }.getOrDefault("")
        val (rss, hwm) = RenderBenchmarkFixture.parseProcStatusBytes(status)

        val memInfo = Debug.MemoryInfo()
        runCatching { Debug.getMemoryInfo(memInfo) }

        val thermal: Int? = context?.let { ctx ->
            runCatching {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.currentThermalStatus
            }.getOrNull()
        }

        return RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = javaUsed,
            javaHeapMaxBytes = javaMax,
            nativeHeapAllocatedBytes = nativeAllocated,
            nativeHeapSizeBytes = nativeSize,
            rssBytes = rss,
            vmHwmBytes = hwm,
            totalPssBytes = memInfo.totalPss.toLong() * 1024L,
            nativePssBytes = memInfo.nativePss.toLong() * 1024L,
            dalvikPssBytes = memInfo.dalvikPss.toLong() * 1024L,
            thermalStatus = thermal
        )
    }
}
