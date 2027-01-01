package com.spektrashoot.app.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** vc91-C：選中的強度必須真的進 FAST 匯出/預覽，且舊回呼不得完成新請求。 */
class RenderStrengthWiringTest {

    private fun repoText(rel: String): String {
        val candidates = listOf(rel, "../$rel", "../../$rel")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText().replace("\r\n", "\n") }
            ?: error("repo file not found: $rel (cwd=${File(".").absolutePath})")
    }

    @Test
    fun renderCoordinatorUsesRecipeFilmStrengthForFastExportAndPreview() {
        val rc = repoText("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        val export = rc.substringAfter("fun renderExport(")
        assertTrue(
            "FAST export must apply the selected recipe strength",
            export.contains("customStrength = recipe.filmStrength")
        )
        assertFalse(
            "FAST export must not hardcode strength 1.0",
            export.contains("customStrength = 1.0f")
        )
        assertTrue(
            "FAST preview fallback must apply the selected recipe strength",
            rc.contains("GlesFilmRenderer.applyFilmOutcome(fallbackBitmap, preset, recipe.filmStrength)")
        )
        assertFalse(
            "FAST preview fallback must not hardcode strength 1.0",
            rc.contains("GlesFilmRenderer.applyFilmOutcome(fallbackBitmap, preset, 1.0f)")
        )
    }

    @Test
    fun staleOrCancelledExportCallbackIsSuppressedAtTheSource() {
        val rc = repoText("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        val export = rc.substringAfter("fun renderExport(")
        val guarded = Regex("if \\(requestId == requestCounter\\.get\\(\\)\\) \\{").findAll(export).count()
        assertTrue("export completion callbacks must be requestId-guarded (found $guarded)", guarded >= 2)
        assertTrue(
            "final export callback must be inside a requestId guard",
            export.contains("if (requestId == requestCounter.get()) {\n                    onComplete(success, usedEngine, elapsed, errorMsg, usedTier)")
        )
    }
}
