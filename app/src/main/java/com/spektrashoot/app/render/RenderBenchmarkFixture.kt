package com.spektrashoot.app.render

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/**
 * R9.2-B — 固定、可重現的效能量測 fixture + 誠實統計（純 Kotlin / org.json only）。
 *
 * 設計原則（m06518 §R9.2）：
 *  - **不捏造任何提升比例**：只記錄原始樣本、min/mean/p50/p95/max、峰值記憶體、
 *    以及量測條件（device / 解析度 / profile / tier / iterations / warmup）。
 *  - 沒有實機時 deviceLabel = "DEVICE_PENDING"，報告明確標 devicePending=true，
 *    絕不把 JVM 測試或模擬數據寫成 X200 Pro / MIAD01 的實機結果。
 *  - 固定階段名稱 decode / native_compute / encode / total，讓不同裝置、不同版本
 *    的數據可以對照，而不是各寫一套無法比較的計時。
 *  - 這個類別只負責「怎麼算」；真正何時記一筆、是否啟用，由 opt-in 的
 *    [com.spektrashoot.app.perf.PerfLog] / PerfTraceBuffer 決定（不自動記錄）。
 */
object RenderBenchmarkFixture {

    // -----------------------------------------------------------------------
    // P01 / R6 benchmark contract (checks/perf-contract.json, schema v1)
    // -----------------------------------------------------------------------

    /** Schema of the R6 benchmark contract. */
    const val SCHEMA = "spektrashot.r6-benchmark/v1"

    /** Contract target preview FPS — NOT measured here (DEVICE_PENDING). */
    const val TARGET_PREVIEW_FPS = 24

    /** Contract target first preview latency in milliseconds — NOT measured here. */
    const val TARGET_FIRST_PREVIEW_MS = 150

    /** Contract goal: 20% relative p95 export improvement (P02/M03 goal, not a claim). */
    const val TARGET_EXPORT_P95_RELATIVE_IMPROVEMENT = 0.2

    /** Devices named by the work order whose real-device numbers are NOT measured. */
    val NOT_MEASURED_DEVICES: List<String> = listOf("X200 Pro", "MIAD01")

    /** Baseline run shape fixed by the contract: 5 warmups + 20 measured samples. */
    const val CONTRACT_WARMUP = 5
    const val CONTRACT_ITERATIONS = 20

    /** Baseline fields every honest R6 benchmark record must carry. */
    val BASELINE_FIELDS: List<String> = listOf(
        "sourceSha", "sourceDigest", "actualCameraID", "pixelMode", "width", "height",
        "profileDigest", "recipeDigest", "tier", "format", "actualEngine", "coldWarm", "thermal"
    )

    /** The 12 contract stage names, in contract order. */
    val MEASURE_STAGES: List<String> = listOf(
        "queue_wait", "capture_to_durable", "preview_first_frame", "decode",
        "spectral_setup", "negative_or_reprint", "readback", "postprint_tone",
        "composition", "encode", "media_publish", "total"
    )

    /** Contract metrics every benchmark report must expose; missing = explicit, never fabricated. */
    val METRICS: List<String> = listOf(
        "p50", "p95", "sampleCount", "peakPSS", "RSS", "VMHWM", "thermal", "fallbackReason"
    )

    /** 固定階段順序：任何一版要比較都必須用同一組名稱（P01 contract 12 stages）。 */
    fun phases(): List<String> = MEASURE_STAGES

    /**
     * P01: state of one stage sample. 區分「有量到 / 被取消 / 失敗 / 缺樣本」——
     * 缺樣本一律明示 MISSING，不補 0、不當作 0ms 有效樣本。
     */
    enum class SampleState { MEASURED, CANCELLED, FAILED, MISSING }

    fun parseState(raw: String?): SampleState? =
        SampleState.values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }

    /**
     * Immutable trace identity attached to every stage sample of one operation.
     * Digests / opaque ids only — never a private filename or photo path.
     */
    data class OperationContext(
        val operationId: String,
        val sourceDigest: String,
        val recipeDigest: String,
        val profileDigest: String,
        val actualEngine: String,
        val tier: String,
        val resolution: String,
        val thermalStatus: Int?,
        val cacheEvent: String,
        val coldWarm: String
    ) {
        fun tokens(includeEngineTier: Boolean = true): String {
            val parts = mutableListOf(
                "op=$operationId",
                "src=$sourceDigest",
                "recipe=$recipeDigest",
                "profile=$profileDigest"
            )
            if (includeEngineTier) {
                parts.add("engine=$actualEngine")
                parts.add("tier=$tier")
            }
            parts.add("res=$resolution")
            parts.add("thermal=${thermalStatus ?: -1}")
            parts.add("cache=$cacheEvent")
            parts.add("coldWarm=$coldWarm")
            return parts.joinToString(" ")
        }
    }

    fun stageEventName(stage: String): String = "bench_stage_$stage"

    /** Pure detail formatter: `<ms>ms <immutable context tokens> state=<STATE> [note=...]`. */
    fun stageDetail(
        durationMs: Long,
        context: OperationContext,
        state: SampleState = SampleState.MEASURED,
        note: String? = null
    ): String {
        val base = "${durationMs.coerceAtLeast(0L)}ms ${context.tokens()}"
        val suffix = buildString {
            append(" state=").append(state.name)
            if (!note.isNullOrBlank()) {
                append(" note=").append(note.trim().replace(Regex("[^A-Za-z0-9_.:-]"), "_"))
            }
        }
        return base + suffix
    }

    private val TOKEN_REGEX = Regex("(?:^|\\s)([A-Za-z_][A-Za-z0-9_]*)=([^\\s;]+)")

    fun parseTokens(detail: String): Map<String, String> =
        TOKEN_REGEX.findAll(detail).associate { it.groupValues[1] to it.groupValues[2] }

    /** Strict parse of the leading "<digits>ms" duration; null when absent/unparseable. */
    fun durationMsOf(detail: String): Long? {
        val msIdx = detail.indexOf("ms")
        if (msIdx <= 0) return null
        return detail.substring(0, msIdx).trim().toLongOrNull()
    }

    data class StageSample(
        val stage: String,
        val operationId: String?,
        val state: SampleState,
        val durationMs: Long?,
        val rawDetail: String = ""
    )

    fun parseStageSample(stage: String, detail: String): StageSample {
        val tokens = parseTokens(detail)
        val dur = durationMsOf(detail)
        val state = parseState(tokens["state"])
            ?: when {
                dur == null -> SampleState.MISSING
                else -> SampleState.MEASURED
            }
        return StageSample(stage, tokens["op"], state, dur, detail)
    }

    data class StageResult(
        val stage: String,
        val state: SampleState,
        val samplesMs: List<Long>,
        val cancelledCount: Int,
        val failedCount: Int,
        val missingCount: Int,
        val minMs: Long,
        val meanMs: Long,
        val p50Ms: Long,
        val p95Ms: Long,
        val maxMs: Long,
        val valid: Boolean,
        val violations: List<String>
    ) {
        val sampleCount: Int get() = samplesMs.size

        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("stage", stage)
            o.put("state", state.name)
            o.put("sampleCount", sampleCount)
            o.put("samplesMs", JSONArray(samplesMs))
            o.put("minMs", minMs)
            o.put("meanMs", meanMs)
            o.put("p50Ms", p50Ms)
            o.put("p95Ms", p95Ms)
            o.put("maxMs", maxMs)
            o.put("cancelledCount", cancelledCount)
            o.put("failedCount", failedCount)
            o.put("missingCount", missingCount)
            o.put("valid", valid)
            o.put("violations", JSONArray(violations))
            return o
        }
    }

    /**
     * P01 per-stage statistics. Only MEASURED samples with a duration enter the
     * percentiles; CANCELLED / FAILED / MISSING are counted separately and an
     * empty measured set is valid=false with MISSING_SAMPLES — never a 0ms result.
     */
    fun fromStageSamples(stage: String, samples: List<StageSample>): StageResult {
        val violations = mutableListOf<String>()
        val measured = samples.filter { it.state == SampleState.MEASURED && it.durationMs != null }
        val cancelled = samples.count { it.state == SampleState.CANCELLED }
        val failed = samples.count { it.state == SampleState.FAILED }
        val missing = samples.count { it.state == SampleState.MISSING }
        if (measured.isEmpty()) violations.add("MISSING_SAMPLES")
        if (measured.any { (it.durationMs ?: 0L) < 0L }) violations.add("NEGATIVE_DURATION")
        if (measured.isEmpty()) {
            val overall = when {
                failed > 0 -> SampleState.FAILED
                cancelled > 0 -> SampleState.CANCELLED
                else -> SampleState.MISSING
            }
            return StageResult(
                stage = stage, state = overall, samplesMs = emptyList(),
                cancelledCount = cancelled, failedCount = failed, missingCount = missing,
                minMs = 0, meanMs = 0, p50Ms = 0, p95Ms = 0, maxMs = 0,
                valid = false, violations = violations
            )
        }
        val durations = measured.map { it.durationMs!! }
        val sorted = durations.sorted()
        fun percentile(p: Double): Long {
            val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
        return StageResult(
            stage = stage,
            state = SampleState.MEASURED,
            samplesMs = durations,
            cancelledCount = cancelled,
            failedCount = failed,
            missingCount = missing,
            minMs = sorted.first(),
            meanMs = (sorted.sum() / sorted.size.toDouble()).toLong(),
            p50Ms = percentile(0.50),
            p95Ms = percentile(0.95),
            maxMs = sorted.last(),
            valid = violations.isEmpty(),
            violations = violations
        )
    }

    /** 由 report 內既有的 memory JSON 還原，供跨樣本取峰值（不重新猜測）。 */
    fun memoryProfileFromJson(o: JSONObject): MemoryProfile = MemoryProfile(
        javaHeapUsedBytes = o.optLong("javaHeapUsedBytes", 0L),
        javaHeapMaxBytes = o.optLong("javaHeapMaxBytes", 0L),
        nativeHeapAllocatedBytes = o.optLong("nativeHeapAllocatedBytes", 0L),
        nativeHeapSizeBytes = o.optLong("nativeHeapSizeBytes", 0L),
        rssBytes = o.optLong("rssBytes", 0L),
        vmHwmBytes = o.optLong("vmHwmBytes", 0L),
        totalPssBytes = o.optLong("totalPssBytes", 0L),
        nativePssBytes = o.optLong("nativePssBytes", 0L),
        dalvikPssBytes = o.optLong("dalvikPssBytes", 0L),
        thermalStatus = o.optInt("thermalStatus", -1).takeIf { it >= 0 },
        gpuMemory = o.optString("gpuMemory", "UNAVAILABLE_PUBLIC_API"),
        source = o.optString("source", MemoryProfile.DEFAULT_MEMORY_SOURCE)
    )

    /** Baseline fixture with the contract run shape (5 warmups, 20 samples). */
    fun baselineFixture(
        deviceLabel: String,
        width: Int,
        height: Int,
        profileId: String,
        tier: String
    ): Fixture = Fixture(
        deviceLabel = deviceLabel,
        width = width,
        height = height,
        profileId = profileId,
        tier = tier,
        iterations = CONTRACT_ITERATIONS,
        warmupRuns = CONTRACT_WARMUP
    )

    /**
     * D1-PERFORMANCE：誠實的記憶體快照語義。
     *
     * `peakMemBytes` 沿用的是舊欄位（Java heap used：Runtime.totalMemory-freeMemory），
     * 它不是 RSS / native / GPU 峰值。這個 data class 把程序層級數據分開列出，
     * 並明確標記 GPU 記憶體無法由 Android 公開 API 可靠取得（不捏造數字）。
     */
    data class MemoryProfile(
        val javaHeapUsedBytes: Long = 0L,
        val javaHeapMaxBytes: Long = 0L,
        val nativeHeapAllocatedBytes: Long = 0L,
        val nativeHeapSizeBytes: Long = 0L,
        val rssBytes: Long = 0L,
        val vmHwmBytes: Long = 0L,
        val totalPssBytes: Long = 0L,
        val nativePssBytes: Long = 0L,
        val dalvikPssBytes: Long = 0L,
        val thermalStatus: Int? = null,
        val gpuMemory: String = "UNAVAILABLE_PUBLIC_API",
        val source: String = DEFAULT_MEMORY_SOURCE
    ) {
        fun isMeasured(): Boolean =
            javaHeapUsedBytes > 0L || nativeHeapAllocatedBytes > 0L ||
                rssBytes > 0L || totalPssBytes > 0L

        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("javaHeapUsedBytes", javaHeapUsedBytes)
            o.put("javaHeapMaxBytes", javaHeapMaxBytes)
            o.put("nativeHeapAllocatedBytes", nativeHeapAllocatedBytes)
            o.put("nativeHeapSizeBytes", nativeHeapSizeBytes)
            o.put("rssBytes", rssBytes)
            o.put("vmHwmBytes", vmHwmBytes)
            o.put("totalPssBytes", totalPssBytes)
            o.put("nativePssBytes", nativePssBytes)
            o.put("dalvikPssBytes", dalvikPssBytes)
            o.put("thermalStatus", thermalStatus ?: -1)
            o.put("gpuMemory", gpuMemory)
            o.put("source", source)
            return o
        }

        companion object {
            const val PEAK_MEM_BYTES_SEMANTICS = "JAVA_HEAP_USED_RUNTIME"
            const val DEFAULT_MEMORY_SOURCE =
                "snapshot at report time: java heap=Runtime, rss/vmHwm=/proc/self/status, " +
                    "native heap=Debug.getNativeHeapAllocatedSize/Size, pss=Debug.MemoryInfo; " +
                    "GPU memory is not available from Android public APIs"
            val EMPTY = MemoryProfile()
        }
    }

    /**
     * `/proc/self/status` 解析：回傳 (VmRSS bytes, VmHWM bytes)，缺少則 0。
     * 純函式（不碰 Android API），JVM 測試可直接驗證。
     */
    fun parseProcStatusBytes(status: String): Pair<Long, Long> {
        fun field(name: String): Long {
            val line = status.lineSequence().firstOrNull { it.startsWith("$name:") } ?: return 0L
            val kb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: return 0L
            return kb * 1024L
        }
        return field("VmRSS") to field("VmHWM")
    }

    data class Fixture(
        val deviceLabel: String,
        val width: Int,
        val height: Int,
        val profileId: String,
        val tier: String,
        val iterations: Int = 5,
        val warmupRuns: Int = 1
    ) {
        fun resolutionLabel(): String = "${width}x${height}"
        fun megapixels(): Double = width.toLong() * height / 1_000_000.0

        /** 穩定 id：相同條件一定得到相同字串，方便跨 run 對照。 */
        fun id(): String =
            listOf(deviceLabel, resolutionLabel(), profileId, tier, iterations, warmupRuns)
                .joinToString("|")

        fun isDevicePending(): Boolean =
            deviceLabel.isBlank() || deviceLabel.equals("DEVICE_PENDING", ignoreCase = true)
                || deviceLabel.equals("TEST_DEVICE", ignoreCase = true)
    }

    data class Result(
        val fixture: Fixture,
        val samplesMs: List<Long>,
        val minMs: Long,
        val meanMs: Long,
        val p50Ms: Long,
        val p95Ms: Long,
        val maxMs: Long,
        val peakMemBytes: Long,
        val valid: Boolean,
        val violations: List<String>,
        val memory: MemoryProfile = MemoryProfile.EMPTY,
        val actualEngine: String = "UNKNOWN",
        val actualRoute: String = "UNKNOWN",
        val fallbackReason: String? = null,
        val stageResults: List<StageResult> = emptyList()
    ) {
        val sampleCount: Int get() = samplesMs.size

        /** Contract metrics block: p50/p95/sampleCount + separate memory/thermal/fallback facts. */
        fun metricsJson(): JSONObject {
            val m = JSONObject()
            m.put("p50", p50Ms)
            m.put("p95", p95Ms)
            m.put("sampleCount", sampleCount)
            m.put("peakPSS", memory.totalPssBytes)
            m.put("RSS", memory.rssBytes)
            m.put("VMHWM", memory.vmHwmBytes)
            m.put("thermal", memory.thermalStatus ?: -1)
            m.put("fallbackReason", fallbackReason ?: "NONE")
            return m
        }

        fun toJson(): JSONObject {
            val o = JSONObject()
            o.put("schema", SCHEMA)
            o.put("fixtureId", fixture.id())
            o.put("deviceLabel", fixture.deviceLabel)
            o.put("devicePending", fixture.isDevicePending())
            o.put("notMeasured", JSONArray(NOT_MEASURED_DEVICES))
            o.put("resolution", fixture.resolutionLabel())
            o.put("megapixels", fixture.megapixels())
            o.put("profileId", fixture.profileId)
            o.put("tier", fixture.tier)
            o.put("iterations", fixture.iterations)
            o.put("warmupRuns", fixture.warmupRuns)
            o.put("phases", JSONArray(phases()))
            o.put("sampleCount", sampleCount)
            o.put("samplesMs", JSONArray(samplesMs))
            o.put("minMs", minMs)
            o.put("meanMs", meanMs)
            o.put("p50Ms", p50Ms)
            o.put("p95Ms", p95Ms)
            o.put("maxMs", maxMs)
            o.put("peakMemBytes", peakMemBytes)
            o.put("peakMemBytesSemantics", MemoryProfile.PEAK_MEM_BYTES_SEMANTICS)
            o.put("memory", memory.toJson())
            o.put("memoryMeasuredAtReportTime", true)
            o.put("metrics", metricsJson())
            o.put("stages", JSONArray(stageResults.map { it.toJson() }))
            o.put("actualEngine", actualEngine)
            o.put("actualRoute", actualRoute)
            o.put("fallbackReason", fallbackReason ?: "NONE")
            o.put("valid", valid)
            o.put("violations", JSONArray(violations))
            return o
        }
    }

    /**
     * 從真實量測樣本產生報告。所有統計只來自傳入的 samples，不做任何外插、
     * 不補零、不假設常態分布；違規樣本（空集合 / 負值 / 無效 iterations）直接
     * 標 valid=false，而不是靜默默認成 0。
     */
    fun fromSamples(
        fixture: Fixture,
        samplesMs: List<Long>,
        peakMemBytes: Long,
        memory: MemoryProfile = MemoryProfile.EMPTY,
        actualEngine: String = "UNKNOWN",
        actualRoute: String = "UNKNOWN",
        fallbackReason: String? = null,
        stageResults: List<StageResult> = emptyList()
    ): Result {
        val violations = mutableListOf<String>()
        if (fixture.iterations <= 0) violations.add("INVALID_ITERATIONS: ${fixture.iterations}")
        if (fixture.warmupRuns < 0) violations.add("INVALID_WARMUP: ${fixture.warmupRuns}")
        if (fixture.width <= 0 || fixture.height <= 0) violations.add("INVALID_RESOLUTION")
        if (samplesMs.isEmpty()) violations.add("NO_SAMPLES")
        if (samplesMs.any { it < 0 }) violations.add("NEGATIVE_DURATION")
        if (peakMemBytes < 0) violations.add("NEGATIVE_PEAK_MEMORY")

        if (violations.isNotEmpty()) {
            return Result(
                fixture = fixture, samplesMs = samplesMs, minMs = 0, meanMs = 0, p50Ms = 0,
                p95Ms = 0, maxMs = 0, peakMemBytes = peakMemBytes, valid = false,
                violations = violations, memory = memory, actualEngine = actualEngine,
                actualRoute = actualRoute, fallbackReason = fallbackReason,
                stageResults = stageResults
            )
        }

        val sorted = samplesMs.sorted()
        fun percentile(p: Double): Long {
            val rank = ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
            return sorted[rank - 1]
        }
        val min = sorted.first()
        val max = sorted.last()
        val mean = (sorted.sum() / sorted.size.toDouble()).toLong()
        return Result(
            fixture = fixture,
            samplesMs = samplesMs,
            minMs = min,
            meanMs = mean,
            p50Ms = percentile(0.50),
            p95Ms = percentile(0.95),
            maxMs = max,
            peakMemBytes = peakMemBytes,
            valid = true,
            violations = emptyList(),
            memory = memory,
            actualEngine = actualEngine,
            actualRoute = actualRoute,
            fallbackReason = fallbackReason,
            stageResults = stageResults
        )
    }

    /** 一行可讀摘要，供 Diagnostics / adb log 使用；含條件與樣本數，不可單獨宣稱「變快」。 */
    fun summary(r: Result): String =
        "fixture=${r.fixture.id()} n=${r.sampleCount} min=${r.minMs}ms mean=${r.meanMs}ms " +
            "p50=${r.p50Ms}ms p95=${r.p95Ms}ms max=${r.maxMs}ms " +
            "peakMem=${r.peakMemBytes}B(${MemoryProfile.PEAK_MEM_BYTES_SEMANTICS}) " +
            "engine=${r.actualEngine} route=${r.actualRoute} " +
            "valid=${r.valid}" +
            (r.fallbackReason?.let { " fallback=$it" } ?: "") +
            (if (r.fixture.isDevicePending()) " DEVICE_PENDING" else "")
}
