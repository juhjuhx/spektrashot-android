package com.spektrashoot.app.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmRecipePostPrintToneTest {

    @Test
    fun `post print controls survive recipe json round trip`() {
        val tone = PostPrintTone(
            exposureEv = 1.25f,
            brightness = -0.2f,
            contrast = 0.4f,
            highlights = 0.3f,
            shadows = -0.1f,
            whites = 0.2f,
            blacks = -0.3f,
            saturation = 0.15f,
            vibrance = 0.5f,
            temperature = -0.25f,
            tint = 0.1f
        )
        val recipe = FilmRecipe(postPrintTone = tone)
        val restored = FilmRecipe.fromJsonString(recipe.toJsonString())

        assertEquals(6, FilmRecipe.SCHEMA_VERSION)
        assertEquals(tone, restored.postPrintTone)
    }

    @Test
    fun `old recipes default to a neutral post print stage`() {
        val restored = FilmRecipe.fromJsonString(JSONObject().put("schemaVersion", 5).toString())
        assertEquals(PostPrintTone.DEFAULT, restored.postPrintTone)
    }

    @Test
    fun `post print controls do not invalidate native film or print renders`() {
        val base = FilmRecipe()
        val toned = base.copy(postPrintTone = PostPrintTone(exposureEv = 1f, saturation = -0.5f))

        assertEquals(base.imagingFingerprint(), toned.imagingFingerprint())
        assertEquals(base.filmFingerprint(), toned.filmFingerprint())
    }

    @Test
    fun `malformed persisted ranges are clamped before rendering`() {
        val tone = PostPrintTone.fromJsonObject(
            JSONObject()
                .put("exposureEv", 99)
                .put("brightness", -9)
                .put("tint", 9)
        )

        assertEquals(5f, tone.exposureEv)
        assertEquals(-1f, tone.brightness)
        assertEquals(1f, tone.tint)
    }
}
