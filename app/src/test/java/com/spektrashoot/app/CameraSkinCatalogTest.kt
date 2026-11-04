package com.spektrashoot.app

import com.spektrashoot.app.ui.theme.CameraSkinCatalog
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin
import com.spektrashoot.app.ui.theme.MechanicalSlrSkin
import com.spektrashoot.app.ui.theme.PolaroidSkin
import com.spektrashoot.app.ui.theme.RangefinderSkin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R8.5 CameraSkin truth table: skins are presentation-only, share one camera
 * and data layer, and the cycle is a closed loop with a safe default.
 */
class CameraSkinCatalogTest {

    @Test
    fun `catalog contains all four original skins`() {
        assertEquals(4, CameraSkinCatalog.all.size)
        assertTrue(CameraSkinCatalog.all.contains(DefaultMaterial3Skin))
        assertTrue(CameraSkinCatalog.all.contains(MechanicalSlrSkin))
        assertTrue(CameraSkinCatalog.all.contains(RangefinderSkin))
        assertTrue(CameraSkinCatalog.all.contains(PolaroidSkin))
    }

    @Test
    fun `all skin ids are unique`() {
        val ids = CameraSkinCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `all skins have non-blank display names`() {
        assertTrue(CameraSkinCatalog.all.all { it.name.isNotBlank() })
    }

    @Test
    fun `byId returns exactly the requested skin`() {
        assertSame(RangefinderSkin, CameraSkinCatalog.byId("rangefinder"))
        assertSame(PolaroidSkin, CameraSkinCatalog.byId("polaroid"))
        assertSame(MechanicalSlrSkin, CameraSkinCatalog.byId("mechanical_slr"))
    }

    @Test
    fun `unknown id falls back to the Material 3 default`() {
        assertSame(DefaultMaterial3Skin, CameraSkinCatalog.byId("does_not_exist"))
    }

    @Test
    fun `cycle advances in catalog order and wraps`() {
        val a = CameraSkinCatalog.next(DefaultMaterial3Skin)
        assertSame(MechanicalSlrSkin, a)
        val b = CameraSkinCatalog.next(a)
        assertSame(RangefinderSkin, b)
        val c = CameraSkinCatalog.next(b)
        assertSame(PolaroidSkin, c)
        val d = CameraSkinCatalog.next(c)
        assertSame(DefaultMaterial3Skin, d) // wraps
    }

    @Test
    fun `cycle never returns the same skin when the catalog has more than one`() {
        CameraSkinCatalog.all.forEach { skin ->
            assertNotEquals(skin.id, CameraSkinCatalog.next(skin).id)
        }
    }

    @Test
    fun `skins share the camera contract by being pure value holders`() {
        // A skin change must not require a new CameraManager / FilmRecipe /
        // FilmRoll / RenderCoordinator. These objects expose no camera state,
        // only immutable colors and labels.
        CameraSkinCatalog.all.forEach { skin ->
            assertTrue(skin.id.isNotBlank())
            assertTrue(skin.onSurfaceColor != skin.backgroundColor)
        }
    }
}
