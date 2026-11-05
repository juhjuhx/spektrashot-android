package com.spektrashoot.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import com.spektrashoot.app.model.PhotoResult
import com.spektrashoot.app.ui.theme.CameraSkin
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmCategory
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.PostPrintTone
import com.spektrashoot.app.model.ToneCurve
import com.spektrashoot.app.model.PaperAspectRatio
import com.spektrashoot.app.model.PaperFitMode
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PaperCatalogue
import com.spektrashoot.app.model.RecipeRepository
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.SpectralEngine
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * R7 暗房：FILM / PRINT / DETAIL / POST-PRINT 四個分層控制頁。
 *
 * Film/Print → Native RenderCoordinator → Post-Print pixel stage → preview/export。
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
    val photo = viewModel.resultPhoto ?: return
    val recipe = viewModel.currentRecipe
    val scrollState = rememberScrollState()

    var recipeDialog by remember { mutableStateOf(false) }
    var saveNameDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
    ) {
        // 控制面板最多佔 55% 高度，確保小螢幕／橫向時影像仍保有可視區域
        val panelMaxHeight = (maxHeight * 0.55f).coerceIn(160.dp, 340.dp)
        // 平板 / 橫向 / 摺疊：寬度達 600dp 時，預覽與控制面板並排
        val isWide = AdaptiveLayoutPolicy.isSideBySide(maxWidth.value)
        Column(modifier = Modifier.fillMaxSize()) {
        // -------- 頂部列 --------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onRetake) {
                Icon(Icons.Default.ArrowBack, contentDescription = "返回拍攝", tint = skin.onSurfaceColor)
            }

            Text(
                text = "暗房",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = skin.onSurfaceColor
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                EngineBadge(viewModel)
                IconButton(onClick = { viewModel.refreshRecipes(); recipeDialog = true }) {
                    Icon(Icons.Default.Tune, contentDescription = "配方", tint = skin.primaryColor)
                }
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = "分享", tint = skin.primaryColor)
                }
            }
        }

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

    Text(
        "成片畫幅",
        style = MaterialTheme.typography.labelSmall,
        color = skin.secondaryTextColor,
        modifier = Modifier.padding(top = 4.dp)
    )
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(PaperAspectRatio.userChoices) { aspect ->
            val selected = recipe.paperAspectRatioId == aspect.id
            Surface(
                onClick = { viewModel.updateRecipe(recipe.copy(paperAspectRatioId = aspect.id)) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) skin.primaryColor else skin.surfaceHighlightColor
            ) {
                Text(
                    aspect.label,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    color = skin.onSurfaceColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("紙張適配", color = skin.secondaryTextColor, style = MaterialTheme.typography.labelSmall)
        PaperFitMode.values().forEach { mode ->
            val selected = recipe.paperFitModeId == mode.id
            Surface(
                onClick = { viewModel.updateRecipe(recipe.copy(paperFitModeId = mode.id)) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) skin.primaryColor else skin.surfaceHighlightColor
            ) {
                Text(
                    mode.label,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    color = skin.onSurfaceColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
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
// POST-PRINT tab
// ---------------------------------------------------------------------------
@Composable
private fun PostPrintTab(viewModel: SpektraShotViewModel, recipe: FilmRecipe) {
    val tone = recipe.postPrintTone
    val resetColor = LocalCameraSkin.current.primaryColor
    Text(
        "套用在底片與相紙渲染之後；只更新色調預覽，不重跑底片顯影。",
        style = MaterialTheme.typography.labelSmall,
        color = LocalCameraSkin.current.secondaryTextColor,
        modifier = Modifier.padding(vertical = 4.dp)
    )
    TextButton(
        onClick = { viewModel.updateRecipe(recipe.copy(postPrintTone = PostPrintTone.DEFAULT)) }
    ) {
        Text("重置後製", color = resetColor)
    }
    DarkroomSliderRow(
        label = "後製曝光",
        value = tone.exposureEv,
        valueRange = -3f..3f,
        valueDisplay = "%+.2f EV".format(tone.exposureEv),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(exposureEv = it))) }
    )
    DarkroomSliderRow(
        label = "亮度",
        value = tone.brightness,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.brightness),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(brightness = it))) }
    )
    DarkroomSliderRow(
        label = "對比",
        value = tone.contrast,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.contrast),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(contrast = it))) }
    )
    DarkroomSliderRow(
        label = "高光",
        value = tone.highlights,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.highlights),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(highlights = it))) }
    )
    DarkroomSliderRow(
        label = "陰影",
        value = tone.shadows,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.shadows),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(shadows = it))) }
    )
    DarkroomSliderRow(
        label = "白階",
        value = tone.whites,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.whites),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(whites = it))) }
    )
    DarkroomSliderRow(
        label = "黑階",
        value = tone.blacks,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.blacks),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(blacks = it))) }
    )
    DarkroomSliderRow(
        label = "飽和度",
        value = tone.saturation,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.saturation),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(saturation = it))) }
    )
    DarkroomSliderRow(
        label = "鮮豔度",
        value = tone.vibrance,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.vibrance),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(vibrance = it))) }
    )
    DarkroomSliderRow(
        label = "色溫",
        value = tone.temperature,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.temperature),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(temperature = it))) }
    )
    DarkroomSliderRow(
        label = "色調",
        value = tone.tint,
        valueRange = -1f..1f,
        valueDisplay = "%+.2f".format(tone.tint),
        onValueChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = tone.copy(tint = it))) }
    )
    ToneCurveEditor(
        tone = tone,
        onToneChange = { viewModel.updateRecipe(recipe.copy(postPrintTone = it)) }
    )
    Text(
        "色調預覽更新：${viewModel.postPrintPreviewElapsedMs} ms",
        style = MaterialTheme.typography.labelSmall,
        color = LocalCameraSkin.current.secondaryTextColor,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

private enum class ToneCurveChannel(val label: String, val tint: Color) {
    MASTER("Master", Color(0xFFFFCA28)),
    RED("R", Color.Red),
    GREEN("G", Color.Green),
    BLUE("B", Color.Blue);

    fun curve(tone: PostPrintTone): ToneCurve = when (this) {
        MASTER -> tone.masterCurve
        RED -> tone.redCurve
        GREEN -> tone.greenCurve
        BLUE -> tone.blueCurve
    }

    fun apply(tone: PostPrintTone, curve: ToneCurve): PostPrintTone = when (this) {
        MASTER -> tone.copy(masterCurve = curve)
        RED -> tone.copy(redCurve = curve)
        GREEN -> tone.copy(greenCurve = curve)
        BLUE -> tone.copy(blueCurve = curve)
    }
}

@Composable
private fun ToneCurveEditor(tone: PostPrintTone, onToneChange: (PostPrintTone) -> Unit) {
    val skin = LocalCameraSkin.current
    var selectedChannel by remember { mutableStateOf(ToneCurveChannel.MASTER) }
    val currentTone by rememberUpdatedState(tone)
    val currentToneChange by rememberUpdatedState(onToneChange)
    val currentCurve by rememberUpdatedState(selectedChannel.curve(tone))
    val insetPx = with(androidx.compose.ui.platform.LocalDensity.current) { 18.dp.toPx() }

    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(
            "Master / RGB 色調曲線",
            style = MaterialTheme.typography.labelMedium,
            color = skin.onSurfaceColor
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ToneCurveChannel.values().forEach { channel ->
                Surface(
                    onClick = { selectedChannel = channel },
                    shape = CircleShape,
                    color = if (selectedChannel == channel) skin.primaryColor else skin.surfaceHighlightColor
                ) {
                    Text(
                        channel.label,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        color = if (selectedChannel == channel) skin.backgroundColor else skin.onSurfaceColor,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(172.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF171717))
                .pointerInput(selectedChannel, insetPx) {
                    val plotWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
                    val plotHeight = (size.height - insetPx * 2f).coerceAtLeast(1f)
                    var activePoint = 2
                    detectDragGestures(
                        onDragStart = { position ->
                            val normalizedX = ((position.x - insetPx) / plotWidth).coerceIn(0f, 1f)
                            activePoint = (normalizedX * 4f).roundToInt().coerceIn(0, 4)
                        },
                        onDrag = { change, _ ->
                            val output = (1f - (change.position.y - insetPx) / plotHeight).coerceIn(0f, 1f)
                            val updated = selectedChannel.apply(
                                currentTone,
                                currentCurve.withPoint(activePoint, output)
                            )
                            currentToneChange(updated)
                            change.consume()
                        }
                    )
                }
        ) {
            val plotWidth = (size.width - insetPx * 2f).coerceAtLeast(1f)
            val plotHeight = (size.height - insetPx * 2f).coerceAtLeast(1f)
            val grid = Color.White.copy(alpha = 0.15f)
            for (index in 0..4) {
                val fraction = index / 4f
                val x = insetPx + fraction * plotWidth
                val y = insetPx + fraction * plotHeight
                drawLine(grid, Offset(x, insetPx), Offset(x, insetPx + plotHeight), strokeWidth = 1f)
                drawLine(grid, Offset(insetPx, y), Offset(insetPx + plotWidth, y), strokeWidth = 1f)
            }
            val path = Path()
            for (sample in 0..64) {
                val input = sample / 64f
                val point = Offset(
                    insetPx + input * plotWidth,
                    insetPx + (1f - currentCurve.map(input)) * plotHeight
                )
                if (sample == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }
            drawPath(path, selectedChannel.tint, style = Stroke(width = 2.dp.toPx()))
            for (index in 0..4) {
                val point = Offset(
                    insetPx + index / 4f * plotWidth,
                    insetPx + (1f - currentCurve.pointAt(index)) * plotHeight
                )
                drawCircle(selectedChannel.tint, radius = 5.dp.toPx(), center = point)
            }
        }
        Text(
            "拖曳控制點調整輸出亮度；設定會寫入配方並作用於預覽與完整尺寸輸出。",
            style = MaterialTheme.typography.labelSmall,
            color = skin.secondaryTextColor,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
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
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
            val preview = if (viewModel.showPostPrintBefore) viewModel.untonedPreviewBitmap else viewModel.previewBitmap
            when {
                viewModel.showOriginal && photo.originalFile != null -> {
                    AsyncImage(
                        model = photo.originalFile,
                        contentDescription = "原圖",
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
                preview != null -> {
                    val recipe = viewModel.currentRecipe
                    val targetAspect = PaperAspectRatio.fromId(recipe.paperAspectRatioId)
                        .aspectRatioForSource(
                            sourceWidth = preview.width,
                            sourceHeight = preview.height,
                            captureAspectRatioId = recipe.captureAspectRatioId,
                            filmFormat = recipe.filmFormat
                        ) ?: (preview.width.toFloat() / preview.height.toFloat())
                    val availableAspect = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                    val frameModifier = if (targetAspect >= availableAspect) {
                        Modifier.fillMaxWidth().aspectRatio(targetAspect)
                    } else {
                        Modifier.fillMaxHeight().aspectRatio(targetAspect)
                    }
                    val fitMode = PaperFitMode.fromId(recipe.paperFitModeId)
                    Box(
                        modifier = frameModifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (fitMode == PaperFitMode.FIT) Color.White else Color.Black)
                    ) {
                        Image(
                            bitmap = preview.asImageBitmap(),
                            contentDescription = "暗房預覽",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = if (fitMode == PaperFitMode.FIT) {
                                ContentScale.Fit
                            } else {
                                ContentScale.Crop
                            }
                        )
                    }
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

            // 狀態徽章：實際執行引擎 + 渲染路徑
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xBB000000)
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(
                        text = "${viewModel.lastRenderEngine.name} • ${viewModel.lastRenderElapsedMs}ms",
                        color = if (viewModel.lastRenderEngine == EngineType.SPECTRAL) Color(0xFF81C784) else skin.accentColor,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = routeLabel(viewModel.lastRenderRoute),
                        color = Color(0xFFE0E0E0),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp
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
                                val comparePostPrint = viewModel.currentRecipe.postPrintTone != PostPrintTone.DEFAULT
                                if (comparePostPrint) viewModel.showPostPrintBefore = true
                                else viewModel.showOriginal = true
                                tryAwaitRelease()
                                viewModel.showPostPrintBefore = false
                                viewModel.showOriginal = false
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
                        tint = if (viewModel.showOriginal || viewModel.showPostPrintBefore) skin.accentColor else Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when { viewModel.showPostPrintBefore -> "後製前"; viewModel.showOriginal -> "原圖"; else -> "按住比較" },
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
    modifier: Modifier = Modifier
) {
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

            TabRow(
                selectedTabIndex = viewModel.currentDarkroomTab,
                containerColor = skin.surfaceColor,
                contentColor = skin.primaryColor,
                modifier = Modifier.fillMaxWidth().height(34.dp)
            ) {
                listOf("底片", "沖印", "細節", "後製").forEachIndexed { index, title ->
                    Tab(
                        selected = viewModel.currentDarkroomTab == index,
                        onClick = { viewModel.currentDarkroomTab = index },
                        text = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelMedium,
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
                    2 -> DetailTab(viewModel, recipe)
                    3 -> PostPrintTab(viewModel, recipe)
                }
            }

            // 底部操作列
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = { viewModel.resetRecipeToFilmDefaults() },
                    shape = RoundedCornerShape(10.dp),
                    color = skin.surfaceHighlightColor,
                    modifier = Modifier.height(44.dp)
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
                    modifier = Modifier.height(44.dp)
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
                            Toast.makeText(
                                context,
                                if (success) "已儲存至相簿 (Pictures/SpektraShot)" else "儲存失敗",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.weight(1f).height(44.dp),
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
                        text = if (viewModel.activeEngine == EngineType.SPECTRAL) "儲存 (4:4:4)" else "儲存 (JPEG)",
                        color = skin.backgroundColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
    }
}
