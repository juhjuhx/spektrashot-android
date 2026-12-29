package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-02 GPU PREVIEW（vc41）契約測試：
 * - 只有 ACTIVE 才宣稱 GPU；FAILED / UNAVAILABLE 一律回報 CPU 路徑。
 * - 上傳 GLSL 的 3x3 矩陣乘積與 GlesFilmRenderer 的 row-major 乘法等價。
 * - CameraEffect 只掛 PREVIEW，使用 CameraX 公開 SurfaceProcessor +
 *   updateTransformMatrix（rotation/crop），失敗有型別化 fallback。
 */
class GpuPreviewPolicyTest {

    @Test
    fun onlyActiveStatusClaimsGpuPreview() {
        assertTrue(GpuPreviewStatus.ACTIVE.isGpuActive)
        assertFalse(GpuPreviewStatus.IDLE.isGpuActive)
        assertFalse(GpuPreviewStatus.UNAVAILABLE.isGpuActive)
        assertFalse(GpuPreviewStatus.FAILED.isGpuActive)

        assertEquals(GpuPreviewPolicy.MODE_GPU, GpuPreviewPolicy.modeLabel(GpuPreviewStatus.ACTIVE))
        assertEquals(GpuPreviewPolicy.MODE_CPU, GpuPreviewPolicy.modeLabel(GpuPreviewStatus.IDLE))
        assertEquals(GpuPreviewPolicy.MODE_CPU, GpuPreviewPolicy.modeLabel(GpuPreviewStatus.FAILED))
        assertEquals(GpuPreviewPolicy.MODE_CPU, GpuPreviewPolicy.modeLabel(GpuPreviewStatus.UNAVAILABLE))

        assertEquals("PREVIEW", GpuPreviewPolicy.TARGET_PREVIEW_ONLY)
        assertEquals("GPU_SURFACE_PROCESSOR", GpuPreviewPolicy.MODE_GPU)
        assertEquals("CPU_IMAGE_ANALYSIS", GpuPreviewPolicy.MODE_CPU)
    }

    @Test
    fun shouldAttachStopsAfterFailureOrUnavailable() {
        assertTrue(GpuPreviewPolicy.shouldAttach(GpuPreviewStatus.IDLE))
        assertTrue(GpuPreviewPolicy.shouldAttach(GpuPreviewStatus.ACTIVE))
        assertFalse(GpuPreviewPolicy.shouldAttach(GpuPreviewStatus.FAILED))
        assertFalse(GpuPreviewPolicy.shouldAttach(GpuPreviewStatus.UNAVAILABLE))
    }

    @Test
    fun matrixColumnsTransposesRowMajorMatrixForGlslUpload() {
        val rowMajor = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f)
        val cols = GpuPreviewPolicy.matrixColumns(rowMajor)
        assertTrue(cols.contentEquals(floatArrayOf(1f, 4f, 7f, 2f, 5f, 8f, 3f, 6f, 9f)))
    }

    @Test
    fun matrixColumnsMatchesRowMajorVectorProduct() {
        val m = floatArrayOf(0.9f, 0.1f, 0.0f, 0.05f, 0.85f, 0.1f, 0.02f, 0.08f, 0.9f)
        val cols = GpuPreviewPolicy.matrixColumns(m)
        val v = floatArrayOf(0.2f, 0.5f, 0.8f)
        val expected = FloatArray(3) { r ->
            m[r * 3] * v[0] + m[r * 3 + 1] * v[1] + m[r * 3 + 2] * v[2]
        }
        val got = FloatArray(3) { r ->
            cols[0 * 3 + r] * v[0] + cols[1 * 3 + r] * v[1] + cols[2 * 3 + r] * v[2]
        }
        for (i in 0..2) assertEquals(expected[i], got[i], 1e-5f)
    }

    @Test
    fun blendInputsUsesRequestedOrPresetStrengthClamped() {
        val preset = FilmPreset(
            id = "test_preset",
            name = "Test",
            matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
            strength = 0.6f
        )
        val (cols, defaultStrength) = GpuPreviewPolicy.blendInputs(preset, null)
        assertEquals(0.6f, defaultStrength, 1e-5f)
        assertEquals(9, cols.size)

        val (_, tooHigh) = GpuPreviewPolicy.blendInputs(preset, 2f)
        assertEquals(1f, tooHigh, 1e-5f)
        val (_, negative) = GpuPreviewPolicy.blendInputs(preset, -1f)
        assertEquals(0f, negative, 1e-5f)
        val (_, explicit) = GpuPreviewPolicy.blendInputs(preset, 0.25f)
        assertEquals(0.25f, explicit, 1e-5f)
    }

    @Test
    fun filmPreviewEffectIsPreviewOnlyCameraEffectWithGlesSurfaceProcessor() {
        val src = readRepoFile("java/com/spektrashoot/app/render/FilmPreviewEffect.kt")
        assertTrue(src.contains(": CameraEffect(CameraEffect.PREVIEW, executor, processor, errorListener)"))
        assertTrue(src.contains("SurfaceProcessor"))
        assertTrue(src.contains("override fun onInputSurface(request: SurfaceRequest)"))
        assertTrue(src.contains("override fun onOutputSurface(output: SurfaceOutput)"))
        assertTrue(src.contains("request.provideSurface(surface, glExecutor)"))
        assertTrue(src.contains("EVENT_REQUEST_CLOSE"))
        assertTrue(src.contains("output.updateTransformMatrix(updatedMatrix, texMatrix)"))
        assertTrue(src.contains("GL_OES_EGL_image_external"))
        assertTrue(src.contains("samplerExternalOES"))
        assertTrue(src.contains("uFilmMatrix"))
        assertTrue(src.contains("eglSwapBuffers"))
        assertTrue(src.contains("GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)"))
        assertTrue(src.contains("reportedActive.compareAndSet(false, true)"))
        assertTrue(src.contains("listener.onGpuPreviewActive()"))
        assertTrue(src.contains("listener.onGpuPreviewError(GpuPreviewPolicy.REASON_PROCESSOR_FAILED)"))
        assertFalse(
            "GPU 效果不得以 CPU ColorMatrix 假裝",
            src.contains("android.graphics.ColorMatrix") || src.contains("ColorMatrixColorFilter")
        )
    }

    @Test
    fun cameraManagerBindsGpuEffectInSameUseCaseGroupAndFallsBackToCpu() {
        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(cm.contains("UseCaseGroup.Builder()"))
        assertTrue(cm.contains("addEffect(gpuEffect)"))
        assertTrue(cm.contains("bindToLifecycle(lifecycleOwner, cameraSelector, group)"))
        assertTrue(cm.contains("val gpuEffect = createGpuPreviewEffect(lifecycleOwner)"))
        assertTrue(cm.contains("private fun createGpuPreviewEffect(lifecycleOwner: LifecycleOwner): FilmPreviewEffect?"))
        assertTrue(cm.contains("gpuPreviewFailed"))
        assertTrue(cm.contains("bindPreviewAndCapture(ownerRef)"))
        assertTrue(cm.contains("onGpuPreviewStatus?.invoke(GpuPreviewStatus.FAILED)"))
        assertTrue(cm.contains("fun setGpuPreviewFilm(preset: FilmPreset?, strength: Float)"))
        assertTrue(cm.contains("gpuPreviewEffect?.close()"))
        assertTrue(cm.contains("gpuPreviewStatus = GpuPreviewStatus.IDLE"))
        assertTrue(cm.contains("GpuPreviewPolicy.shouldAttach(gpuPreviewStatus)"))
    }

    @Test
    fun viewModelTracksGpuStatusAndStopsCpuSinkWhileGpuActive() {
        val vm = readRepoFile("java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("var gpuPreviewStatus: GpuPreviewStatus"))
        assertTrue(vm.contains("cameraManager.onGpuPreviewStatus = if (livePreviewCleared) null else { status ->"))
        assertTrue(vm.contains("if (status.isGpuActive) invalidateLivePreviewFrames()"))
        assertTrue(vm.contains("cameraManager.setGpuPreviewFilm(currentPreset, customStrength)"))
        assertTrue(vm.contains("if (livePreviewCleared || gpuPreviewStatus.isGpuActive)"))
        assertTrue(vm.contains("gpuPreviewStatus = GpuPreviewStatus.IDLE"))
    }

    @Test
    fun screenHidesCpuOverlayAndCountsGpuAsAppliedEffect() {
        val scr = readRepoFile("java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue(scr.contains("val gpuPreviewActive = viewModel.gpuPreviewStatus.isGpuActive"))
        assertTrue(scr.contains("if (showLivePreview && !gpuPreviewActive) viewModel.livePreviewBitmap else null"))
        assertTrue(scr.contains("(viewModel.livePreviewEffectApplied || gpuPreviewActive) && showLivePreview"))
        assertTrue(
            scr.contains("hasFastPreview = ui.livePreviewActive && (viewModel.livePreviewEffectApplied || gpuPreviewActive)")
        )
    }

    private fun readRepoFile(rel: String): String {
        val candidates = listOf(
            "app/src/main/$rel",
            "../app/src/main/$rel",
            "../../app/src/main/$rel"
        )
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("missing source file: $rel")
        return file.readText()
    }
}
