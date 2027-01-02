package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** vc91-C：即時預覽（FAST/native）與最終渲染（FAST/FULL）狀態分離，且選中底片/強度真的送到兩條路徑。 */
class ViewModelRenderSeparationTest {

    private fun repoText(rel: String): String {
        val candidates = listOf(rel, "../$rel", "../../$rel")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: error("repo file not found: $rel (cwd=${File(".").absolutePath})")
    }

    private fun bodyOf(src: String, signature: String): String {
        val start = src.indexOf(signature)
        assertTrue("missing $signature", start >= 0)
        return src.substring(start, src.indexOf("\n    private fun ", start + 1).let {
            if (it < 0) src.indexOf("\n    fun ", start + 1) else it
        }.let { if (it < 0) src.length else it })
    }

    @Test
    fun previewKeyDependsOnSelectedPresetStrengthAndRollButNotRequestedFinalEngine() {
        val vm = repoText("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val keyBody = vm.substringAfter("private fun previewKeyFor(")
            .substringBefore("private val livePreviewSink")
        assertTrue(keyBody.contains("LiveFilmPreview.filmGeneration("))
        assertTrue(keyBody.contains("currentPreset, customStrength, EngineType.FAST"))
        assertFalse("toggleEngineType must not invalidate live preview frames", keyBody.contains("activeEngine"))
        assertTrue(keyBody.contains("currentRoll?.rollId ?: captureMode.name"))
    }

    @Test
    fun toggleEngineOnlyChangesFinalEngineAndNeverClaimsARenderHappened() {
        val vm = repoText("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val toggle = bodyOf(vm, "fun toggleEngineType() {")
        assertTrue(toggle.contains("currentRecipe = currentRecipe.copy(engineType = activeEngine)"))
        assertFalse("toggling engine is not a render result", toggle.contains("lastRenderEngine"))
        val cancel = bodyOf(vm, "fun cancelCurrentRender() {")
        assertFalse("cancelling is not a render result", cancel.contains("lastRenderEngine"))
        assertTrue(
            "before any render the final engine must not come from Vulkan probe/requested engine",
            vm.contains("var lastRenderEngine: EngineType by mutableStateOf(EngineType.FAST)")
        )
    }

    @Test
    fun selectedStrengthReachesRecipeAndInvalidatesOlderPreviewFrames() {
        val vm = repoText("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val update = bodyOf(vm, "fun updateStrength(strength: Float) {")
        assertTrue(update.contains("currentRecipe = currentRecipe.copy(filmStrength = clamped)"))
        assertTrue(update.contains("invalidateLivePreviewFrames()"))

        val stock = vm.substringAfter("fun selectFilmStock(stock: FilmStock) {")
            .substringBefore("\n    fun selectPreset(")
        assertTrue(stock.contains("filmStrength = selection.recipe.filmStrength"))
        assertTrue(stock.contains("customStrength = preset.strength"))
        assertTrue(stock.contains("invalidateLivePreviewFrames()"))

        val load = vm.substringAfter("fun loadRecipe(recipe: FilmRecipe) {")
            .substringBefore("fun renameRecipe(")
        assertTrue(load.contains("customStrength = loadedPreset.strength"))
        assertTrue(load.contains("customStrength = canonicalRecipe.filmStrength"))
        assertTrue(load.contains("invalidateLivePreviewFrames()"))
    }

    @Test
    fun selectedPresetAndStrengthReachGpuEffectAndCpuPreviewPipeline() {
        val vm = repoText("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("cameraManager.setGpuPreviewFilm(currentPreset, customStrength)"))
        val sink = vm.substringAfter("private val livePreviewSink")
            .substringBefore("private fun ensureLivePreviewPipeline")
        assertTrue(
            "CPU live preview must submit the selected preset and strength",
            sink.contains("submit(frame, rotation, currentPreset, customStrength, key)")
        )
    }
}
