package com.spektrashoot.app.render

import com.spektrashoot.app.perf.DeviceMemoryProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P01: R6 perf measurement contract (checks/perf-contract.json, schema
 * spektrashot.r6-benchmark/v1).
 *
 * 這裡只驗證「量測方法」本身：12 個 stage 名稱與 contract 一致、stage sample
 * 帶 immutable operation context（只含 digest/opaque id，不含私密檔名）、
 * MEASURED/CANCELLED/FAILED/MISSING 分開統計、缺樣本/負值/空集合都明確
 * 標成 invalid，絕不補 0 或捏造 p50/p95。
 */
class R6PerfTraceContractTest {

    private fun ctx(
        operationId: String = "preview-7",
        engine: String = "SPECTRAL_PREVIEW",
        tier: String = "SPECTRAL_PREVIEW",
        thermal: Int? = 2
    ) = RenderBenchmarkFixture.OperationContext(
        operationId = operationId,
        sourceDigest = "a1b2c3d4e5f6",
        recipeDigest = "0f1e2d3c4b5a",
        profileDigest = "998877665544",
        actualEngine = engine,
        tier = tier,
        resolution = "4032x3024",
        thermalStatus = thermal,
        cacheEvent = "source_cache_hit",
        coldWarm = "cold"
    )

    private fun source(relative: String): String {
        val candidates = listOf(relative, "../$relative", "../../$relative")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$relative not found from ${File(".").absolutePath}")
    }

    @Test
    fun contractConstantsMatchPerfContract() {
        assertEquals("spektrashot.r6-benchmark/v1", RenderBenchmarkFixture.SCHEMA)
        assertEquals(24, RenderBenchmarkFixture.TARGET_PREVIEW_FPS)
        assertEquals(150, RenderBenchmarkFixture.TARGET_FIRST_PREVIEW_MS)
        assertEquals(0.2, RenderBenchmarkFixture.TARGET_EXPORT_P95_RELATIVE_IMPROVEMENT, 1e-9)
        assertEquals(listOf("X200 Pro", "MIAD01"), RenderBenchmarkFixture.NOT_MEASURED_DEVICES)
        assertEquals(5, RenderBenchmarkFixture.CONTRACT_WARMUP)
        assertEquals(20, RenderBenchmarkFixture.CONTRACT_ITERATIONS)
        assertEquals(
            listOf(
                "sourceSha", "sourceDigest", "actualCameraID", "pixelMode", "width", "height",
                "profileDigest", "recipeDigest", "tier", "format", "actualEngine", "coldWarm", "thermal"
            ),
            RenderBenchmarkFixture.BASELINE_FIELDS
        )
        assertEquals(
            listOf(
                "queue_wait", "capture_to_durable", "preview_first_frame", "decode",
                "spectral_setup", "negative_or_reprint", "readback", "postprint_tone",
                "composition", "encode", "media_publish", "total"
            ),
            RenderBenchmarkFixture.MEASURE_STAGES
        )
        assertEquals(
            listOf("p50", "p95", "sampleCount", "peakPSS", "RSS", "VMHWM", "thermal", "fallbackReason"),
            RenderBenchmarkFixture.METRICS
        )
    }

    @Test
    fun baselineFixtureUsesContractRunShape() {
        val f = RenderBenchmarkFixture.baselineFixture(
            deviceLabel = "DEVICE_PENDING",
            width = 4032,
            height = 3024,
            profileId = "kodak_portra_400",
            tier = "SPECTRAL_FULL"
        )
        assertEquals(20, f.iterations)
        assertEquals(5, f.warmupRuns)
        assertEquals("4032x3024", f.resolutionLabel())
        assertTrue(f.isDevicePending())
        assertTrue(f.id().contains("|20|5"))
    }

    @Test
    fun stageDetailCarriesImmutableOperationContext() {
        val detail = RenderBenchmarkFixture.stageDetail(42L, ctx())
        assertTrue(detail.startsWith("42ms "))
        assertTrue(detail.contains("state=MEASURED"))
        val tokens = RenderBenchmarkFixture.parseTokens(detail)
        assertEquals("preview-7", tokens["op"])
        assertEquals("a1b2c3d4e5f6", tokens["src"])
        assertEquals("0f1e2d3c4b5a", tokens["recipe"])
        assertEquals("998877665544", tokens["profile"])
        assertEquals("SPECTRAL_PREVIEW", tokens["engine"])
        assertEquals("SPECTRAL_PREVIEW", tokens["tier"])
        assertEquals("4032x3024", tokens["res"])
        assertEquals("2", tokens["thermal"])
        assertEquals("source_cache_hit", tokens["cache"])
        assertEquals("cold", tokens["coldWarm"])
        val sample = RenderBenchmarkFixture.parseStageSample("decode", detail)
        assertEquals(RenderBenchmarkFixture.SampleState.MEASURED, sample.state)
        assertEquals(42L, sample.durationMs)
        assertEquals("preview-7", sample.operationId)
        assertEquals("bench_stage_decode", RenderBenchmarkFixture.stageEventName("decode"))
    }

    @Test
    fun stageDetailOmitsEngineTierTokensForTotalLine() {
        val detail = RenderBenchmarkFixture.stageDetail(99L, ctx(), note = null)
        val without = ctx().tokens(includeEngineTier = false)
        assertFalse(without.contains("engine="))
        assertFalse(without.contains("tier="))
        assertTrue(without.contains("op=preview-7"))
        assertTrue(without.contains("res=4032x3024"))
        // total line carries tier/engine from the legacy bench_total prefix; the
        // stage-only context omits them to avoid duplicate tokens.
        assertTrue(detail.contains("engine=SPECTRAL_PREVIEW"))
    }

    @Test
    fun nonMeasuredStatesAreDistinctAndNoteIsSanitized() {
        val cancelled = RenderBenchmarkFixture.stageDetail(
            0L, ctx("preview-8"), RenderBenchmarkFixture.SampleState.CANCELLED, "superseded"
        )
        val failed = RenderBenchmarkFixture.stageDetail(
            12L, ctx("preview-9"), RenderBenchmarkFixture.SampleState.FAILED, "decode_failed"
        )
        val missing = "op=preview-10 state=MISSING"
        assertEquals(
            RenderBenchmarkFixture.SampleState.CANCELLED,
            RenderBenchmarkFixture.parseStageSample("total", cancelled).state
        )
        assertEquals(
            RenderBenchmarkFixture.SampleState.FAILED,
            RenderBenchmarkFixture.parseStageSample("decode", failed).state
        )
        assertEquals(
            RenderBenchmarkFixture.SampleState.MISSING,
            RenderBenchmarkFixture.parseStageSample("decode", missing).state
        )
        assertNull(RenderBenchmarkFixture.parseStageSample("decode", missing).durationMs)
        // A note with spaces/slashes must never leak a path into the trace line.
        val sanitized = RenderBenchmarkFixture.stageDetail(
            3L, ctx(), RenderBenchmarkFixture.SampleState.FAILED, "bad /private/DCIM/IMG_0001.dng"
        )
        assertFalse(sanitized.contains("/"))
        assertTrue(sanitized.contains("note=bad__private_DCIM_IMG_0001.dng"))
    }

    @Test
    fun stageDetailNeverCarriesPathSeparatorsOrPrivateFilenames() {
        val detail = RenderBenchmarkFixture.stageDetail(10L, ctx())
        assertFalse(detail.contains("/"))
        assertFalse(detail.contains("\\"))
        assertFalse(detail.contains(".dng"))
        assertFalse(detail.contains(".jpg"))
    }

    @Test
    fun thermalUnknownIsMinusOneNeverInvented() {
        val tokens = RenderBenchmarkFixture.parseTokens(ctx(thermal = null).tokens())
        assertEquals("-1", tokens["thermal"])
    }

    @Test
    fun fromStageSamplesComputesStatsFromMeasuredOnly() {
        val samples = listOf(
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 10L),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 20L),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 30L),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 40L),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 100L),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.CANCELLED, null),
            RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.FAILED, 50L)
        )
        val r = RenderBenchmarkFixture.fromStageSamples("decode", samples)
        assertEquals(RenderBenchmarkFixture.SampleState.MEASURED, r.state)
        assertEquals(5, r.sampleCount)
        assertEquals(1, r.cancelledCount)
        assertEquals(1, r.failedCount)
        assertEquals(30L, r.p50Ms)
        assertEquals(100L, r.p95Ms)
        assertEquals(40L, r.meanMs)
        assertTrue(r.valid)
        assertTrue(r.violations.isEmpty())
        // FAILED duration must not enter the percentiles.
        assertFalse(r.samplesMs.contains(50L))
    }

    @Test
    fun allCancelledOrFailedStagesAreInvalidNotZeroMs() {
        val cancelled = RenderBenchmarkFixture.fromStageSamples(
            "preview_first_frame",
            listOf(
                RenderBenchmarkFixture.StageSample("preview_first_frame", "op", RenderBenchmarkFixture.SampleState.CANCELLED, null)
            )
        )
        assertFalse(cancelled.valid)
        assertTrue(cancelled.violations.contains("MISSING_SAMPLES"))
        assertEquals(RenderBenchmarkFixture.SampleState.CANCELLED, cancelled.state)
        assertEquals(0, cancelled.sampleCount)

        val failed = RenderBenchmarkFixture.fromStageSamples(
            "spectral_setup",
            listOf(
                RenderBenchmarkFixture.StageSample("spectral_setup", "op", RenderBenchmarkFixture.SampleState.FAILED, 9L)
            )
        )
        assertFalse(failed.valid)
        assertTrue(failed.violations.contains("MISSING_SAMPLES"))
        assertEquals(RenderBenchmarkFixture.SampleState.FAILED, failed.state)
    }

    @Test
    fun emptyOrMissingStageIsExplicitlyMissing() {
        val r = RenderBenchmarkFixture.fromStageSamples("media_publish", emptyList())
        assertFalse(r.valid)
        assertEquals(RenderBenchmarkFixture.SampleState.MISSING, r.state)
        assertEquals(0, r.sampleCount)
        assertTrue(r.violations.contains("MISSING_SAMPLES"))
    }

    @Test
    fun negativeDurationIsRejected() {
        val r = RenderBenchmarkFixture.fromStageSamples(
            "encode",
            listOf(
                RenderBenchmarkFixture.StageSample("encode", "op", RenderBenchmarkFixture.SampleState.MEASURED, -5L),
                RenderBenchmarkFixture.StageSample("encode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 20L)
            )
        )
        assertFalse(r.valid)
        assertTrue(r.violations.any { it.contains("NEGATIVE_DURATION") })
    }

    @Test
    fun stageResultJsonCarriesCountsAndSamples() {
        val r = RenderBenchmarkFixture.fromStageSamples(
            "decode",
            listOf(
                RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.MEASURED, 15L),
                RenderBenchmarkFixture.StageSample("decode", "op", RenderBenchmarkFixture.SampleState.CANCELLED, null)
            )
        )
        val o = r.toJson()
        assertEquals("decode", o.getString("stage"))
        assertEquals("MEASURED", o.getString("state"))
        assertEquals(1, o.getInt("sampleCount"))
        assertEquals(1, o.getInt("cancelledCount"))
        assertEquals(0, o.getInt("failedCount"))
        assertEquals(0, o.getInt("missingCount"))
        assertEquals(15L, o.getLong("p50Ms"))
        assertEquals(15L, o.getLong("p95Ms"))
        assertEquals(1, o.getJSONArray("samplesMs").length())
        assertTrue(o.getBoolean("valid"))
    }

    @Test
    fun reportJsonCarriesSchemaMetricsAndAllContractStages() {
        val f = RenderBenchmarkFixture.baselineFixture(
            deviceLabel = "DEVICE_PENDING", width = 4032, height = 3024,
            profileId = "kodak_portra_400", tier = "SPECTRAL_FULL"
        )
        val stages = RenderBenchmarkFixture.MEASURE_STAGES.map { stage ->
            if (stage == "total" || stage == "decode") {
                RenderBenchmarkFixture.fromStageSamples(
                    stage,
                    listOf(
                        RenderBenchmarkFixture.StageSample(stage, "op", RenderBenchmarkFixture.SampleState.MEASURED, 20L)
                    )
                )
            } else {
                RenderBenchmarkFixture.fromStageSamples(stage, emptyList())
            }
        }
        val memory = RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = 100L,
            nativeHeapAllocatedBytes = 200L,
            rssBytes = 300L,
            vmHwmBytes = 400L,
            totalPssBytes = 500L,
            thermalStatus = 1
        )
        val r = RenderBenchmarkFixture.fromSamples(
            f, listOf(20L), peakMemBytes = 100L, memory = memory,
            actualEngine = "SPECTRAL_FULL", actualRoute = "FULL_FILM_RENDER",
            stageResults = stages
        )
        val o = r.toJson()
        assertEquals("spektrashot.r6-benchmark/v1", o.getString("schema"))
        assertEquals(2, o.getJSONArray("notMeasured").length())
        val metrics = o.getJSONObject("metrics")
        listOf("p50", "p95", "sampleCount", "peakPSS", "RSS", "VMHWM", "thermal", "fallbackReason")
            .forEach { assertTrue("metrics must carry $it", metrics.has(it)) }
        assertEquals(500L, metrics.getLong("peakPSS"))
        assertEquals(300L, metrics.getLong("RSS"))
        assertEquals(400L, metrics.getLong("VMHWM"))
        assertEquals(1, metrics.getInt("thermal"))
        assertEquals("NONE", metrics.getString("fallbackReason"))
        val stagesJson = o.getJSONArray("stages")
        assertEquals(12, stagesJson.length())
        // Contract stages not separable at the Kotlin boundary stay explicitly
        // missing (valid=false) instead of a fabricated 0ms.
        val mediaPublish = stagesJson.getJSONObject(10)
        assertEquals("media_publish", mediaPublish.getString("stage"))
        assertFalse(mediaPublish.getBoolean("valid"))
        assertTrue(mediaPublish.getJSONArray("violations").toString().contains("MISSING_SAMPLES"))
    }

    @Test
    fun deviceMemoryProbePeakKeepsMetricsSeparateAndGpuUnavailable() {
        val a = RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = 10L, nativeHeapAllocatedBytes = 5L,
            rssBytes = 100L, vmHwmBytes = 50L, totalPssBytes = 70L, thermalStatus = 1
        )
        val b = RenderBenchmarkFixture.MemoryProfile(
            javaHeapUsedBytes = 30L, nativeHeapAllocatedBytes = 7L,
            rssBytes = 40L, vmHwmBytes = 90L, totalPssBytes = 20L, thermalStatus = 3
        )
        val p = DeviceMemoryProbe.peak(listOf(a, b))
        assertEquals(30L, p.javaHeapUsedBytes)
        assertEquals(7L, p.nativeHeapAllocatedBytes)
        assertEquals(100L, p.rssBytes)
        assertEquals(90L, p.vmHwmBytes)
        assertEquals(70L, p.totalPssBytes)
        assertEquals(3, p.thermalStatus)
        assertEquals("UNAVAILABLE_PUBLIC_API", p.gpuMemory)
        val noThermal = DeviceMemoryProbe.peak(listOf(a.copy(thermalStatus = null)))
        assertNull(noThermal.thermalStatus)
        assertNotNull(DeviceMemoryProbe.peak(emptyList()))
    }

    @Test
    fun perfLogMarkStageAndReportWiring() {
        val src = source("app/src/main/java/com/spektrashoot/app/perf/PerfLog.kt")
        assertTrue(src.contains("fun markStage("))
        assertTrue(src.contains("RenderBenchmarkFixture.stageEventName(stage)"))
        assertTrue(src.contains("RenderBenchmarkFixture.stageDetail("))
        assertTrue(src.contains("MEASURE_STAGES"))
        assertTrue(src.contains("fromStageSamples"))
        assertTrue(src.contains("DeviceMemoryProbe.peak("))
    }

    @Test
    fun renderCoordinatorEmitsScopedStageTracesAndFabricatesNoUnsupportedStage() {
        val src = source("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        // Emits scoped stage traces tied to one immutable operation context.
        assertTrue(src.contains("traceContext("))
        assertTrue(src.contains("sha256Short("))
        assertTrue(src.contains("PerfLog.markStage(\"queue_wait\""))
        assertTrue(src.contains("stageTimed(\"decode\""))
        assertTrue(src.contains("stageMeasured(\"spectral_setup\""))
        assertTrue(src.contains("stageTimed(\"negative_or_reprint\""))
        assertTrue(src.contains("stageTimed(\"encode\""))
        assertTrue(src.contains("RenderBenchmarkFixture.SampleState.CANCELLED"))
        assertTrue(src.contains("RenderBenchmarkFixture.SampleState.FAILED"))
        assertTrue(src.contains("ctx.tokens(includeEngineTier = false)"))
        // Digests only: the trace context hashes the source key instead of
        // emitting a private filename/path in the stage detail.
        assertTrue(src.contains("sourceDigest = sha256Short(sourceKey)"))
        assertFalse(src.contains("traceContext(operationId, sourceFile.name"))
        // Stages that cannot be separated at the Kotlin boundary must stay
        // MISSING — never fabricated as measured here.
        listOf(
            "capture_to_durable", "preview_first_frame", "readback",
            "postprint_tone", "composition", "media_publish"
        ).forEach { stage ->
            assertFalse("must not fabricate stage $stage", src.contains("markStage(\"$stage\""))
            assertFalse("must not fabricate stage $stage", src.contains("stageTimed(\"$stage\""))
            assertFalse("must not fabricate stage $stage", src.contains("stageMeasured(\"$stage\""))
        }
        // Existing structural invariants preserved.
        assertTrue(src.contains("route=\${route.name}"))
        assertTrue(src.contains("fallback=\$fb"))
    }
}
