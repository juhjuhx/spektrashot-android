package com.spektrashoot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.FilmRollUseCase
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.perf.DeviceMemoryProbe
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.render.RenderBenchmarkFixture
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * D1-PERFORMANCE（Issue #43）— 真機量測 harness。
 *
 * 產出「原始樣本 + 條件」的 JSON，讓 D1 的 p50/p95、原片→成片、冷暖 render、
 * 記憶體與整卷耐久性有可重跑的證據；沒有裝置時這裡的量測一律標 DEVICE_PENDING，
 * 不捏造數字。CI 只編譯（`:app:compileDebugAndroidTestKotlin`），實機執行用：
 *   ./gradlew :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.spektrashoot.app.D1PerformanceBenchmarkInstrumentedTest
 *
 * 產物在 `Android/data/com.spektrashoot.app(.internalqa)/files/Pictures/d1_perf/`。
 *
 * 量測語意（不可混淆）：
 *  - samplesMs = 呼叫端到拿到結果的 wall-clock（使用者等待時間）
 *  - peakMemBytes = Java heap used（舊欄位語意）；RSS / VmHWM / native / PSS
 *    另存於 memory 區塊（DeviceMemoryProbe）
 *  - cold preview = 每次全新 RenderCoordinator，首張就是樣本（無 session 快取）
 *  - warm preview = 同一 coordinator：1 次暖機後量 5 次，逐次微調 printExposure，
 *    走 PRINT_REPRINT（不重算負片）路徑
 *  - export = 每次全新 RenderCoordinator 的完整 renderExport（原片→JPEG）
 */
@RunWith(AndroidJUnit4::class)
class D1PerformanceBenchmarkInstrumentedTest {

    private lateinit var context: Context
    private var perfLogWasEnabled = false
    private var rollDbName: String? = null
    private var rollDb: FilmRollDatabase? = null
    private val generatedFiles = mutableListOf<File>()
    private val durableRoots = mutableListOf<File>()
    private val durableBefore = mutableMapOf<File, Set<String>>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        perfLogWasEnabled = PerfLog.enabled
        PerfLog.clear()
        PerfLog.setEnabled(true)
        durableRoots.clear()
        durableRoots.add(File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR))
        durableRoots.add(File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR))
        durableRoots.forEach { root -> durableBefore[root] = root.list()?.toSet() ?: emptySet() }
    }

    @After
    fun tearDown() {
        runCatching { rollDb?.close() }
        rollDbName?.let { runCatching { context.deleteDatabase(it) } }
        generatedFiles.forEach { runCatching { it.delete() } }
        durableRoots.forEach { root ->
            // 只刪本測試新增的持久原圖（setUp 快照差集），絕不碰既有資料。
            runCatching {
                if (root.isDirectory) {
                    val before = durableBefore[root] ?: emptySet()
                    root.listFiles()?.forEach { f ->
                        if (f.name !in before) f.delete()
                    }
                }
            }
        }
        PerfLog.setBenchmarkFixture(null)
        PerfLog.setEnabled(perfLogWasEnabled)
        PerfLog.clear()
    }

    // ------------------------------------------------------------------
    // 1. Cold / warm preview p50/p95 + export 原片→JPEG + 誠實記憶體
    // ------------------------------------------------------------------
    @Test
    fun d1RenderBenchmarkColdAndWarmWritesRawSamplesForRealDevice() {
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "d1_perf")
        outDir.mkdirs()
        val exportDir = File(outDir, "exports").apply { mkdirs() }

        val vulkan = SpectralEngine.initialize(context)
        val requestedEngine = if (vulkan) EngineType.SPECTRAL else EngineType.FAST
        val deviceLabel = deviceLabel()
        val fixture = RenderBenchmarkFixture.Fixture(
            deviceLabel = deviceLabel,
            width = 4032,
            height = 3024,
            profileId = "kodak_portra_400",
            tier = requestedEngine.name,
            iterations = 5,
            warmupRuns = 1
        )
        PerfLog.setBenchmarkFixture(fixture)
        val recipe = FilmRecipe(engineType = requestedEngine)
        val source = createJpegFixture(4032, 3024)
        val memoryBefore = DeviceMemoryProbe.snapshot(context)

        // ---- cold preview: 3 fresh coordinators, first render is the sample ----
        val coldSamplesMs = mutableListOf<Long>()
        val coldRoutes = mutableListOf<String>()
        val coldEngines = mutableListOf<String>()
        var coldFallback: String? = null
        repeat(3) { i ->
            val rc = RenderCoordinator(context)
            val sample = try {
                measurePreview(rc, source, recipe, "cold_preview_$i")
            } finally {
                rc.shutdown()
                rc.awaitTermination(10_000)
            }
            coldSamplesMs.add(sample.wallMs)
            coldRoutes.add(rc.stats.lastRoute.name)
            coldEngines.add(rc.stats.lastEngine.name)
            coldFallback = coldFallback ?: rc.stats.lastFallbackReason
        }

        // ---- warm preview: one coordinator, 1 warmup + 5 measured (reprint path) ----
        val warmSamplesMs = mutableListOf<Long>()
        val warmRoutes = mutableListOf<String>()
        val warmEngines = mutableListOf<String>()
        var warmFallback: String? = null
        var warmSessionReuse = 0
        var warmReprints = 0
        val warmRc = RenderCoordinator(context)
        try {
            measurePreview(warmRc, source, recipe.copy(printExposure = 1.0f), "warmup").also {
                runCatching { it.bitmap?.recycle() }
            }
            repeat(5) { i ->
                val warmRecipe = recipe.copy(printExposure = 1.0f + 0.02f * i)
                val sample = measurePreview(warmRc, source, warmRecipe, "warm_preview_$i")
                warmSamplesMs.add(sample.wallMs)
                warmRoutes.add(warmRc.stats.lastRoute.name)
                warmEngines.add(warmRc.stats.lastEngine.name)
                warmFallback = warmFallback ?: warmRc.stats.lastFallbackReason
            }
            warmSessionReuse = warmRc.stats.sessionReuseCount
            warmReprints = warmRc.stats.reprintCount
        } finally {
            warmRc.shutdown()
            warmRc.awaitTermination(10_000)
        }

        // ---- export: 3 fresh coordinators, full export (原片→JPEG total) ----
        val exportSamplesMs = mutableListOf<Long>()
        val exportRoutes = mutableListOf<String>()
        val exportEngines = mutableListOf<String>()
        val exportBytes = mutableListOf<Long>()
        var exportFallback: String? = null
        repeat(3) { i ->
            val outFile = File(exportDir, "d1_export_$i.jpg")
            val rc = RenderCoordinator(context)
            val sample = try {
                measureExport(rc, source, recipe, outFile, "export_$i")
            } finally {
                rc.shutdown()
                rc.awaitTermination(10_000)
            }
            assertTrue("export_$i must produce a non-empty JPEG", sample.success && outFile.length() > 0L)
            exportSamplesMs.add(sample.wallMs)
            exportRoutes.add(rc.stats.lastRoute.name)
            exportEngines.add(rc.stats.lastEngine.name)
            exportBytes.add(outFile.length())
            exportFallback = exportFallback ?: rc.stats.lastFallbackReason
            generatedFiles.add(outFile)
        }

        val memoryAfter = DeviceMemoryProbe.snapshot(context)

        val coldReport = RenderBenchmarkFixture.fromSamples(
            fixture.copy(iterations = coldSamplesMs.size, warmupRuns = 0),
            coldSamplesMs,
            memoryAfter.javaHeapUsedBytes,
            memoryAfter,
            coldEngines.firstOrNull() ?: "UNKNOWN",
            coldRoutes.firstOrNull() ?: "UNKNOWN",
            coldFallback
        )
        val warmReport = RenderBenchmarkFixture.fromSamples(
            fixture.copy(iterations = warmSamplesMs.size, warmupRuns = 1),
            warmSamplesMs,
            memoryAfter.javaHeapUsedBytes,
            memoryAfter,
            warmEngines.lastOrNull() ?: "UNKNOWN",
            warmRoutes.lastOrNull() ?: "UNKNOWN",
            warmFallback
        )
        val exportReport = RenderBenchmarkFixture.fromSamples(
            fixture.copy(iterations = exportSamplesMs.size, warmupRuns = 0),
            exportSamplesMs,
            memoryAfter.javaHeapUsedBytes,
            memoryAfter,
            exportEngines.firstOrNull() ?: "UNKNOWN",
            exportRoutes.firstOrNull() ?: "UNKNOWN",
            exportFallback
        )

        // ---- assertions (誠實性與非空量測) ----
        assertEquals(3, coldSamplesMs.size)
        assertEquals(5, warmSamplesMs.size)
        assertEquals(3, exportSamplesMs.size)
        assertTrue("cold p50 must be > 0", coldReport.p50Ms > 0)
        assertTrue("warm p50 must be > 0", warmReport.p50Ms > 0)
        assertTrue("export p50 must be > 0", exportReport.p50Ms > 0)
        assertTrue(coldReport.valid && warmReport.valid && exportReport.valid)
        assertTrue("memory snapshot must carry real values: $memoryAfter", memoryAfter.isMeasured())
        assertTrue(memoryAfter.rssBytes > 0)
        assertTrue(memoryAfter.vmHwmBytes >= memoryAfter.rssBytes)
        assertTrue(memoryAfter.nativeHeapAllocatedBytes > 0)
        assertEquals("UNAVAILABLE_PUBLIC_API", memoryAfter.gpuMemory)
        if (requestedEngine == EngineType.FAST) {
            assertTrue("FAST request must never claim SPECTRAL: $coldEngines", coldEngines.all { it == "FAST" })
        } else if (coldEngines.firstOrNull() == "SPECTRAL") {
            assertTrue("SPECTRAL warm preview should exercise PRINT_REPRINT (got $warmRoutes)", warmRoutes.any { it == "PRINT_REPRINT" })
            assertTrue("SPECTRAL warm preview should reuse the persistent session (reuse=$warmSessionReuse)", warmSessionReuse >= 1)
            assertTrue("SPECTRAL warm preview reuse should count reprints (reprints=$warmReprints)", warmReprints >= 1)
        }

        val root = JSONObject()
        root.put("run", "D1-PERFORMANCE")
        root.put("productName", BuildConfig.PRODUCT_NAME)
        root.put("versionName", BuildConfig.VERSION_NAME)
        root.put("versionCode", BuildConfig.VERSION_CODE)
        root.put("versionChannel", BuildConfig.VERSION_CHANNEL)
        root.put("gitSha", BuildConfig.GIT_SHA)
        root.put("deviceLabel", deviceLabel)
        root.put("devicePending", fixture.isDevicePending())
        root.put("sdkInt", Build.VERSION.SDK_INT)
        root.put("buildFingerprint", Build.FINGERPRINT)
        root.put("vulkanRequested", vulkan)
        root.put("engineRequested", requestedEngine.name)
        root.put("fixtureId", fixture.id())
        root.put("memorySemantics", RenderBenchmarkFixture.MemoryProfile.PEAK_MEM_BYTES_SEMANTICS)
        root.put("measurementNote", "samplesMs=wall-clock call-to-result; peakMemBytes=Java heap used; see memory for RSS/VmHWM/native/PSS")
        root.put("memoryBefore", memoryBefore.toJson())
        root.put("memoryAfter", memoryAfter.toJson())
        root.put("coldPreview", coldReport.toJson())
        root.put("warmPreview", warmReport.toJson())
        root.put("export", exportReport.toJson())
        root.put("coldRoutes", coldRoutes.joinToString(","))
        root.put("warmRoutes", warmRoutes.joinToString(","))
        root.put("exportRoutes", exportRoutes.joinToString(","))
        root.put("warmSessionReuseCount", warmSessionReuse)
        root.put("warmReprintCount", warmReprints)
        root.put("exportOutputBytes", exportBytes.joinToString(","))
        root.put("perfLogBenchmarkReport", PerfLog.benchmarkReport(fixture) ?: JSONObject.NULL)
        root.put("perfLogReportNote", "aggregate of all bench_total marks in this process; cold+warm+export mixed — use coldPreview/warmPreview/export above for percentiles")

        val jsonFile = File(outDir, "d1_render_benchmark_${System.currentTimeMillis()}.json")
        jsonFile.writeText(root.toString(2))
        assertTrue("benchmark JSON must be written", jsonFile.isFile && jsonFile.length() > 0L)
    }

    // ------------------------------------------------------------------
    // 2. 10-shot roll: per-shot durable commit without development, reopen, overflow reject
    // ------------------------------------------------------------------
    @Test
    fun d1TenShotRollCommitsEachShotDurablyWithoutDevelopmentAndReopens() {
        val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "d1_perf")
        outDir.mkdirs()
        val dbName = "d1_perf_roll_${System.currentTimeMillis()}.db"
        rollDbName = dbName
        var db = Room.databaseBuilder(context, FilmRollDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        rollDb = db
        var repo = FilmRollRepository(db, context)
        val useCase = FilmRollUseCase(context, repo)
        val rollId = "d1_perf_roll_${System.currentTimeMillis()}"
        val recipe = FilmRecipe(engineType = EngineType.FAST)
        val source = createJpegFixture(4032, 3024)
        val samplesMs = mutableListOf<Long>()

        runBlocking {
            repo.createRoll(
                rollId = rollId,
                rollName = "D1 10-shot roll",
                filmStock = recipe.filmProfileId,
                iso = recipe.iso,
                filmFormat = recipe.filmFormat,
                recipeId = null,
                capacity = 10
            )
            for (i in 0 until 10) {
                val incoming = copyIncoming(source, i)
                val t0 = System.nanoTime()
                val outcome = useCase.captureWithoutDevelopment(
                    originalFile = incoming,
                    recipe = recipe,
                    cameraId = "0",
                    lensId = "0",
                    rollId = rollId,
                    photoId = "d1_perf_capture_$rollId-$i",
                    frozenRecipeJson = recipe.toJsonString()
                )
                val elapsed = (System.nanoTime() - t0) / 1_000_000
                samplesMs.add(elapsed)
                assertTrue("capture $i must succeed: ${outcome.failureReason}", outcome.isSuccess)
                assertEquals(i + 1, outcome.frameNumber)

                // per-shot: original durable + Room committed BEFORE any development.
                val photosNow = repo.getPhotosByRoll(rollId)
                assertEquals(i + 1, photosNow.size)
                val rollNow = repo.getRoll(rollId)!!
                assertEquals(10 - (i + 1), rollNow.remainingCount)
                val photo = photosNow.first { it.photoId == "d1_perf_capture_$rollId-$i" }
                assertEquals("raw_only", photo.renderStatus)
                assertNull("shot must not wait for development", photo.processedAssetUri)
                val orig = File(requireNotNull(photo.originalAssetUri))
                assertTrue("durable original must exist: $orig", orig.isFile && orig.length() > 0L)
                assertFalse("durable original must not live in cacheDir", orig.absolutePath.startsWith(context.cacheDir.absolutePath))
                incoming.delete()
            }

            val fullRoll = repo.getRoll(rollId)!!
            assertEquals(FilmRollStatus.FULL, fullRoll.status)
            assertEquals(0, fullRoll.remainingCount)

            // ---- reopen the room DB from disk: every committed shot must survive ----
            rollDb?.close()
            db = Room.databaseBuilder(context, FilmRollDatabase::class.java, dbName)
                .allowMainThreadQueries()
                .build()
            rollDb = db
            repo = FilmRollRepository(db, context)
            val reopened = repo.getPhotosByRoll(rollId)
            assertEquals(10, reopened.size)
            assertEquals((1..10).toList(), reopened.map { it.frameNumber }.sorted())
            assertTrue("reopened photos must still be undeveloped", reopened.all { it.renderStatus == "raw_only" })
            assertTrue("reopened originals must still exist on disk", reopened.all { p ->
                val f = p.originalAssetUri?.let { File(it) }
                f != null && f.isFile && f.length() > 0L
            })

            // ---- overflow: 11th shot is rejected and consumes no slot ----
            val overflowIncoming = copyIncoming(source, 99)
            val overflow = useCase.captureWithoutDevelopment(
                originalFile = overflowIncoming,
                recipe = recipe,
                cameraId = "0",
                lensId = "0",
                rollId = rollId,
                photoId = "d1_perf_capture_$rollId-overflow",
                frozenRecipeJson = recipe.toJsonString()
            )
            assertFalse("full roll must reject the 11th shot", overflow.isSuccess)
            assertEquals("ROLL_FULL_OR_NOT_EXPOSABLE", overflow.failureReason)
            assertEquals(10, repo.getPhotosByRoll(rollId).size)
            assertEquals(0, repo.getRoll(rollId)!!.remainingCount)
            overflowIncoming.delete()

            val memory = DeviceMemoryProbe.snapshot(context)
            val rollFixture = RenderBenchmarkFixture.Fixture(
                deviceLabel = deviceLabel(),
                width = 4032,
                height = 3024,
                profileId = "room_durable_commit",
                tier = "DURABLE_COMMIT",
                iterations = samplesMs.size,
                warmupRuns = 0
            )
            val rollReport = RenderBenchmarkFixture.fromSamples(
                rollFixture, samplesMs, memory.javaHeapUsedBytes, memory, "NONE", "ROOM_DURABLE_COMMIT"
            )
            assertTrue("roll durable report must be valid", rollReport.valid)
            assertEquals(10, rollReport.sampleCount)

            val root = JSONObject()
            root.put("run", "D1-TEN-SHOT-ROLL")
            root.put("productName", BuildConfig.PRODUCT_NAME)
            root.put("versionCode", BuildConfig.VERSION_CODE)
            root.put("gitSha", BuildConfig.GIT_SHA)
            root.put("deviceLabel", deviceLabel())
            root.put("devicePending", rollFixture.isDevicePending())
            root.put("sdkInt", Build.VERSION.SDK_INT)
            root.put("fixtureId", rollFixture.id())
            root.put("measurementNote", "samplesMs=shutter->(durable original + Room frame commit), no development in loop")
            root.put("report", rollReport.toJson())
            root.put("memory", memory.toJson())
            root.put("reopenedPhotoCount", reopened.size)
            root.put("durableOriginalBytesTotal", reopened.sumOf { p -> p.originalAssetUri?.let { File(it).length() } ?: 0L })
            root.put("allFrameNumbers", reopened.map { it.frameNumber }.sorted().joinToString(","))
            root.put("allPendingRawOnly", reopened.all { it.renderStatus == "raw_only" })
            root.put("overflowRejected", !overflow.isSuccess)
            root.put("overflowFailureReason", overflow.failureReason ?: "")
            root.put("rollStatusAfterFull", repo.getRoll(rollId)!!.status)

            val jsonFile = File(outDir, "d1_ten_shot_roll_${System.currentTimeMillis()}.json")
            jsonFile.writeText(root.toString(2))
            assertTrue(jsonFile.isFile && jsonFile.length() > 0L)
            val json = JSONObject(jsonFile.readText())
            assertEquals(10, json.getJSONObject("report").getInt("sampleCount"))
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private data class PreviewSample(val wallMs: Long, val bitmap: Bitmap?)

    private fun measurePreview(
        rc: RenderCoordinator,
        source: File,
        recipe: FilmRecipe,
        label: String
    ): PreviewSample {
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        var error: String? = null
        val t0 = System.nanoTime()
        rc.renderPreviewFromFile(source, "d1-${label}-${System.currentTimeMillis()}", recipe) { bmp, _engine, _elapsed, errMsg, _tier, _route ->
            bitmap = bmp
            error = errMsg
            latch.countDown()
        }
        assertTrue("$label timed out after 120s", latch.await(120, TimeUnit.SECONDS))
        val wallMs = (System.nanoTime() - t0) / 1_000_000
        assertNull("$label returned error: $error", error)
        assertNotNull("$label returned null bitmap", bitmap)
        assertTrue("$label must consume time", wallMs >= 0)
        return PreviewSample(wallMs, bitmap)
    }

    private data class ExportSample(val wallMs: Long, val success: Boolean)

    private fun measureExport(
        rc: RenderCoordinator,
        source: File,
        recipe: FilmRecipe,
        outFile: File,
        label: String
    ): ExportSample {
        val latch = CountDownLatch(1)
        var success = false
        var error: String? = null
        val t0 = System.nanoTime()
        rc.renderExport(source, recipe, outFile) { ok, _engine, _elapsed, errMsg, _tier ->
            success = ok
            error = errMsg
            latch.countDown()
        }
        assertTrue("$label timed out after 180s", latch.await(180, TimeUnit.SECONDS))
        val wallMs = (System.nanoTime() - t0) / 1_000_000
        assertNull("$label returned error: $error", error)
        return ExportSample(wallMs, success)
    }

    private fun createJpegFixture(width: Int, height: Int): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(Color.rgb(32, 48, 64), Color.rgb(180, 140, 96), Color.rgb(220, 210, 190)),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        val f = File(context.cacheDir, "d1_fixture_${width}x${height}.jpg")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        generatedFiles.add(f)
        return f
    }

    private fun copyIncoming(source: File, index: Int): File {
        val f = File(context.cacheDir, "d1_perf_incoming_$index.jpg")
        source.copyTo(f, overwrite = true)
        generatedFiles.add(f)
        return f
    }

    private fun deviceLabel(): String {
        val isEmulator = Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu")
        if (isEmulator) return "DEVICE_PENDING"
        return "${Build.MANUFACTURER.trim()} ${Build.MODEL.trim()}".trim()
    }
}
