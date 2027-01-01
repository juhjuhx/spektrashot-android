package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmStockCatalogue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * R11 B-1/B-2/B-3 focused tests: real pixels, real temp files, and RenderCoordinator wiring.
 */
class R11RenderExportHonestyTest {

    private fun repoText(rel: String): String {
        val roots = listOf(File(rel), File("../$rel"), File("../../$rel"))
        return roots.first { it.isFile }.readText().replace("\r\n", "\n")
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun intsToBytes(pixels: IntArray): ByteArray {
        val out = ByteArray(pixels.size * 4)
        for (i in pixels.indices) {
            val c = pixels[i]
            out[i * 4] = ((c ushr 24) and 0xFF).toByte()
            out[i * 4 + 1] = ((c ushr 16) and 0xFF).toByte()
            out[i * 4 + 2] = ((c ushr 8) and 0xFF).toByte()
            out[i * 4 + 3] = (c and 0xFF).toByte()
        }
        return out
    }

    private fun bytesToInts(bytes: ByteArray): IntArray {
        val out = IntArray(bytes.size / 4)
        for (i in out.indices) {
            val a = bytes[i * 4].toInt() and 0xFF
            val r = bytes[i * 4 + 1].toInt() and 0xFF
            val g = bytes[i * 4 + 2].toInt() and 0xFF
            val b = bytes[i * 4 + 3].toInt() and 0xFF
            out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    @Test
    fun asymmetricColorImageWithNonIdentityPresetChangesRealPixels() {
        val width = 3
        val height = 2
        val original = intArrayOf(
            argb(255, 128, 64, 32),
            argb(255, 200, 10, 90),
            argb(255, 5, 240, 15),
            argb(255, 33, 77, 199),
            argb(255, 250, 250, 250),
            argb(255, 0, 0, 0)
        )
        val matrix = floatArrayOf(
            0.5f, 0.25f, 0f,
            0f, 1.5f, 0f,
            0f, 0f, 0.75f
        )
        val preset = FilmPreset(
            id = "r11_test_stock",
            name = "R11 Test Stock",
            matrix = matrix,
            strength = 1f,
            iso = 100
        )
        assertFalse(FilmMatrixMath.isIdentity(matrix))
        val result = FastFilmProcessor.process(original, width, height, preset, 1.0f)
        assertEquals(FilmApplyStatus.APPLIED, result.status)
        val out = result.pixels
        assertNotNull(out)
        // Exact expected pixel for (128,64,32): R=80, G=96, B=24, alpha preserved.
        assertEquals(argb(255, 80, 96, 24), out!![0])
        // Non-identity transform must change the image and preserve asymmetry.
        assertFalse(original.contentEquals(out))
        assertTrue(out.distinct().size > 1)
        assertArrayEquals(FilmMatrixMath.applyToArgb(original, matrix, 1f), out)
        for (i in original.indices) {
            assertEquals(0xFF, (out[i] ushr 24) and 0xFF)
        }
    }

    @Test
    fun explicitIdentityIsDistinguishedFromUnknownPreset() {
        val pixels = intArrayOf(argb(255, 10, 20, 30), argb(255, 200, 150, 100))
        val identityMatrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val preset = FilmPreset(id = "identity", name = "Identity", matrix = identityMatrix, strength = 1f, iso = 100)
        val identity = FastFilmProcessor.process(pixels, 2, 1, preset, 1.0f)
        assertEquals(FilmApplyStatus.IDENTITY, identity.status)
        assertArrayEquals(pixels, identity.pixels)

        val zeroStrength = FastFilmProcessor.process(pixels, 2, 1, preset.copy(matrix = floatArrayOf(0f, 1f, 0f, 0f, 0f, 1f, 1f, 0f, 0f)), 0f)
        assertEquals(FilmApplyStatus.IDENTITY, zeroStrength.status)
        assertEquals("STRENGTH_ZERO", zeroStrength.reason)

        val unknown = FilmPresetResolver.resolve("r11_unknown_stock_xyz")
        assertNull(unknown.preset)
        assertTrue(unknown.failureReason!!.startsWith("UNKNOWN_FILM_PRESET"))

        val missing = FastFilmProcessor.process(pixels, 2, 1, null)
        assertEquals(FilmApplyStatus.FAILED, missing.status)
        assertNull(missing.pixels)
        assertEquals("UNKNOWN_FILM_PRESET", missing.reason)
    }

    @Test
    fun forcedNullOomAndInvalidMatrixFailWithoutIdentityFallback() {
        val pixels = intArrayOf(argb(255, 100, 50, 25))
        val stock = FilmStockCatalogue.byId("kodak_portra_400")!!
        val preset = FilmPreset(id = stock.id, name = stock.displayName, matrix = stock.fastMatrix, strength = 1f, iso = stock.boxIso)

        val nullResult = FastFilmProcessor.process(pixels, 1, 1, preset) { _, _, _ -> null }
        assertEquals(FilmApplyStatus.FAILED, nullResult.status)
        assertEquals("RENDER_NULL", nullResult.reason)
        assertNull(nullResult.pixels)

        val oomResult = FastFilmProcessor.process(pixels, 1, 1, preset) { _, _, _ ->
            throw OutOfMemoryError("forced")
        }
        assertEquals(FilmApplyStatus.FAILED, oomResult.status)
        assertEquals("OOM", oomResult.reason)

        val throwResult = FastFilmProcessor.process(pixels, 1, 1, preset) { _, _, _ ->
            throw IllegalStateException("forced render failure")
        }
        assertEquals(FilmApplyStatus.FAILED, throwResult.status)
        assertTrue(throwResult.reason!!.startsWith("TRANSFORM_EXCEPTION:"))

        val badMatrix = FastFilmProcessor.process(
            pixels, 1, 1, preset.copy(matrix = floatArrayOf(1f, 0f, 0f))
        )
        assertEquals(FilmApplyStatus.FAILED, badMatrix.status)
        assertTrue(badMatrix.reason!!.startsWith("INVALID_MATRIX"))
    }

    @Test
    fun rawFastExportUsesExportBudgetAndReportsActualSizeAndStatus() {
        val width = 64
        val height = 48
        val buffer = ByteBuffer.allocateDirect(width * height * 3 * 4).order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = x / width.toFloat()
                val g = y / height.toFloat()
                val b = ((x + y) % 17) / 17f
                floats.put(r)
                floats.put(g)
                floats.put(b)
            }
        }
        val source = File.createTempFile("r11_raw_", ".dng").apply { deleteOnExit() }
        val raw = RawLinearInput(
            width = width,
            height = height,
            sourceFile = source,
            sourceSha256 = "abc",
            directByteBuffer = buffer
        )

        val fullPlan = raw.planFastExport(maxPixels = 0L)
        assertEquals(ExportSizeStatus.FULL, fullPlan.status)
        assertEquals(64, fullPlan.outputWidth)
        assertEquals(48, fullPlan.outputHeight)
        assertFalse(fullPlan.downsampled)
        val fullPixels = raw.toFastFallbackPixelsForExport(fullPlan)
        assertEquals(ExportSizeStatus.FULL, fullPixels.status)
        assertFalse(fullPixels.downsampled)
        assertEquals(64, fullPixels.width)
        assertEquals(48, fullPixels.height)
        assertEquals(64 * 48, fullPixels.pixels!!.size)

        val degradedPlan = raw.planFastExport(maxPixels = 1024L)
        assertEquals(ExportSizeStatus.DEGRADED, degradedPlan.status)
        assertTrue(degradedPlan.downsampled)
        assertEquals(32, degradedPlan.outputWidth)
        assertEquals(24, degradedPlan.outputHeight)
        assertTrue(degradedPlan.reason!!.contains("EXPORT_PIXEL_BUDGET"))
        val degradedPixels = raw.toFastFallbackPixelsForExport(degradedPlan)
        assertEquals(ExportSizeStatus.DEGRADED, degradedPixels.status)
        assertTrue(degradedPixels.downsampled)
        assertEquals(32, degradedPixels.width)
        assertEquals(24, degradedPixels.height)
        assertEquals(32 * 24, degradedPixels.pixels!!.size)
        assertTrue(degradedPixels.reason!!.contains("EXPORT_PIXEL_BUDGET"))

        val rejectedPlan = ExportSizePolicy.plan(width, height, maxPixels = 100L, absoluteMaxPixels = 0L)
        assertEquals(ExportSizeStatus.REJECTED, rejectedPlan.status)
        val rejected = raw.copy(width = 0, height = 0).toFastFallbackPixelsForExport(
            ExportSizePolicy.plan(0, 0, 0L)
        )
        assertEquals(ExportSizeStatus.REJECTED, rejected.status)
        assertNull(rejected.pixels)

        val noBufferRaw = raw.copy(directByteBuffer = null)
        val noBuffer = noBufferRaw.toFastFallbackPixelsForExport(fullPlan)
        assertEquals(ExportSizeStatus.REJECTED, noBuffer.status)
        assertEquals("RAW_PIXEL_BUFFER_UNAVAILABLE", noBuffer.reason)
        assertNull(noBuffer.pixels)
    }

    @Test
    fun nativeEngineMissingRoutesToExplicitFastFallback() {
        val missing = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "FAIL",
            vulkanAvailable = true,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, missing.backend)
        assertTrue(missing.fallbackReason!!.startsWith("NATIVE_ENGINE_MISSING"))

        val notTested = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "NOT_TESTED",
            vulkanAvailable = true,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, notTested.backend)
        assertTrue(notTested.fallbackReason!!.contains("NOT_TESTED"))

        val noVulkan = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "PASS",
            vulkanAvailable = false,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, noVulkan.backend)
        assertEquals("VULKAN_UNAVAILABLE", noVulkan.fallbackReason)

        val denied = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "PASS",
            vulkanAvailable = true,
            sessionPolicyAllowsFull = false,
            sessionPolicyReason = "WORKGROUP_INVOCATIONS_LT_64(32)"
        )
        assertEquals(ExportBackend.FAST_FALLBACK, denied.backend)
        assertTrue(denied.fallbackReason!!.startsWith("EXPORT_ADMISSION"))

        val full = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "PASS",
            vulkanAvailable = true,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.SPECTRAL_FULL, full.backend)
        assertNull(full.fallbackReason)
    }

    @Test
    fun renderCoordinatorWiresHonestRendererExportSizeAndAtomicWriter() {
        val rc = repoText("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertTrue(rc.contains("FilmPresetResolver.resolve(recipe.filmProfileId)"))
        assertTrue(rc.contains("GlesFilmRenderer.applyFilmOutcome("))
        assertTrue(rc.contains("FastFilmProcessor.process("))
        assertTrue(rc.contains("ExportBackendRoutePolicy.decide("))
        assertTrue(rc.contains("raw.planFastExport("))
        assertTrue(rc.contains("raw.toFastFallbackPixelsForExport("))
        assertTrue(rc.contains("ExportAtomicWriter.writeAtomically("))
        assertTrue(rc.contains("ExportAtomicWriter.commitExistingTemp("))
        assertTrue(rc.contains("validateExportJpeg("))
        assertFalse(rc.contains("stock?.fastMatrix ?: floatArrayOf"))
        val export = rc.substringAfter("fun renderExport(")
        assertFalse("export must not use preview long-edge cap for RAW FAST", export.contains("previewMaxLongEdge"))
        assertTrue("renderExport must register currentTask for cancel()", export.contains("currentTask = task"))
        assertTrue(export.contains("requestCounter.incrementAndGet()"))
        assertTrue(export.contains("isCancelled"))
        assertTrue(export.contains("ORIGINAL:"))
        assertTrue(export.contains("IDENTITY:"))
    }
}
