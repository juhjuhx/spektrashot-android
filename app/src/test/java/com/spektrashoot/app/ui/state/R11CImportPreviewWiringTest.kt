package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.render.LiveFilmPreview
import com.spektrashoot.app.ui.filmbody.PreviewEnginePolicy
import com.spektrashoot.app.ui.filmbody.PreviewStatusPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R11 C 契約＋狀態流驗收：
 *  - importPhotoFromGallery 的 operation gate 在全部 IO／Room／UI 回呼邊界生效；
 *  - FilmBodyCameraScreen 的預覽開關不再自存本地狀態，一律走 ViewModel；
 *  - 預覽有效引擎由真 callback（GPU ACTIVE / Applied frame）推導。
 *
 * SpektraShotViewModel 需要 Android Looper，純 JVM 單測以既有 source contract
 * 模式檢查接線；純狀態流則實際執行 policy 與 gate。
 */
class R11CImportPreviewWiringTest {

    private val root: File by lazy {
        listOf(File("."), File(".."), File("../.."))
            .map { File(it, "app/src/main/java/com/spektrashoot/app") }
            .firstOrNull { it.isDirectory }
            ?: throw AssertionError("app/src/main not found")
    }

    private val vmSource: String by lazy {
        File(root, "ui/SpektraShotViewModel.kt").readText()
    }

    private val screenSource: String by lazy {
        File(root, "ui/filmbody/FilmBodyCameraScreen.kt").readText()
    }

    private fun functionBody(source: String, marker: String, nextMarker: String): String {
        val start = source.indexOf(marker)
        assertTrue("找不到 $marker", start >= 0)
        val end = source.indexOf(nextMarker, start)
        assertTrue("找不到結尾 $nextMarker", end > start)
        return source.substring(start, end)
    }

    @Test
    fun importCreatesOperationAtStartAndChecksItAcrossIoRoomAndCallbacks() {
        val block = functionBody(
            vmSource,
            "fun importPhotoFromGallery(",
            "// Reprocess (darkroom parameter changes)"
        )
        val begin = block.indexOf("val importOp = galleryImportGate.begin(darkroomPreviewTracker)")
        val copy = block.indexOf("input.copyTo(out)")
        val insert = block.indexOf("filmRollRepository.insertSingle(importRow)")
        val bindPreview = block.indexOf("galleryImportGate.bindAndRequestPreview(")
        val render = block.indexOf("renderCoordinator.renderPreviewFromFile(")
        assertTrue("入口就必須建立操作 generation", begin in 0..copy)
        assertTrue("Room insert 必須在取得 preview token 前", insert in 0..bindPreview)
        assertTrue("token 綁定必須在 render 前", bindPreview in 0..render)

        assertTrue(
            "IO/Room 邊界需多次核對同一 operation",
            Regex("galleryImportGate\\.isActive\\(importOp\\)").findAll(block).count() >= 3
        )
        assertTrue(block.contains("synchronized(galleryImportGate)"))
        assertTrue(block.contains("galleryImportGate.bindAndRequestPreview("))
        assertTrue(block.contains("galleryImportGate.acceptPreviewCallback(importOp, sourceKey, darkroomPreviewTracker, token)"))
        assertTrue(block.contains("galleryImportGate.runIfActive(importOp)"))
        assertTrue("失敗／取消回呼需用 runIfActive 包住 busy 與 error", block.contains("isProcessing = false"))
        assertTrue(block.contains("GalleryImportPolicy.MESSAGE_DECODE_FAILED"))
        assertTrue(block.contains("GalleryImportPolicy.MESSAGE_ORIGINAL_PERSIST_FAILED"))
        assertTrue(block.contains("resultRoute = ResultRoute.Darkroom"))
        assertTrue(block.contains("discardUncommittedImportCopy"))
        assertFalse("不得把來源 URI 當成可刪檔", block.contains("uri.path.delete"))
    }

    @Test
    fun invalidationPointsClearGateAndPreviewTrackerTogether() {
        val clear = functionBody(vmSource, "fun clearFrameEdit()", "RG-R99-02")
        assertTrue(clear.contains("galleryImportGate.invalidateAndClear(darkroomPreviewTracker)"))

        val capture = functionBody(vmSource, "fun processCapturedFile(", "// R5/B3(ii)")
        assertTrue(capture.contains("galleryImportGate.invalidateAndClear(darkroomPreviewTracker)"))

        val open = functionBody(vmSource, "fun openFrameInDarkroom(", "FrameDarkroomPolicy.FrameRef(")
        assertTrue(open.contains("galleryImportGate.invalidateAndClear(darkroomPreviewTracker)"))
    }

    @Test
    fun viewModelOwnsSinglePreviewStateAndReappliesConditionallyOnRefresh() {
        assertTrue(vmSource.contains("var previewEnabled: Boolean by mutableStateOf(true)"))
        assertTrue(vmSource.contains("val previewRequestedEngine: EngineType"))
        assertTrue(vmSource.contains("var previewEffectiveEngine: EngineType? by mutableStateOf(null)"))
        assertTrue(vmSource.contains("fun setPreviewEnabled(enabled: Boolean, cameraManager: CameraManager? = null)"))
        assertTrue(vmSource.contains("private fun applyPreviewFilmState(cameraManager: CameraManager)"))

        val apply = functionBody(
            vmSource,
            "private fun applyPreviewFilmState(cameraManager: CameraManager)",
            "fun setPreviewEnabled("
        )
        assertTrue(apply.contains("if (previewEnabled)"))
        assertTrue(apply.contains("cameraManager.setGpuPreviewFilm(currentPreset, customStrength)"))
        assertTrue(apply.contains("cameraManager.setGpuPreviewFilm(null, 0f)"))

        val refresh = functionBody(
            vmSource,
            "fun refreshCameraUiState(",
            "fun setOutputAspectRatio("
        )
        assertTrue("refresh 必須走單一狀態 helper", refresh.contains("applyPreviewFilmState(cameraManager)"))
        assertFalse(
            "refresh 不可無條件送 currentPreset（會把關閉的效果重新打開）",
            refresh.contains("cameraManager.setGpuPreviewFilm(currentPreset, customStrength)")
        )
        assertTrue(refresh.contains("syncPreviewEffectiveEngine()"))
    }

    @Test
    fun screenUsesViewModelPreviewStateAndCallbackInsteadOfLocalToggle() {
        assertTrue(screenSource.contains("val showLivePreview = viewModel.previewEnabled"))
        assertFalse(screenSource.contains("var showLivePreview by rememberSaveable"))
        val toggle = functionBody(screenSource, "togglePreview = {", "shoot = {")
        assertTrue(toggle.contains("viewModel.setPreviewEnabled(!viewModel.previewEnabled, cameraManager)"))
        assertFalse(
            "UI 不得自行繞過 VM 改 CameraManager preset",
            toggle.contains("cameraManager.setGpuPreviewFilm(")
        )
        assertTrue(screenSource.contains("engine = viewModel.previewEffectiveEngine ?: viewModel.previewRequestedEngine"))
        assertTrue(screenSource.contains("previewEnabled = showLivePreview"))
    }

    @Test
    fun previewStateFlowUsesCallbackEvidenceThroughOffToggleAndRequestedFull() {
        // 1) 初始：FULL/SPECTRAL requested，GPU 尚未回報 → 不得宣稱效果。
        var state = PreviewEnginePolicy.State(
            previewEnabled = true,
            requestedEngine = EngineType.SPECTRAL,
            gpuActive = false,
            liveFrameApplied = false,
            livePreviewActive = true
        )
        assertEquals(null, PreviewEnginePolicy.effectiveEngine(state))
        var status = PreviewStatusPolicy.status(
            engine = PreviewEnginePolicy.reportedEngine(state),
            stageName = PreviewStatusPolicy.STAGE_GPU,
            evidence = Evidence.GPU_FRAME,
            liveActive = true,
            effectApplied = PreviewEnginePolicy.claimsLivePreview(state),
            previewEnabled = state.previewEnabled
        )
        assertFalse(status.claimsLiveFilm)

        // 2) 真 GPU callback ACTIVE：有效引擎如實為 FAST，即使 requested 是 SPECTRAL。
        state = state.copy(gpuActive = true)
        assertEquals(EngineType.FAST, PreviewEnginePolicy.effectiveEngine(state))
        status = PreviewStatusPolicy.status(
            engine = PreviewEnginePolicy.reportedEngine(state),
            stageName = PreviewStatusPolicy.STAGE_GPU,
            evidence = Evidence.GPU_FRAME,
            liveActive = state.livePreviewActive,
            effectApplied = PreviewEnginePolicy.claimsLivePreview(state),
            previewEnabled = state.previewEnabled
        )
        assertTrue(status.claimsLiveFilm)
        assertTrue(status.liveLabel.contains("FAST"))
        assertFalse(status.liveLabel.contains("近似"))

        // 3) 關閉預覽：identity，就算舊 GPU callback 狀態仍在也不宣稱效果。
        val off = state.copy(previewEnabled = false)
        assertEquals(null, PreviewEnginePolicy.effectiveEngine(off))
        assertEquals(null, PreviewEnginePolicy.gpuPreset(off, com.spektrashoot.app.model.FilmPresets.all.first()))
        assertEquals(0f, PreviewEnginePolicy.gpuStrength(off, 0.9f), 0f)
        val offStatus = PreviewStatusPolicy.status(
            engine = PreviewEnginePolicy.reportedEngine(off),
            stageName = PreviewStatusPolicy.STAGE_GPU,
            evidence = Evidence.GPU_FRAME,
            liveActive = true,
            effectApplied = PreviewEnginePolicy.claimsLivePreview(off),
            previewEnabled = false
        )
        assertEquals(LiveFilmPreview.UNAVAILABLE_LABEL, offStatus.liveLabel)

        // 4) 重新開啟（refresh／切鏡／換卷重套 preset）：只有真 callback 才恢復 FAST。
        val onAgain = off.copy(previewEnabled = true)
        assertEquals(EngineType.FAST, PreviewEnginePolicy.effectiveEngine(onAgain))
        assertNotNull(PreviewEnginePolicy.gpuPreset(onAgain, com.spektrashoot.app.model.FilmPresets.all.first()))
    }
}
