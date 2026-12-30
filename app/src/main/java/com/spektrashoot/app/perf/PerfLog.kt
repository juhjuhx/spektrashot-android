package com.spektrashoot.app.perf

import android.util.Log
import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 效能紀錄器：所有時間以毫秒計，全部在本機累積，不上傳。
 * 每張影像紀錄：解析度、格式、預設、耗時、峰值記憶體、GPU 錯誤、完整性檢查。
 *
 * R9-30：改為 **opt-in + 有界**。R8 原本用無上限的
 * ConcurrentLinkedQueue 永遠記錄，長時間使用會無限成長。現在：
 *  - 未開啟時 [mark]/[recordImage] 直接返回，不配置任何 JSONObject；
 *  - 開啟後由 [PerfTraceBuffer] 保留最近 [MAX_ENTRIES] 筆並誠實統計丟棄數；
 *  - 匯出檔帶 enabled / droppedEntries / traceTruncated 欄位，避免把被截斷
 *    的追蹤誤當成完整紀錄。
 */
object PerfLog {

    private const val TAG = "SpektraShotPerf"
    private const val MAX_ENTRIES = 256

    private val buffer = PerfTraceBuffer(MAX_ENTRIES)

    /**
     * R04 round5 — explicit benchmark attribution gate. Null means no fixture
     * has been declared, so every bench_* sample stays unlabeled and can never
     * be reported under a caller-supplied device/resolution. A benchmark harness
     * declares its real fixture before running; normal app usage never does.
     */
    @Volatile
    private var activeBenchmarkFixtureId: String? = null

    /** Declare the fixture being benchmarked, or pass null to clear attribution. */
    fun setBenchmarkFixture(fixture: RenderBenchmarkFixture.Fixture?) {
        activeBenchmarkFixtureId = fixture?.id()
    }

    /** 目前是否啟用（Diagnostics 的使用者開關驅動）。 */
    val enabled: Boolean get() = buffer.enabled

    /**
     * 由 MainActivity 在 onCreate 從 SharedPreferences 還原，並在使用者切換時更新。
     * 這是唯一的 opt-in 入口；程式預設永遠不自動開啟。
     */
    fun setEnabled(value: Boolean) {
        buffer.setEnabled(value)
        Log.i(TAG, "perf tracing ${if (value) "ENABLED" else "DISABLED"}")
    }

    fun mark(event: String, detail: String = "") {
        if (!buffer.enabled) return // opt-in gate: no allocation at all
        val e = JSONObject()
        e.put("t", System.currentTimeMillis())
        e.put("event", event)
        if (detail.isNotEmpty()) e.put("detail", detail)
        // Only bench_* samples may carry a fixture id, and only when a harness
        // explicitly declared one. Ordinary events stay unlabeled.
        BenchmarkSamplePolicy.decorate(e, event, activeBenchmarkFixtureId)
        buffer.add(e.toString())
        Log.i(TAG, "$event $detail")
    }

    /**
     * P01: emit one scoped stage sample tied to the immutable operation context
     * (operationId + digests + actual engine/tier/resolution/thermal/cache).
     * The detail carries digests/opaque ids only — never a filename or path.
     * Only bench_* events receive the active fixture id via [mark].
     */
    fun markStage(
        stage: String,
        context: RenderBenchmarkFixture.OperationContext,
        durationMs: Long,
        state: RenderBenchmarkFixture.SampleState = RenderBenchmarkFixture.SampleState.MEASURED,
        note: String? = null
    ) {
        if (!buffer.enabled) return
        mark(
            RenderBenchmarkFixture.stageEventName(stage),
            RenderBenchmarkFixture.stageDetail(durationMs, context, state, note)
        )
    }

    fun recordImage(
        width: Int,
        height: Int,
        format: String,
        preset: String,
        renderMs: Long,
        peakMemBytes: Long,
        gpuError: String?,
        integrityOk: Boolean,
        note: String = ""
    ) {
        if (!buffer.enabled) return // opt-in gate: no allocation at all
        val e = JSONObject()
        e.put("t", System.currentTimeMillis())
        e.put("type", "image")
        e.put("width", width)
        e.put("height", height)
        e.put("megapixels", (width.toLong() * height) / 1_000_000.0)
        e.put("format", format)
        e.put("preset", preset)
        e.put("renderMs", renderMs)
        e.put("peakMemBytes", peakMemBytes)
        e.put("peakMemBytesSemantics", RenderBenchmarkFixture.MemoryProfile.PEAK_MEM_BYTES_SEMANTICS)
        e.put("memory", DeviceMemoryProbe.snapshot().toJson())
        e.put("gpuError", gpuError ?: "none")
        e.put("integrityOk", integrityOk)
        if (note.isNotEmpty()) e.put("note", note)
        buffer.add(e.toString())
        Log.i(TAG, e.toString())
    }

    fun dumpJson(): String {
        val root = JSONObject()
        root.put("generatedAtMs", System.currentTimeMillis())
        root.put("enabled", buffer.enabled)
        root.put("count", buffer.size())
        root.put("maxEntries", MAX_ENTRIES)
        root.put("droppedEntries", buffer.droppedCount())
        root.put("traceTruncated", buffer.droppedCount() > 0L)
        root.put("entries", JSONArray(buffer.dumpJsonArray()))
        return root.toString(2)
    }

    /**
     * R9.2-B：把目前 buffer 裡屬於某個 fixture 的 bench_* 樣本整理成報告。
     * 純讀取既有 opt-in 紀錄；沒有實機量測時呼叫端應傳 DEVICE_PENDING fixture。
     * 回傳 null 表示未啟用或沒有樣本 —— 絕不憑空產生數字。
     */
    fun benchmarkReport(fixture: RenderBenchmarkFixture.Fixture): JSONObject? {
        if (!buffer.enabled) return null
        val allEntries = buffer.entries()
            .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        val entries = allEntries
            .filter { it.optString("event", "").startsWith("bench_total") }
            .filter { e ->
                // R9.9/R04: only report samples actually stamped with this
                // fixture's id. Legacy unlabeled marks must never be attributed
                // to a caller-supplied (possibly real-device) fixture.
                BenchmarkSamplePolicy.accepts(e.toString(), fixture)
            }
        val totalSamples = entries.map { e ->
            val detail = e.optString("detail", "")
            val tokens = RenderBenchmarkFixture.parseTokens(detail)
            val state = RenderBenchmarkFixture.parseState(tokens["state"])
                ?: RenderBenchmarkFixture.SampleState.MEASURED
            val duration = BenchmarkSamplePolicy.durationMsOf(detail)
            RenderBenchmarkFixture.StageSample("total", tokens["op"], state, duration, detail)
        }
        val samples = totalSamples
            .filter { it.state == RenderBenchmarkFixture.SampleState.MEASURED && it.durationMs != null }
            .map { it.durationMs!! }
        if (samples.isEmpty()) return null
        // P01: per-stage results for every contract stage. Stages with no
        // samples are reported explicitly as MISSING (valid=false), never 0ms.
        val stageResults = RenderBenchmarkFixture.MEASURE_STAGES.map { stage ->
            if (stage == "total") {
                RenderBenchmarkFixture.fromStageSamples(stage, totalSamples)
            } else {
                val eventName = RenderBenchmarkFixture.stageEventName(stage)
                val stageSamples = allEntries
                    .filter { it.optString("event", "") == eventName }
                    .filter { e -> BenchmarkSamplePolicy.accepts(e.toString(), fixture) }
                    .map { e ->
                        RenderBenchmarkFixture.parseStageSample(stage, e.optString("detail", ""))
                    }
                RenderBenchmarkFixture.fromStageSamples(stage, stageSamples)
            }
        }
        // P01: peak Java/native/PSS/RSS/VMHWM separately, max over every memory
        // snapshot recorded in this trace (plus current), never a GPU guess.
        val memoryProfiles = allEntries.mapNotNull { e ->
            e.optJSONObject("memory")?.let { m -> RenderBenchmarkFixture.memoryProfileFromJson(m) }
        }
        val peakMemory = DeviceMemoryProbe.peak(memoryProfiles + DeviceMemoryProbe.snapshot(null))
        // D1: report which path actually ran (engine/route) and why it fell back,
        // parsed from the last bench_total sample this fixture produced. Unknown
        // fields stay "UNKNOWN"; never inferred from the requested recipe.
        val lastDetail = entries.last().optString("detail", "")
        return RenderBenchmarkFixture.fromSamples(
            fixture = fixture,
            samplesMs = samples,
            peakMemBytes = peakMemBytes(fixture),
            memory = peakMemory,
            actualEngine = detailField(lastDetail, "engine") ?: "UNKNOWN",
            actualRoute = detailField(lastDetail, "route") ?: "UNKNOWN",
            fallbackReason = detailField(lastDetail, "fallback")?.takeIf { it != "NONE" },
            stageResults = stageResults
        ).toJson()
    }

    /** Parses `key=value` tokens out of a bench detail string (values carry no spaces). */
    private fun detailField(detail: String, key: String): String? =
        Regex("(?:^|\\s)" + Regex.escape(key) + "=([^\\s;]+)")
            .find(detail)?.groupValues?.getOrNull(1)

    private fun peakMemBytes(fixture: RenderBenchmarkFixture.Fixture): Long {
        val runtime = Runtime.getRuntime()
        // 峰值以「本次 JVM 已配置」為保守上界；不宣稱 Native GPU 記憶體。
        // D1: 報表同時輸出 peakMemBytesSemantics=JAVA_HEAP_USED_RUNTIME 與 memory 區塊。
        return runtime.totalMemory() - runtime.freeMemory()
    }

    fun exportToFile(dir: File): File {
        dir.mkdirs()
        val f = File(dir, "spektrashoot_perf_${System.currentTimeMillis()}.json")
        f.writeText(dumpJson())
        return f
    }

    fun clear() = buffer.clear()
}
