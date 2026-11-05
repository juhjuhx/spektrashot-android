package com.spektrashoot.app

import com.spektrashoot.app.finish.PostPrintTone
import com.spektrashoot.app.finish.PostPrintTonePolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.2-A — 非破壞式 Post-Print Tone。
 *
 * 這些測試只驗證純 Kotlin 的色調運算（不依賴 Android Bitmap），
 * 因為它是「對已顯影的 sRGB 成片做的顯示域色調」，不是重新跑 SpektraLab。
 */
class PostPrintTonePolicyTest {

    private fun argb(r: Int, g: Int, b: Int, a: Int = 255) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun r(c: Int) = (c shr 16) and 0xff
    private fun g(c: Int) = (c shr 8) and 0xff
    private fun b(c: Int) = c and 0xff
    private fun a(c: Int) = (c shr 24) and 0xff

    @Test
    fun defaultToneIsNeutral() {
        assertTrue(PostPrintTonePolicy.isNeutral(PostPrintTone()))
    }

    @Test
    fun identityCurveIsStillNeutral() {
        // 均勻直線 = 不改變曲線，視為中性（避免無謂的 Bitmap 複製）。
        val t = PostPrintTone(curvePoints = listOf(0f, 0.25f, 0.5f, 0.75f, 1f))
        assertTrue(PostPrintTonePolicy.isNeutral(t))
    }

    @Test
    fun nonZeroParameterIsNotNeutral() {
        assertFalse(PostPrintTonePolicy.isNeutral(PostPrintTone(brightness = 0.1f)))
        assertFalse(PostPrintTonePolicy.isNeutral(PostPrintTone(contrast = -0.2f)))
    }

    @Test
    fun neutralToneReturnsIdenticalPixel() {
        val src = argb(30, 90, 200)
        val out = PostPrintTonePolicy.applyToArgb(src, PostPrintTone())
        assertEquals(src, out)
    }

    @Test
    fun clampToneBoundsEveryParameter() {
        val wild = PostPrintTone(
            exposure = 9f, brightness = -9f, contrast = 4f,
            highlights = -3f, shadows = 3f, whites = 9f, blacks = -9f,
            saturation = 4f, vibrance = -4f, temperature = 9f, tint = -9f,
            curvePoints = listOf(-0.5f, 2f)
        )
        val c = PostPrintTonePolicy.clampTone(wild)
        assertEquals(2f, c.exposure, 1e-4f)
        assertEquals(-1f, c.brightness, 1e-4f)
        assertEquals(1f, c.contrast, 1e-4f)
        assertEquals(-1f, c.highlights, 1e-4f)
        assertEquals(1f, c.shadows, 1e-4f)
        assertEquals(1f, c.whites, 1e-4f)
        assertEquals(-1f, c.blacks, 1e-4f)
        assertEquals(1f, c.saturation, 1e-4f)
        assertEquals(-1f, c.vibrance, 1e-4f)
        assertEquals(1f, c.temperature, 1e-4f)
        assertEquals(-1f, c.tint, 1e-4f)
        // 曲線控制點被限制在 0..1 且單調不減。
        c.curvePoints.forEach { v -> assertTrue(v >= 0f && v <= 1f) }
        for (i in 1 until c.curvePoints.size) {
            assertTrue(c.curvePoints[i] >= c.curvePoints[i - 1])
        }
    }

    @Test
    fun identityCurveLutIsMonotoneIdentity() {
        val lut = PostPrintTonePolicy.curveLut(emptyList())
        assertEquals(256, lut.size)
        for (i in 0..255) {
            assertEquals(i, lut[i])
            if (i > 0) assertTrue(lut[i] >= lut[i - 1])
        }
    }

    @Test
    fun positiveBrightnessLiftsMidGrayAndDoesNotWrapWhite() {
        val mid = argb(128, 128, 128)
        val lifted = PostPrintTonePolicy.applyToArgb(mid, PostPrintTone(brightness = 0.2f))
        assertTrue(r(lifted) > 128)
        val white = argb(255, 255, 255)
        val clipped = PostPrintTonePolicy.applyToArgb(white, PostPrintTone(brightness = 0.2f))
        assertEquals(255, r(clipped)) // 不溢位回捲成 0
    }

    @Test
    fun positiveContrastPushesDarkDarkerAndLightLighter() {
        val t = PostPrintTone(contrast = 0.5f)
        val dark = PostPrintTonePolicy.applyToArgb(argb(64, 64, 64), t)
        val light = PostPrintTonePolicy.applyToArgb(argb(192, 192, 192), t)
        assertTrue(r(dark) < 64)
        assertTrue(r(light) > 192)
    }

    @Test
    fun exposureGainBrightensAndDarkens() {
        val base = argb(100, 100, 100)
        val up = PostPrintTonePolicy.applyToArgb(base, PostPrintTone(exposure = 1f))
        val down = PostPrintTonePolicy.applyToArgb(base, PostPrintTone(exposure = -1f))
        assertTrue(r(up) > 100)
        assertTrue(r(down) < 100)
    }

    @Test
    fun saturationMinusOneProducesGray() {
        val t = PostPrintTone(saturation = -1f)
        val out = PostPrintTonePolicy.applyToArgb(argb(200, 40, 90), t)
        assertEquals(r(out), g(out))
        assertEquals(g(out), b(out))
    }

    @Test
    fun grayStaysGrayUnderSaturation() {
        val out = PostPrintTonePolicy.applyToArgb(argb(120, 120, 120), PostPrintTone(saturation = 0.8f))
        assertEquals(r(out), g(out))
        assertEquals(g(out), b(out))
    }

    @Test
    fun warmTemperatureRaisesRedAboveBlue() {
        val out = PostPrintTonePolicy.applyToArgb(
            argb(128, 128, 128), PostPrintTone(temperature = 1f)
        )
        assertTrue(r(out) > b(out))
    }

    @Test
    fun positiveShadowsLiftsDarkMoreThanBright() {
        val t = PostPrintTone(shadows = 1f)
        val dDark = r(PostPrintTonePolicy.applyToArgb(argb(40, 40, 40), t)) - 40
        val dBright = r(PostPrintTonePolicy.applyToArgb(argb(220, 220, 220), t)) - 220
        assertTrue(dDark > dBright)
    }

    @Test
    fun negativeHighlightsPullsBrightMoreThanDark() {
        val t = PostPrintTone(highlights = -1f)
        val dDark = r(PostPrintTonePolicy.applyToArgb(argb(40, 40, 40), t)) - 40
        val dBright = r(PostPrintTonePolicy.applyToArgb(argb(220, 220, 220), t)) - 220
        assertTrue(dBright < dDark)
    }

    @Test
    fun applyToPixelsPreservesAlphaAndLength() {
        val px = intArrayOf(argb(10, 20, 30, 200), argb(200, 100, 50, 128))
        val out = PostPrintTonePolicy.applyToPixels(px, PostPrintTone(brightness = 0.1f))
        assertEquals(px.size, out.size)
        assertEquals(200, a(out[0]))
        assertEquals(128, a(out[1]))
        assertNotSame(px, out)
    }

    @Test
    fun jsonRoundTripPreservesAllFields() {
        val t = PostPrintTone(
            exposure = 0.3f, brightness = -0.1f, contrast = 0.2f,
            highlights = -0.4f, shadows = 0.5f, whites = 0.1f, blacks = -0.2f,
            saturation = 0.25f, vibrance = 0.15f, temperature = -0.3f, tint = 0.1f,
            curvePoints = listOf(0f, 0.2f, 0.55f, 1f)
        )
        val restored = PostPrintTone.fromJsonString(t.toJsonString())
        assertEquals(t.exposure, restored.exposure, 1e-4f)
        assertEquals(t.brightness, restored.brightness, 1e-4f)
        assertEquals(t.contrast, restored.contrast, 1e-4f)
        assertEquals(t.curvePoints.size, restored.curvePoints.size)
        for (i in t.curvePoints.indices) {
            assertEquals(t.curvePoints[i], restored.curvePoints[i], 1e-4f)
        }
    }

    @Test
    fun fromJsonHandlesNullBlankAndGarbageAsNeutral() {
        assertTrue(PostPrintTonePolicy.isNeutral(PostPrintTone.fromJsonString(null)))
        assertTrue(PostPrintTonePolicy.isNeutral(PostPrintTone.fromJsonString("")))
        assertTrue(PostPrintTonePolicy.isNeutral(PostPrintTone.fromJsonString("{not json")))
    }
}
