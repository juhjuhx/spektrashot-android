package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.DeviceCapabilityProfile
import com.spektrashoot.app.diagnostics.RenderBackendPolicy
import com.spektrashoot.app.render.RenderBenchmarkFixture
import org.junit.Assert.*
import org.junit.Test
import java.io.File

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
        // P01: phases() now mirrors the 12-stage R6 perf contract (checks/perf-contract.json).
        assertEquals(
            listOf(
                "queue_wait", "capture_to_durable", "preview_first_frame", "decode",
                "spectral_setup", "negative_or_reprint", "readback", "postprint_tone",
                "composition", "encode", "media_publish", "total"
            ),
            phases
        )
        assertEquals(RenderBenchmarkFixture.MEASURE_STAGES, phases)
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

    // --- D1-PERFORMANCE: honest memory semantics, fallback attribution, structural invariants ---

    private fun source(relative: String): String {
        val candidates = listOf(relative, "../$relative")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$relative not found from ${File(".").absolutePath}")
    }

    private fun capProfile(vulkan: Boolean = true, workgroupInvocations: Int = 128) =
        DeviceCapabilityProfile(
            apiLevel = 36, abi = "arm64-v8a", is64Bit = true, totalMemMb = 8192,
            isLowRamDevice = false, vulkanAvailable = vulkan, vulkanDeviceName = "GPU",
            vulkanApiVersion = "1.3.0", maxStorageBufferRange = 1L shl 30,
            maxComputeWorkGroupInvocations = workgroupInvocations,
            deviceLocalHeapBytes = 1L shl 31, cameraHasRaw = true,
            cameraMaxJpegPixels = 48_000_000L
        )

    @Test
    fun memoryProfileSeparatesJavaHeapFromRssAndNeverInventsGpuMemory() {
        val memory = RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = 10_000L,
            javaHeapMaxBytes = 20_000L,
            nativeHeapAllocatedBytes = 30_000L,
            nativeHeapSizeBytes = 40_000L,
            rssBytes = 50_000L,
            vmHwmBytes = 60_000L,
            totalPssBytes = 70_000L,
            nativePssBytes = 80_000L,
            dalvikPssBytes = 90_000L,
            thermalStatus = 3
        )
        val r = RenderBenchmarkFixture.fromSamples(
            fixture(), listOf(10L, 20L), 111L,
            memory = memory,
            actualEngine = "FAST",
            actualRoute = "FAST",
            fallbackReason = "SPECTRAL_UNAVAILABLE:VULKAN_UNAVAILABLE"
        )
        val o = r.toJson()
        assertEquals("JAVA_HEAP_USED_RUNTIME", o.getString("peakMemBytesSemantics"))
        val m = o.getJSONObject("memory")
        assertEquals(50_000L, m.getLong("rssBytes"))
        assertEquals(60_000L, m.getLong("vmHwmBytes"))
        assertEquals(70_000L, m.getLong("totalPssBytes"))
        assertEquals(30_000L, m.getLong("nativeHeapAllocatedBytes"))
        assertEquals(3, m.getInt("thermalStatus"))
        assertEquals("UNAVAILABLE_PUBLIC_API", m.getString("gpuMemory"))
        assertEquals("FAST", o.getString("actualEngine"))
        assertEquals("SPECTRAL_UNAVAILABLE:VULKAN_UNAVAILABLE", o.getString("fallbackReason"))
        assertTrue(r.memory.isMeasured())
        assertFalse(RenderBenchmarkFixture.MemoryProfile.EMPTY.isMeasured())
    }

    @Test
    fun memoryProfileReportsThermalUnknownAsMinusOneInsteadOfGuessing() {
        val r = RenderBenchmarkFixture.fromSamples(fixture(), listOf(5L), 0L)
        assertEquals(-1, r.toJson().getJSONObject("memory").getInt("thermalStatus"))
        assertEquals("NONE", r.toJson().getString("fallbackReason"))
        assertEquals("UNKNOWN", r.toJson().getString("actualEngine"))
    }

    @Test
    fun procStatusParserReadsVmRssAndVmHwmInBytes() {
        val status = "Name:\tapp\nState:\tR\nVmHWM:\t  512345 kB\nVmRSS:\t  123456 kB\nThreads: 42\n"
        val (rss, hwm) = RenderBenchmarkFixture.parseProcStatusBytes(status)
        assertEquals(123456L * 1024L, rss)
        assertEquals(512345L * 1024L, hwm)
        assertEquals(0L to 0L, RenderBenchmarkFixture.parseProcStatusBytes("garbage"))
    }

    @Test
    fun spectralUnavailableReasonKeepsLegacyCanUseSpectralSemantics() {
        val noVulkan = RenderBackendPolicy(capProfile(vulkan = false))
        assertFalse(noVulkan.canUseSpectral)
        assertEquals("VULKAN_UNAVAILABLE", noVulkan.spectralUnavailableReason)
        assertTrue(noVulkan.describe().contains("spectralFallback=VULKAN_UNAVAILABLE"))

        val tinyWorkgroup = RenderBackendPolicy(capProfile(workgroupInvocations = 32))
        assertFalse(tinyWorkgroup.canUseSpectral)
        assertEquals("WORKGROUP_INVOCATIONS_LT_64(32)", tinyWorkgroup.spectralUnavailableReason)

        // Legacy semantics: 0 means the probe did not report a limit and was allowed.
        val unknownLimit = RenderBackendPolicy(capProfile(workgroupInvocations = 0))
        assertTrue(unknownLimit.canUseSpectral)
        assertNull(unknownLimit.spectralUnavailableReason)
        assertTrue(unknownLimit.describe().contains("spectralFallback=none"))

        val ok = RenderBackendPolicy(capProfile(workgroupInvocations = 64))
        assertTrue(ok.canUseSpectral)
    }

    @Test
    fun d1StructuralContractKeepsSingleExecutorPersistentSessionDurableCommitAndBatchInvariants() {
        val rc = source("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertEquals(
            "preview and export must share the single serialized render executor",
            1,
            Regex("Executors\\.newSingleThreadExecutor\\(\\)").findAll(rc).count()
        )
        assertFalse(rc.contains("newFixedThreadPool"))
        assertFalse(rc.contains("newCachedThreadPool"))
        assertTrue(rc.contains("private var persistentSession: SpectralSession?"))
        assertTrue(rc.contains("PRINT_REPRINT"))
        assertTrue(rc.contains("lastFallbackReason = fallbackReason"))
        assertTrue(rc.contains("fallback=\$fb"))
        assertTrue(rc.contains("route=\${route.name}"))

        val batch = source("app/src/main/java/com/spektrashoot/app/library/BatchDevelopmentCoordinator.kt")
        assertTrue("repeat clicks must not cancel in-flight roll development", batch.contains("ExistingWorkPolicy.KEEP"))
        assertTrue("cancelled batch must be retryable without reshoot", batch.contains("return ListenableWorker.Result.retry()"))
        assertTrue("batch must release its dedicated coordinator", batch.contains("renderCoordinator.shutdown()"))

        val useCase = source("app/src/main/java/com/spektrashoot/app/library/FilmRollUseCase.kt")
        val captureBody = useCase.substringAfter("suspend fun captureWithoutDevelopment(")
        val persistIdx = captureBody.indexOf("persistAsset(originalFile, \"orig\"")
        val roomIdx = captureBody.indexOf("repository.addPhotoToRoll(")
        assertTrue("capture must persist the original before the Room frame commit", persistIdx >= 0 && persistIdx < roomIdx)

        val vm = source("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertEquals(
            "the ViewModel must keep exactly one RenderCoordinator instance",
            1,
            Regex("val renderCoordinator = RenderCoordinator\\(application\\)").findAll(vm).count()
        )
        assertTrue(vm.contains("PerfLog.mark(\"shutter_admit\""))
        assertTrue(vm.contains("\"shutter_durable\""))
        assertTrue(vm.contains("\"export_render_done\""))
    }
}
