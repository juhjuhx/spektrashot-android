package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmAssetStatus
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.ui.components.FilmStockSheetFilterPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G2 v2（G1 canonical 42b3afd）：Phase3 單層面板＋乾淨取景＋狀態可讀＋機身/畫幅/底片分離。
 *
 * 全部 JVM（junit），無 Robolectric / Compose UI 依賴；G1 的 resolver／catalogue／guard
 * 皆為純 Kotlin（已在 G1 的 FilmCanonicalSelectionTest JVM 測過）。
 */
class CameraChromeSelectionTest {

    private fun repoFile(path: String): String {
        val f = File(path)
        if (f.exists()) return f.readText()
        return File("../$path").readText()
    }

    private val screen by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt") }
    private val chrome by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/components/CameraFirstChromeR5.kt") }
    private val picker by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/components/FilmPicker.kt") }
    private val aspect by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/components/AspectRatioPicker.kt") }
    private val sheet by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/components/FilmStockSheet.kt") }
    private val darkroom by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt") }
    private val viewModel by lazy { repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt") }

    // ── 一、單層面板（互斥、不開第二層）─────────────────────────────────
    @Test
    fun singlePanelStateAndDispatchAreSingleLayer() {
        assertTrue(screen.contains("var r5PanelName by rememberSaveable"))
        assertTrue(screen.contains("R5Panel.valueOf(it)"))
        assertFalse("不得再開第二層底片 ModalBottomSheet", screen.contains("ModalBottomSheet"))
        assertFalse("FilmStockSheet 本身不得是 ModalBottomSheet", sheet.contains("ModalBottomSheet("))
        assertFalse("FilmStockSheet 不得再彈 AlertDialog 第二層", sheet.contains("AlertDialog("))
        assertTrue(screen.contains("LaunchedEffect(r5PanelName)"))
        assertTrue(screen.contains("stockSheetOpen = false"))
        assertEquals("STOCK", FilmStockGuardPolicy.nextPanel(null, "STOCK"))
        assertEquals("ASPECT", FilmStockGuardPolicy.nextPanel("STOCK", "ASPECT"))
        assertNull(FilmStockGuardPolicy.nextPanel("STOCK", "STOCK"))
        assertNull(FilmStockGuardPolicy.nextPanel("STOCK", null))
    }

    @Test
    fun panelEnumIsUnchangedAndStillNinePanels() {
        assertTrue(chrome.contains("enum class R5Panel { BODY, STOCK, ROLL, ASPECT, EXPOSURE, ISO, SHUTTER, SETTINGS, LENS }"))
        assertEquals(9, chrome.substringAfter("enum class R5Panel {").substringBefore("}").split(",").size)
    }

    @Test
    fun allPanelsRouteThroughSingleWhenDispatch() {
        listOf(
            "R5Panel.BODY ->", "R5Panel.STOCK ->", "R5Panel.ROLL ->", "R5Panel.ASPECT ->",
            "R5Panel.EXPOSURE ->", "R5Panel.ISO, R5Panel.SHUTTER ->", "R5Panel.SETTINGS ->", "R5Panel.LENS ->"
        ).forEach { assertTrue("missing dispatch $it", screen.contains(it)) }
    }

    // ── 二、乾淨取景：EV/閃燈收進 EXPOSURE；鏡頭 rail／快門／直出整卷保留 ──
    @Test
    fun viewfinderControlsNoLongerRenderEvAndFlashRows() {
        val stripAt = chrome.indexOf("fun R5ExposureStrip(")
        assertTrue("缺少 R5ExposureStrip", stripAt >= 0)
        val controlsBody = chrome.substring(0, stripAt)
        assertFalse(controlsBody.contains("s.evControl?.let"))
        assertFalse(controlsBody.contains("s.flashTorch?.let"))
        assertTrue(chrome.contains("s.evControl?.let"))
        assertTrue(chrome.contains("s.flashTorch?.let"))
        assertTrue(screen.contains("R5ExposureStrip(state = r5State, actions = r5Actions)"))
    }

    @Test
    fun lensRailShutterAndModeRemainInline() {
        assertTrue(chrome.contains("LazyRow("))
        assertTrue(chrome.contains("a.selectLens("))
        assertTrue(chrome.contains("a.shoot"))
        assertTrue(chrome.contains("\"拍攝\""))
        assertTrue(chrome.contains("a.review"))
        assertTrue(chrome.contains("R5Mode.DIRECT to \"直出\""))
        assertTrue(chrome.contains("R5Mode.ROLL to \"整卷\""))
        listOf("R5Panel.ASPECT", "R5Panel.EXPOSURE", "R5Panel.ISO", "R5Panel.SHUTTER").forEach {
            assertTrue("field row missing $it", chrome.contains("a.openPanel($it)"))
        }
    }

    // ── 三、狀態可讀：requested/actual/tier/fallback、load/FAILED/逾時、不支援原因 ──
    @Test
    fun engineLineShowsRequestedActualAndFallback() {
        val same = ChromeStatusPolicy.engineLine(
            requestedEngine = EngineType.SPECTRAL,
            actualEngine = EngineType.SPECTRAL,
            fallbackReason = null
        )
        assertTrue(same.contains("引擎："))
        assertTrue(same.contains("要求"))
        assertFalse("沒有回退時不得出現回退字樣", same.contains("已回退"))

        val fallback = ChromeStatusPolicy.engineLine(
            requestedEngine = EngineType.SPECTRAL,
            actualEngine = EngineType.FAST,
            fallbackReason = "FULL 不可用：no vulkan"
        )
        assertTrue(fallback.contains("已回退"))
        assertTrue(fallback.contains("FULL 不可用：no vulkan"))

        val unknown = ChromeStatusPolicy.engineLine(
            requestedEngine = EngineType.SPECTRAL,
            actualEngine = EngineType.FAST,
            fallbackReason = null
        )
        assertTrue("fallback 沒原因也要說出來", unknown.contains("未回報原因"))

        val withTier = ChromeStatusPolicy.engineLine(
            requestedEngine = EngineType.FAST,
            actualEngine = EngineType.FAST,
            fallbackReason = null,
            tier = "FAST"
        )
        assertTrue("tier 只附加真實 lastRenderTier", withTier.contains("層級 FAST"))
    }

    @Test
    fun renderStateLineCoversLoadingFailedTimeoutAndIdentity() {
        assertEquals("處理中…", ChromeStatusPolicy.renderStateLine(true, null, null, null, null))
        assertEquals("失敗：boom", ChromeStatusPolicy.renderStateLine(false, "boom", null, null, null))
        assertEquals("套用失敗：oom", ChromeStatusPolicy.renderStateLine(false, null, "FAILED", "oom", null))
        val timeout = ChromeStatusPolicy.renderStateLine(
            false, null, null, null, "GPU_PREVIEW:FIRST_FRAME_TIMEOUT"
        )
        assertTrue(timeout!!.contains("逾時"))
        assertEquals("未套用底片（identity）", ChromeStatusPolicy.renderStateLine(false, null, "IDENTITY", null, null))
        assertNull(ChromeStatusPolicy.renderStateLine(false, null, "APPLIED", null, null))
    }

    @Test
    fun unsupportedReasonsCollectControlNoteAndEngineReason() {
        val reasons = ChromeStatusPolicy.unsupportedReasons(
            controlNote = "AE 未套用",
            evReason = null,
            flashReason = "無閃燈",
            torchReason = null,
            lensReason = null,
            engineReason = "FULL 不可用：no vulkan"
        )
        assertTrue(reasons.contains("AE 未套用"))
        assertTrue(reasons.contains("無閃燈"))
        assertTrue(reasons.contains("FULL 不可用：no vulkan"))
        assertNull(ChromeStatusPolicy.unsupportedLine(emptyList()))
        assertTrue(ChromeStatusPolicy.unsupportedLine(reasons)!!.startsWith("不支援："))
    }

    @Test
    fun settingsPanelShowsEngineAndUnsupportedLinesFromRealState() {
        assertTrue(screen.contains("ChromeStatusPolicy.engineLine("))
        assertTrue(screen.contains("ChromeStatusPolicy.unsupportedReasons("))
        assertTrue(screen.contains("ChromeStatusPolicy.unsupportedLine("))
        assertTrue(screen.contains("viewModel.lastRenderRequestedEngine"))
        assertTrue(screen.contains("viewModel.lastRenderFallbackReason"))
        assertTrue(screen.contains("tier = viewModel.lastRenderTier.name"))
        assertFalse("引擎/狀態不得手寫假 tier 字串", screen.contains("lastRenderTier = \""))
        assertTrue(chrome.contains("state.engineStatus?.let"))
        assertTrue(chrome.contains("state.renderState?.let"))
    }

    // ── 四、機身/畫幅/底片分離：卷鎖、不靜默換卷、canonical id 一致 ─────────
    @Test
    fun rollLocksAspectAndStockAndShowsReadableReason() {
        assertTrue(FilmStockGuardPolicy.aspectLockedByRoll(true))
        assertFalse(FilmStockGuardPolicy.aspectLockedByRoll(false))
        assertTrue(FilmStockGuardPolicy.stockLockedByRoll(true))
        assertEquals(FilmStockGuardPolicy.GuardDecision.BLOCK, FilmStockGuardPolicy.aspectChangeDecision(true))
        assertEquals(FilmStockGuardPolicy.GuardDecision.ALLOW, FilmStockGuardPolicy.aspectChangeDecision(false))
        assertEquals(
            FilmStockGuardPolicy.GuardDecision.BLOCK,
            FilmStockGuardPolicy.stockChangeDecision(true, "kodak_portra_400", "kodak_gold_200")
        )
        assertEquals(
            FilmStockGuardPolicy.GuardDecision.ALLOW,
            FilmStockGuardPolicy.stockChangeDecision(true, "kodak_portra_400", "kodak_portra_400")
        )
        assertEquals(
            FilmStockGuardPolicy.GuardDecision.ALLOW,
            FilmStockGuardPolicy.stockChangeDecision(false, "kodak_portra_400", "kodak_gold_200")
        )
        assertEquals(
            "requestedId 缺失時不得放行",
            FilmStockGuardPolicy.GuardDecision.BLOCK,
            FilmStockGuardPolicy.stockChangeDecision(true, "kodak_portra_400", null)
        )
        assertTrue(FilmStockGuardPolicy.panelLockReason("ASPECT", true)!!.contains("已裝卷"))
        assertNull(FilmStockGuardPolicy.panelLockReason("EXPOSURE", true))
        assertTrue(screen.contains("FilmStockGuardPolicy.ASPECT_LOCKED_MESSAGE"))
        assertTrue(screen.contains("FilmStockGuardPolicy.aspectChangeDecision("))
        assertTrue(aspect.contains("enabled: Boolean = true"))
        assertTrue(aspect.contains("enabled = enabled"))
    }

    @Test
    fun stockGuardUsesG1CanonicalIdsAndNeverSilentlySwitches() {
        assertEquals(
            "legacy alias 與 canonical id 同款應放行",
            FilmStockGuardPolicy.GuardDecision.ALLOW,
            FilmStockGuardPolicy.stockChangeDecision(true, "fujifilm_c200", "fuji_c200")
        )
        assertEquals(
            FilmStockGuardPolicy.GuardDecision.ALLOW,
            FilmStockGuardPolicy.stockChangeDecision(true, "fuji_c200", "fujifilm_c200")
        )
        assertEquals(
            "不同 ISO（Velvia 50 vs Velvia 100）不得視為同款",
            FilmStockGuardPolicy.GuardDecision.BLOCK,
            FilmStockGuardPolicy.stockChangeDecision(true, "fujifilm_velvia_100", "fuji_velvia_50")
        )
        assertEquals(
            FilmStockGuardPolicy.GuardDecision.BLOCK,
            FilmStockGuardPolicy.stockChangeDecision(true, "fuji_c200", "ilford_hp5_plus")
        )
        assertTrue(FilmStockGuardPolicy.stockChangeDecision(false, null, "x") == FilmStockGuardPolicy.GuardDecision.ALLOW)
        assertTrue(screen.contains("R5StockGuardPolicy.decide("))
        assertTrue(screen.contains("viewModel.selectPreset(preset)"))
        assertTrue(screen.contains("R5StockGuardPolicy.ROLL_LOCKED_MESSAGE"))
        assertTrue("選全列表底片須走 G1 stock 入口", screen.contains("viewModel.selectFilmStock(plan.stock)"))
        assertTrue("不可用時要顯示 resolver 真實 reason", screen.contains("plan.reason"))
    }

    @Test
    fun g1CanonicalListAndRealStatusReasonsAreSingleSource() {
        val stocks = FilmStockCatalogue.verifiedStocks
        assertTrue(stocks.isNotEmpty())
        assertEquals("id 不得重複", stocks.map { it.id }.size, stocks.map { it.id }.toSet().size)
        assertEquals("FilmPresets.all 與 verifiedStocks 必須同源", stocks.map { it.id }.toSet(), FilmPresets.all.map { it.id }.toSet())
        assertTrue(stocks.any { it.id == "kodak_portra_400" })
        assertTrue(stocks.any { it.id == "fujifilm_xtra_400" })
        // 每款 verified stock 都有真實 resolution 與 category（不是恆 null）
        stocks.forEach { stock ->
            val r = FilmPresetResolver.resolveCanonical(stock.id)
            assertTrue("verified stock 必須 isAvailable: ${stock.id}", r.isAvailable)
            assertEquals(stock.id, r.canonicalId)
            assertNotNull(stock.category.label.takeIf { it.isNotBlank() })
        }

        // 不可用項目：真實 status 與 reason，不靜默替換，也不改目前 recipe。
        val v50 = FilmPresetResolver.resolveCanonical("fuji_velvia_50")
        assertEquals(FilmAssetStatus.UNAVAILABLE, v50.status)
        assertFalse(v50.isAvailable)
        assertTrue(v50.reason!!.contains("ISO"))
        val current = FilmRecipe.defaultFor(FilmStockCatalogue.byId("kodak_portra_400")!!)
        val rejected = FilmPresetResolver.planStockSelection(
            requestedId = "fuji_velvia_50",
            currentRecipe = current,
            activeEngine = EngineType.SPECTRAL,
            currentStock = FilmStockCatalogue.byId("kodak_portra_400")
        )
        assertFalse(rejected.accepted)
        assertEquals(current, rejected.recipe)
        assertEquals(0, rejected.previewGenerationDelta)
        assertNotNull(rejected.reason)

        val internal = FilmPresetResolver.resolveCanonical(FilmStockCatalogue.INTERNAL_SCAN_DIRECT)
        assertEquals(FilmAssetStatus.INTERNAL, internal.status)
        assertFalse(internal.isAvailable)

        assertTrue(screen.contains("FilmStockCatalogue.verifiedStocks"))
        assertTrue(screen.contains("FilmPresetResolver.planStockSelection("))
        assertFalse("G1 已固定，不得再留 TODO(G1) 佔位", screen.contains("TODO(G1)"))
        assertFalse(sheet.contains("categoryOf: (FilmStock) -> String? = { null }"))
        assertFalse(sheet.contains("unavailableReason"))
        assertTrue(sheet.contains("FilmPresetResolver.resolveCanonical(it.id)"))
        assertTrue(sheet.contains("it.category.label"))
        assertTrue(sheet.contains("resolution.reason"))
    }

    // ── 五、onOpenAll 真開同層可捲清單＋搜尋、選完回取景 ─────────────────
    @Test
    fun onOpenAllOpensSingleLayerScrollableSearchableListAndReturnsToViewfinder() {
        assertTrue(picker.contains("onOpenAll"))
        assertTrue(picker.contains("text = \"全部\""))
        assertTrue(screen.contains("onOpenAll = { stockSheetOpen = true; stockQuery = \"\" }"))
        assertTrue(screen.contains("FilmStockSheet("))
        // 清單在外層 STСOCK 面板的 verticalScroll 內（同層可捲），本身不開第二層捲動 Dialog。
        assertTrue(screen.contains("verticalScroll(rememberScrollState())"))
        assertTrue(sheet.contains("OutlinedTextField("))
        assertTrue(sheet.contains("onQueryChange"))
        assertTrue(sheet.contains("onDismiss"))
        // 選中回取景器：pickStock 的 ALLOW 分支關掉 stockSheetOpen、清空搜尋並關面板。
        assertTrue(screen.contains("stockSheetOpen = false"))
        assertTrue(screen.contains("stockQuery = \"\""))
        assertTrue(screen.contains("r5PanelName = null"))
    }

    @Test
    fun stockSheetFilterPolicySearchesAndGroupsByRealCategory() {
        val stocks = FilmStockCatalogue.verifiedStocks
        val portra = FilmStockSheetFilterPolicy.filter(stocks, "portra")
        assertTrue(portra.isNotEmpty())
        assertTrue(portra.all { it.displayName.contains("Portra", true) || it.id.contains("portra", true) })
        assertTrue(FilmStockSheetFilterPolicy.filter(stocks, "zzzz").isEmpty())
        assertEquals(stocks.size, FilmStockSheetFilterPolicy.filter(stocks, "  ").size)
        val groups = FilmStockSheetFilterPolicy.group(stocks, "")
        assertEquals(stocks.size, groups.sumOf { it.second.size })
        groups.forEach { (category, list) -> assertTrue(list.all { it.category.label == category }) }
        assertTrue(groups.size >= 3)
        val uncategorised = FilmStockSheetFilterPolicy.group(stocks, "") { null }
        assertEquals(1, uncategorised.size)
        assertEquals(FilmStockSheetFilterPolicy.ALL_CATEGORIES, uncategorised[0].first)
        assertTrue(FilmStockSheetFilterPolicy.emptyHint("zzzz").contains("zzzz"))
        assertTrue(FilmStockSheetFilterPolicy.emptyHint("").isNotEmpty())
    }

    // ── 六、48dp／327dp／橫向／大字級／TalkBack／selected 源碼斷言 ─────────
    @Test
    fun touchTargetsAreAtLeast48dp() {
        assertTrue(sheet.contains("heightIn(min = 48.dp)"))
        assertTrue(chrome.contains("heightIn(min = 48.dp)"))
        assertTrue(chrome.contains("defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)"))
        assertTrue(aspect.contains("defaultMinSize(minHeight = 48.dp)"))
        assertTrue(picker.contains("defaultMinSize(minHeight = 48.dp)"))
        assertTrue(screen.contains("heightIn(min = 48.dp)"))
    }

    @Test
    fun narrow327dpLandscapeAndLargeFontLayoutsAreHandled() {
        // 327dp：清單與面板全部 fillMaxWidth 隨可用寬縮放，沒有 >327dp 的固定寬度。
        assertTrue(sheet.contains("fillMaxWidth()"))
        assertFalse("清單不得使用固定寬（327dp 窄視窗會溢出）", sheet.contains(".width("))
        assertTrue(screen.contains("verticalScroll(rememberScrollState())"))
        val fixedWidths = Regex("""\.width\((\d+)\.dp\)""").findAll(chrome)
            .map { it.groupValues[1].toInt() }.toList()
        assertTrue("取景 chrome 所有固定寬必須 ≤327dp: $fixedWidths", fixedWidths.all { it <= 327 })
        // 橫向：landscape 分支與面板高度上限仍保留。
        assertTrue(chrome.contains("if (landscape)"))
        assertTrue(chrome.contains("0.82f"))
        // 大字級：文字行使用 sp／MaterialTheme typography，且沒有固定 .height(...) 把放大字裁掉。
        assertFalse("不得用固定 height 裁掉大字級文字", Regex("""\.height\(\d+\.dp\)""").containsMatchIn(chrome))
        assertFalse("清單不得用固定 height 裁字", Regex("""\.height\(\d+\.dp\)""").containsMatchIn(sheet))
        assertTrue(chrome.contains(".sp"))
        assertTrue(sheet.contains("MaterialTheme.typography"))
    }

    @Test
    fun talkBackAndSelectedSemanticsAreExposed() {
        assertTrue(sheet.contains("this.selected = selected"))
        assertTrue(sheet.contains("stateDescription = if (selected) \"已選\" else \"未選\""))
        assertTrue(sheet.contains("已選"))
        assertTrue(sheet.contains("不可用："))
        assertTrue(picker.contains("this.selected = isSelected"))
        assertTrue(picker.contains("stateDescription = if (isSelected) \"已選\" else \"未選\""))
        assertTrue(aspect.contains("this.selected = isSelected"))
        assertTrue(chrome.contains("this.selected = stop.confirmed"))
        assertTrue(chrome.contains("this.selected = selected"))
        assertTrue(screen.contains("this.selected = selected"))
    }

    // ── 七、既有乾淨拆除 ────────────────────────────────────────────────
    @Test
    fun unusedQuickPickerStateIsGone() {
        assertFalse(screen.contains("var showConfig by rememberSaveable"))
        assertFalse(screen.contains("var showQuickPicker by rememberSaveable"))
    }

    // ── 八、暗房比原圖只影響顯示，不改匯出（G0 已在 42b3afd 內）───────────
    @Test
    fun darkroomCompareOriginalIsDisplayOnlyAndSeparateFromExport() {
        assertTrue(darkroom.contains("viewModel.compareOriginal"))
        assertTrue(darkroom.contains("viewModel.exportOriginalPhotoToGallery"))
        assertTrue(darkroom.contains("\"匯出原片\""))
        assertTrue(darkroom.contains("\"匯出成片\""))
        assertFalse(
            "匯出按鈕文字不得由 showOriginal 決定",
            darkroom.contains("if (viewModel.showOriginal) \"匯出原片\" else \"匯出成片\"")
        )
    }

    @Test
    fun viewModelCompareOriginalDoesNotDriveExportIntent() {
        assertTrue(viewModel.contains("compareOriginal"))
        assertTrue(viewModel.contains("fun exportOriginalPhotoToGallery("))
        assertFalse(
            "匯出意圖不得由 showOriginal 決定",
            viewModel.contains("val showOriginalAtSubmit = showOriginal")
        )
    }
}
