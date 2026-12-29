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
}
