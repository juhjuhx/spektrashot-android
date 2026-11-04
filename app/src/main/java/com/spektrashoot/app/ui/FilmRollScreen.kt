package com.spektrashoot.app.ui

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
    onCreateRoll: () -> Unit
) {
    val rolls = viewModel.rollList
    LaunchedEffect(Unit) { viewModel.refreshRolls() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("底片卷", fontWeight = FontWeight.SemiBold) },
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
                onClick = onCreateRoll,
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
}

@Composable
private fun RollCard(roll: FilmRollEntity, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1B1B1B))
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
                    text = "${roll.exposedCount}/${roll.capacity} 格 · ${formatDate(roll.createdAt)}" +
                        if (roll.status == FilmRollStatus.ARCHIVED) " · 已封卷" else "",
                    color = Color(0xFF6E6E6E),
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
    onContactSheet: () -> Unit
) {
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    val roll = viewModel.currentRoll
    val photos = viewModel.currentRollPhotos

    LaunchedEffect(rollId) { viewModel.openRoll(rollId) }

    val maxFrames = remember(roll?.filmFormat) {
        viewModel.filmRollUseCase.maxFramesFor(roll?.filmFormat ?: "35mm")
    }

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
                    IconButton(onClick = {
                        renameText = roll?.rollName ?: ""
                        renaming = true
                    }) {
                        Icon(Icons.Default.Edit, contentDescription = "改名")
                    }
                    TextButton(onClick = onContactSheet) {
                        Text("接觸印相", color = Color(0xFFD9663D))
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
                        "回到相機拍一張，它會自動成為第 1 格。",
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

/** 建立底片卷對話框。 */
@Composable
fun CreateRollDialog(
    defaultFilmStock: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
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
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "底片：$defaultFilmStock\n使用目前的暗房配方作為這一卷的起點。",
                    color = Color(0xFF8A8A8A),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text("建立") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatDate(ms: Long): String =
    if (ms <= 0L) "—"
    else SimpleDateFormat("yy-MM-dd HH:mm", Locale.US).format(Date(ms))
