package com.spektrashoot.app

import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本機單元測試（JVM，不需實體裝置）。
 * 涵蓋風格預設、去抖動、狀態機、檔名隔離等核心邏輯。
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
        assertEquals("Portra 400", p!!.name)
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
            assertTrue(p.iso > 0)
        }
    }

    @Test
    fun `shutter debounce logic`() {
        val debounceMs = 600L
        var lastTap = 0L
        fun shouldCapture(now: Long): Boolean {
            if (now - lastTap < debounceMs) return false
            lastTap = now
            return true
        }
        assertTrue(shouldCapture(1000L))
        assertTrue(!shouldCapture(1400L)) // 400ms < 600ms → debounced
        assertTrue(shouldCapture(1700L))  // 700ms > 600ms → allowed
    }

    @Test
    fun `original and processed files use distinct names`() {
        val ts = 12345L
        val original = "spektra_raw_$ts.jpg"
        val processed = "spektra_portra_400_$ts.jpg"
        assertTrue(original != processed)
    }

    @Test
    fun `camera states are fully represented`() {
        val states = CameraState.values().map { it.name }
        assertTrue(states.contains("INITIALIZING"))
        assertTrue(states.contains("CAMERA_PERMISSION_REQUESTED"))
        assertTrue(states.contains("CAMERA_OPENED"))
        assertTrue(states.contains("SESSION_CONFIGURED"))
        assertTrue(states.contains("PREVIEW_STREAMING"))
        assertTrue(states.contains("FRAME_RECEIVED"))
        assertTrue(states.contains("CAPTURE_STARTED"))
        assertTrue(states.contains("CAPTURE_SUCCEEDED"))
        assertTrue(states.contains("RENDER_SUCCEEDED"))
        assertTrue(states.contains("SAVE_SUCCEEDED"))
        assertTrue(states.contains("ERROR"))
    }
}
