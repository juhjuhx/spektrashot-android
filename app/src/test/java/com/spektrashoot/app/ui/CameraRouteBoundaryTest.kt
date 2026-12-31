package com.spektrashoot.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R9.9-A / RG-R99 — structural contract for the CameraRoute extraction.
 *
 * MainActivity must be an App Shell (navigation + dialogs) rather than owning
 * Activity-result launchers, and the camera screen must stay a pure screen. The
 * Activity-coupled launchers (permission / gallery / OEM camera) and the
 * initial permission probe belong to exactly one route composable.
 *
 * Source-level assertions are used because constructing a ComponentActivity or
 * a Compose launcher in a JVM unit test requires an Android instrumentation
 * environment; the compile + full gate covers semantics.
 */
class CameraRouteBoundaryTest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/$name",
            "../app/src/main/java/com/spektrashoot/app/ui/$name",
            "app/src/main/java/com/spektrashoot/app/ui/filmbody/$name",
            "../app/src/main/java/com/spektrashoot/app/ui/filmbody/$name"
        )
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$name not found from ${File(".").absolutePath}")
    }

    private val mainActivity by lazy { source("MainActivity.kt") }
    private val cameraRoute by lazy { source("CameraRoute.kt") }
    // PTC-FILM-MECHANISM-01: the R2 deck (CameraScreen.kt) was replaced by the
    // 135 rangefinder body; the same ownership contracts now apply to it.
    private val cameraScreen by lazy { source("FilmBodyCameraScreen.kt") }

    @Test
    fun mainActivityDelegatesToCameraRoute() {
        assertTrue("MainActivity must call CameraRoute", mainActivity.contains("CameraRoute("))
        assertFalse(
            "MainActivity must not own Activity-result launchers",
            mainActivity.contains("rememberLauncherForActivityResult")
        )
        assertFalse(
            "MainActivity must not run the initial permission probe",
            mainActivity.contains("ActivityResultContracts.RequestPermission")
        )
    }

    @Test
    fun cameraRouteOwnsTheActivityLaunchers() {
        assertTrue(cameraRoute.contains("fun CameraRoute("))
        assertTrue(cameraRoute.contains("rememberLauncherForActivityResult"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.RequestPermission"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.GetContent"))
        assertTrue(cameraRoute.contains("ActivityResultContracts.TakePicture"))
        assertTrue("route must still render the pure screen", cameraRoute.contains("FilmBodyCameraScreen("))
    }

    /**
     * R9.9-A / B03 — 畫面不得再直接讀那幾個非 observable 的相機欄位。
     *
     * 這是 B01 缺陷的結構性防線。B01 的成因不是某個運算式寫錯，而是
     * 「畫面讀 plain var、靠外部整數硬逼重組」這個模式本身：它編譯得過、
     * 既有測試全綠，只是畫面不會更新。只要允許畫面直接讀 `qualityDecision`
     * 或 `focusStatus`，同樣的缺陷就能再長回來。
     *
     * 允許的例外只有 ViewModel 的刷新函式（它就是搬運者本人）與
     * CameraManager 自己的檔案。
     */
    @Test
    fun cameraScreenDoesNotReadPlainCameraVarsDirectly() {
        val forbidden = listOf(
            "cameraManager.qualityDecision",
            "cameraManager.focusStatus",
            "cameraManager.currentZoomState()",
            "cameraManager.currentEvUiState()",
            "cameraManager.currentState",
            "cameraManager.catalog",
            "cameraManager.activeLens",
            "cameraManager.previewManualPlan"
        )
        // 只掃程式碼，不掃註解。這裡有幾段註解刻意寫出被禁止的欄位名來
        // 解釋「為什麼不能這樣寫」；把它們算成違規會逼人刪掉有用的說明，
        // 而真正該擋的是程式碼裡的讀取。
        val code = cameraScreen.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString(separator = " ")
        val offenders = forbidden.filter { code.contains(it) }
        assertTrue(
            "CameraScreen must read the observable snapshot, not these plain vars: $offenders",
            offenders.isEmpty()
        )
    }

    /** 畫面必須真的讀快照，否則上面的禁止清單可以用「什麼都不讀」通過。 */
    @Test
    fun cameraScreenReadsTheObservableSnapshot() {
        assertTrue(
            "CameraScreen must consume viewModel.cameraUiState",
            cameraScreen.contains("viewModel.cameraUiState")
        )
    }

    /** 快照必須在 revision 變化時被刷新 —— 否則它永遠停在初始值。 */
    @Test
    fun routeRefreshesTheSnapshotWhenRevisionChanges() {
        assertTrue(
            "CameraRoute must refresh the snapshot on revision change",
            cameraRoute.contains("refreshCameraUiState")
        )
        assertTrue(
            "the refresh must be keyed on cameraRevision",
            cameraRoute.contains("LaunchedEffect(cameraRevision")
        )
        // P0 急修：配方／預設／畫幅／引擎變更也必須刷新快照（GPU 底片矩陣、CropSpec、UI 選項）
        assertTrue(
            "recipe/preset/aspect/engine changes must refresh the camera snapshot",
            cameraRoute.contains("LaunchedEffect(cameraRevision, viewModel.cameraSnapshotRequest)")
        )
    }

    @Test
    fun cameraScreenRemainsFreeOfLaunchers() {
        assertFalse(
            "CameraScreen is a pure screen and must not own Activity launchers",
            cameraScreen.contains("rememberLauncherForActivityResult")
        )
    }

    @Test
    fun manualPanelDelegatesAllFourIntentsToController() {
        val panel = cameraScreen.substringAfter("ManualControlPanel(")
        assertTrue(panel.contains("onModeChange = cameraController::setManualMode"))
        assertTrue(panel.contains("onIsoChange = cameraController::requestIso"))
        assertTrue(panel.contains("onExposureChange = cameraController::requestExposureTimeNs"))
        assertTrue(panel.contains("onFocusChange = cameraController::requestFocusDiopters"))
        assertFalse(panel.contains("viewModel.manualState ="))
    }

    /** A2: 單一拍攝後路由不得黏著：MainActivity 只認 resultRoute，VM 定義 ResultRoute。 */
    @Test
    fun resultRouteReplacesStickyLastCaptureKind() {
        val vm = source("SpektraShotViewModel.kt")
        assertFalse("sticky lastCaptureKind gate must be gone", mainActivity.contains("lastCaptureKind"))
        assertTrue(
            "MainActivity must gate on ResultRoute.Darkroom",
            mainActivity.contains("resultRoute == SpektraShotViewModel.ResultRoute.Darkroom")
        )
        assertTrue("VM must define ResultRoute", vm.contains("enum class ResultRoute { Finder, Darkroom }"))
        assertFalse("renderSingle must not fake success with raw fallback", vm.contains("processedFile ?: rawFile"))
        assertFalse("import must not seed processed output with raw original", vm.contains("var procFile: File = origFile"))
    }

    /** A2: 單拍直出留在 finder；只有明確回看／匯入才進暗房；成片失敗誠實為 null。 */
    @Test
    fun singleShotUsesFinderRouteAndHonestFailure() {
        val vm = source("SpektraShotViewModel.kt")
        val render = vm.substringAfter("private fun renderSingle(")
        assertTrue("renderSingle must set Finder route", render.contains("resultRoute = ResultRoute.Finder"))
        assertTrue(
            "renderSingle must expose original when processed output failed",
            render.contains("showOriginal = processedFile == null")
        )
        val importBlock = vm.substringAfter("fun importPhotoFromGallery(", "")
        assertTrue("import must set Darkroom route", importBlock.contains("resultRoute = ResultRoute.Darkroom"))
    }

    /** A2: 取景窗唯一、橫向不零寬；狀態列資訊一律真實來源。 */
    @Test
    fun viewfinderIsSingleAndStatusRowIsTruthful() {
        val code = cameraScreen.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertEquals("R5: exactly one real finder call site", 1, Regex("""\bfinder\(mod\)""").findAll(code).count())
        assertTrue("R5 chrome owns the single finder slot", code.contains("CameraFirstChromeR5("))
        assertTrue("R5 finder slot passes the one real preview", code.contains("finder = { mod -> finder(mod) }"))
        assertFalse("R5 screen must not duplicate the finder", code.contains("finder(Modifier.fillMaxSize())"))
        val chrome = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/components/CameraFirstChromeR5.kt",
            "../app/src/main/java/com/spektrashoot/app/ui/components/CameraFirstChromeR5.kt"
        ).first { File(it).isFile }.let { File(it).readText() }
        assertEquals("R5 chrome has exactly one finder invocation", 1,
            Regex("""\bfinder\(Modifier\.fillMaxSize\(\)\)""").findAll(chrome).count())
        assertTrue("R5 chrome keeps portrait finder above controls", chrome.contains("finderSlot(Modifier.fillMaxWidth().weight(1f))"))
        assertTrue("R5 chrome splits landscape into finder + sidebar", chrome.contains("finderSlot(Modifier.weight(1f).fillMaxHeight())"))
        assertFalse("hardcoded body label must be gone", code.contains("135旁軸（Graphite）"))
        assertTrue("status row must use real body name", code.contains("bodyDisplayName"))
        assertTrue("status row must show selected preset name", code.contains("ui.activePreset.name"))
        assertTrue("status row must show roll name not rollId", code.contains("loaded?.rollName"))
        assertTrue("status row must show ISO readback", code.contains("ManualControlDisplay.iso(me)"))
        assertTrue("status row must show shutter readback", code.contains("ManualControlDisplay.shutter(me)"))
        assertTrue("status row must show zoom multiplier", code.contains("ui.zoom.confirmedRatio"))
        assertTrue("status row must show focal in mm", code.contains("mainEquivalentMm") && code.contains("mm\""))
    }

    /** A2: FAST/完整光譜 走 VM.toggleEngineType（Vulkan 檢查／recipe／暗房同步），不得直寫。 */
    @Test
    fun engineSwitchGoesThroughViewModelAndReviewKeyIsNotSticky() {
        val code = cameraScreen.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse(
            "screen must not write activeEngine directly",
            Regex("viewModel\\.activeEngine\\s*=(?!=)").containsMatchIn(code)
        )
        assertTrue("screen must delegate to toggleEngineType()", code.contains("viewModel.toggleEngineType()"))
        assertFalse("produceState must not key on lastCaptureKind", code.contains("viewModel.lastCaptureKind"))
        assertTrue("produceState must key on resultPhoto", code.contains("viewModel.resultPhoto"))
    }

}
