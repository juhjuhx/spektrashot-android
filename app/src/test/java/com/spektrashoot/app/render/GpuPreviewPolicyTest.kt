package com.spektrashoot.app.render

import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.finish.PreviewCropPolicy
import com.spektrashoot.app.finish.PreviewRebindPlan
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
        assertTrue(cm.contains("addEffect(builtGpuEffect)"))
        assertTrue(cm.contains("val bound = provider.bindToLifecycle(owner, selector, group)"))
        assertTrue(cm.contains("builtGpuEffect = createGpuPreviewEffect(lifecycleOwner, requestedStage)"))
        assertTrue(
            "P0 #43: effect creation is scoped to the candidate's requested stage",
            cm.contains("stage: PreviewStagePolicy.Stage = previewStage")
        )
        assertTrue(cm.contains("gpuPreviewFailed"))
        assertTrue(cm.contains("bindPreviewAndCapture(ownerRef)"))
        assertTrue(cm.contains("emitGpuStatus(GpuPreviewStatus.FAILED)"))
        assertTrue(cm.contains("onGpuPreviewStatus?.invoke(status)"))
        assertEquals(
            "UI status callback must stay centralized in the main-thread-safe emitter",
            1,
            Regex("onGpuPreviewStatus\\?\\.invoke\\(").findAll(cm).count()
        )
        assertTrue(cm.contains("fun setGpuPreviewFilm(preset: FilmPreset?, strength: Float)"))
        assertTrue(cm.contains("gpuPreviewEffect?.close()"))
        assertTrue(cm.contains("emitGpuStatus(GpuPreviewStatus.IDLE)"))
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

    @Test
    fun cropSpecTextureMatrixEndpointsCoverFourRotationsAndMirror() {
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)
        val crop = spec.normalizedCropRect
        fun apply(m: FloatArray, x: Float, y: Float): Pair<Float, Float> =
            (m[0] * x + m[4] * y + m[12]) to (m[1] * x + m[5] * y + m[13])
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                val m = spec.textureMatrix(rot, mirror)
                // Center of displayed crop always maps to the center of the sensor crop.
                val (cx, cy) = apply(m, 0.5f, 0.5f)
                assertEquals("rot=$rot mirror=$mirror center X", crop.left + crop.width / 2f, cx, 0.0002f)
                assertEquals("rot=$rot mirror=$mirror center Y", crop.top + crop.height / 2f, cy, 0.0002f)
                // All four displayed corners stay inside the authoritative crop rect.
                for ((x, y) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f)) {
                    val (u, v) = apply(m, x, y)
                    assertTrue("rot=$rot mirror=$mirror u=$u in crop", u >= crop.left - 0.0002f && u <= crop.right + 0.0002f)
                    assertTrue("rot=$rot mirror=$mirror v=$v in crop", v >= crop.top - 0.0002f && v <= crop.bottom + 0.0002f)
                }
            }
        }
        // 90/270 and mirrored/unmirrored matrices must actually differ.
        assertFalse(spec.textureMatrix(90, false).contentEquals(spec.textureMatrix(270, false)))
        assertFalse(spec.textureMatrix(0, false).contentEquals(spec.textureMatrix(0, true)))
        assertFalse(spec.textureMatrix(0, false).contentEquals(spec.textureMatrix(180, false)))
    }

    @Test
    fun glCropQuadMatrixIsIdentityWhenPreviewViewPortAlreadyCropped() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
        val spec = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SIXTEEN_NINE)
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                assertTrue(
                    "rot=$rot mirror=$mirror: no double crop",
                    spec.glCropQuadMatrix(rot, mirror, includeCrop = false).contentEquals(identity)
                )
                val m = spec.glCropQuadMatrix(rot, mirror, includeCrop = true)
                val display = spec.displayNormalizedRect(rot, mirror)
                assertEquals("rot=$rot mirror=$mirror scale X", display.width, m[0], 0.0001f)
                assertEquals("rot=$rot mirror=$mirror scale Y", display.height, m[5], 0.0001f)
            }
        }
    }

    @Test
    fun cameraManagerNeverUsesPreviewViewPortOrRestrictedApiCrop() {
        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertFalse("RestrictedApi setViewPortCropRect must be removed", cm.contains("setViewPortCropRect"))
        assertFalse("No RestrictedApi suppression", cm.contains("SuppressLint(\"RestrictedApi\")"))
        assertFalse("Baked ViewPort state must be gone", cm.contains("previewCropBaked"))
        assertTrue("ViewModel syncs preview crop", cm.contains("fun syncPreviewCrop("))
        assertTrue("GPU receives same CropSpec", cm.contains("setPreviewCropSpec("))
        assertTrue(
            "No group-level ViewPort (would crop ImageCapture too)",
            !cm.contains("UseCaseGroup.Builder().setViewPort") && !Regex("\\.setViewPort\\(").containsMatchIn(cm)
        )
        assertFalse("ImageCapture must not receive a crop rect", cm.contains("imageCapture?.setViewPortCropRect"))
    }

    // ---- A02-R: dirty latch, pending aspect latch, preview never ViewPort-cropped ----

    @Test
    fun syncPreviewCropLatchesDirtyUntilGeometryIsBoundAndApplied() {
        assertFalse(PreviewCropPolicy.isUsablePreviewCrop(null))
        assertFalse(
            PreviewCropPolicy.isUsablePreviewCrop(
                CropSpec.calculate(0, 0, AspectRatioPolicy.Option.THREE_TWO)
            )
        )
        val spec = CropSpec.calculate(640, 480, AspectRatioPolicy.Option.THREE_TWO)
        assertTrue(PreviewCropPolicy.isUsablePreviewCrop(spec))
        assertTrue(
            "usable spec commits once camera is bound",
            PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, false, null)
        )
        assertFalse(
            "0x0/unbound must not consume the dirty latch",
            PreviewCropPolicy.shouldCommitPreviewCrop(spec, false, false, null)
        )
        assertFalse(
            "deferred rotation rebind blocks commit",
            PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, true, null)
        )
        assertFalse(
            "pending aspect ratio blocks commit",
            PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, false, "3:2")
        )
        assertFalse(
            "0x0 spec never commits",
            PreviewCropPolicy.shouldCommitPreviewCrop(
                CropSpec.calculate(0, 0, AspectRatioPolicy.Option.THREE_TWO), true, false, null
            )
        )

        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("dirty latch present", cm.contains("previewCropDirty = true"))
        assertTrue("applied crop records bind epoch", cm.contains("appliedPreviewCrop = AppliedPreviewCrop("))
        assertTrue("commit gate present", cm.contains("fun commitPreviewCropIfPossible("))
        assertTrue("commit policy consulted", cm.contains("PreviewCropPolicy.shouldCommitPreviewCrop("))
        assertFalse(
            "0x0 early-return before latching dirty must be gone",
            Regex("if \\(spec\\.sourceWidth <= 0 \\|\\| spec\\.sourceHeight <= 0\\) return").containsMatchIn(cm)
        )
    }

    @Test
    fun applyAspectRatioDefersWhileCapturesPendingInsteadOfDropping() {
        assertFalse(PreviewCropPolicy.hasPendingAspectRatio("3:2", null))
        assertTrue(PreviewCropPolicy.hasPendingAspectRatio("4:3", "3:2"))
        assertFalse(PreviewCropPolicy.hasPendingAspectRatio("3:2", "3:2"))

        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("pending aspect latch exists", cm.contains("pendingAspectRatioId = option.id"))
        assertTrue("pending aspect applied when capture slots drain", cm.contains("tryApplyPendingAspectRatio()"))
        assertTrue("pending aspect policy consulted", cm.contains("PreviewCropPolicy.hasPendingAspectRatio("))
        assertFalse(
            "applyAspectRatio must not silently drop while capture pending",
            cm.contains("if (pendingCaptures != 0 || option.id == outputAspectRatioId) return")
        )
    }

    @Test
    fun imageRotationIsSensorRelativeNotDisplaySurfaceRotation() {
        // Back camera sensor 90: upright display (target 0) → image rotation 90;
        // landscape (target 90) → 0; upside-down → 270. Display rotation itself
        // is never the value fed into CropSpec projection.
        assertEquals(90, PreviewCropPolicy.imageRotationDegrees(90, 0))
        assertEquals(0, PreviewCropPolicy.imageRotationDegrees(90, 90))
        assertEquals(270, PreviewCropPolicy.imageRotationDegrees(90, 180))
        assertEquals(180, PreviewCropPolicy.imageRotationDegrees(90, 270))
        // Front camera sensor 270 (typical).
        assertEquals(270, PreviewCropPolicy.imageRotationDegrees(270, 0))
        assertEquals(180, PreviewCropPolicy.imageRotationDegrees(270, 90))
        assertEquals(90, PreviewCropPolicy.imageRotationDegrees(270, 180))
        assertEquals(0, PreviewCropPolicy.imageRotationDegrees(270, 270))
        // For a 90-sensor camera the portrait image rotation (90) differs from
        // the display rotation (0) — the old bug fed 0 and cropped the wrong axis.
        assertFalse(
            PreviewCropPolicy.imageRotationDegrees(90, 0) == 0
        )
    }

    @Test
    fun resolveImageRotationPrefersBoundResolutionInfoThenSensorRelative() {
        assertEquals(90, PreviewCropPolicy.resolveImageRotation(90, 270))
        assertEquals(270, PreviewCropPolicy.resolveImageRotation(null, 270))
        assertEquals(0, PreviewCropPolicy.resolveImageRotation(null, null))
        assertEquals(270, PreviewCropPolicy.resolveImageRotation(-90, null))
        assertEquals(90, PreviewCropPolicy.resolveImageRotation(450, null))
    }

    @Test
    fun commitPolicyNeverAppliesZeroOrUnboundGeometry() {
        // A02-R: GPU always owns the crop (no ViewPort/ViewPort-baked path);
        // the applied geometry must come from a usable spec on a bound camera.
        val spec = CropSpec.calculate(640, 480, AspectRatioPolicy.Option.THREE_TWO)
        assertTrue(PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, false, null))
        assertFalse(PreviewCropPolicy.shouldCommitPreviewCrop(spec, false, false, null))
        assertFalse(PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, true, null))
        assertFalse(PreviewCropPolicy.shouldCommitPreviewCrop(spec, true, false, "4:3"))
        assertFalse(
            PreviewCropPolicy.shouldCommitPreviewCrop(
                CropSpec.calculate(0, 0, AspectRatioPolicy.Option.THREE_TWO), true, false, null
            )
        )
        assertFalse(PreviewCropPolicy.shouldCommitPreviewCrop(null, true, false, null))
    }

    @Test
    fun deferredRebindIsNeverDroppedWhileCaptureIsPending() {
        assertEquals(PreviewRebindPlan.NONE, PreviewCropPolicy.planRebind(false, 0, true))
        assertEquals(PreviewRebindPlan.DEFER, PreviewCropPolicy.planRebind(true, 2, true))
        assertEquals(PreviewRebindPlan.REBIND_NOW, PreviewCropPolicy.planRebind(true, 0, true))
        assertEquals(PreviewRebindPlan.NONE, PreviewCropPolicy.planRebind(true, 0, false))

        assertTrue(PreviewCropPolicy.shouldRunDeferredRebind(true, 0, true))
        assertFalse(PreviewCropPolicy.shouldRunDeferredRebind(true, 1, true))
        assertFalse(PreviewCropPolicy.shouldRunDeferredRebind(false, 0, true))
        assertFalse(PreviewCropPolicy.shouldRunDeferredRebind(true, 0, false))
    }

    @Test
    fun cameraManagerUsesResolutionInfoAndImageRotationNotDisplayRotation() {
        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertFalse(
            "@RestrictedApi attachedSurfaceResolution must not be used",
            cm.contains("attachedSurfaceResolution")
        )
        assertTrue("Bound rotation comes from public resolutionInfo", cm.contains("resolutionInfo?.rotationDegrees"))
        assertTrue("Pre-bind rotation comes from public CameraInfo", cm.contains("getSensorRotationDegrees(displayRotation)"))
        assertTrue("GPU effect gets image rotation", cm.contains("val rotation = lastPreviewImageRotation"))
        assertTrue("GPU effect receives that rotation", cm.contains("rotationDegrees = rotation"))
        assertTrue("GPU crop comes from applied geometry, not ViewPort", cm.contains("appliedPreviewCrop = AppliedPreviewCrop("))
        assertTrue("Unbound/0x0 never consumed the dirty latch", cm.contains("previewCropDirty"))
        assertFalse("ViewPort-baked state must be gone", cm.contains("cropAppliedByViewPort"))
        assertFalse(
            "Display rotation must never be passed to GPU crop matrix",
            cm.contains("rotationDegrees = lastPreviewDisplayRotation")
        )
        assertTrue("Deferred rebind gate present", cm.contains("maybeRunDeferredPreviewCropRebind"))
    }

    @Test
    fun previewStreamStaysBoundedAndResolutionMismatchNeverRebindsViewPort() {
        val cm = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue("Preview long edge capped at 1920", cm.contains("<= 1920"))
        assertTrue("No matching capped size falls back to landscape pool", cm.contains("val pool = capped.ifEmpty { landscape }"))
        assertFalse("Baked-crop retry action must be gone", cm.contains("RETRY_WITH_BOUND_SIZE"))
        assertFalse("Baked-crop fallback action must be gone", cm.contains("FALLBACK_CROP_FREE"))
        assertTrue("Commit is stamped with the current bind epoch", cm.contains("bindEpoch = bindEpoch"))
        assertTrue("A new bind invalidates the applied geometry", cm.contains("appliedPreviewCrop = null"))
        assertTrue("Aspect ratio change rebinds once, then commits", cm.contains("tryApplyPendingAspectRatio()"))
    }

    @Test
    fun screenDrawsCpuRoiAndLayoutCropsRawPreviewWithoutContentScaleCrop() {
        val screen = readRepoFile("java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue("CPU srcRect uses unmirrored display ROI", screen.contains("unmirroredDisplayRoi"))
        assertTrue("CPU draws bounded source rect", screen.contains("srcOffset = IntOffset(sx, sy)"))
        assertTrue("Front mirror flips horizontally", screen.contains("scale(scaleX = -1f, scaleY = 1f"))
        assertTrue("Raw preview is layout-cropped to the ROI", screen.contains("Modifier.layout {"))
        assertTrue("GPU path fills ROI box via FILL_CENTER", screen.contains("FILL_CENTER"))
        assertFalse("ViewPort-baked UI toggle must be gone", screen.contains("previewViewPortCropActive"))
        assertTrue("CPU live preview draws via Canvas drawImage", screen.contains("drawImage("))
        assertTrue("Unconfirmed geometry shows waiting state", screen.contains("取景幾何確認中"))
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
