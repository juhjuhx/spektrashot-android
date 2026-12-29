package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.LensSelectOutcome
import com.spektrashoot.app.camera.PendingLensZoom
import com.spektrashoot.app.camera.PendingZoomAction
import com.spektrashoot.app.camera.R5LensApplyPolicy
import com.spektrashoot.app.camera.R5LensRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R5 C1a1/C1a2 行為缺口（Owner #43 comment 8183898749）的 JVM 回歸。
 *
 * 純邏輯 policy 直接跑；UI/ViewModel 接線用原始碼結構斷言（JVM 無法建
 * ComponentActivity/Compose，真正行為由 compile + instrumented journey 覆蓋）。
 */
class R5CameraFirstGapsTest {

    private fun repoFile(path: String): String {
        val candidates = listOf(path, "../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    private val screen by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
    }
    private val darkroom by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt")
    }
    private val mainActivity by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt")
    }
    private val viewModel by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
    }
    private val scanner by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/camera/CameraCapabilityScanner.kt")
    }
    private val lensDescriptor by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/camera/LensDescriptor.kt")
    }

    // ── BodyDefaultsPolicy：機身 → 真片幅/焦距/畫幅 ─────────────────────
    @Test
    fun bodyDefaultsMatchBodyLabels() {
        assertEquals("35mm", BodyDefaultsPolicy.defaultsFor("rf").filmFormat)
        assertEquals(35.0f, BodyDefaultsPolicy.defaultsFor("rf").filmFormatMm)
        assertEquals("3:2", BodyDefaultsPolicy.defaultsFor("rf").outputAspectId)

        assertEquals("half", BodyDefaultsPolicy.defaultsFor("hf").filmFormat)
        assertEquals(17.5f, BodyDefaultsPolicy.defaultsFor("hf").filmFormatMm)
        assertEquals("4:3", BodyDefaultsPolicy.defaultsFor("hf").outputAspectId)

        assertEquals("6x7", BodyDefaultsPolicy.defaultsFor("mf").filmFormat)
        assertEquals(70.0f, BodyDefaultsPolicy.defaultsFor("mf").filmFormatMm)
        assertEquals("stock", BodyDefaultsPolicy.defaultsFor("mf").outputAspectId)

        assertEquals("instant-square", BodyDefaultsPolicy.defaultsFor("instant").filmFormat)
        assertEquals(42.0f, BodyDefaultsPolicy.defaultsFor("instant").filmFormatMm)
        assertEquals("1:1", BodyDefaultsPolicy.defaultsFor("instant").outputAspectId)

        assertEquals(6, BodyDefaultsPolicy.labels().size)
    }

    @Test
    fun bodyDefaultsBlockWhenRollLoaded() {
        val blocked = BodyDefaultsPolicy.planSelection("mf", rollLoaded = true)
        assertFalse(blocked.allowed)
        assertEquals(BodyDefaultsPolicy.REASON_ROLL_LOADED, blocked.reason)
        assertEquals("6x7", blocked.defaults.filmFormat)

        val allowed = BodyDefaultsPolicy.planSelection("mf", rollLoaded = false)
        assertTrue(allowed.allowed)
        assertEquals(null, allowed.reason)
    }

    @Test
    fun bodySpecForMediumFormatMatchesLabel() {
        val spec = BodySpecs.forVariant("mf")
        assertEquals("6x7", spec.filmFormat)
        assertEquals("120_6x7_10", spec.defaultPreset().id)
    }

    // ── R5StockGuardPolicy：已裝卷不可中途換片 ──────────────────────────
    @Test
    fun stockGuardAllowsDirectAndSameStockOnly() {
        assertEquals(
            StockChangeDecision.ALLOW,
            R5StockGuardPolicy.decide(rollLoaded = false, loadedFilmStock = "kodak_portra_400", requestedPresetId = "kodak_ektar_100")
        )
        assertEquals(
            StockChangeDecision.ALLOW,
            R5StockGuardPolicy.decide(rollLoaded = true, loadedFilmStock = "kodak_portra_400", requestedPresetId = "kodak_portra_400")
        )
        assertEquals(
            StockChangeDecision.BLOCK_ROLL_LOCKED,
            R5StockGuardPolicy.decide(rollLoaded = true, loadedFilmStock = "kodak_portra_400", requestedPresetId = "kodak_ektar_100")
        )
        assertEquals(
            StockChangeDecision.ALLOW,
            R5StockGuardPolicy.decide(rollLoaded = true, loadedFilmStock = null, requestedPresetId = "kodak_ektar_100")
        )
    }

    // ── R5LensApplyPolicy：先換鏡、等新綁定回讀，才送 zoom ──────────────
    @Test
    fun logicalZoomReplaysOnlyAfterNewBindingConfirmed() {
        val route = R5LensRoute.LogicalZoom(id = "2", ratio = 2.0f, expectedPhysicalId = "3")
        // 目前綁定同一 logical → 直接送 zoom
        val same = R5LensApplyPolicy.onSelect(route, confirmedCameraId = "2", currentEpoch = 5L)
        assertTrue(same is LensSelectOutcome.ZoomOnly)
        assertEquals(2.0f, (same as LensSelectOutcome.ZoomOnly).ratio)

        // 目前綁定別的鏡頭 → 先重綁、pending 等 epoch 更新
        val rebind = R5LensApplyPolicy.onSelect(route, confirmedCameraId = "0", currentEpoch = 5L)
        assertTrue(rebind is LensSelectOutcome.RebindThenZoom)
        val pending = (rebind as LensSelectOutcome.RebindThenZoom).pending
        assertEquals("2", pending.cameraId)
        assertEquals(2.0f, pending.ratio)
        assertEquals(5L, pending.requestedEpoch)

        // 舊 epoch：keep（尚未重綁）
        assertEquals(PendingZoomAction.Keep, R5LensApplyPolicy.onBindUpdate(pending, "2", 5L))
        // 新 epoch 但回讀還在空中：keep
        assertEquals(PendingZoomAction.Keep, R5LensApplyPolicy.onBindUpdate(pending, null, 6L))
        // 新 epoch 且 confirmed 相符：送出 zoom
        val apply = R5LensApplyPolicy.onBindUpdate(pending, "2", 6L)
        assertTrue(apply is PendingZoomAction.Apply)
        assertEquals(2.0f, (apply as PendingZoomAction.Apply).ratio)
        // 新 epoch 但被系統換到別的鏡頭：clear（不亂送）
        assertEquals(PendingZoomAction.Clear, R5LensApplyPolicy.onBindUpdate(pending, "1", 6L))
        assertEquals(PendingZoomAction.Keep, R5LensApplyPolicy.onBindUpdate(null, "2", 6L))
    }

    @Test
    fun directRouteSelectsThatCameraDirectly() {
        val route = R5LensRoute.DirectExposed(id = "0")
        val out = R5LensApplyPolicy.onSelect(route, confirmedCameraId = "1", currentEpoch = 3L)
        assertTrue(out is LensSelectOutcome.Direct)
        assertEquals("0", (out as LensSelectOutcome.Direct).cameraId)
    }

    // ── 接線結構：UI / ViewModel / Scanner 真的接上，不是只放常數 ────────
    @Test
    fun bodyAndStockPanelsAreWiredToRealState() {
        assertTrue("BODY 面板必須呼叫 applyBodyDefaults", screen.contains("viewModel.applyBodyDefaults("))
        assertTrue("BODY 面板不得再只寫本地 bodyVariant", !screen.contains("var bodyVariant by rememberSaveable"))
        assertTrue(screen.contains("BodyDefaultsPolicy.labels()"))
        assertTrue("STOCK 面板必須經守門", screen.contains("R5StockGuardPolicy.decide("))
        assertTrue(screen.contains("viewModel.selectPreset(preset)"))
        assertTrue(viewModel.contains("fun applyBodyDefaults(variant: String): Boolean"))
        assertTrue(viewModel.contains("filmFormatMm = plan.defaults.filmFormatMm"))
        assertTrue(viewModel.contains("outputAspectRatio = aspectId"))
        assertTrue(viewModel.contains("putString(\"body_variant\""))
    }

    @Test
    fun lensVerdictUsesRealEpochAndPhysicalReadback() {
        assertTrue(screen.contains("epochMatches = ui.finder.epoch == currentBindEpoch"))
        assertTrue(screen.contains("actualPhysicalId = ui.finder.physical"))
        assertFalse("不得再用 confirmedCameraId != null 冒充 epoch 比對", screen.contains("epochMatches = ui.lens.confirmedCameraId != null"))
        assertFalse("不得再把 actualPhysicalId 硬寫 null", screen.contains("actualPhysicalId = null"))
        assertTrue(screen.contains("R5LensApplyPolicy.onSelect("))
        assertTrue(screen.contains("R5LensApplyPolicy.onBindUpdate("))
        assertTrue(screen.contains("physicalChildEquivalentMm"))
        assertTrue(lensDescriptor.contains("val physicalChildEquivalentMm: Map<String, Float>"))
        assertTrue(scanner.contains("physicalChildEquivalentMm = physicalChildEq"))
    }

    @Test
    fun flipTogglesFrontAndRestoresLastBackLens() {
        assertTrue(screen.contains("var lastBackCameraId by rememberSaveable"))
        assertTrue(screen.contains("if (ui.lens.isBackFacing)"))
        assertTrue(screen.contains("flip = flipLens"))
    }

    @Test
    fun reviewThumbIsSampledNotFullDecode() {
        assertFalse("上一張縮圖不得整張 decodeFile", screen.contains("decodeFile(path)"))
        assertTrue(screen.contains("AsyncImage("))
        assertTrue(screen.contains("model = java.io.File(path)"))
        assertTrue(screen.contains("contentDescription = \"上一張\""))
    }

    @Test
    fun darkroomHeaderIsTheR5HeaderAndTabsDoNotOverlap() {
        assertTrue(darkroom.contains("R5DarkroomHeader("))
        assertTrue(darkroom.contains("engineLabel = if (viewModel.activeEngine == EngineType.SPECTRAL) \"完整光譜\" else \"FAST 快顯\""))
        assertTrue(darkroom.contains("back = { if (!viewModel.exportInProgress) onRetake() }"))
        assertFalse("舊 ScrollableTabRow 長標題會與標題列重疊", darkroom.contains("ScrollableTabRow("))
        assertTrue(darkroom.contains("TabRow("))
        assertTrue(darkroom.contains("listOf(\"底片\", \"沖印\", \"色調\", \"細節\")"))
        assertTrue(darkroom.contains("onOpenRecipeDialog"))
        assertTrue(darkroom.contains("Text(\"配方\""))
    }

    @Test
    fun filmStockBadgeDoesNotDuplicateIso() {
        assertTrue(mainActivity.contains("val isoText = \"${'$'}{stock.boxIso}\""))
        assertTrue(mainActivity.contains("if (!stock.displayName.contains(isoText))"))
    }
}
