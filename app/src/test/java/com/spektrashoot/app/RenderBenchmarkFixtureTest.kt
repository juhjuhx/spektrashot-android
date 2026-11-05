package com.spektrashoot.app

import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.2-B：固定 benchmark fixture + 誠實統計。
 * 這裡只驗證「量測方法」本身可信，不捏造任何裝置速度提升比例。
 */
class RenderBenchmarkFixtureTest {

    private fun fixture() = RenderBenchmarkFixture.Fixture(
        deviceLabel = "TEST_DEVICE",
        width = 4032,
        height = 3024,
        profileId = "kodak_portra_400",
        tier = "SPECTRAL_FULL",
        iterations = 5,
        warmupRuns = 1
    )

    @Test
    fun fixtureIsReproducibleAndHasStableId() {
        val a = fixture()
        val b = fixture()
        assertEquals(a.id(), b.id())
        assertEquals("4032x3024", a.resolutionLabel())
        assertEquals(12.192768, a.megapixels(), 1e-5)
    }

    @Test
    fun differentResolutionProducesDifferentFixtureId() {
        assertNotEquals(fixture().id(), fixture().copy(width = 2048).id())
    }

    @Test
    fun p50AndP95AreComputedFromRealSamplesNotFabricated() {
        val samples = listOf(10L, 20L, 30L, 40L, 100L)
        val r = RenderBenchmarkFixture.fromSamples(fixture(), samples, peakMemBytes = 1024L)
        // sorted = [10,20,30,40,100]; index for ceil(0.5*5)=3 -> 30, ceil(0.95*5)=5 -> 100
        assertEquals(30L, r.p50Ms)
        assertEquals(100L, r.p95Ms)
        assertEquals(10L, r.minMs)
        assertEquals(100L, r.maxMs)
        assertEquals(40L, r.meanMs)
    }

    @Test
    fun p50NeverExceedsP95() {
        val r = RenderBenchmarkFixture.fromSamples(
            fixture(),
            (1L..20L).toList().shuffled(),
            peakMemBytes = 0L
        )
        assertTrue(r.p50Ms <= r.p95Ms)
        assertTrue(r.minMs <= r.p50Ms)
        assertTrue(r.p95Ms <= r.maxMs)
    }

    @Test
    fun singleSampleIsValid() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), listOf(77L), 0L)
        assertEquals(77L, r.p50Ms)
        assertEquals(77L, r.p95Ms)
        assertEquals(1, r.sampleCount)
    }

    @Test
    fun emptySamplesAreRejectedNotSilentlyAveraged() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), emptyList(), 0L)
        assertFalse(r.valid)
        assertTrue(r.violations.any { it.contains("NO_SAMPLES") })
    }

    @Test
    fun negativeDurationIsRejected() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), listOf(10L, -5L, 20L), 0L)
        assertFalse(r.valid)
        assertTrue(r.violations.any { it.contains("NEGATIVE_DURATION") })
    }

    @Test
    fun invalidFixtureIterationsAreRejected() {
        val bad = fixture().copy(iterations = 0)
        val r = RenderBenchmarkFixture.fromSamples(bad, listOf(10L), 0L)
        assertFalse(r.valid)
        assertTrue(r.violations.any { it.contains("INVALID_ITERATIONS") })
    }

    @Test
    fun reportJsonCarriesConditionsAndStatistics() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), listOf(10L, 20L, 30L, 40L, 100L), 2048L)
        val o = r.toJson()
        assertEquals("TEST_DEVICE", o.getString("deviceLabel"))
        assertEquals("4032x3024", o.getString("resolution"))
        assertEquals("kodak_portra_400", o.getString("profileId"))
        assertEquals("SPECTRAL_FULL", o.getString("tier"))
        assertEquals(30L, o.getLong("p50Ms"))
        assertEquals(100L, o.getLong("p95Ms"))
        assertEquals(2048L, o.getLong("peakMemBytes"))
        assertTrue(o.getBoolean("valid"))
        assertEquals(0, o.getJSONArray("violations").length())
    }

    @Test
    fun reportDeclaresDevicePendingWhenNoRealDeviceLabel() {
        // 沒有實機時標 DEVICE_PENDING，不得把模擬/測試數據寫成實機量測。
        val f = fixture().copy(deviceLabel = "DEVICE_PENDING")
        assertTrue(f.isDevicePending())
        val r = RenderBenchmarkFixture.fromSamples(f, listOf(10L), 0L)
        assertTrue(r.toJson().getBoolean("devicePending"))
    }

    @Test
    fun phasesAreFixedAndOrdered() {
        val phases = RenderBenchmarkFixture.phases()
        assertEquals(listOf("decode", "native_compute", "encode", "total"), phases)
    }

    @Test
    fun formattedSummaryContainsConditionsAndStats() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), listOf(10L, 20L, 30L, 40L, 100L), 0L)
        val s = RenderBenchmarkFixture.summary(r)
        assertTrue(s.contains("4032x3024"))
        assertTrue(s.contains("p50=30ms"))
        assertTrue(s.contains("p95=100ms"))
        assertTrue(s.contains("n=5"))
    }
}
