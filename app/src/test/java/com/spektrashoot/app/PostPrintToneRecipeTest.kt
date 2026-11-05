package com.spektrashoot.app

import com.spektrashoot.app.finish.PostPrintTone
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.2-A 資料正確性：Post-Print Tone 必須「非破壞式」——
 * 存進 Recipe / Frame Snapshot，但不讓 Native 負片或印相 Session 失效。
 */
class PostPrintToneRecipeTest {

    @Test
    fun toneSurvivesRecipeJsonRoundTrip() {
        val tone = PostPrintTone(brightness = 0.25f, contrast = -0.1f)
        val recipe = FilmRecipe(recipeName = "Tone test").copy(
            postPrintToneJson = tone.toJsonString()
        )
        val restored = FilmRecipe.fromJsonString(recipe.toJsonString())
        assertEquals(0.25f, PostPrintTone.fromJsonString(restored.postPrintToneJson).brightness, 1e-4f)
        assertEquals(-0.1f, PostPrintTone.fromJsonString(restored.postPrintToneJson).contrast, 1e-4f)
    }

    @Test
    fun oldRecipeWithoutToneLoadsAsNeutral() {
        // 模擬 schema 5 之前沒有 postPrintToneJson 的舊配方。
        val legacy = """{"schemaVersion":5,"recipeName":"Legacy","filmProfileId":"kodak_portra_400"}"""
        val restored = FilmRecipe.fromJsonString(legacy)
        assertEquals("", restored.postPrintToneJson)
        assertTrue(com.spektrashoot.app.finish.PostPrintTonePolicy.isNeutral(
            PostPrintTone.fromJsonString(restored.postPrintToneJson)
        ))
    }

    @Test
    fun brightnessOnlyChangeDoesNotInvalidateImagingFingerprint() {
        // 這是 R9.2 最關鍵的不變式：拖亮度 slider 不該觸發 SPECTRAL 重新顯影。
        val base = FilmRecipe(recipeName = "Base")
        val toned = base.copy(postPrintToneJson = PostPrintTone(brightness = 0.8f).toJsonString())
        assertEquals(base.imagingFingerprint(), toned.imagingFingerprint())
    }

    @Test
    fun brightnessOnlyChangeDoesNotInvalidateFilmFingerprint() {
        // 負片（Film Development）也不該因顯示域調整而重算。
        val base = FilmRecipe(recipeName = "Base")
        val toned = base.copy(postPrintToneJson = PostPrintTone(shadows = 0.6f).toJsonString())
        assertEquals(base.filmFingerprint(), toned.filmFingerprint())
    }

    @Test
    fun realFilmParameterStillChangesFingerprint() {
        // 對照組：底片側參數改變確實要使快取失效（避免把不變式寫成「永不失效」）。
        val base = FilmRecipe(recipeName = "Base")
        val changed = base.copy(filmExposureEV = 1.0f)
        assertNotEquals(base.imagingFingerprint(), changed.imagingFingerprint())
        assertNotEquals(base.filmFingerprint(), changed.filmFingerprint())
    }

    @Test
    fun schemaVersionIsSix() {
        assertEquals(6, FilmRecipe.SCHEMA_VERSION)
    }
}
