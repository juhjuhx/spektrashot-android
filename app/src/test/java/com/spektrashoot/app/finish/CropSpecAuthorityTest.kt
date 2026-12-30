package com.spektrashoot.app.finish

import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-08 — 裁切幾何只能有一個權威。
 *
 * 缺陷（R9.7 實際源碼）：裁切數學存在**兩份副本**，且 epsilon 不同：
 *  - `AspectRatioPolicy.centerCrop()` 用 `0.0001f`
 *  - `CropSpec.calculate()` 自己重寫一份，用 `0.001f`
 *
 * 於是 4001×4000 的來源、目標 1:1：
 *  - CropSpec 判定「比例已相同、不需裁切」→ 取景器遮罩顯示無裁切
 *  - AspectRatioPolicy 判定需裁切 → 匯出的 JPEG 實際被裁成 4000×4000
 *
 * 取景器導引與成片不一致，正是 SPK-P1-005「單一裁切權威」要禁止的事。
 * 正確契約：CropSpec 必須**委派**給 AspectRatioPolicy，不得有第二份幾何。
 */
class CropSpecAuthorityTest {

    private val tolerances = listOf(0.0001f, 0.0005f, 0.001f)

    @Test
    fun cropSpecMatchesPolicyForEveryNearRatioSource() {
        // 這些尺寸的比例「幾乎」等於 1:1；兩份實作必須給出同一個裁切矩形。
        val sources = listOf(
            1001 to 1000,
            2001 to 2000,
            3001 to 3000,
            4001 to 4000,
            1501 to 1500
        )
        for ((w, h) in sources) {
            val policy = AspectRatioPolicy.centerCrop(w, h, AspectRatioPolicy.Option.SQUARE)
            val spec = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SQUARE)
            assertEquals(
                "cropRect must equal AspectRatioPolicy for ${w}x$h",
                policy,
                spec.cropRect
            )
        }
    }

    @Test
    fun cropSpecMatchesPolicyForAllOptions() {
        val sources = listOf(4000 to 3000, 4032 to 3024, 3001 to 3000, 2000 to 4001)
        for ((w, h) in sources) {
            for (option in AspectRatioPolicy.Option.values()) {
                val policy = AspectRatioPolicy.centerCrop(w, h, option)
                val spec = CropSpec.calculate(w, h, option)
                assertEquals(
                    "option=${option.id} source=${w}x$h",
                    policy,
                    spec.cropRect
                )
            }
        }
    }

    @Test
    fun requiresCropAgreesWithPolicy() {
        // requiresCrop 是取景器遮罩的開關；它必須與實際裁切一致。
        val w = 4001
        val h = 4000
        val policy = AspectRatioPolicy.centerCrop(w, h, AspectRatioPolicy.Option.SQUARE)
        val spec = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SQUARE)
        val policyNeedsCrop = policy.width != w || policy.height != h
        assertEquals(
            "requiresCrop must match the real crop decision",
            policyNeedsCrop,
            spec.requiresCrop
        )
    }

    @Test
    fun normalizedRectMatchesCropRect() {
        val w = 4032
        val h = 3024
        val spec = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SQUARE)
        assertEquals(spec.cropRect.left.toFloat() / w, spec.normalizedCropRect.left, 1e-6f)
        assertEquals(spec.cropRect.top.toFloat() / h, spec.normalizedCropRect.top, 1e-6f)
        assertEquals(spec.cropRect.width.toFloat() / w, spec.normalizedCropRect.width, 1e-6f)
        assertEquals(spec.cropRect.height.toFloat() / h, spec.normalizedCropRect.height, 1e-6f)
    }

    @Test
    fun stockNeverCrops() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK)
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 4000, 3000), spec.cropRect)
        assertFalse(spec.requiresCrop)
    }

    @Test
    fun degenerateSourceIsSafe() {
        val spec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.SQUARE)
        assertEquals(0, spec.cropRect.width)
        assertEquals(0, spec.cropRect.height)
        assertFalse(spec.requiresCrop)
    }

    @Test
    fun cropRectStaysInsideSource() {
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 1000 to 1000)) {
            for (option in AspectRatioPolicy.Option.values()) {
                val r = CropSpec.calculate(w, h, option).cropRect
                assertTrue("left>=0 ${w}x$h ${option.id}", r.left >= 0)
                assertTrue("top>=0 ${w}x$h ${option.id}", r.top >= 0)
                assertTrue("right<=src ${w}x$h ${option.id}", r.right <= w)
                assertTrue("bottom<=src ${w}x$h ${option.id}", r.bottom <= h)
            }
        }
    }

    @Test
    fun cropIsCentered() {
        // 中心裁切：左右（或上下）留白必須對稱（差 <= 1px，整數取整）。
        val w = 4032
        val h = 3024
        val r = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SQUARE).cropRect
        val leftGap = r.left
        val rightGap = w - r.right
        val topGap = r.top
        val bottomGap = h - r.bottom
        assertTrue("horizontal centering ${leftGap}vs$rightGap", kotlin.math.abs(leftGap - rightGap) <= 1)
        assertTrue("vertical centering ${topGap}vs$bottomGap", kotlin.math.abs(topGap - bottomGap) <= 1)
    }

    @Test
    fun cropIsReproducible() {
        // 同一輸入必得同一輸出：重印不得產生不同幾何。
        val a = CropSpec.calculate(4032, 3024, AspectRatioPolicy.Option.THREE_TWO)
        val b = CropSpec.calculate(4032, 3024, AspectRatioPolicy.Option.THREE_TWO)
        assertEquals(a.cropRect, b.cropRect)
        assertEquals(a.normalizedCropRect, b.normalizedCropRect)
    }

    @Test
    fun tolerancesAreConsistentAcrossBoundary() {
        // 記錄 epsilon 分歧的具體後果：只要兩份實作存在，某些尺寸必然不一致。
        // 這個測試在委派實作下應全數通過。
        for (tol in tolerances) {
            for (delta in 1..3) {
                val w = 4000 + delta
                val h = 4000
                val policy = AspectRatioPolicy.centerCrop(w, h, AspectRatioPolicy.Option.SQUARE)
                val spec = CropSpec.calculate(w, h, AspectRatioPolicy.Option.SQUARE)
                assertEquals(
                    "tol=$tol delta=$delta",
                    policy,
                    spec.cropRect
                )
            }
        }
    }

    @Test
    fun viewPortRectMatchesCropRectAndNormalizedAuthority() {
        val aspects = listOf(
            Triple("stock", AspectRatioPolicy.Option.STOCK, 0f),
            Triple("3:2", AspectRatioPolicy.Option.THREE_TWO, 0f),
            Triple("4:3", AspectRatioPolicy.Option.FOUR_THREE, 0f),
            Triple("1:1", AspectRatioPolicy.Option.SQUARE, 0f),
            Triple("16:9", AspectRatioPolicy.Option.SIXTEEN_NINE, 0f),
            Triple("half", AspectRatioPolicy.Option.STOCK, 1.414f),
            Triple("6x7", AspectRatioPolicy.Option.STOCK, 7f)
        )
        for ((label, option, filmHeight) in aspects) {
            val filmW = if (filmHeight > 0f) (if (label == "6x7") 6f else 1f) else 0f
            for ((w, h) in listOf(4000 to 3000, 3000 to 4000)) {
                val spec = CropSpec.calculate(
                    w, h, option,
                    filmFormatAspectW = filmW,
                    filmFormatAspectH = filmHeight
                )
                val viewPort = spec.viewPortRect(w, h)
                assertEquals("$label ${w}x$h viewport == cropRect", spec.cropRect, viewPort)
                assertEquals("$label ${w}x$h viewport == normalizedCropRect", spec.normalizedCropRect, spec.viewPortNormalizedRect())
                assertTrue("$label ${w}x$h viewport inside stream", viewPort.left >= 0 && viewPort.top >= 0 && viewPort.right <= w && viewPort.bottom <= h)
                // Preview stream runs at analysis resolution (640x480); same ROI proportion.
                val preview = spec.viewPortRect(640, 480)
                val n = spec.normalizedCropRect
                val tol = AspectRatioPolicy.CROP_EPSILON + 1f / 480f
                assertEquals("$label ${w}x$h preview left", n.left, preview.left / 640f, tol)
                assertEquals("$label ${w}x$h preview top", n.top, preview.top / 480f, tol)
                assertEquals("$label ${w}x$h preview width", n.width, preview.width / 640f, tol)
                assertEquals("$label ${w}x$h preview height", n.height, preview.height / 480f, tol)
            }
        }
    }

    @Test
    fun viewPortAspectRatioIsReducedCropAspect() {
        assertEquals(4 to 3, CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.STOCK).viewPortAspectRatio())
        assertEquals(16 to 9, CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE).viewPortAspectRatio())
        assertEquals(1 to 1, CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE).viewPortAspectRatio())
        assertEquals(1 to 1, CropSpec.calculate(0, 0, AspectRatioPolicy.Option.SQUARE).viewPortAspectRatio())
    }

    @Test
    fun degenerateZeroPreviewProducesEmptyViewPortNotNegative() {
        val spec = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.SQUARE)
        val rect = spec.viewPortRect(640, 480)
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 0, 0), rect)
    }

    @Test
    fun previewAndExportShareOneNormalizedRoiAcrossRecipesAndSizes() {
        val filmFormats = listOf(10f, 35f, 50f, 62f, 70f)
        for (filmMm in filmFormats) {
            for (option in AspectRatioPolicy.Option.values()) {
                val recipe = FilmRecipe(filmFormatMm = filmMm, outputAspectRatio = option.id)
                // Preview feeds from ImageAnalysis frames; export decodes full-resolution source.
                val previewSpec = OutputComposition.cropSpecFor(recipe, 640, 480)
                val exportSpec = OutputComposition.cropSpecFor(recipe, 4000, 3000)
                assertTrue(
                    "filmMm=$filmMm option=${option.id} preview/export ROI must match",
                    OutputComposition.previewExportCropConsistent(previewSpec, exportSpec)
                )
                val previewViewPort = previewSpec.viewPortRect(640, 480)
                val exportViewPort = exportSpec.viewPortRect(4000, 3000)
                assertEquals("filmMm=$filmMm option=${option.id} export viewport == cropRect", exportSpec.cropRect, exportViewPort)
                val tol = AspectRatioPolicy.CROP_EPSILON + 1f / 480f
                assertEquals(
                    "filmMm=$filmMm option=${option.id} preview viewport left",
                    exportSpec.normalizedCropRect.left,
                    previewViewPort.left / 640f,
                    tol
                )
                assertEquals(
                    "filmMm=$filmMm option=${option.id} preview viewport top",
                    exportSpec.normalizedCropRect.top,
                    previewViewPort.top / 480f,
                    tol
                )
            }
        }
    }

    @Test
    fun previewExportConsistencyRejectsMismatchedOrOutOfBoundsSpecs() {
        val square = OutputComposition.cropSpecFor(
            FilmRecipe(filmFormatMm = 35f, outputAspectRatio = AspectRatioPolicy.Option.SQUARE.id),
            4000, 3000
        )
        val wide = OutputComposition.cropSpecFor(
            FilmRecipe(filmFormatMm = 35f, outputAspectRatio = AspectRatioPolicy.Option.SIXTEEN_NINE.id),
            4000, 3000
        )
        assertFalse(OutputComposition.previewExportCropConsistent(square, wide))
        val empty = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.SQUARE)
        assertFalse(OutputComposition.previewExportCropConsistent(empty, wide))
        val outOfBounds = wide.copy(cropRect = AspectRatioPolicy.CropRect(0, 0, 5000, 3000))
        assertFalse(OutputComposition.previewExportCropConsistent(wide, outOfBounds))
    }
}
