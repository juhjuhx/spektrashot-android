package com.spektrashoot.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class FilmRollPresetCatalogueTest {

    @Test
    fun `135 36 frame preset keeps standard format and capacity`() {
        val preset = FilmRollPresetCatalogue.byId("135_36")

        assertNotNull(preset)
        assertEquals("35mm", preset!!.filmFormat)
        assertEquals(36, preset.defaultCapacity)
        assertEquals(35.0f, preset.filmFormatMm, 0.001f)
    }

    @Test
    fun `120 6x6 preset keeps twelve frame capacity and physical format`() {
        val preset = FilmRollPresetCatalogue.byId("120_6x6_12")

        assertNotNull(preset)
        assertEquals("6x6", preset!!.filmFormat)
        assertEquals(12, preset.defaultCapacity)
        assertEquals(56.0f, preset.filmFormatMm, 0.001f)
    }

    @Test
    fun `picker catalogue exposes both required roll presets`() {
        assertEquals("135_36", FilmRollPresetCatalogue.all.first { it.id == "135_36" }.id)
        assertEquals("120_6x6_12", FilmRollPresetCatalogue.all.first { it.id == "120_6x6_12" }.id)
    }
}
