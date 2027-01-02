package com.spektrashoot.app.camera

import com.spektrashoot.app.render.GpuPreviewPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 急修（R5 vc66 實機回報：初始取景黑屏；底片／畫幅／鏡頭變更無反應）的 runtime 契約測試。
 *
 * 三件事被釘住：
 *  1. 幾何確認不再等 ImageAnalysis 第一幀 —— 綁定成功即用公開 CameraX API
 *     `preview.resolutionInfo.resolution` 確認；舊 epoch 的分析幀不得寫入新 session；
 *     BOUND_PREVIEW 不得被同 epoch 的分析幀（可能被縮放）蓋掉。
 *  2. 綁定降級階梯 —— 可選功能（GPU 效果、即時分析）不相容時只降級自己，
 *     Preview + ImageCapture 仍綁得上；全失敗才往外拋。
 *  3. 配方變更（底片／畫幅／機身／引擎）會遞增 cameraSnapshotRequest，
 *     CameraRoute 以 (cameraRevision, cameraSnapshotRequest) 重新刷新快照。
 */
class PreviewLifecycleP0Test {

    private fun source(path: String): String {
        val candidates = listOf(path, "../$path")
        for (c in candidates) {
            val f = java.io.File(c)
            if (f.exists()) return f.readText().replace("\r\n", "\n")
        }
        throw AssertionError("source not found: $path")
    }

    private val cameraManagerPath =
        "app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt"
    private val viewModelPath =
        "app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt"
    private val routePath =
        "app/src/main/java/com/spektrashoot/app/ui/CameraRoute.kt"
    private val uiStatePath =
        "app/src/main/java/com/spektrashoot/app/ui/state/CameraUiState.kt"
    private val snapshotPath =
        "app/src/main/java/com/spektrashoot/app/ui/state/CameraSnapshotPolicy.kt"

    private fun geometry(
        current: PreviewGeometryPolicy.Geometry,
        width: Int,
        height: Int,
        source: PreviewGeometryPolicy.Source,
        epoch: Long,
        currentBindEpoch: Long
    ) = PreviewGeometryPolicy.apply(current, width, height, source, epoch, currentBindEpoch)

    // ------------------------------------------------------------------
    // 1. PreviewGeometryPolicy（純規則）
    // ------------------------------------------------------------------

    @Test
    fun boundPreviewGeometryConfirmsWithoutWaitingForAnyAnalysisFrame() {
        val bound = geometry(
            PreviewGeometryPolicy.NONE, 1920, 1440,
            PreviewGeometryPolicy.Source.BOUND_PREVIEW, epoch = 7L, currentBindEpoch = 7L
        )
        assertTrue("bound size is immediately confirmed", bound.confirmedAt(7L))
        assertEquals(1920, bound.width)
        assertEquals(1440, bound.height)
        assertFalse("a previous epoch must not confirm the new session", bound.confirmedAt(8L))
    }

    @Test
    fun analysisFrameCannotOverwriteBoundPreviewInSameEpoch() {
        val bound = geometry(
            PreviewGeometryPolicy.NONE, 1920, 1440,
            PreviewGeometryPolicy.Source.BOUND_PREVIEW, 7L, 7L
        )
        val after = geometry(
            bound, 640, 480,
            PreviewGeometryPolicy.Source.ANALYSIS_FRAME, 7L, 7L
        )
        assertEquals("analysis frame size (possibly scaled) must not replace bound size", bound, after)
    }

    @Test
    fun analysisFrameBeforeBoundIsAcceptedThenUpgradedByBoundPreview() {
        val analysis = geometry(
            PreviewGeometryPolicy.NONE, 640, 480,
            PreviewGeometryPolicy.Source.ANALYSIS_FRAME, 7L, 7L
        )
        assertTrue(analysis.confirmedAt(7L))
        assertEquals(640, analysis.width)
        val upgraded = geometry(
            analysis, 1920, 1440,
            PreviewGeometryPolicy.Source.BOUND_PREVIEW, 7L, 7L
        )
        assertEquals(1920, upgraded.width)
        assertEquals(PreviewGeometryPolicy.Source.BOUND_PREVIEW, upgraded.source)
    }

    @Test
    fun staleEpochFrameNeverWritesIntoNewSession() {
        val fresh = geometry(
            PreviewGeometryPolicy.NONE, 1920, 1440,
            PreviewGeometryPolicy.Source.BOUND_PREVIEW, 8L, 8L
        )
        val stale = geometry(
            fresh, 640, 480,
            PreviewGeometryPolicy.Source.ANALYSIS_FRAME, 7L, 8L
        )
        assertEquals("late callback from old bind epoch must be ignored", fresh, stale)
    }

    @Test
    fun nonPositiveDimensionsAndNoneSourceAreIgnored() {
        assertEquals(
            PreviewGeometryPolicy.NONE,
            geometry(PreviewGeometryPolicy.NONE, 0, 480, PreviewGeometryPolicy.Source.BOUND_PREVIEW, 1L, 1L)
        )
        assertEquals(
            PreviewGeometryPolicy.NONE,
            geometry(PreviewGeometryPolicy.NONE, 640, -1, PreviewGeometryPolicy.Source.BOUND_PREVIEW, 1L, 1L)
        )
        assertEquals(
            PreviewGeometryPolicy.NONE,
            geometry(PreviewGeometryPolicy.NONE, 1920, 1440, PreviewGeometryPolicy.Source.NONE, 1L, 1L)
        )
    }

    @Test
    fun noneGeometryIsNeverConfirmed() {
        assertFalse(PreviewGeometryPolicy.NONE.confirmed)
        assertFalse(PreviewGeometryPolicy.NONE.confirmedAt(-1L))
    }

    @Test
    fun analysisFrameMayRefreshAnalysisSizedGeometryInSameEpoch() {
        val a = geometry(PreviewGeometryPolicy.NONE, 640, 480, PreviewGeometryPolicy.Source.ANALYSIS_FRAME, 3L, 3L)
        val b = geometry(a, 320, 240, PreviewGeometryPolicy.Source.ANALYSIS_FRAME, 3L, 3L)
        assertEquals(320, b.width)
        assertEquals(240, b.height)
    }

    // ------------------------------------------------------------------
    // 2. PreviewBindDegradationPolicy（降級階梯）
    // ------------------------------------------------------------------

    @Test
    fun degradationStepsDropOptionalFeaturesInOrder() {
        assertEquals(
            listOf(PreviewBindDegradationPolicy.Step.DROP_EFFECT, PreviewBindDegradationPolicy.Step.DROP_ANALYSIS),
            PreviewBindDegradationPolicy.steps(hasEffect = true, hasAnalysis = true)
        )
        assertEquals(
            listOf(PreviewBindDegradationPolicy.Step.DROP_EFFECT),
            PreviewBindDegradationPolicy.steps(hasEffect = true, hasAnalysis = false)
        )
        assertEquals(
            listOf(PreviewBindDegradationPolicy.Step.DROP_ANALYSIS),
            PreviewBindDegradationPolicy.steps(hasEffect = false, hasAnalysis = true)
        )
        assertTrue(
            "nothing optional to drop → no degraded retry, rethrow primary",
            PreviewBindDegradationPolicy.steps(hasEffect = false, hasAnalysis = false).isEmpty()
        )
    }

    @Test
    fun degradationReasonsAreDistinctAndNamed() {
        assertTrue(PreviewBindDegradationPolicy.REASON_GPU_PREVIEW_BIND_FAILED.contains("GPU_PREVIEW"))
        assertTrue(PreviewBindDegradationPolicy.REASON_LIVE_PREVIEW_BIND_FAILED.contains("LIVE_PREVIEW"))
        assertNotEquals(
            PreviewBindDegradationPolicy.reasonFor(PreviewBindDegradationPolicy.Step.DROP_EFFECT),
            PreviewBindDegradationPolicy.reasonFor(PreviewBindDegradationPolicy.Step.DROP_ANALYSIS)
        )
    }

    // ------------------------------------------------------------------
    // 3. CameraManager 原始碼契約
    // ------------------------------------------------------------------

    @Test
    fun cameraManagerConfirmsGeometryFromPublicResolutionInfoAfterBind() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("val resolutionInfo = preview?.resolutionInfo"))
        assertTrue(cm.contains("resolutionInfo?.resolution?.let"))
        assertTrue(cm.contains("PreviewGeometryPolicy.Source.BOUND_PREVIEW"))
        assertTrue(
            Regex("markPreviewGeometry\\(width, height, PreviewGeometryPolicy\\.Source\\.ANALYSIS_FRAME, epoch\\)")
                .containsMatchIn(cm)
        )
        assertFalse("analyzer must not write geometry fields directly", cm.contains("previewFrameWidth = width"))
        assertFalse("no restricted ViewPort crop API", cm.contains("setViewPortCropRect"))
        assertFalse("no RestrictedApi suppression", cm.contains("SuppressLint(\"RestrictedApi\")"))
    }

    @Test
    fun cameraManagerGeometryIsEpochGuardedAndGatesCapture() {
        val cm = source(cameraManagerPath)
        assertTrue(
            "geometry read/write must be linearized under previewGeometryLock",
            Regex("val previewGeometryConfirmed: Boolean\\s+get\\(\\) = synchronized\\(previewGeometryLock\\) \\{ previewGeometry\\.confirmedAt\\(bindEpoch\\) \\}").containsMatchIn(cm)
        )
        assertTrue(cm.contains("PreviewGeometryPolicy.apply(before, width, height, source, epoch, bindEpoch)"))
        assertTrue(
            "capture is protected while geometry is unconfirmed",
            Regex("val canCapture get\\(\\) = .*previewGeometryConfirmed", RegexOption.DOT_MATCHES_ALL).containsMatchIn(cm)
        )
        assertTrue(cm.contains("resetPreviewGeometry()"))
        assertTrue(
            "reset runs under the same lock",
            cm.contains("private fun resetPreviewGeometry() {\n        synchronized(previewGeometryLock) {\n            previewGeometry = PreviewGeometryPolicy.NONE")
        )
    }

    @Test
    fun cameraManagerBindDegradesOptionalFeaturesInsteadOfFailingWholeSession() {
        val cm = source(cameraManagerPath)
        assertTrue("#43: finite candidate list drives bind", cm.contains("PreviewBindCandidatePolicy.candidates(wantsEffect, wantsAnalysis)"))
        assertTrue(cm.contains("PreviewBindCandidatePolicy.Kind.STANDARD_JPEG"))
        assertTrue(cm.contains("previewDegradedReason = PreviewBindCandidatePolicy.REASON_STANDARD_JPEG_FALLBACK"))
        assertTrue(cm.contains("gpuPreviewStatus = GpuPreviewStatus.FAILED"))
        assertTrue(cm.contains("onGpuPreviewStatus?.invoke(GpuPreviewStatus.FAILED)"))
        assertTrue(cm.contains("runCatching { builtAnalysis?.clearAnalyzer() }"))
        assertTrue(cm.contains("builtExecutor?.shutdownNow()"))
        assertTrue(
            "formal path must use the injectable candidate runner",
            cm.contains("PreviewBindRunner<LifecycleOwner, CameraSelector, BindCandidateUseCases, Camera>(") &&
                cm.contains("object : PreviewBindAttemptFactory<BindCandidateUseCases>")
        )
        assertTrue(cm.contains("val bound = provider.bindToLifecycle(owner, selector, group)"))
        assertTrue(
            "every candidate group contains Preview + ImageCapture",
            Regex("addUseCase\\(builtPreview\\)\\s*\\n\\s*addUseCase\\(builtImageCapture\\)").containsMatchIn(cm)
        )
        assertTrue(
            "failed candidate cleans its resources before next attempt",
            cm.contains("runCatching { provider.unbindAll() }")
        )
        assertEquals(
            "there must be exactly one primary CameraX bind in CameraManager",
            1,
            Regex("provider\\.bindToLifecycle\\(").findAll(cm).count()
        )
    }

    @Test
    fun cameraManagerSurfacesDegradedReasonAndBindErrorForUi() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("var previewDegradedReason: String? = null"))
        assertTrue(cm.contains("var lastBindError: String? = null"))
        assertTrue("reset at the start of every bind", cm.contains("previewDegradedReason = null"))
        assertTrue(cm.contains("lastBindError = null"))
        assertTrue("bind failure message is surfaced", cm.contains("lastBindError = e.message"))
    }

    // ------------------------------------------------------------------
    // 4. ViewModel / Route 刷新鍵
    // ------------------------------------------------------------------

    @Test
    fun recipePresetEngineChangesBumpCameraSnapshotRequest() {
        val vm = source(viewModelPath)
        assertTrue(vm.contains("var cameraSnapshotRequest: Int by mutableIntStateOf(0)"))
        assertTrue(vm.contains("private fun requestCameraSnapshotRefresh() {"))
        assertTrue(vm.contains("cameraSnapshotRequest++"))
        val calls = Regex("requestCameraSnapshotRefresh\\(\\)").findAll(vm).count()
        assertTrue(
            "recipe, activeEngine, currentPreset and customStrength setters must all bump the refresh key (found $calls)",
            calls >= 5
        )
    }

    @Test
    fun cameraRouteRefreshesSnapshotOnRecipeChangeToo() {
        val route = source(routePath)
        assertTrue(route.contains("LaunchedEffect(cameraRevision, viewModel.cameraSnapshotRequest)"))
        assertTrue(route.contains("viewModel.refreshCameraUiState(cameraManager)"))
    }

    @Test
    fun uiStateCarriesDegradedReasonAndBindError() {
        val ui = source(uiStatePath)
        assertTrue(ui.contains("val previewDegradedReason: String? = null"))
        assertTrue(ui.contains("val bindError: String? = null"))
        val snap = source(snapshotPath)
        assertTrue(snap.contains("previewDegradedReason: String? = previous.previewDegradedReason"))
        assertTrue(snap.contains("bindError: String? = previous.bindError"))
        val vm = source(viewModelPath)
        assertTrue(vm.contains("previewDegradedReason = cameraManager.previewDegradedReason"))
        assertTrue(vm.contains("bindError = cameraManager.lastBindError"))
    }

    @Test
    fun retryPreviewClearsDegradedAndFailureFlagsSoOptionalFeaturesAreRetried() {
        val cm = source(cameraManagerPath)
        val start = cm.indexOf("fun retryPreview()")
        assertTrue(start >= 0)
        val body = cm.substring(start, cm.indexOf("\n    }", start) + 1)
        assertTrue(body.contains("gpuPreviewFailed = false"))
        assertTrue(body.contains("previewDegradedReason = null"))
        assertTrue(body.contains("lastBindError = null"))
    }

    // ------------------------------------------------------------------
    // 5. STEER r2：舊 callback／舊 CropSpec／能力回讀
    // ------------------------------------------------------------------

    @Test
    fun geometryHasOneLockedSnapshotAccessorForTheViewModel() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("private val previewGeometryLock = Any()"))
        assertTrue(
            "VM must read width/height/source/epoch as one locked snapshot",
            cm.contains("fun currentPreviewGeometry(): PreviewGeometryPolicy.Geometry = synchronized(previewGeometryLock) {")
        )
        val vm = source(viewModelPath)
        assertTrue(vm.contains("val geometry = cameraManager.currentPreviewGeometry()"))
        assertTrue(vm.contains("val geometryCurrent = geometry.epoch == cameraManager.bindEpoch"))
        assertFalse(
            "VM must not re-assemble geometry from separate volatile reads",
            vm.contains("val frameW = cameraManager.previewFrameWidth")
        )
        assertTrue(cm.contains("private fun markPreviewGeometry("))
        val markIdx = cm.indexOf("private fun markPreviewGeometry(")
        val markBody = cm.substring(markIdx, cm.indexOf("\n    }", markIdx))
        assertTrue("epoch check and write must run in one critical section", markBody.contains("synchronized(previewGeometryLock)"))
        assertTrue(markBody.contains("if (epoch != bindEpoch) return false"))
    }

    @Test
    fun staleAnalysisFramesAreDroppedByBindAndAttemptGeneration() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("private var analysisAttempt: Long = 0L"))
        assertTrue(cm.contains("holder.attempt = ++analysisAttempt"))
        assertTrue(cm.contains("val attempt = holder.attempt"))
        val staleChecks = Regex("epoch != bindEpoch \\|\\| attempt != analysisAttempt").findAll(cm).count()
        assertTrue("analyzer must gate delivery on both epoch and attempt (found $staleChecks)", staleChecks >= 2)
        assertTrue(cm.contains("if (epoch == bindEpoch && attempt == analysisAttempt) {"))
        val stopIdx = cm.indexOf("fun stopLivePreview()")
        val stopBody = cm.substring(stopIdx, cm.indexOf("\n    }", stopIdx))
        assertTrue("dropping analysis must expire in-flight frames", stopBody.contains("analysisAttempt++"))
        val cleanupIdx = cm.indexOf("holder.cleanupAction = {")
        assertTrue("candidate cleanup must expire in-flight frames", cleanupIdx >= 0)
        val cleanupBody = cm.substring(cleanupIdx, cleanupIdx + 500)
        assertTrue("failed candidate cleanup must expire in-flight frames", cleanupBody.contains("analysisAttempt++"))
    }

    @Test
    fun cropSpecFromAnotherGeometryOrEpochIsNeverCommitted() {
        val cm = source(cameraManagerPath)
        val bindIdx = cm.indexOf("val epoch = ++bindEpoch")
        val bindStart = cm.substring(bindIdx, bindIdx + 600)
        assertTrue("a new bind must invalidate the previous ROI", bindStart.contains("lastPreviewCropSpec = null"))
        val syncIdx = cm.indexOf("fun syncPreviewCrop(")
        val syncBody = cm.substring(syncIdx, syncIdx + 1600)
        assertTrue(syncBody.contains("val geometry = currentPreviewGeometry()"))
        assertTrue(syncBody.contains("spec.sourceWidth == geometry.width && spec.sourceHeight == geometry.height"))
        val commitIdx = cm.indexOf("fun commitPreviewCropIfPossible(")
        val commitBody = cm.substring(commitIdx, commitIdx + 1200)
        assertTrue(commitBody.contains("val geometry = currentPreviewGeometry()"))
        assertTrue(commitBody.contains("spec.sourceWidth != geometry.width || spec.sourceHeight != geometry.height"))
    }

    @Test
    fun streamingRereadsPublicGeometryAndReportsUnconfirmedReason() {
        val cm = source(cameraManagerPath)
        val obsIdx = cm.indexOf("previewStreamState.observe(lifecycleOwner)")
        assertTrue(obsIdx >= 0)
        val obsBody = cm.substring(obsIdx, obsIdx + 2000)
        assertTrue(obsBody.contains("if (!previewGeometryConfirmed) {"))
        assertTrue(obsBody.contains("preview?.resolutionInfo?.let { info ->"))
        assertTrue(obsBody.contains("PreviewGeometryPolicy.Source.BOUND_PREVIEW"))
        assertTrue(obsBody.contains("PreviewGeometryPolicy.REASON_UNCONFIRMED"))
        assertTrue(PreviewGeometryPolicy.REASON_UNCONFIRMED.isNotBlank())
    }

    @Test
    fun gpuFailuresReportSpecificDegradedReasons() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("previewDegradedReason = GpuPreviewPolicy.REASON_GL_UNAVAILABLE"))
        val processor = Regex("previewDegradedReason = GpuPreviewPolicy\\.REASON_PROCESSOR_FAILED").findAll(cm).count()
        assertTrue("processor failure path and deferred-null path both set the reason (found $processor)", processor >= 2)
        assertTrue(
            "a later bind must keep the reason when the GPU effect is skipped as failed",
            cm.contains("if (selectedUseCases.effect == null && gpuPreviewFailed && previewDegradedReason == null) {")
        )
    }

    @Test
    fun blockedZoomAndEvRequestsExplainWhyInsteadOfSilentlyReturning() {
        val cm = source(cameraManagerPath)
        assertTrue(cm.contains("controlNote = \"變焦未套用：拍攝寫入中\""))
        // R11 A：RAW/DNG 的 zoom/EV 改依實際 camera ID 規劃，失敗時明示原因。
        assertTrue(cm.contains("controlNote = \"RAW/DNG 變焦未套用："))
        assertTrue(cm.contains("controlNote = \"RAW/DNG EV 未套用："))
        assertTrue(cm.contains("controlNote = \"EV 未支援：裝置回報不支援曝光補償\""))
        assertTrue(cm.contains("controlNote = \"EV 失敗\""))
    }

    @Test
    fun recipeAspectAndFilmChangesReachTheCameraBinding() {
        val vm = source(viewModelPath)
        assertTrue(
            "recipe/body/aspect changes must request the matching CameraX aspect rebind",
            vm.contains("cameraManager.applyAspectRatio(currentRecipe.outputAspectRatio)")
        )
        val loadIdx = vm.indexOf("fun loadRecipe(recipe: FilmRecipe) {")
        val loadBody = vm.substring(loadIdx, loadIdx + 2600)
        assertTrue(
            "loading a recipe must sync the FAST preview preset from the canonical resolver",
            loadBody.contains("val loadedPreset = FilmPresetResolver.resolve(canonicalId).preset")
        )
        assertTrue(loadBody.contains("currentPreset = loadedPreset"))
        assertTrue(loadBody.contains("customStrength = loadedPreset.strength"))
        val stockIdx = vm.indexOf("fun selectFilmStock(stock: FilmStock) {")
        val stockBody = vm.substring(stockIdx, stockIdx + 2400)
        assertTrue(
            "changing film stock must keep the body-chosen film format via the canonical plan",
            stockBody.contains("filmFormat = selection.recipe.filmFormat") &&
                stockBody.contains("planStockSelection(")
        )
        val policy = source("app/src/main/java/com/spektrashoot/app/render/FilmRenderPolicy.kt")
        assertTrue(
            "planStockSelection must preserve an existing valid body film format",
            policy.contains("val keepFormat = FilmRecipe.filmFormats.any { it.first == currentRecipe.filmFormat }")
        )
        assertTrue(stockBody.contains("invalidateSavedExport()"))
        assertTrue(stockBody.contains("detachActiveExport()"))
    }

    @Test
    fun unconfirmedGeometryReasonClearsWhenLateGeometryIsConfirmedButRealDegradationsStay() {
        // 純規則：只有暫時性的「未確認」會在幾何確認後清掉。
        assertEquals(null, PreviewGeometryPolicy.clearTransientReasonOnConfirmed(PreviewGeometryPolicy.REASON_UNCONFIRMED))
        assertEquals(null, PreviewGeometryPolicy.clearTransientReasonOnConfirmed(null))
        assertEquals(
            "GPU degradation must survive geometry confirmation",
            GpuPreviewPolicy.REASON_PROCESSOR_FAILED,
            PreviewGeometryPolicy.clearTransientReasonOnConfirmed(GpuPreviewPolicy.REASON_PROCESSOR_FAILED)
        )
        assertEquals(
            "analysis degradation must survive geometry confirmation",
            PreviewBindDegradationPolicy.REASON_LIVE_PREVIEW_BIND_FAILED,
            PreviewGeometryPolicy.clearTransientReasonOnConfirmed(PreviewBindDegradationPolicy.REASON_LIVE_PREVIEW_BIND_FAILED)
        )
        // 來源契約：markPreviewGeometry 在接受當前行 epoch 的確認幾何後清掉該原因。
        val cm = source(cameraManagerPath)
        val markIdx = cm.indexOf("private fun markPreviewGeometry(")
        val markBody = cm.substring(markIdx, markIdx + 900)
        assertTrue(
            "markPreviewGeometry must clear the transient unconfirmed reason once geometry is confirmed",
            markBody.contains("PreviewGeometryPolicy.clearTransientReasonOnConfirmed(previewDegradedReason)")
        )
        assertTrue(markBody.contains("if (after.confirmedAt(bindEpoch)) {"))
        // 下游仍保留：確認後才有 canCapture；未確認原因仍由 STREAMING 區塊給出。
        assertTrue(cm.contains("previewDegradedReason = PreviewGeometryPolicy.REASON_UNCONFIRMED"))
    }
}
