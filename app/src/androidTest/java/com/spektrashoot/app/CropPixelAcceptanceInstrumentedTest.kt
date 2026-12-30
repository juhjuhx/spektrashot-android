package com.spektrashoot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.finish.OutputComposition
import com.spektrashoot.app.model.FilmRecipe
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R97-V9-T2 — 裁切的**像素級**驗收。
 *
 * ## 為什麼既有測試不夠
 *
 * `CropAuthorityBoundaryTest` 證明了三份幾何現在算出同一個 `CropRect`。
 * 那是純 Kotlin 的數字比對 —— 它證明「算得對」，但沒有證明
 * **真的裁在那個位置**。`Bitmap.createBitmap(source, left, top, w, h)`
 * 只要參數順序寫反、或 offset 用了 0，幾何測試照樣全綠，成片卻整張偏移。
 *
 * 這裡的做法是給每個像素寫入自己的座標（coordinate-coded），
 * 裁切後檢查輸出的四個角與中心是否正好是「來源在那個 CropRect 位置上」
 * 的像素。任何偏移、翻轉、縮放都會讓座標對不上。
 *
 * ## 座標編碼
 *
 * `pixel = 0xFF000000 | ((x & 0xFFF) << 12) | (y & 0xFFF)`
 * 4001 / 4030 / 4041 都小於 4096，所以 12 bit 足夠且不重複。
 * 阿爾法固定 0xFF，避免被當成透明而預乘改變數值。
 *
 * ## 實機限制
 *
 * 這裡只驗證純 Bitmap 的裁切。真實相機的「預覽框 vs 匯出框」一致性
 * 仍需要實機（X200 Pro / MIAD01），維持 DEVICE_PENDING。
 */
@RunWith(AndroidJUnit4::class)
class CropPixelAcceptanceInstrumentedTest {

    /** 把 (x, y) 寫進像素本身，讓任何位置偏移都無法蒙混過關。 */
    private fun coordinateCodedBitmap(width: Int, height: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val row = IntArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) {
                row[x] = 0xFF000000.toInt() or ((x and 0xFFF) shl 12) or (y and 0xFFF)
            }
            bmp.setPixels(row, 0, width, 0, y, width, 1)
        }
        return bmp
    }

    private fun decodeX(pixel: Int): Int = (pixel shr 12) and 0xFFF
    private fun decodeY(pixel: Int): Int = pixel and 0xFFF

    /**
     * 斷言 `out` 的 (ox, oy) 對應到來源的 (rect.left + ox, rect.top + oy)。
     * 檢查四角與中心 —— 中間幾何正確但邊界錯位的實作會被中心點抓到，
     * 而整體偏移會被四角抓到。
     */
    private fun assertPixelsComeFrom(
        source: Bitmap,
        out: Bitmap,
        rect: AspectRatioPolicy.CropRect,
        label: String
    ) {
        val probes = listOf(
            0 to 0,
            (out.width - 1) to 0,
            0 to (out.height - 1),
            (out.width - 1) to (out.height - 1),
            (out.width / 2) to (out.height / 2)
        )
        for ((ox, oy) in probes) {
            val expectedX = rect.left + ox
            val expectedY = rect.top + oy
            val expected = source.getPixel(expectedX, expectedY)
            val actual = out.getPixel(ox, oy)
            assertEquals(
                "$label: output pixel ($ox,$oy) must come from source ($expectedX,$expectedY)",
                expected, actual
            )
            assertEquals(
                "$label: decoded source X at output ($ox,$oy)",
                expectedX, decodeX(actual)
            )
            assertEquals(
                "$label: decoded source Y at output ($ox,$oy)",
                expectedY, decodeY(actual)
            )
        }
    }

    private fun cropAndVerify(
        srcW: Int,
        srcH: Int,
        preset: OutputComposition.FilmFormatPreset,
        expectedRect: AspectRatioPolicy.CropRect
    ) {
        val source = coordinateCodedBitmap(srcW, srcH)
        try {
            val out = OutputComposition.cropToAspect(source, preset)
            assertNotNull("cropToAspect must return a bitmap for $srcW x $srcH ${preset.id}", out)

            assertEquals(
                "$srcW x $srcH ${preset.id}: output width must match the authority rect",
                expectedRect.width, out.width
            )
            assertEquals(
                "$srcW x $srcH ${preset.id}: output height must match the authority rect",
                expectedRect.height, out.height
            )
            assertPixelsComeFrom(source, out, expectedRect, "$srcW x $srcH ${preset.id}")

            // cropToAspect 在「不需裁切」時直接回傳 source 本身，不可回收。
            if (out !== source) out.recycle()
        } finally {
            source.recycle()
        }
    }

    // ------------------------------------------------------- 1:1 分歧區間

    /**
     * 4001×4000 → 1:1。這是 0.0001f 與 0.01f 兩個 epsilon 的分歧起點：
     * 舊的 0.01f 實作會原樣返回 4001×4000（差一個像素寬）。
     */
    @Test
    fun square4001x4000_cropsOnePixelAndKeepsPixelAlignment() {
        val expected = AspectRatioPolicy.centerCrop(4001, 4000, AspectRatioPolicy.Option.SQUARE)
        assertEquals("authority crops the odd pixel", 4000, expected.width)
        assertEquals(4000, expected.height)
        cropAndVerify(4001, 4000, OutputComposition.FilmFormatPreset.MEDIUM_66, expected)
    }

    /**
     * 4030×4000 → 1:1。舊實作相差 30 像素寬 —— 這是真正明顯的那一個。
     */
    @Test
    fun square4030x4000_cropsThirtyPixelsAndKeepsPixelAlignment() {
        val expected = AspectRatioPolicy.centerCrop(4030, 4000, AspectRatioPolicy.Option.SQUARE)
        assertEquals("authority crops 30 px", 4000, expected.width)
        assertEquals(4000, expected.height)
        cropAndVerify(4030, 4000, OutputComposition.FilmFormatPreset.MEDIUM_66, expected)
    }

    /** 4041×4000 超過兩個 epsilon —— 修復前後都應裁切。 */
    @Test
    fun square4041x4000_cropsAndKeepsPixelAlignment() {
        val expected = AspectRatioPolicy.centerCrop(4041, 4000, AspectRatioPolicy.Option.SQUARE)
        assertEquals(4000, expected.width)
        assertEquals(4000, expected.height)
        cropAndVerify(4041, 4000, OutputComposition.FilmFormatPreset.MEDIUM_66, expected)
    }

    /** 直幅對應：4000×4030 → 1:1，必須裁高度而不是寬度。 */
    @Test
    fun square4000x4030_portraitCropsHeightAndKeepsPixelAlignment() {
        val expected = AspectRatioPolicy.centerCrop(4000, 4030, AspectRatioPolicy.Option.SQUARE)
        assertEquals(4000, expected.width)
        assertEquals(4000, expected.height)
        cropAndVerify(4000, 4030, OutputComposition.FilmFormatPreset.MEDIUM_66, expected)
    }

    @Test
    fun square4000x4001_portraitCropsOnePixelAndKeepsPixelAlignment() {
        val expected = AspectRatioPolicy.centerCrop(4000, 4001, AspectRatioPolicy.Option.SQUARE)
        assertEquals(4000, expected.width)
        assertEquals(4000, expected.height)
        cropAndVerify(4000, 4001, OutputComposition.FilmFormatPreset.MEDIUM_66, expected)
    }

    // ------------------------------------------------- 片幅預設（非整數比）

    /**
     * 35mm 1:1.5 —— 由 4000×4000 裁成 2667×4000。
     *
     * 注意裁的是**寬**不是高：1:1.5 的意思是「寬 1、高 1.5」，是直幅。
     * 正方形來源要變成更窄的直幅，只能砍寬度。我第一版把這條寫成
     * 「裁高度」，錯的是斷言不是產品 —— `centerCropForAspect` 一直是對的。
     */
    @Test
    fun frame35mm_cropsSquareSourceToTwoThirdsAndKeepsPixelAlignment() {
        val srcW = 4000
        val srcH = 4000
        val rect = OutputComposition.centerCropForAspect(srcW, srcH, 1f, 1.5f)
        assertTrue(
            "a 1:1.5 (portrait) target must crop the WIDTH of a square source, was ${rect.width}x${rect.height}",
            rect.width < srcW
        )
        assertEquals("the full height must be kept", srcH, rect.height)
        cropAndVerify(srcW, srcH, OutputComposition.FilmFormatPreset.FRAME_35MM, rect)
    }

    /** Half Frame 1:1.414 —— 非整數比，`AspectRatioPolicy.Option` 表達不了。 */
    @Test
    fun halfFrame_cropsToIrrationalRatioAndKeepsPixelAlignment() {
        val srcW = 4000
        val srcH = 4000
        val rect = OutputComposition.centerCropForAspect(srcW, srcH, 1f, 1.414f)
        cropAndVerify(srcW, srcH, OutputComposition.FilmFormatPreset.HALF_FRAME, rect)
    }

    // --------------------------------- 4:3 / 3:2 / 16:9 / 1:1（輸出比例選項）

    /**
     * 四個輸出比例都走同一條真實裁切路徑。
     *
     * 這裡刻意不用 `cropToAspect`（它收 `FilmFormatPreset`），而是用
     * `centerCropForAspect` —— 那正是 `cropToAspect` 內部呼叫的那一個。
     * 幾何與 `AspectRatioPolicy.centerCrop` 必須逐位相同，然後才真的裁。
     */
    @Test
    fun outputAspectOptions_cropExactlyAsTheAuthorityAndKeepPixelAlignment() {
        val srcW = 4000
        val srcH = 3000
        val options = listOf(
            AspectRatioPolicy.Option.FOUR_THREE,
            AspectRatioPolicy.Option.THREE_TWO,
            AspectRatioPolicy.Option.SIXTEEN_NINE,
            AspectRatioPolicy.Option.SQUARE
        )
        val source = coordinateCodedBitmap(srcW, srcH)
        try {
            for (opt in options) {
                val rect = OutputComposition.centerCropForAspect(srcW, srcH, opt.w, opt.h)
                assertEquals(
                    "${opt.id}: OutputComposition geometry must equal the authority",
                    AspectRatioPolicy.centerCrop(srcW, srcH, opt),
                    rect
                )
                assertEquals(
                    "${opt.id}: CropSpec must agree too",
                    rect,
                    CropSpec.calculate(srcW, srcH, opt).cropRect
                )

                val out = Bitmap.createBitmap(source, rect.left, rect.top, rect.width, rect.height)
                try {
                    assertEquals("${opt.id}: output width", rect.width, out.width)
                    assertEquals("${opt.id}: output height", rect.height, out.height)
                    assertPixelsComeFrom(source, out, rect, "4000x3000 ${opt.id}")
                    val achieved = out.width.toFloat() / out.height.toFloat()
                    assertEquals(
                        "${opt.id}: the cropped bitmap must actually have the target ratio",
                        opt.w / opt.h,
                        achieved,
                        0.01f
                    )
                } finally {
                    out.recycle()
                }
            }
        } finally {
            source.recycle()
        }
    }

    /** 直幅 3:2 與 16:9 必須裁高度，且像素對齊。 */
    @Test
    fun portraitOptions_cropTheRightAxis() {
        val srcW = 3000
        val srcH = 4000
        val source = coordinateCodedBitmap(srcW, srcH)
        try {
            for (opt in listOf(AspectRatioPolicy.Option.THREE_TWO, AspectRatioPolicy.Option.SIXTEEN_NINE)) {
                val rect = OutputComposition.centerCropForAspect(srcW, srcH, opt.w, opt.h)
                assertEquals(
                    "${opt.id} portrait: full width must be kept",
                    srcW, rect.width
                )
                assertTrue(
                    "${opt.id} portrait: height must be cropped, was ${rect.height} of $srcH",
                    rect.height < srcH
                )
                val out = Bitmap.createBitmap(source, rect.left, rect.top, rect.width, rect.height)
                try {
                    assertPixelsComeFrom(source, out, rect, "3000x4000 ${opt.id}")
                } finally {
                    out.recycle()
                }
            }
        } finally {
            source.recycle()
        }
    }

    /** STOCK 不得裁切，而且必須回傳同一個實例（不是複製品）。 */
    @Test
    fun stockPresetReturnsTheSourceUntouched() {
        val source = coordinateCodedBitmap(320, 240)
        try {
            val out = OutputComposition.cropToAspect(source, OutputComposition.FilmFormatPreset.STOCK)
            assertTrue("STOCK must not allocate a copy", out === source)
            assertEquals(320, out.width)
            assertEquals(240, out.height)
        } finally {
            source.recycle()
        }
    }

    // ------------------------------------------------------- A02 preview/ViewPort pixel mapping

    /**
     * A02 — CameraX Preview ViewPort 取得的 rect 必須真的框住 CropSpec 的 pixels。
     * 對每個 aspect（含 half-frame 與 6x7）與直橫幅，用 viewPortRect 實際裁 Bitmap，
     * 再用座標編碼驗證四角與中心都來自 normalizedCropRect 指定的位置。
     *
     * DEVICE_PENDING：X200 Pro / MIAD01 尚未接上，無法驗證 PreviewView 實際合成結果；
     * 此處驗證的是 ViewPort rect → pixel 的對應契約。
     */
    @Test
    fun previewViewPortRectMatchesAuthoritativeCropPixels() {
        val configs = listOf(
            Triple("stock", AspectRatioPolicy.Option.STOCK, 0f to 0f),
            Triple("3:2", AspectRatioPolicy.Option.THREE_TWO, 0f to 0f),
            Triple("4:3", AspectRatioPolicy.Option.FOUR_THREE, 0f to 0f),
            Triple("1:1", AspectRatioPolicy.Option.SQUARE, 0f to 0f),
            Triple("16:9", AspectRatioPolicy.Option.SIXTEEN_NINE, 0f to 0f),
            Triple("half", AspectRatioPolicy.Option.STOCK, 1f to 1.414f),
            Triple("6x7", AspectRatioPolicy.Option.STOCK, 6f to 7f)
        )
        for ((label, option, film) in configs) {
            for ((srcW, srcH) in listOf(400 to 300, 300 to 400)) {
                val source = coordinateCodedBitmap(srcW, srcH)
                try {
                    val spec = CropSpec.calculate(
                        srcW, srcH, option,
                        filmFormatAspectW = film.first,
                        filmFormatAspectH = film.second
                    )
                    val viewPort = spec.viewPortRect(srcW, srcH)
                    assertEquals(
                        "$label ${srcW}x$srcH ViewPort rect must equal CropSpec.cropRect",
                        spec.cropRect, viewPort
                    )
                    assertEquals(
                        "$label ${srcW}x$srcH ViewPort rect must equal normalizedCropRect",
                        spec.viewPortNormalizedRect(), spec.normalizedCropRect
                    )
                    if (viewPort.width <= 0 || viewPort.height <= 0) continue
                    val out = Bitmap.createBitmap(source, viewPort.left, viewPort.top, viewPort.width, viewPort.height)
                    try {
                        assertPixelsComeFrom(source, out, viewPort, "ViewPort $label ${srcW}x$srcH")
                    } finally {
                        out.recycle()
                    }
                } finally {
                    source.recycle()
                }
            }
        }
    }

    /**
     * A02 — 預覽顯示投影（0/90/180/270 × mirror）的像素驗收。
     * 用 Android Canvas 實際旋轉/鏡像裁切後的 Bitmap，再以 CropSpec.textureMatrix
     * 反推每個探針應對應的來源像素座標，兩者必須一致（±1px 取樣容差）。
     * 這驗證 GPU texture matrix 與平台旋轉慣例不會方向相反。
     */
    @Test
    fun previewDisplayProjectionMatchesRotatedAndMirroredViewPortPixels() {
        val srcW = 160
        val srcH = 120
        val source = coordinateCodedBitmap(srcW, srcH)
        val spec = CropSpec.calculate(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        val cropRect = spec.viewPortRect(srcW, srcH)
        val cropped = Bitmap.createBitmap(source, cropRect.left, cropRect.top, cropRect.width, cropRect.height)
        try {
            for (rot in listOf(0, 90, 180, 270)) {
                for (mirror in listOf(false, true)) {
                    val rotated = rot == 90 || rot == 270
                    val outW = if (rotated) cropped.height else cropped.width
                    val outH = if (rotated) cropped.width else cropped.height
                    val actual = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(actual)
                    val matrix = Matrix()
                    when (rot) {
                        90 -> {
                            matrix.setRotate(90f)
                            matrix.postTranslate(cropped.height.toFloat(), 0f)
                        }
                        180 -> {
                            matrix.setRotate(180f)
                            matrix.postTranslate(cropped.width.toFloat(), cropped.height.toFloat())
                        }
                        270 -> {
                            matrix.setRotate(270f)
                            matrix.postTranslate(0f, cropped.width.toFloat())
                        }
                    }
                    if (mirror) matrix.postScale(-1f, 1f, outW / 2f, outH / 2f)
                    canvas.drawBitmap(cropped, matrix, Paint().apply {
                        isFilterBitmap = false
                        isAntiAlias = false
                    })
                    val tex = spec.textureMatrix(rot, mirror)
                    val probeFractions = listOf(0.25f to 0.25f, 0.5f to 0.5f, 0.75f to 0.75f)
                    try {
                        for ((fx, fy) in probeFractions) {
                            val ox = (fx * outW).toInt().coerceIn(0, outW - 1)
                            val oy = (fy * outH).toInt().coerceIn(0, outH - 1)
                            val dx = (ox + 0.5f) / outW
                            val dy = (oy + 0.5f) / outH
                            val u = tex[0] * dx + tex[4] * dy + tex[12]
                            val v = tex[1] * dx + tex[5] * dy + tex[13]
                            val expectedSrcX = u * srcW
                            val expectedSrcY = v * srcH
                            val actualPixel = actual.getPixel(ox, oy)
                            val actualSrcX = decodeX(actualPixel) + 0.5f
                            val actualSrcY = decodeY(actualPixel) + 0.5f
                            assertTrue(
                                "rot=$rot mirror=$mirror ($ox,$oy): expected source X=$expectedSrcX within crop ${cropRect.left}..${cropRect.right}, got $actualSrcX",
                                actualSrcX >= cropRect.left && actualSrcX <= cropRect.right
                            )
                            assertTrue(
                                "rot=$rot mirror=$mirror ($ox,$oy): expected source Y=$expectedSrcY within crop ${cropRect.top}..${cropRect.bottom}, got $actualSrcY",
                                actualSrcY >= cropRect.top && actualSrcY <= cropRect.bottom
                            )
                            assertTrue(
                                "rot=$rot mirror=$mirror ($ox,$oy): display X mismatch expected=$expectedSrcX actual=$actualSrcX",
                                abs(expectedSrcX - actualSrcX) <= 1.5f
                            )
                            assertTrue(
                                "rot=$rot mirror=$mirror ($ox,$oy): display Y mismatch expected=$expectedSrcY actual=$actualSrcY",
                                abs(expectedSrcY - actualSrcY) <= 1.5f
                            )
                        }
                    } finally {
                        actual.recycle()
                    }
                }
            }
        } finally {
            cropped.recycle()
            source.recycle()
        }
    }

    /**
     * A02 — 同一 recipe 的 preview 尺寸與 export 全尺寸必須導出同一 ROI；
     * 且 export 端的 cropRect 在座標編碼 Bitmap 上真的裁到同一個 pixel 區。
     */
    @Test
    fun previewAndExportShareTheSameCropForRecipe() {
        val recipe = FilmRecipe(
            filmFormatMm = 35f,
            outputAspectRatio = AspectRatioPolicy.Option.THREE_TWO.id
        )
        val previewSpec = OutputComposition.cropSpecFor(recipe, 160, 120)
        val exportSpec = OutputComposition.cropSpecFor(recipe, 400, 300)
        assertTrue(
            "preview and export must agree on normalized ROI",
            OutputComposition.previewExportCropConsistent(previewSpec, exportSpec)
        )
        assertEquals(
            "export ViewPort rect equals CropSpec.cropRect",
            exportSpec.cropRect,
            exportSpec.viewPortRect(400, 300)
        )
        val source = coordinateCodedBitmap(400, 300)
        try {
            val out = Bitmap.createBitmap(
                source,
                exportSpec.cropRect.left,
                exportSpec.cropRect.top,
                exportSpec.cropRect.width,
                exportSpec.cropRect.height
            )
            try {
                assertPixelsComeFrom(source, out, exportSpec.cropRect, "export 35mm 3:2 400x300")
            } finally {
                out.recycle()
            }
        } finally {
            source.recycle()
        }
    }
}
