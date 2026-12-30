package com.spektrashoot.app.finish

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * SPK-P1-005: Single CropSpec authoritative test suite.
 *
 * Verifies that preview overlay projection, CameraX bounds, and final output export
 * share identical crop mathematics across 4:3, 3:2, 1:1, 16:9 and STOCK.
 */
class CropSpecTest {

    @Test
    fun `stock option requires no crop`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK)
        assertFalse(spec.requiresCrop)
        assertEquals(0, spec.cropRect.left)
        assertEquals(0, spec.cropRect.top)
        assertEquals(4000, spec.cropRect.width)
        assertEquals(3000, spec.cropRect.height)
        assertEquals(0f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(0f, spec.normalizedCropRect.top, 0.0001f)
        assertEquals(1f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(1f, spec.normalizedCropRect.height, 0.0001f)
    }

    @Test
    fun `native 4 to 3 source with 4 to 3 option requires no crop`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.FOUR_THREE)
        assertFalse(spec.requiresCrop)
        assertEquals(4000, spec.cropRect.width)
        assertEquals(3000, spec.cropRect.height)
    }

    @Test
    fun `4 to 3 source cropped to 16 to 9 crops top and bottom centered`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE)
        assertTrue(spec.requiresCrop)
        // 4000 / (16/9) = 2250
        assertEquals(4000, spec.cropRect.width)
        assertEquals(2250, spec.cropRect.height)
        assertEquals(0, spec.cropRect.left)
        assertEquals((3000 - 2250) / 2, spec.cropRect.top)
        assertEquals(375, spec.cropRect.top)

        // Verify normalized projection
        assertEquals(0f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(375f / 3000f, spec.normalizedCropRect.top, 0.0001f)
        assertEquals(1f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(2250f / 3000f, spec.normalizedCropRect.height, 0.0001f)
    }

    @Test
    fun `4 to 3 source cropped to 1 to 1 square crops left and right centered`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)
        assertTrue(spec.requiresCrop)
        // Square has ratio 1.0 -> target width = 3000, height = 3000
        assertEquals(3000, spec.cropRect.width)
        assertEquals(3000, spec.cropRect.height)
        assertEquals(500, spec.cropRect.left)
        assertEquals(0, spec.cropRect.top)

        // Normalized projection
        assertEquals(500f / 4000f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(0f, spec.normalizedCropRect.top, 0.0001f)
        assertEquals(3000f / 4000f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(1f, spec.normalizedCropRect.height, 0.0001f)
    }

    @Test
    fun `4 to 3 source cropped to 3 to 2 classic film ratio`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.THREE_TWO)
        assertTrue(spec.requiresCrop)
        // 4000 / 1.5 = 2667
        assertEquals(4000, spec.cropRect.width)
        assertEquals(2667, spec.cropRect.height)
        assertEquals(0, spec.cropRect.left)
        assertEquals((3000 - 2667) / 2, spec.cropRect.top)
    }

    @Test
    fun `high res 50MP and 24MP sensors maintain integer precision and bounds`() {
        // 50MP: 8192 x 6144 (4:3)
        val spec50 = CropSpec.calculate(8192, 6144, AspectRatioPolicy.Option.SIXTEEN_NINE)
        assertTrue(spec50.requiresCrop)
        assertTrue(spec50.cropRect.left >= 0)
        assertTrue(spec50.cropRect.top >= 0)
        assertTrue(spec50.cropRect.right <= 8192)
        assertTrue(spec50.cropRect.bottom <= 6144)

        // 24MP: 6000 x 4000 (3:2)
        val spec24 = CropSpec.calculate(6000, 4000, AspectRatioPolicy.Option.FOUR_THREE)
        assertTrue(spec24.requiresCrop)
        // 4000 * 4/3 = 5333
        assertEquals(5333, spec24.cropRect.width)
        assertEquals(4000, spec24.cropRect.height)
        assertEquals((6000 - 5333) / 2, spec24.cropRect.left)
        assertEquals(0, spec24.cropRect.top)
    }

    @Test
    fun `normalized overlay projection maps exactly to export pixel bounds`() {
        val w = 4032
        val h = 3024
        val spec = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SIXTEEN_NINE)

        val projectedPixelLeft = (spec.normalizedCropRect.left * w).roundToInt()
        val projectedPixelTop = (spec.normalizedCropRect.top * h).roundToInt()
        val projectedPixelWidth = (spec.normalizedCropRect.width * w).roundToInt()
        val projectedPixelHeight = (spec.normalizedCropRect.height * h).roundToInt()

        assertEquals(spec.cropRect.left, projectedPixelLeft)
        assertEquals(spec.cropRect.top, projectedPixelTop)
        assertEquals(spec.cropRect.width, projectedPixelWidth)
        assertEquals(spec.cropRect.height, projectedPixelHeight)
    }

    @Test
    fun `zero or invalid source dimensions return safe bounds`() {
        val spec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.FOUR_THREE)
        assertFalse(spec.requiresCrop)
        assertEquals(0, spec.cropRect.width)
        assertEquals(0, spec.cropRect.height)
    }

    // ------------------------------------------------------------------
    // C1-LIVE-PREVIEW：片幅 + 輸出比例合成裁切、直握座標投影
    // ------------------------------------------------------------------

    @Test
    fun `film format half frame composes with 16 to 9 output crop`() {
        // 4:3 來源 → 先裁成半格 1:1.414（2122x3000 @ x=939）→ 再裁 16:9（2122x1194 @ y=903）
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE,
            filmFormatAspectW = 1f, filmFormatAspectH = 1.414f)
        assertTrue(spec.requiresCrop)
        assertEquals(2122, spec.cropRect.width)
        assertEquals(1194, spec.cropRect.height)
        assertEquals(939, spec.cropRect.left)
        assertEquals(903, spec.cropRect.top)
        assertEquals(2122f / 4000f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(1194f / 3000f, spec.normalizedCropRect.height, 0.0001f)
        assertEquals(939f / 4000f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(903f / 3000f, spec.normalizedCropRect.top, 0.0001f)
    }

    @Test
    fun `film format 6x7 composes with 1 to 1 output crop`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE,
            filmFormatAspectW = 6f, filmFormatAspectH = 7f)
        // 6:7 crop → 2571x3000 @ x=714；再裁 1:1 → 2571x2571 @ y=214
        assertEquals(2571, spec.cropRect.width)
        assertEquals(2571, spec.cropRect.height)
        assertEquals(714, spec.cropRect.left)
        assertEquals(214, spec.cropRect.top)
        assertEquals(2571f / 4000f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(2571f / 3000f, spec.normalizedCropRect.height, 0.0001f)
        assertEquals(714f / 4000f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(214f / 3000f, spec.normalizedCropRect.top, 0.0001f)
    }

    @Test
    fun `film format only still crops to the film format`() {
        // 沒有輸出比例（stock）時，片幅本身就是要輸出的裁切。
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK,
            filmFormatAspectW = 1f, filmFormatAspectH = 1.414f)
        assertTrue(spec.requiresCrop)
        assertEquals(2122, spec.cropRect.width)
        assertEquals(3000, spec.cropRect.height)
        assertEquals(939, spec.cropRect.left)
        assertEquals(0, spec.cropRect.top)
    }

    @Test
    fun `displayNormalizedRect landscape is the normalized crop rect`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE)
        val display = spec.displayNormalizedRect(portrait = false)
        assertEquals(spec.normalizedCropRect.left, display.left, 0.0001f)
        assertEquals(spec.normalizedCropRect.top, display.top, 0.0001f)
        assertEquals(spec.normalizedCropRect.width, display.width, 0.0001f)
        assertEquals(spec.normalizedCropRect.height, display.height, 0.0001f)
    }

    @Test
    fun `displayNormalizedRect portrait rotates the crop into screen coordinates`() {
        // 4:3 來源裁 16:9：landscape (0, 0.125, 1, 0.75) → portrait 旋轉後
        // 是左右遮罩、中間直立帶 (0.125, 0, 0.75, 1)，與取景窗 viewport 對齊。
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE)
        val display = spec.displayNormalizedRect(portrait = true)
        assertEquals(0.125f, display.left, 0.0001f)
        assertEquals(0f, display.top, 0.0001f)
        assertEquals(0.75f, display.width, 0.0001f)
        assertEquals(1f, display.height, 0.0001f)
    }

    @Test
    fun `displayNormalizedRect portrait of a full rect is still the full rect`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK)
        val display = spec.displayNormalizedRect(portrait = true)
        assertEquals(0f, display.left, 0.0001f)
        assertEquals(0f, display.top, 0.0001f)
        assertEquals(1f, display.width, 0.0001f)
        assertEquals(1f, display.height, 0.0001f)
    }

    private data class AspectCase(
        val label: String,
        val option: AspectRatioPolicy.Option,
        val filmW: Float = 0f,
        val filmH: Float = 0f
    )

    private fun aspectMatrixCases(): List<AspectCase> = listOf(
        AspectCase("stock", AspectRatioPolicy.Option.STOCK),
        AspectCase("3:2", AspectRatioPolicy.Option.THREE_TWO),
        AspectCase("35mm-film", AspectRatioPolicy.Option.STOCK, 1f, 1.5f),
        AspectCase("half-frame", AspectRatioPolicy.Option.STOCK, 1f, 1.414f),
        AspectCase("6x7", AspectRatioPolicy.Option.STOCK, 6f, 7f),
        AspectCase("1:1", AspectRatioPolicy.Option.SQUARE),
        AspectCase("4:3", AspectRatioPolicy.Option.FOUR_THREE),
        AspectCase("16:9", AspectRatioPolicy.Option.SIXTEEN_NINE)
    )

    private fun specFor(aspect: AspectCase, w: Int = 4000, h: Int = 3000): CropSpec =
        CropSpec.calculate(w, h, aspect.option, filmFormatAspectW = aspect.filmW, filmFormatAspectH = aspect.filmH)

    @Test
    fun `displayNormalizedRect covers four rotations and mirror for every aspect`() {
        for (aspect in aspectMatrixCases()) {
            val spec = specFor(aspect)
            val base = spec.normalizedCropRect
            for (rot in listOf(0, 90, 180, 270)) {
                val rect = spec.displayNormalizedRect(rot, false)
                val tag = "${aspect.label} rot=$rot"
                assertTrue("$tag width positive", rect.width > 0f)
                assertTrue("$tag height positive", rect.height > 0f)
                assertTrue("$tag left >= 0", rect.left >= -0.0001f)
                assertTrue("$tag top >= 0", rect.top >= -0.0001f)
                assertTrue("$tag right <= 1", rect.right <= 1.0001f)
                assertTrue("$tag bottom <= 1", rect.bottom <= 1.0001f)
                assertEquals("$tag area preserved", base.width * base.height, rect.width * rect.height, 0.0002f)
                when (rot) {
                    0 -> {
                        assertEquals(base.left, rect.left, 0.0001f)
                        assertEquals(base.top, rect.top, 0.0001f)
                        assertEquals(base.width, rect.width, 0.0001f)
                        assertEquals(base.height, rect.height, 0.0001f)
                    }
                    90 -> {
                        assertEquals(1f - base.bottom, rect.left, 0.0001f)
                        assertEquals(base.left, rect.top, 0.0001f)
                        assertEquals(base.height, rect.width, 0.0001f)
                        assertEquals(base.width, rect.height, 0.0001f)
                    }
                    180 -> {
                        assertEquals(1f - base.right, rect.left, 0.0001f)
                        assertEquals(1f - base.bottom, rect.top, 0.0001f)
                        assertEquals(base.width, rect.width, 0.0001f)
                        assertEquals(base.height, rect.height, 0.0001f)
                    }
                    270 -> {
                        assertEquals(base.top, rect.left, 0.0001f)
                        assertEquals(1f - base.right, rect.top, 0.0001f)
                        assertEquals(base.height, rect.width, 0.0001f)
                        assertEquals(base.width, rect.height, 0.0001f)
                    }
                }

                // Mirror is a pure display-layer horizontal flip around x=0.5.
                val mirrored = spec.displayNormalizedRect(rot, true)
                assertEquals("$tag mirror left", 1f - rect.right, mirrored.left, 0.0001f)
                assertEquals("$tag mirror top", rect.top, mirrored.top, 0.0001f)
                assertEquals("$tag mirror width", rect.width, mirrored.width, 0.0001f)
                assertEquals("$tag mirror height", rect.height, mirrored.height, 0.0001f)
                // Self-inverse: flipping the mirrored rect again restores the unmirrored rect.
                val flipBackLeft = 1f - (mirrored.left + mirrored.width)
                assertEquals("$tag mirror self-inverse", rect.left, flipBackLeft, 0.0001f)
            }
            // Backwards compatibility: portrait == 90° unmirrored.
            val legacy = spec.displayNormalizedRect(portrait = true)
            val modern = spec.displayNormalizedRect(90, false)
            assertEquals(aspect.label + " legacy portrait left", modern.left, legacy.left, 0.0001f)
            assertEquals(aspect.label + " legacy portrait top", modern.top, legacy.top, 0.0001f)
            assertEquals(aspect.label + " legacy portrait width", modern.width, legacy.width, 0.0001f)
            assertEquals(aspect.label + " legacy portrait height", modern.height, legacy.height, 0.0001f)
        }
    }

    @Test
    fun `viewPortRect maps normalizedCropRect identically for every aspect and stream size`() {
        val streamSizes = listOf(640 to 480, 1280 to 960, 4000 to 3000)
        for (aspect in aspectMatrixCases()) {
            val spec = specFor(aspect)
            assertEquals("${aspect.label} viewPortNormalizedRect", spec.normalizedCropRect, spec.viewPortNormalizedRect())
            val ratio = spec.viewPortAspectRatio()
            assertTrue("${aspect.label} reduced aspect positive", ratio.first > 0 && ratio.second > 0)
            for ((sw, sh) in streamSizes) {
                val rect = spec.viewPortRect(sw, sh)
                val tag = "${aspect.label} stream=${sw}x$sh"
                assertTrue("$tag left >= 0", rect.left >= 0)
                assertTrue("$tag top >= 0", rect.top >= 0)
                assertTrue("$tag right <= stream", rect.right <= sw)
                assertTrue("$tag bottom <= stream", rect.bottom <= sh)
                val n = spec.normalizedCropRect
                val tol = AspectRatioPolicy.CROP_EPSILON + 1f / sw.coerceAtMost(sh).toFloat()
                assertEquals("$tag normalized left", n.left, rect.left.toFloat() / sw, tol)
                assertEquals("$tag normalized top", n.top, rect.top.toFloat() / sh, tol)
                assertEquals("$tag normalized width", n.width, rect.width.toFloat() / sw, tol)
                assertEquals("$tag normalized height", n.height, rect.height.toFloat() / sh, tol)
            }
            // At native source resolution the viewport rect is exactly cropRect.
            assertEquals("${aspect.label} native viewport equals cropRect", spec.cropRect, spec.viewPortRect(4000, 3000))
        }
    }

    @Test
    fun `full frame stock produces full sensor viewport and identity matrices`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK)
        assertFalse(spec.requiresCrop)
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 1280, 960), spec.viewPortRect(1280, 960))
        val tex = spec.textureMatrix(0, false)
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
        assertTrue("full-frame textureMatrix is identity", tex.contentEquals(identity))
        assertTrue("viewport-cropped gl matrix must be identity (no double crop)", spec.glCropQuadMatrix(90, true, includeCrop = false).contentEquals(identity))
    }

    @Test
    fun `textureMatrix endpoints map display corners to sensor crop corners for four rotations and mirror`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)
        assertEquals(0.125f, spec.normalizedCropRect.left, 0.0001f)
        assertEquals(0.75f, spec.normalizedCropRect.width, 0.0001f)
        assertEquals(1f, spec.normalizedCropRect.height, 0.0001f)
        fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> {
            val u = m[0] * x + m[4] * y + m[12]
            val v = m[1] * x + m[5] * y + m[13]
            return u to v
        }
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                val m = spec.textureMatrix(rot, mirror)
                val display = spec.displayNormalizedRect(rot, mirror)
                val tag = "rot=$rot mirror=$mirror"
                for ((x, y) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f, 0.5f to 0.5f)) {
                    val dx = display.left + x * display.width
                    val dy = display.top + y * display.height
                    val ux = if (mirror) 1f - dx else dx
                    val expected = when (rot) {
                        90 -> dy to (1f - ux)
                        180 -> (1f - ux) to (1f - dy)
                        270 -> (1f - dy) to ux
                        else -> ux to dy
                    }
                    val (gotX, gotY) = apply(m, x, y)
                    assertEquals("$tag corner ($x,$y) sensor X", expected.first, gotX, 0.0002f)
                    assertEquals("$tag corner ($x,$y) sensor Y", expected.second, gotY, 0.0002f)
                }
            }
        }
        // Explicit orientation checks on the square crop.
        val rot0 = apply(spec.textureMatrix(0, false), 0f, 0f)
        assertEquals(0.125f, rot0.first, 0.0001f)
        assertEquals(0f, rot0.second, 0.0001f)
        val rot90 = apply(spec.textureMatrix(90, false), 0f, 0f)
        assertEquals(0.125f, rot90.first, 0.0001f)
        assertEquals(1f, rot90.second, 0.0001f)
        val mirrored = apply(spec.textureMatrix(0, true), 0f, 0f)
        assertEquals(0.875f, mirrored.first, 0.0001f)
        assertEquals(0f, mirrored.second, 0.0001f)
    }

    @Test
    fun `glCropQuadMatrix selects display rect only when includeCrop is true`() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE)
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
        fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> {
            val u = m[0] * x + m[4] * y + m[12]
            val v = m[1] * x + m[5] * y + m[13]
            return u to v
        }
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                assertTrue(
                    "ViewPort already cropped: rot=$rot mirror=$mirror must be identity",
                    spec.glCropQuadMatrix(rot, mirror, includeCrop = false).contentEquals(identity)
                )
                val m = spec.glCropQuadMatrix(rot, mirror, includeCrop = true)
                val display = spec.displayNormalizedRect(rot, mirror)
                val expectedGlY0 = 1f - display.bottom
                val (x0, glY0) = apply(m, 0f, 0f)
                assertEquals("rot=$rot mirror=$mirror gl left", display.left, x0, 0.0001f)
                assertEquals("rot=$rot mirror=$mirror gl bottom", expectedGlY0, glY0, 0.0001f)
                val (x1, glY1) = apply(m, 1f, 1f)
                assertEquals("rot=$rot mirror=$mirror gl right", display.right, x1, 0.0001f)
                assertEquals("rot=$rot mirror=$mirror gl top", 1f - display.top, glY1, 0.0001f)
            }
        }
    }
}
