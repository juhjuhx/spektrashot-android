package com.spektrashoot.app.ui.state

import com.spektrashoot.app.model.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineDisplayPolicyTest {

    @Test
    fun darkroomHeaderUsesActualRenderEngineNotRequested() {
        // runtime fallback 成 FAST 後，即使 activeEngine 仍是 SPECTRAL，標題也只能寫 FAST。
        assertEquals("FAST 快顯", EngineDisplayPolicy.darkroomEngineLabel(EngineType.FAST))
        assertEquals("完整光譜", EngineDisplayPolicy.darkroomEngineLabel(EngineType.SPECTRAL))
    }

    @Test
    fun cameraBadgeRefusesSpectralWhenVulkanUnavailable() {
        assertEquals(
            EngineType.FAST,
            EngineDisplayPolicy.cameraSelectorEngine(EngineType.SPECTRAL, vulkanAvailable = false)
        )
        assertEquals("FAST", EngineDisplayPolicy.cameraSelectorLabel(EngineType.SPECTRAL, vulkanAvailable = false))
        assertFalse(EngineDisplayPolicy.isSpectralBadge(EngineType.SPECTRAL, vulkanAvailable = false))
    }

    @Test
    fun cameraBadgeShowsSpectralOnlyWhenAvailableAndRequested() {
        assertEquals(
            EngineType.SPECTRAL,
            EngineDisplayPolicy.cameraSelectorEngine(EngineType.SPECTRAL, vulkanAvailable = true)
        )
        assertEquals("SPECTRAL", EngineDisplayPolicy.cameraSelectorLabel(EngineType.SPECTRAL, vulkanAvailable = true))
        assertTrue(EngineDisplayPolicy.isSpectralBadge(EngineType.SPECTRAL, vulkanAvailable = true))
        assertEquals(
            EngineType.FAST,
            EngineDisplayPolicy.cameraSelectorEngine(EngineType.FAST, vulkanAvailable = true)
        )
        assertFalse(EngineDisplayPolicy.isSpectralBadge(EngineType.FAST, vulkanAvailable = true))
    }
}
