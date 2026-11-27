package com.spektrashoot.app.perf

import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R04 round5 — fix the reachability regression introduced by fixture gating.
 *
 * `PerfLog.benchmarkReport(fixture)` now rejects any bench_total sample that
 * does not carry a fixtureId — which is correct (unlabeled samples must never
 * be stamped as a real device). But `PerfLog.mark()` never wrote a fixtureId,
 * and no producer did either, so the report could never return data. The fix
 * is an explicit opt-in attribution: a benchmark harness declares the fixture
 * it is running, and only then are benchmark marks stamped with that id.
 */
class BenchmarkAttributionTest {

    private val deviceFixture = RenderBenchmarkFixture.Fixture(
        deviceLabel = "X200 Pro", width = 4096, height = 3072,
        profileId = "cinestill_800t", tier = "SPECTRAL"
    )

    private fun benchmarkMark(fixtureId: String?): String {
        val json = JSONObject()
        json.put("event", "bench_total")
        json.put("detail", "42ms tier=FULL")
        BenchmarkSamplePolicy.decorate(json, "bench_total", fixtureId)
        return json.toString()
    }

    @Test
    fun activeFixtureStampsBenchmarkSamplesThatBecomeReportable() {
        val sample = benchmarkMark(deviceFixture.id())
        assertEquals(deviceFixture.id(), BenchmarkSamplePolicy.fixtureIdOf(sample))
        assertTrue(BenchmarkSamplePolicy.accepts(sample, deviceFixture))
        assertEquals(42L, BenchmarkSamplePolicy.durationMsOf(JSONObject(sample).optString("detail")))
    }

    @Test
    fun noActiveFixtureLeavesSampleUnlabeledAndThereforeUnreportable() {
        val sample = benchmarkMark(null)
        assertNull(BenchmarkSamplePolicy.fixtureIdOf(sample))
        assertFalse(BenchmarkSamplePolicy.accepts(sample, deviceFixture))
    }

    @Test
    fun nonBenchmarkEventsAreNeverStampedEvenWithAnActiveFixture() {
        val json = JSONObject()
        json.put("event", "process_capture_start")
        json.put("detail", "IMG_0001.dng")
        BenchmarkSamplePolicy.decorate(json, "process_capture_start", deviceFixture.id())
        assertFalse("an ordinary event must not gain benchmark attribution", json.has("fixtureId"))
    }

    @Test
    fun perfLogDeclaresAnExplicitBenchmarkFixtureGate() {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/perf/PerfLog.kt",
            "../app/src/main/java/com/spektrashoot/app/perf/PerfLog.kt"
        )
        val src = candidates.firstOrNull { File(it).isFile }
            ?.let { File(it).readText() }
            ?: throw AssertionError("PerfLog.kt not found")
        assertTrue(
            "PerfLog must expose an explicit opt-in benchmark fixture setter",
            src.contains("fun setBenchmarkFixture")
        )
        assertTrue(
            "PerfLog.mark must actually decorate benchmark samples with the active fixture",
            src.contains("BenchmarkSamplePolicy.decorate")
        )
    }
}
