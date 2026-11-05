package com.spektrashoot.app

import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.1 — 證明「畫幅切換」真的會改變輸出，而不是文字控制。
 *
 * 這些測試只依賴純 Kotlin 政策與 FilmRecipe（org.json 已在 classpath），
 * 不碰 Android Bitmap，故可在 JVM 跑。Android 端 OutputComposition.compose()
 * 以同一個 [AspectRatioPolicy.centerCrop] 的結果做 Bitmap.createBitmap。
 */
class AspectRatioCompositionTest {

    private fun recipe(ratioId: String) = FilmRecipe(
        filmFormatMm = 35.0f, // 35mm → FRAME_35MM preset (1:1.5)
        outputAspectRatio = ratioId,
        filmEdge = false,
        dateImprint = false,
        borderStyle = "none",
        frameNumberOverlay = false
    )

    @Test fun `square output really crops a 4_3 source to 1_1`() {
        val r = recipe("1:1")
        val crop = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.fromId(r.outputAspectRatio))
        assertEquals(3024, crop.width)
        assertEquals(3024, crop.height)
        assertTrue(crop.width < 4032) // 真的裁掉像素，不是只改文字
    }

    @Test fun `3_2 output really crops a 4_3 source`() {
        val r = recipe("3:2")
        val crop = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.fromId(r.outputAspectRatio))
        assertEquals(4032, crop.width)
        assertEquals(2688, crop.height)
        assertTrue(crop.height < 3024)
    }

    @Test fun `stock output does not crop`() {
        val r = recipe("stock")
        val crop = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.fromId(r.outputAspectRatio))
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 4032, 3024), crop)
    }

    @Test fun `4_3 and 16_9 go through native cameraX and need no output crop`() {
        assertFalse(AspectRatioPolicy.needsOutputCrop(AspectRatioPolicy.Option.FOUR_THREE))
        assertFalse(AspectRatioPolicy.needsOutputCrop(AspectRatioPolicy.Option.SIXTEEN_NINE))
        assertEquals(0, AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.FOUR_THREE))
        assertEquals(1, AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.SIXTEEN_NINE))
    }

    @Test fun `aspect choice is persisted in recipe JSON snapshot`() {
        val r = recipe("1:1")
        val json = r.toJsonString()
        assertTrue(json.contains("\"outputAspectRatio\":\"1:1\""))
        assertEquals("1:1", FilmRecipe.fromJsonString(json).outputAspectRatio)
    }

    @Test fun `old recipe without aspect field loads as stock (backward compatible)`() {
        val legacy = """{"schemaVersion":4,"recipeName":"Legacy","filmFormatMm":35.0}"""
        assertEquals("stock", FilmRecipe.fromJsonString(legacy).outputAspectRatio)
    }

    @Test fun `aspect choice is independent from film physical format`() {
        // 6x6 底片（filmFormatMm=56）仍可選 16:9 輸出；兩者不互相覆寫。
        val r = FilmRecipe(filmFormatMm = 56.0f, outputAspectRatio = "16:9")
        assertEquals(56.0f, r.filmFormatMm, 0.001f)
        assertEquals("16:9", r.outputAspectRatio)
    }
}
