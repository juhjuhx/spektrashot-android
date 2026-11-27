package com.spektrashoot.app.perf

import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9 / R04 — honest measurement preparation.
 *
 * `PerfLog.benchmarkReport(fixture)` used to take every `bench_total` sample
 * in the buffer and stamp the caller-supplied fixture's conditions (device,
 * resolution, profile, tier) onto them. Samples from RenderCoordinator carry
 * no fixture identity, so a caller could pass a real-device fixture and get a
 * report claiming X200 Pro numbers from emulator/bench samples. That breaks the
 * DEVICE_PENDING/no-invented-perf rule that RenderBenchmarkFixture enforces.
 *
 * This policy makes sample acceptance explicit and testable: a sample is only
 * attributable to a fixture when it carries that fixture's id.
 */
class BenchmarkSamplePolicyTest {

    private val deviceFixture = RenderBenchmarkFixture.Fixture(
        deviceLabel = "X200 Pro", width = 4096, height = 3072,
        profileId = "cinestill_800t", tier = "SPECTRAL"
    )
    private val pendingFixture = RenderBenchmarkFixture.Fixture(
        deviceLabel = "DEVICE_PENDING", width = 1920, height = 1080,
        profileId = "fuji_400h", tier = "FAST"
    )

    private fun labeledSample(fixture: RenderBenchmarkFixture.Fixture, detail: String = "42ms") =
        "{\"event\":\"bench_total\",\"detail\":\"$detail\",\"fixtureId\":\"${fixture.id()}\"}"

    @Test
    fun unlabeledSampleIsNeverAttributedToAnyFixture() {
        val legacy = "{\"event\":\"bench_total\",\"detail\":\"42ms tier=FULL\"}"
        assertNull(
            "a sample without fixtureId must never be stamped with a caller's " +
                "device conditions",
            BenchmarkSamplePolicy.fixtureIdOf(legacy)
        )
        assertFalse(BenchmarkSamplePolicy.accepts(legacy, deviceFixture))
        assertFalse(BenchmarkSamplePolicy.accepts(legacy, pendingFixture))
    }

    @Test
    fun sampleIsAttributedOnlyToItsMatchingFixture() {
        val sample = labeledSample(deviceFixture)
        assertEquals(deviceFixture.id(), BenchmarkSamplePolicy.fixtureIdOf(sample))
        assertTrue(BenchmarkSamplePolicy.accepts(sample, deviceFixture))
        assertFalse(
            "a sample from X200 Pro must not be reported as a DEVICE_PENDING fixture",
            BenchmarkSamplePolicy.accepts(sample, pendingFixture)
        )
    }

    @Test
    fun differentResolutionIsADifferentFixture() {
        val other = deviceFixture.copy(width = 2048, height = 1536)
        assertFalse(BenchmarkSamplePolicy.accepts(labeledSample(deviceFixture), other))
    }

    @Test
    fun durationParsingIsStrict() {
        assertEquals(42L, BenchmarkSamplePolicy.durationMsOf("42ms tier=FULL"))
        assertEquals(123L, BenchmarkSamplePolicy.durationMsOf("123ms"))
        assertNull(BenchmarkSamplePolicy.durationMsOf("ms tier=FULL"))
        assertNull(BenchmarkSamplePolicy.durationMsOf("abcms"))
        assertNull(BenchmarkSamplePolicy.durationMsOf("tier=FULL"))
    }

    @Test
    fun devicePendingFixtureIsStillLabeledHonestly() {
        val sample = labeledSample(pendingFixture)
        assertTrue(BenchmarkSamplePolicy.accepts(sample, pendingFixture))
        assertTrue(pendingFixture.isDevicePending())
    }

    @Test
    fun perfLogReportUsesTheAttributionPolicy() {
        // benchmarkReport cannot be called in a JVM unit test (PerfLog imports
        // android.util.Log and is opt-in), so assert the wiring textually —
        // the pure policy must actually gate the report, not sit unused.
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/perf/PerfLog.kt",
            "../app/src/main/java/com/spektrashoot/app/perf/PerfLog.kt"
        )
        val src = candidates.firstOrNull { java.io.File(it).isFile }?.let { java.io.File(it).readText() }
            ?: throw AssertionError("PerfLog.kt not found")
        assertTrue(
            "benchmarkReport must reject samples not carrying the fixture id " +
                "(otherwise emulator samples get stamped as real-device results)",
            src.contains("BenchmarkSamplePolicy.accepts")
        )
    }
}
