package com.spektrashoot.app.perf

import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.json.JSONObject

/**
 * R9.9 / R04 — honest benchmark sample attribution.
 *
 * A `bench_total` sample may only be reported under a fixture whose id it
 * actually carries. Samples emitted without a fixtureId (legacy RenderCoordinator
 * marks) are never attributed to a caller-supplied device/resolution — that
 * was the old `PerfLog.benchmarkReport` behaviour which could stamp emulator
 * samples as a real-device result. Pure Kotlin (org.json only), JVM-testable.
 */
object BenchmarkSamplePolicy {

    /** Returns the fixture id stamped on a pre-serialised JSON sample, or null. */
    fun fixtureIdOf(sample: String): String? {
        val obj = runCatching { JSONObject(sample) }.getOrNull() ?: return null
        val id = obj.optString("fixtureId", "")
        return id.ifEmpty { null }
    }

    /** Only a sample carrying this exact fixture id may be reported under it. */
    fun accepts(sample: String, fixture: RenderBenchmarkFixture.Fixture): Boolean =
        fixtureIdOf(sample) == fixture.id()

    /**
     * Stamp an explicit benchmark fixture id on a benchmark event only.
     *
     * Fixture attribution is opt-in: a caller must first declare the fixture it
     * is benchmarking, then [decorate] writes that id onto bench_* samples so
     * [BenchmarkSamplePolicy.accepts] can report them. Ordinary events (e.g.
     * `process_capture_start`) must never gain the id — they are not timing
     * samples and must never be attributed to a device/resolution profile.
     * Passing a null/blank id leaves the sample unlabeled (and therefore
     * unreportable), which is the safe default.
     */
    fun decorate(event: JSONObject, eventName: String, fixtureId: String?) {
        if (!eventName.startsWith("bench_")) return
        val id = fixtureId?.trim().orEmpty()
        if (id.isNotEmpty()) event.put("fixtureId", id)
    }

    /** Strict parse of the leading "<digits>ms" duration in the detail field. */
    fun durationMsOf(detail: String): Long? {
        val msIdx = detail.indexOf("ms")
        if (msIdx <= 0) return null
        return detail.substring(0, msIdx).trim().toLongOrNull()
    }
}
