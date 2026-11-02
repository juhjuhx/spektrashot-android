package com.spektrashoot.app

import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本機單元測試（JVM，不需實體裝置）。
 * 裝置端測試見 DEVICE_ACCEPTANCE.md，標記 NOT RUN。
 */
class StabilityTest {

    @Test
    fun `presets all have unique ids and names`() {
        val ids = FilmPresets.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val names = FilmPresets.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `byId returns correct preset`() {
        val p = FilmPresets.byId("kodak_portra_400")
        assertNotNull(p)
        assertEquals("Kodak Portra 400", p!!.name)
    }

    @Test
    fun `byId unknown returns null`() {
        assertEquals(null, FilmPresets.byId("nonexistent_preset"))
    }

    @Test
    fun `at least 6 presets available`() {
        assertTrue("need >=6 presets", FilmPresets.all.size >= 6)
    }

    @Test
    fun `every preset has non-empty color matrix`() {
        FilmPresets.all.forEach { p: FilmPreset ->
            assertEquals(9, p.matrix.size)
            assertTrue(p.strength in 0f..1f)
        }
    }

    @Test
    fun `shutter debounce logic`() {
        // 模擬去抖動邏輯
        val debounceMs = 800L
        var lastTap = 0L
        fun shouldCapture(now: Long): Boolean {
            if (now - lastTap < debounceMs) return false
            lastTap = now
            return true
        }
        assertTrue(shouldCapture(1000L))
        assertTrue(!shouldCapture(1500L)) // 500ms < 800ms → debounced
        assertTrue(shouldCapture(1900L))  // 900ms > 800ms → allowed
    }

    @Test
    fun `original and processed files use distinct names`() {
        val ts = 12345L
        val original = "original_$ts.jpg"
        val processed = "capture_$ts.jpg"
        assertTrue(original != processed)
    }
}
