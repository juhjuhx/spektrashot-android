package com.spektrashoot.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.spektrashoot.app.library.BatchProgressState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollModePolicy
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.library.PhotoEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * R8.1 — 底片卷列表。
 *
 * 設計取向：像在翻一本相簿索引，不是像在看清單。
 * 每一卷顯示封面、卷名、底片型號與格數，讓使用者一眼認出「這卷拍了什麼」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilmRollListScreen(
    viewModel: SpektraShotViewModel,
    onBack: () -> Unit,
    onOpenRoll: (String) -> Unit,
    onCreateRoll: (name: String, presetId: String) -> Unit
) {
    val rolls = viewModel.rollList
    // R9.1 / P0-01：建立前先選畫幅 / 容量，不再直接 createRoll 寫死 36 格。
    var showCreateDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refreshRolls() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("底片卷", fontWeight = FontWeight.SemiBold) },
                actions = { ProjectAction(viewModel) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF121212),
                    titleContentColor = Color(0xFFEDEDED),
                    navigationIconContentColor = Color(0xFFEDEDED)
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = Color(0xFFD9663D),
                contentColor = Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("新底片卷") }
            )
        },
        containerColor = Color(0xFF0E0E0E)
    ) { padding ->
        if (rolls.isEmpty()) {
            EmptyRollState(modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(rolls, key = { it.rollId }) { roll ->
                    RollCard(roll = roll, onClick = { onOpenRoll(roll.rollId) })
                }
                item { Spacer(modifier = Modifier.height(72.dp)) }
            }
        }
    }

    if (showCreateDialog) {
        CreateRollDialog(
            defaultFilmStock = viewModel.currentStock.displayName,
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, presetId ->
                showCreateDialog = false
                onCreateRoll(name, presetId)
            }
        )
    }
}

@Composable
private fun RollCard(roll: FilmRollEntity, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(5.dp),
        colors = CardDefaults.cardColors(containerColor = LocalCameraSkin.current.surfaceColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 封面：像一張底片證件照
            Box(
                modifier = Modifier
                    .size(width = 72.dp, height = 72.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF2A2A2A))
                    .border(1.dp, Color(0xFF3A3A3A), RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center
            ) {
                val cover = roll.coverImageUri
                if (cover != null && File(cover).exists()) {
                    AsyncImage(
                        model = File(cover),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        tint = Color(0xFF5A5A5A),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = roll.rollName,
                    color = Color(0xFFEDEDED),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${roll.filmStock} · ISO ${roll.iso} · ${roll.filmFormat}",
                    color = Color(0xFF9A9A9A),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${roll.exposedCount}/${roll.capacity} 格 · ${formatDate(roll.createdAt)} · ${statusLabel(roll.status)}",
                    color = LocalCameraSkin.current.primaryColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun EmptyRollState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Default.PhotoLibrary,
            contentDescription = null,
            tint = Color(0xFF3A3A3A),
            modifier = Modifier.size(72.dp)
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = "還沒有底片卷",
            color = Color(0xFFB0B0B0),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "建立第一卷之後，按下的每一次快門都會變成一格底片，\n" +
                "累積成可以整卷檢視、整卷印相的成果。",
            color = Color(0xFF6E6E6E),
            style = MaterialTheme.typography.bodySmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/**
 * R8.1 — 底片卷詳情：格線畫廊。
 *
 * 刻意用固定格數的底片框，而不是瀑布流：
 * 底片卷的意義在於「第幾格」，順序與編號是內容的一部分。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RollDetailScreen(
    viewModel: SpektraShotViewModel,
    rollId: String,
    onBack: () -> Unit,
    onOpenFrame: (PhotoEntity) -> Unit,
    onContactSheet: () -> Unit,
    onResumeCapture: () -> Unit = {}
) {
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    val roll = viewModel.currentRoll?.takeIf { it.rollId == rollId }
    val photos = viewModel.currentRollPhotos.filter { it.rollId == rollId }
    // R9.5-C1-S2 / F-02：追蹤「拍攝中卷」，讓 UI 明確區分查看 / 設為拍攝中。
    val isCaptureRoll = viewModel.activeRollId == rollId
    // M2：批次顯影進度（WorkManager → Flow → ViewModel state）。
    val progress by viewModel.batchProgress
    // 只顯示屬於這一卷的進度，避免切換卷時看到上一卷的殘留狀態。
    val rollProgress: BatchProgressState? = progress?.takeIf { it.rollId == rollId }

    LaunchedEffect(rollId) {
        // 純讀：openRoll 現在不會改 activeRollId（F-02 修復）。
        viewModel.openRoll(rollId)
        viewModel.observeBatchProgressIfRunning(rollId)
    }

    val maxFrames = roll?.capacity ?: viewModel.filmRollUseCase.maxFramesFor("35mm")

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        roll?.rollName ?: "底片卷",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // R9.5-C1-S2 / F-02：明確區分「查看」與「設為拍攝中」。
                    // 檢視 B 卷不會改變拍攝卷；只有按下「設為拍攝中」才會。
                    Row(Modifier.widthIn(max = 184.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically) {
                    val resumable = roll?.let { r ->
                        FilmRollModePolicy.canResume(r.status, r.remainingCount)
                    } == true
                    if (isCaptureRoll) {
                        Text("拍攝中", color = Color(0xFF7BC96F),
                            style = MaterialTheme.typography.labelSmall)
                    } else if (resumable) {
                        TextButton(onClick = { viewModel.selectRollForCapture(rollId) }) {
                            Text("設為拍攝中", color = Color(0xFFD9663D))
                        }
                    }
                    if (resumable) {
                        TextButton(onClick = onResumeCapture) {
                            Text("繼續拍攝", color = Color(0xFFD9663D))
                        }
                    }
                    IconButton(onClick = {
                        renameText = roll?.rollName ?: ""
                        renaming = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = "改名")
                    }
                    TextButton(onClick = onContactSheet) {
                        Text("接觸印相", color = Color(0xFFD9663D))
                    }
                    if (photos.isNotEmpty()) ProjectAction(viewModel, rollId)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF121212),
                    titleContentColor = Color(0xFFEDEDED),
                    navigationIconContentColor = Color(0xFFEDEDED)
                )
            )
        },
        containerColor = Color(0xFF0E0E0E)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 卷資訊列
            if (roll != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${roll.filmStock} · ISO ${roll.iso}",
                        color = Color(0xFF9A9A9A),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "${photos.size} / $maxFrames 格",
                        color = if (photos.size >= maxFrames) Color(0xFFD9663D) else Color(0xFF9A9A9A),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // ── M2：底片卷生命週期操作（收卷 → 顯影 → 進度 / 取消）──
            // 這條路徑過去完全沒有 UI 入口，導致 M1 的 WorkManager 管線使用者不可達。
            if (roll != null) {
                DevelopmentActionBar(
                    roll = roll,
                    progress = rollProgress,
                    onFinishRoll = { viewModel.finishRoll(rollId, early = roll.remainingCount > 0) },
                    onDevelop = { viewModel.startBatchDevelopment(rollId, viewModel.currentRecipe) },
                    onCancel = { viewModel.cancelBatchDevelopment(rollId) }
                )
            }

            if (photos.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("這一卷還沒有照片", color = Color(0xFFB0B0B0))
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        if (isCaptureRoll) "回到相機拍下第 1 格" else "先選擇此卷拍攝，瀏覽不會自動換卷",
                        color = Color(0xFF6E6E6E),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 108.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(photos.sortedBy { it.frameNumber }, key = { it.photoId }) { photo ->
                        FrameCell(photo = photo, onClick = { onOpenFrame(photo) })
                    }
                }
            }
        }
    }

    if (renaming) {
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("重新命名底片卷") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("卷名") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameRoll(rollId, renameText) { ok ->
                        if (!ok) viewModel.errorMessage = "改名失敗"
                    }
                    renaming = false
                }) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun FrameCell(photo: PhotoEntity, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF1B1B1B))
                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(4.dp))
        ) {
            val src = photo.processedAssetUri ?: photo.originalAssetUri
            if (src != null && File(src).exists()) {
                AsyncImage(
                    model = File(src),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("缺格", color = Color(0xFF4A4A4A), style = MaterialTheme.typography.labelSmall)
                }
            }
            // 片邊編號：貼在格子上，像底片邊緣的數字
            Text(
                text = String.format(Locale.US, "%02d", photo.frameNumber),
                color = Color(0xFFD9663D),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .background(Color(0xB3000000), RoundedCornerShape(topStart = 4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = formatDate(photo.captureTimestamp),
            color = Color(0xFF5A5A5A),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
    }
}

/**
 * M2 — 底片卷生命週期操作列。
 *
 * 狀態機（FilmRollStatus）：
 *   EXPOSING           → 顯示「收卷」
 *   AWAITING_DEVELOPMENT / FULL / FINISHED_EARLY → 顯示「整卷顯影」
 *   DEVELOPING / 有進行中 work → 顯示進度 + 取消
 *   DEVELOPED / PARTIALLY_DEVELOPED → 顯示完成與品質提示（FAST 降級不說謊）
 *
 * 過去這條路徑完全沒有 UI 入口，M1 的 WorkManager 管線對使用者不可達。
 */
@Composable
private fun DevelopmentActionBar(
    roll: FilmRollEntity,
    progress: BatchProgressState?,
    onFinishRoll: () -> Unit,
    onDevelop: () -> Unit,
    onCancel: () -> Unit
) {
    val isDeveloping = progress != null && !progress.isTerminal
    val status = roll.status

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        when {
            isDeveloping -> {
                val p = progress!!
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "顯影中 ${p.completedFrames}/${p.totalFrames} 格",
                        color = Color(0xFFD9663D),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                    TextButton(onClick = onCancel) {
                        Text("取消", color = Color(0xFF9A9A9A))
                    }
                }
                LinearProgressIndicator(
                    progress = { p.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    color = Color(0xFFD9663D),
                    trackColor = Color(0xFF2A2A2A)
                )
                if (p.fastFallback) {
                    Text(
                        text = "注意：部分格降級為 FAST 輸出（非完整光譜）",
                        color = Color(0xFFD9A63D),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            status == FilmRollStatus.EXPOSING -> {
                Button(
                    onClick = onFinishRoll,
                    enabled = roll.exposedCount > 0,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("收卷（結束拍攝）") }
            }
            FilmRollStatus.canDevelop(status) -> {
                Button(
                    onClick = onDevelop,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("整卷顯影 · ${statusLabel(status)}") }
            }
            status == FilmRollStatus.DEVELOPED ||
                status == FilmRollStatus.PARTIALLY_DEVELOPED -> {
                val fastNote = progress?.fastFallback == true
                Text(
                    text = when {
                        status == FilmRollStatus.PARTIALLY_DEVELOPED -> "部分顯影完成（有些格失敗，可再顯影一次）"
                        fastNote -> "顯影完成 · 含 FAST 降級輸出"
                        else -> "顯影完成 · 輸出品質以各格紀錄為準"
                    },
                    color = if (fastNote || status == FilmRollStatus.PARTIALLY_DEVELOPED)
                        Color(0xFFD9A63D) else Color(0xFF7ABF7A),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace
                )
                if (status == FilmRollStatus.PARTIALLY_DEVELOPED) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(onClick = onDevelop) { Text("重試失敗格") }
                }
            }
            status == FilmRollStatus.ERROR -> {
                Text(
                    text = "顯影失敗，可再試一次",
                    color = Color(0xFFD9663D),
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(onClick = onDevelop) { Text("重新顯影") }
            }
            else -> {
                Text(
                    text = statusLabel(status),
                    color = Color(0xFF6E6E6E),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

private fun statusLabel(status: String): String = when (status) {
    FilmRollStatus.NEW -> "新卷"
    FilmRollStatus.LOADED -> "已裝片"
    FilmRollStatus.EXPOSING -> "拍攝中"
    FilmRollStatus.FULL -> "已拍滿"
    FilmRollStatus.FINISHED_EARLY -> "提前收卷"
    FilmRollStatus.AWAITING_DEVELOPMENT -> "待顯影"
    FilmRollStatus.DEVELOPING -> "顯影中"
    FilmRollStatus.DEVELOPED -> "已顯影"
    FilmRollStatus.PARTIALLY_DEVELOPED -> "部分顯影"
    FilmRollStatus.ARCHIVED -> "已封存"
    FilmRollStatus.ERROR -> "錯誤"
    else -> status
}

/** 建立底片卷對話框。 */
@Composable
fun CreateRollDialog(
    defaultFilmStock: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, presetId: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    // 預設 135 36 格；使用者可改選 120 6×6 12 格或其它真實容量。
    var selectedPresetId by remember { mutableStateOf("135_36") }
    val presets = remember { FilmRollModePolicy.selectablePresets() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新底片卷") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("卷名（可留空自動命名）") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "底片：$defaultFilmStock",
                    color = Color(0xFF8A8A8A),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "畫幅 / 容量（決定這一卷能拍幾格）：",
                    color = Color(0xFF8A8A8A),
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(modifier = Modifier.height(4.dp))
                // 真實容量來自 FilmRollPresetCatalogue，不是寫死 36。
                presets.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedPresetId = preset.id }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedPresetId == preset.id,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${preset.name} · ${preset.description}",
                            color = Color(0xFFEDEDED),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, selectedPresetId) }) { Text("建立") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatDate(ms: Long): String =
    if (ms <= 0L) "—"
    else SimpleDateFormat("yy-MM-dd HH:mm", Locale.US).format(Date(ms))
