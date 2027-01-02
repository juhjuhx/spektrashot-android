package com.spektrashoot.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.ui.theme.CameraSkin
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.ui.state.EngineDisplayPolicy
import com.spektrashoot.app.ui.components.R5DarkroomHeader
import com.spektrashoot.app.model.FilmCategory
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PaperCatalogue
import com.spektrashoot.app.model.RecipeRepository
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * R7 暗房：FILM / PRINT / DETAIL 三個控制頁，全部連動 Native 渲染。
 *
 * UI State → FilmRecipe → Native Params → RenderCoordinator → Native Result → Bitmap。
 */
@Composable
fun DarkroomScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    onRetake: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    val skin = LocalCameraSkin.current
    val photo = viewModel.resultPhoto
    if (photo == null) {
        DarkroomEmptyState(skin = skin, onBack = onRetake)
        return
    }
    val recipe = viewModel.currentRecipe
    val scrollState = rememberScrollState()

    var recipeDialog by remember { mutableStateOf(false) }
    var saveNameDialog by remember { mutableStateOf(false) }
    var exportSavedDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
    ) {
        // 控制面板高度上限自適應，確保小螢幕／橫向時影像仍保有可視區域
        val panelMaxHeight = (maxHeight * AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(maxHeight.value)).coerceIn(180.dp, 450.dp)
        // 平板 / 橫向 / 摺疊：寬度達 600dp 時，預覽與控制面板並排
        val isWide = AdaptiveLayoutPolicy.isSideBySide(maxWidth.value)
        Column(modifier = Modifier.fillMaxSize()) {
        // -------- 頂部列（R5 DARKROOM-HEADER：54dp、單一標題「暗房 · 檢視」、返回／引擎／分享）--------
        // 舊版巨型 Engine 開關與雙列標題會與下方 tab 重疊；R5 契約固定 54dp 一列。
        R5DarkroomHeader(
            engineLabel = EngineDisplayPolicy.darkroomEngineLabel(viewModel.lastRenderEngine),
            busy = viewModel.exportInProgress || viewModel.isProcessing,
            back = { if (!viewModel.exportInProgress) onRetake() },
            toggleEngine = { viewModel.toggleEngineType() },
            share = onShare,
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout)
        )

        // -------- 影像預覽 + 控制面板：寬螢幕並排、窄螢幕堆疊 --------
        if (isWide) {
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                PreviewPane(
                    viewModel = viewModel,
                    photo = photo,
                    skin = skin,
                    modifier = Modifier
                        .weight(AdaptiveLayoutPolicy.PREVIEW_WEIGHT)
                        .fillMaxHeight()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
                ControlPanel(
                    viewModel = viewModel,
                    cameraManager = cameraManager,
                    skin = skin,
                    context = context,
                    recipe = recipe,
                    scrollState = scrollState,
                    onOpenSaveNameDialog = { saveNameDialog = true },
                    onOpenRecipeDialog = { viewModel.refreshRecipes(); recipeDialog = true },
                    onExportSaved = { exportSavedDialog = true },
                    modifier = Modifier
                        .weight(AdaptiveLayoutPolicy.CONTROLS_WEIGHT)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .background(skin.surfaceColor, RoundedCornerShape(topStart = 16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        } else {
            PreviewPane(
                viewModel = viewModel,
                photo = photo,
                skin = skin,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
            ControlPanel(
                viewModel = viewModel,
                cameraManager = cameraManager,
                skin = skin,
                context = context,
                recipe = recipe,
                scrollState = scrollState,
                onOpenSaveNameDialog = { saveNameDialog = true },
                onOpenRecipeDialog = { viewModel.refreshRecipes(); recipeDialog = true },
                onExportSaved = { exportSavedDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = panelMaxHeight)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .background(skin.surfaceColor, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        }
    }

    // -------- 配方對話框 --------
    if (recipeDialog) {
        AlertDialog(
            onDismissRequest = { recipeDialog = false },
            containerColor = skin.surfaceColor,
            title = { Text("底片配方", color = skin.onSurfaceColor, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        "最近配方",
                        style = MaterialTheme.typography.labelMedium,
                        color = skin.primaryColor,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    if (viewModel.savedRecipes.isEmpty()) {
                        Text("尚未儲存任何配方", style = MaterialTheme.typography.labelSmall, color = skin.secondaryTextColor)
                    } else {
                        viewModel.savedRecipes.forEach { saved ->
                            RecipeRow(
                                saved = saved,
                                onLoad = {
                                    viewModel.loadRecipe(saved.recipe)
                                    recipeDialog = false
                                },
                                onRename = { viewModel.renameRecipe(saved.id, "${saved.name} *") },
                                onDuplicate = { viewModel.duplicateRecipe(saved.id) },
                                onDelete = { viewModel.deleteRecipe(saved.id) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { recipeDialog = false }) {
                    Text("關閉", color = skin.primaryColor)
                }
            }
        )
    }

    if (saveNameDialog) {
        var name by remember { mutableStateOf(viewModel.currentRecipe.recipeName.ifBlank { viewModel.currentStock.displayName }) }
        AlertDialog(
            onDismissRequest = { saveNameDialog = false },
            containerColor = skin.surfaceColor,
            title = { Text("儲存配方", color = skin.onSurfaceColor) },
            text = {
                Column {
                    androidx.compose.material3.OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("配方名稱") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.saveCurrentRecipe(name)
                    saveNameDialog = false
                }) { Text("儲存", color = skin.primaryColor) }
            },
            dismissButton = {
                TextButton(onClick = { saveNameDialog = false }) { Text("取消", color = skin.secondaryTextColor) }
            }
        )
    }
    if (exportSavedDialog) {
        AlertDialog(
            onDismissRequest = { exportSavedDialog = false },
            title = { Text("已儲存至相簿") },
            text = { Text("相片已匯出至 Pictures/SpektraShot。") },
            confirmButton = {
                TextButton(onClick = {
                    exportSavedDialog = false
                    onShare()
                }) { Text("分享", color = skin.primaryColor) }
            },
            dismissButton = {
                TextButton(onClick = { exportSavedDialog = false }) { Text("關閉", color = skin.secondaryTextColor) }
            }
        )
    }
}

@Composable
private fun RecipeRow(
    saved: RecipeRepository.SavedRecipe,
    onLoad: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    val skin = LocalCameraSkin.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(saved.name, color = skin.onSurfaceColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(
                "${saved.recipe.filmProfileId} • ${saved.recipe.paperProfileId}",
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp
            )
        }
        TextButton(onClick = onLoad) { Text("套用", color = skin.primaryColor, style = MaterialTheme.typography.labelSmall) }
        TextButton(onClick = onDuplicate) { Text("複製", color = skin.secondaryTextColor, style = MaterialTheme.typography.labelSmall) }
        TextButton(onClick = onRename) { Text("改名", color = skin.secondaryTextColor, style = MaterialTheme.typography.labelSmall) }
        TextButton(onClick = onDelete) { Text("刪除", color = skin.errorColor, style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun EngineBadge(viewModel: SpektraShotViewModel) {
    val skin = LocalCameraSkin.current
    Surface(
        onClick = {
            if (SpectralEngine.isVulkanAvailable) viewModel.toggleEngineType()
        },
        shape = RoundedCornerShape(14.dp),
        color = if (viewModel.activeEngine == EngineType.SPECTRAL) Color(0xFF1B5E20) else Color(0xFF424242),
        border = BorderStroke(1.dp, if (viewModel.activeEngine == EngineType.SPECTRAL) Color(0xFF4CAF50) else Color(0xFF757575))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (viewModel.activeEngine == EngineType.SPECTRAL) Color(0xFF69F0AE) else skin.accentColor)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (viewModel.activeEngine == EngineType.SPECTRAL) "SPECTRAL" else "FAST",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun routeLabel(route: RenderCoordinator.RenderRoute): String = when (route) {
    RenderCoordinator.RenderRoute.FULL_FILM_RENDER -> "Film Render"
    RenderCoordinator.RenderRoute.PRINT_REPRINT -> "Paper Reprint"
    RenderCoordinator.RenderRoute.FAST -> "FAST"
}

// ---------------------------------------------------------------------------
// FILM tab
// ---------------------------------------------------------------------------
@Composable
private fun FilmTab(viewModel: SpektraShotViewModel, recipe: FilmRecipe) {
    val skin = LocalCameraSkin.current

    DarkroomSliderRow(
        label = "底片曝光",
        value = recipe.filmExposureEV,
        valueRange = -3.0f..3.0f,
        valueDisplay = "%+.1f EV".format(recipe.filmExposureEV),
        onValueChange = { viewModel.updateRecipe(recipe.copy(filmExposureEV = it)) }
    )
    DarkroomSliderRow(
        label = "增感/減感",
        value = recipe.pushPullStops,
        valueRange = -2.0f..2.0f,
        valueDisplay = "%+.1f".format(recipe.pushPullStops),
        onValueChange = { viewModel.updateRecipe(recipe.copy(pushPullStops = it)) }
    )
    DarkroomSliderRow(
        label = "顯影 Gamma",
        value = recipe.densityCurveGamma,
        valueRange = 0.5f..2.0f,
        valueDisplay = "%.2f".format(recipe.densityCurveGamma),
        onValueChange = { viewModel.updateRecipe(recipe.copy(densityCurveGamma = it)) }
    )

    // Film format chips
    Text(
        "底片格式",
        style = MaterialTheme.typography.labelSmall,
        color = skin.secondaryTextColor,
        modifier = Modifier.padding(top = 4.dp)
    )
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(FilmRecipe.filmFormats) { (label, mm) ->
            val selected = recipe.filmFormat == label
            Surface(
                onClick = { viewModel.updateRecipe(recipe.copy(filmFormat = label, filmFormatMm = mm)) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) skin.primaryColor else skin.surfaceHighlightColor
            ) {
                Text(
                    text = if (label == "half") "半格" else label,
                    color = if (selected) skin.backgroundColor else skin.onSurfaceColor,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }

    SwitchRow(
        label = "DIR 成色耦合劑",
        checked = recipe.dirCouplersActive,
        onCheckedChange = { viewModel.updateRecipe(recipe.copy(dirCouplersActive = it)) }
    )
    if (recipe.dirCouplersActive) {
        DarkroomSliderRow(
            label = "DIR 強度",
            value = recipe.dirCouplersAmount,
            valueRange = 0f..1f,
            valueDisplay = "%.2f".format(recipe.dirCouplersAmount),
            onValueChange = { viewModel.updateRecipe(recipe.copy(dirCouplersAmount = it)) }
        )
    }

    // 反轉片提示
    if (viewModel.currentStock.category == FilmCategory.COLOR_REVERSAL) {
        Text(
            "正片流程：Direct Scan（不經相紙）",
            style = MaterialTheme.typography.labelSmall,
            color = skin.accentColor,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

// ---------------------------------------------------------------------------
// PRINT tab
// ---------------------------------------------------------------------------
@Composable
private fun PrintTab(viewModel: SpektraShotViewModel, recipe: FilmRecipe) {
    val skin = LocalCameraSkin.current
    val papers = PaperCatalogue.papersForCategory(viewModel.currentStock.category)

    Text("相紙介質", style = MaterialTheme.typography.labelSmall, color = skin.secondaryTextColor)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(papers) { paper ->
            PaperStockBadge(
                paper = paper,
                isSelected = paper.id == recipe.paperProfileId,
                onClick = { viewModel.updateRecipe(recipe.copy(paperProfileId = paper.id)) }
            )
        }
    }

    if (recipe.paperProfileId == "scan_direct") {
        Text(
            "Direct Scan：此相紙跳過放大機，直接掃描底片",
            style = MaterialTheme.typography.labelSmall,
            color = skin.accentColor,
            modifier = Modifier.padding(vertical = 4.dp)
        )
    } else {
        DarkroomSliderRow(
            label = "放大機曝光",
            value = recipe.printExposure,
            valueRange = 0.2f..4.0f,
            valueDisplay = "%.2fx".format(recipe.printExposure),
            onValueChange = { viewModel.updateRecipe(recipe.copy(printExposure = it)) }
        )
    }

    DarkroomSliderRow(
        label = "洋紅濾鏡",
        value = recipe.mFilterShift,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(recipe.mFilterShift),
        onValueChange = { viewModel.updateRecipe(recipe.copy(mFilterShift = it)) }
    )
    DarkroomSliderRow(
        label = "黃色濾鏡",
        value = recipe.yFilterShift,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(recipe.yFilterShift),
        onValueChange = { viewModel.updateRecipe(recipe.copy(yFilterShift = it)) }
    )
    DarkroomSliderRow(
        label = "預閃",
        value = recipe.preflashExposure,
        valueRange = 0f..1f,
        valueDisplay = "%.2f".format(recipe.preflashExposure),
        onValueChange = { viewModel.updateRecipe(recipe.copy(preflashExposure = it)) }
    )
    SwitchRow(
        label = "鏡頭眩光",
        checked = recipe.glareActive,
        onCheckedChange = { viewModel.updateRecipe(recipe.copy(glareActive = it)) }
    )
    if (recipe.glareActive) {
        DarkroomSliderRow(
            label = "眩光強度",
            value = recipe.glareStrength,
            valueRange = 0f..2f,
            valueDisplay = "%.2f".format(recipe.glareStrength),
            onValueChange = { viewModel.updateRecipe(recipe.copy(glareStrength = it)) }
        )
    }
}

// ---------------------------------------------------------------------------
// DETAIL tab
// ---------------------------------------------------------------------------
@Composable
private fun DetailTab(viewModel: SpektraShotViewModel, recipe: FilmRecipe) {
    val skin = LocalCameraSkin.current

    SwitchRow(
        label = "銀鹽顆粒",
        checked = recipe.grainActive,
        onCheckedChange = { viewModel.updateRecipe(recipe.copy(grainActive = it)) }
    )
    if (recipe.grainActive) {
        DarkroomSliderRow(
            label = "顆粒量",
            value = recipe.grainStrength,
            valueRange = 0f..2f,
            valueDisplay = "%.2f".format(recipe.grainStrength),
            onValueChange = { viewModel.updateRecipe(recipe.copy(grainStrength = it)) }
        )
    }

    SwitchRow(
        label = "高光暈染",
        checked = recipe.halationActive,
        onCheckedChange = { viewModel.updateRecipe(recipe.copy(halationActive = it)) }
    )
    if (recipe.halationActive) {
        DarkroomSliderRow(
            label = "暈染量",
            value = recipe.halationStrength,
            valueRange = 0f..2f,
            valueDisplay = "%.2f".format(recipe.halationStrength),
            onValueChange = { viewModel.updateRecipe(recipe.copy(halationStrength = it)) }
        )
        DarkroomSliderRow(
            label = "暈染 Boost",
            value = recipe.halationBoostEv,
            valueRange = 0f..4f,
            valueDisplay = "%.2f EV".format(recipe.halationBoostEv),
            onValueChange = { viewModel.updateRecipe(recipe.copy(halationBoostEv = it)) }
        )
        DarkroomSliderRow(
            label = "散射範圍",
            value = recipe.halationScatter,
            valueRange = 0f..1f,
            valueDisplay = "%.2f".format(recipe.halationScatter),
            onValueChange = { viewModel.updateRecipe(recipe.copy(halationScatter = it)) }
        )
    }

    Text(
        "渲染統計",
        style = MaterialTheme.typography.labelSmall,
        color = skin.secondaryTextColor,
        modifier = Modifier.padding(top = 6.dp)
    )
    Text(
        viewModel.renderStatsText(),
        style = MaterialTheme.typography.labelSmall,
        fontSize = 9.sp,
        color = skin.onSurfaceColor
    )
}

@Composable
private fun PostPrintTab(viewModel: SpektraShotViewModel) {
    val skin = LocalCameraSkin.current
    val t = viewModel.postPrintTone
    // R9 INT-03: 0 = Master, 1 = R, 2 = G, 3 = B。同一組預設曲線套用至所選通道。
    var channel by remember { mutableStateOf(0) }

    Text(
        "Post-Print 色調（輸出後調整，不重跑光譜顯影）",
        style = MaterialTheme.typography.labelSmall,
        color = skin.secondaryTextColor,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
    )

    DarkroomSliderRow("曝光", t.exposure, -2f..2f, "%+.2f EV".format(t.exposure)) {
        viewModel.updatePostPrintTone(t.copy(exposure = it))
    }
    DarkroomSliderRow("亮度", t.brightness, -1f..1f, "%+.2f".format(t.brightness)) {
        viewModel.updatePostPrintTone(t.copy(brightness = it))
    }
    DarkroomSliderRow("對比", t.contrast, -1f..1f, "%+.2f".format(t.contrast)) {
        viewModel.updatePostPrintTone(t.copy(contrast = it))
    }
    DarkroomSliderRow("高光", t.highlights, -1f..1f, "%+.2f".format(t.highlights)) {
        viewModel.updatePostPrintTone(t.copy(highlights = it))
    }
    DarkroomSliderRow("陰影", t.shadows, -1f..1f, "%+.2f".format(t.shadows)) {
        viewModel.updatePostPrintTone(t.copy(shadows = it))
    }
    DarkroomSliderRow("白場", t.whites, -1f..1f, "%+.2f".format(t.whites)) {
        viewModel.updatePostPrintTone(t.copy(whites = it))
    }
    DarkroomSliderRow("黑場", t.blacks, -1f..1f, "%+.2f".format(t.blacks)) {
        viewModel.updatePostPrintTone(t.copy(blacks = it))
    }
    DarkroomSliderRow("飽和度", t.saturation, -1f..1f, "%+.2f".format(t.saturation)) {
        viewModel.updatePostPrintTone(t.copy(saturation = it))
    }
    DarkroomSliderRow("自然飽和", t.vibrance, -1f..1f, "%+.2f".format(t.vibrance)) {
        viewModel.updatePostPrintTone(t.copy(vibrance = it))
    }
    DarkroomSliderRow("色溫", t.temperature, -1f..1f, "%+.2f".format(t.temperature)) {
        viewModel.updatePostPrintTone(t.copy(temperature = it))
    }
    DarkroomSliderRow("色調", t.tint, -1f..1f, "%+.2f".format(t.tint)) {
        viewModel.updatePostPrintTone(t.copy(tint = it))
    }

    Text(
        "色調曲線（Master / R / G / B）",
        style = MaterialTheme.typography.labelSmall,
        color = skin.secondaryTextColor,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    )

    // R9 INT-03：先選通道，再套預設曲線。四條曲線共用同一組控制點選項，
    // 每條曲線都寫入 PostPrintTone 的獨立欄位，Preview 與 Export 共用 pure applyToPixels。
    val channelLabels = listOf("Master", "R", "G", "B")
    val channelColors = listOf(
        skin.primaryColor,
        Color(0xFFE57373), Color(0xFF81C784), Color(0xFF64B5F6)
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        channelLabels.forEachIndexed { idx, label ->
            val selected = channel == idx
            Surface(
                onClick = { channel = idx },
                shape = RoundedCornerShape(8.dp),
                color = if (selected) channelColors[idx] else skin.surfaceHighlightColor,
                modifier = Modifier.height(30.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) skin.backgroundColor else skin.onSurfaceColor
                    )
                }
            }
        }
    }

    val activePoints = when (channel) {
        1 -> t.redCurvePoints
        2 -> t.greenCurvePoints
        3 -> t.blueCurvePoints
        else -> t.curvePoints
    }
    val curves = listOf(
        "線性" to emptyList<Float>(),
        "柔和 S" to listOf(0f, 0.20f, 0.50f, 0.80f, 1f),
        "強 S" to listOf(0f, 0.10f, 0.50f, 0.90f, 1f),
        "褪色" to listOf(0.08f, 0.28f, 0.55f, 0.82f, 0.96f)
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        curves.forEach { (label, points) ->
            val selected = activePoints == points
            Surface(
                onClick = {
                    viewModel.updatePostPrintTone(
                        when (channel) {
                            1 -> t.copy(redCurvePoints = points)
                            2 -> t.copy(greenCurvePoints = points)
                            3 -> t.copy(blueCurvePoints = points)
                            else -> t.copy(curvePoints = points)
                        }
                    )
                },
                shape = RoundedCornerShape(8.dp),
                color = if (selected) skin.primaryColor else skin.surfaceHighlightColor,
                modifier = Modifier.height(30.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) skin.backgroundColor else skin.onSurfaceColor
                    )
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = {
            viewModel.updatePostPrintTone(com.spektrashoot.app.finish.PostPrintTone())
        }) {
            Text("重置色調", style = MaterialTheme.typography.labelSmall, color = skin.primaryColor)
        }
        Text(
            "長按預覽可比較原圖",
            style = MaterialTheme.typography.labelSmall,
            color = skin.secondaryTextColor
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val skin = LocalCameraSkin.current
    Row(
        modifier = Modifier.fillMaxWidth().height(34.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = skin.onSurfaceColor)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
        )
    }
}


// ---------------------------------------------------------------------------
// M5 Adaptive UI: the preview pane and control panel are shared, verbatim,
// between compact (stacked) and wide (side-by-side) arrangements. Only the
// OUTER layout differs; the spectral controls, Before/After gesture, badges
// and dialogs are unchanged.
// ---------------------------------------------------------------------------
@Composable
private fun PreviewPane(
    viewModel: SpektraShotViewModel,
    photo: PhotoResult,
    skin: CameraSkin,
    modifier: Modifier = Modifier
) {
    // r2 P0：比較手勢只影響顯示；頁面離去或照片切換時必定復位，殘留不會帶進匯出。
    DisposableEffect(photo.id) {
        onDispose { viewModel.compareOriginal = false }
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
            val showingOriginal = viewModel.compareOriginal || viewModel.showOriginal
            val preview = viewModel.previewBitmap
            when {
                showingOriginal && photo.originalFile != null -> {
                    AsyncImage(
                        model = photo.originalFile,
                        contentDescription = "原圖",
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
                preview != null -> {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = "暗房預覽",
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
                photo.processedFile != null && photo.processedFile.exists() -> {
                    AsyncImage(
                        model = photo.processedFile,
                        contentDescription = "成片",
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
                else -> CircularProgressIndicator(color = skin.primaryColor)
            }

            // 狀態徽章：requested/actual engine+tier、渲染路徑、fallback/error
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xBB000000)
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    val requestedEngine = viewModel.lastRenderRequestedEngine
                    val requestedTier = viewModel.lastRenderRequestedTier
                    Text(
                        text = "actual ${viewModel.lastRenderEngine.name}/${viewModel.lastRenderTier.name} • ${viewModel.lastRenderElapsedMs}ms",
                        color = if (viewModel.lastRenderEngine == EngineType.SPECTRAL) Color(0xFF81C784) else skin.accentColor,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = "requested ${requestedEngine?.name ?: "-"}/${requestedTier?.name ?: "-"} → actual ${viewModel.lastRenderTier.name}",
                        color = Color(0xFFE0E0E0),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp
                    )
                    Text(
                        text = routeLabel(viewModel.lastRenderRoute),
                        color = Color(0xFFE0E0E0),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp
                    )
                    viewModel.lastRenderFallbackReason?.takeIf { it.isNotBlank() }?.let { reason ->
                        Text(
                            text = "fallback: $reason",
                            color = Color(0xFFFFB74D),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 8.sp
                        )
                    }
                    viewModel.lastRenderErrorMsg?.takeIf { it.isNotBlank() }?.let { message ->
                        Text(
                            text = "error: $message",
                            color = Color(0xFFFF8A80),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 8.sp
                        )
                    }
                }
            }

            // 失敗訊息必須在暗房畫面可見（不只在 logcat）。
            (viewModel.errorMessage ?: viewModel.lastRenderErrorMsg)
                ?.takeIf { it.isNotBlank() }
                ?.let { message ->
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xCC8B1A1A)
                    ) {
                        Text(
                            text = message,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

            if (viewModel.isProcessing) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x66000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = skin.primaryColor, modifier = Modifier.size(34.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("SPECTRAL 渲染中…", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Before / After
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                viewModel.compareOriginal = true
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    // 取消/離頁/焦點遺失都必須歸零，不能殘留成匯出意圖。
                                    viewModel.compareOriginal = false
                                }
                            }
                        )
                    },
                color = Color(0xCC000000),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Compare,
                        contentDescription = "比較",
                        tint = if (showingOriginal) skin.accentColor else Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (showingOriginal) "原圖" else "按住看原圖",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
    }
}

@Composable
private fun ControlPanel(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    skin: CameraSkin,
    context: Context,
    recipe: FilmRecipe,
    scrollState: ScrollState,
    onOpenSaveNameDialog: () -> Unit,
    onOpenRecipeDialog: () -> Unit,
    onExportSaved: () -> Unit,
    modifier: Modifier = Modifier
) {
    val originalFile = viewModel.resultPhoto?.originalFile
    val originalExtension = originalFile?.name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    val originalExportUnsupportedReason = when {
        originalFile == null -> "沒有可匯出的原片"
        !originalFile.isFile -> "找不到原始檔"
        originalExtension !in setOf("dng", "jpg", "jpeg") -> "不支援的原片格式"
        else -> null
    }
    Column(modifier = modifier) {
            // 底片膠捲
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(FilmStockCatalogue.all) { stock ->
                    FilmStockBadge(
                        stock = stock,
                        isSelected = stock.id == viewModel.currentStock.id,
                        onClick = { viewModel.selectFilmStock(stock) }
                    )
                }
            }

            // R5 C1a1：固定 TabRow（4 個短標題不換行、不裁切），不再用可滾動長標題
            // 造成與上方標題列重疊。48dp 命中高度。
            TabRow(
                selectedTabIndex = viewModel.currentDarkroomTab,
                containerColor = skin.surfaceColor,
                contentColor = skin.primaryColor,
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf("底片", "沖印", "色調", "細節").forEachIndexed { index, title ->
                    Tab(
                        selected = viewModel.currentDarkroomTab == index,
                        onClick = { viewModel.currentDarkroomTab = index },
                        modifier = Modifier.heightIn(min = 48.dp),
                        text = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                fontWeight = if (viewModel.currentDarkroomTab == index) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
            ) {
                when (viewModel.currentDarkroomTab) {
                    0 -> FilmTab(viewModel, recipe)
                    1 -> PrintTab(viewModel, recipe)
                    2 -> PostPrintTab(viewModel)
                    3 -> DetailTab(viewModel, recipe)
                }
            }

            // 底部操作列
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // R5 C1a1：配方入口移到操作列（原本在標題列右側，與返回／引擎擠在一起）。
                Surface(
                    onClick = onOpenRecipeDialog,
                    shape = RoundedCornerShape(10.dp),
                    color = skin.surfaceHighlightColor,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = skin.onSurfaceColor, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("配方", color = skin.onSurfaceColor, style = MaterialTheme.typography.labelSmall)
                    }
                }

                Surface(
                    onClick = { viewModel.resetRecipeToFilmDefaults() },
                    shape = RoundedCornerShape(10.dp),
                    color = skin.surfaceHighlightColor,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = skin.onSurfaceColor, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重置", color = skin.onSurfaceColor, style = MaterialTheme.typography.labelSmall)
                    }
                }

                Surface(
                    onClick = onOpenSaveNameDialog,
                    shape = RoundedCornerShape(10.dp),
                    color = skin.surfaceHighlightColor,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("存配方", color = skin.onSurfaceColor, style = MaterialTheme.typography.labelSmall)
                    }
                }

                Button(
                    onClick = {
                        viewModel.savePhotoToGallery(context, cameraManager) { success ->
                            if (success) {
                                onExportSaved()
                            } else {
                                Toast.makeText(context, "儲存失敗", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = skin.primaryColor),
                    enabled = !viewModel.isProcessing
                ) {
                    if (viewModel.isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = skin.backgroundColor,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, tint = skin.backgroundColor, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "匯出成片",
                        color = skin.backgroundColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                // r2 P0：匯出原片是獨立且明確的操作，不與成片匯出或比較手勢混用。
                // G0：originalFile 缺失或格式不支援時停用並明示原因，不再可點擊。
                TextButton(
                    onClick = {
                        if (originalExportUnsupportedReason != null) {
                            Toast.makeText(context, originalExportUnsupportedReason, Toast.LENGTH_SHORT).show()
                            return@TextButton
                        }
                        viewModel.exportOriginalPhotoToGallery(context, cameraManager) { success ->
                            if (success) {
                                onExportSaved()
                            } else {
                                Toast.makeText(context, "儲存失敗", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !viewModel.isProcessing && originalExportUnsupportedReason == null,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "匯出原片",
                            color = skin.onSurfaceColor,
                            style = MaterialTheme.typography.labelSmall
                        )
                        if (originalExportUnsupportedReason != null) {
                            Text(
                                text = originalExportUnsupportedReason,
                                color = skin.secondaryTextColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 8.sp
                            )
                        }
                    }
                }
            }
    }
}
/**
 * DOTS-14: 暗房沒有可檢視的照片時（尚未處理完成／已清除），不再直接 return
 * 留下一片空白；顯示原因與下一步（返回取景重新拍攝，或從相簿匯入）。
 */
@Composable
private fun DarkroomEmptyState(skin: CameraSkin, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "沒有可檢視的照片",
            color = skin.onSurfaceColor,
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "照片可能尚未完成處理，或已被清除。請返回取景重新拍攝，或從相簿匯入。",
            color = skin.secondaryTextColor,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onBack,
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Text("返回取景", color = skin.backgroundColor)
        }
    }
}
