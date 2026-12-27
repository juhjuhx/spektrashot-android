package com.spektrashoot.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.saveable.rememberSaveable
import com.spektrashoot.app.library.ContactSheetSourcePolicy
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.spektrashoot.app.library.PhotoEntity
import java.io.File
import java.util.Locale

/**
 * R8.2 — 接觸印相（Contact Sheet）設定與預覽。
 *
 * 這個畫面只做排版，不重跑光譜顯影：
 * 底片已經顯影過了，把格子排在一起不該讓 GPU 再算一次
 * （見 ADR-001 與 R8.2 的設計理由）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactSheetScreen(
    viewModel: SpektraShotViewModel,
    rollId: String,
    onBack: () -> Unit,
    onOpenFrame: (PhotoEntity) -> Unit
) {
    val context = LocalContext.current
    var columns by rememberSaveable(rollId) { mutableIntStateOf(4) }
    var rows by rememberSaveable(rollId) { mutableIntStateOf(6) }
    var pageIndex by rememberSaveable(rollId, columns, rows) { mutableIntStateOf(0) }
    var selected by rememberSaveable(rollId) { mutableIntStateOf(0) }
    var isExporting by remember { mutableStateOf(false) }
    var exportedFile by remember { mutableStateOf<File?>(null) }
    // F-21-01：進入本畫面時明確載入**這個 rollId** 的資料（純讀），
    // 不假設呼叫端已把 currentRoll 設對。
    androidx.compose.runtime.LaunchedEffect(rollId) {
        viewModel.openRoll(rollId)
    }
    // 同卷防線：只有 rollId 相符的資料才顯示，避免 A 照片配 B 名稱。
    val photos: List<PhotoEntity> = viewModel.currentRollPhotos
        .filter { it.rollId == rollId }
    val roll = viewModel.currentRoll?.takeIf { it.rollId == rollId }

    // 檔案座標：滑桿變動時只重排版，不重算
    val pages = remember(columns, rows, photos) {
        ContactSheetSourcePolicy.planPages(photos, ContactSheetSourcePolicy.Layout(columns, rows))
    }
    val page = pages[pageIndex.coerceIn(pages.indices)]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("接觸印相", fontWeight = FontWeight.SemiBold) },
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
        containerColor = Color(0xFF0E0E0E)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = roll?.rollName ?: "未選擇底片卷",
                color = Color(0xFFEDEDED),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${roll?.filmStock ?: "-"} · ${photos.size} 格已拍攝",
                color = Color(0xFF8A8A8A),
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace
            )

            Spacer(modifier = Modifier.height(20.dp))

            // 欄數
            Text("欄數", color = Color(0xFFB0B0B0), style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(3, 4, 5, 6).forEachIndexed { index, c ->
                    SegmentedButton(
                        selected = columns == c,
                        onClick = { columns = c },
                        shape = SegmentedButtonDefaults.itemShape(index, 4)
                    ) { Text("$c") }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 列數
            Text("列數", color = Color(0xFFB0B0B0), style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(4, 5, 6, 8).forEachIndexed { index, r ->
                    SegmentedButton(
                        selected = rows == r,
                        onClick = { rows = r },
                        shape = SegmentedButtonDefaults.itemShape(index, 4)
                    ) { Text("$r") }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "第 ${page.pageIndex + 1} / ${pages.size} 版 · ${page.filledCount} 格有片",
                color = Color(0xFF6E6E6E),
                style = MaterialTheme.typography.labelSmall
            )

            Spacer(modifier = Modifier.height(20.dp))

            // 預覽：白紙上的格線，與實際輸出同構
            Row {
                androidx.compose.material3.TextButton(enabled = page.pageIndex > 0, onClick = { pageIndex = page.pageIndex - 1 }) { Text("上一版") }
                androidx.compose.material3.TextButton(enabled = page.pageIndex < pages.lastIndex, onClick = { pageIndex = page.pageIndex + 1 }) { Text("下一版") }
            }
            Text("選格進入暗房 · 空格保留原位", color = Color(0xFFECC07E), style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFFF2F0EA))
                    .padding(10.dp)
            ) {
                // 標題列
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = roll?.rollName ?: "—",
                        color = Color(0xFF1A1A1A),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    Text(
                        text = "${roll?.filmStock ?: ""}",
                        color = Color(0xFF555555),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(Color(0xFF1A1A1A))
                )
                Spacer(modifier = Modifier.height(8.dp))

                // 格線
                Column(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = (columns * 52).dp)) {
                repeat(rows) { rowIndex ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        repeat(columns) { colIndex ->
                            val slot = page.slots[rowIndex * columns + colIndex]
                            val frameNo = slot.expectedFrameNumber
                            val photo = slot.photo
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clickable(enabled = photo != null && !isExporting, onClickLabel = "開啟第 $frameNo 格") {
                                        photo?.let {
                                            selected = frameNo
                                            onOpenFrame(it)
                                        }
                                    }
                                    .background(Color(0xFFDCD8CF))
                                    .border(if (selected == frameNo) 3.dp else 0.5.dp,
                                        if (selected == frameNo) Color(0xFFA65500) else Color(0xFFB8B4AA))
                            ) {
                                val src = photo?.processedAssetUri ?: photo?.originalAssetUri
                                if (src != null && File(src).exists()) {
                                    AsyncImage(
                                        model = File(src),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.fillMaxSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "—",
                                            color = Color(0xFFAAA69C),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                Text(
                                    text = String.format(Locale.US, "%02d", frameNo),
                                    color = Color(0xFF333333),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .background(Color(0xCCF2F0EA))
                                        .padding(horizontal = 2.dp, vertical = 0.5.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            Button(
                onClick = {
                    isExporting = true
                    // F-21-01：把本畫面的目標卷明確傳入，不依賴 activeRollId。
                    viewModel.exportContactSheet(explicitRollId = rollId, columns = columns, rows = rows) { file ->
                        isExporting = false
                        exportedFile = file
                        if (file != null) {
                            Toast.makeText(context, "已存到 ${file.absolutePath}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, viewModel.contactSheetMessage ?: "合成失敗", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                enabled = !isExporting && photos.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isExporting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Text(if (isExporting) "正在合成…" else "匯出全部 ${pages.size} 版")
            }

            viewModel.contactSheetMessage?.let { msg ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = msg,
                    color = Color(0xFF8A8A8A),
                    style = MaterialTheme.typography.labelSmall
                )
            }

            if (photos.isEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "這一卷還沒有照片，先拍幾張再回來。",
                    color = Color(0xFF6E6E6E),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            exportedFile?.let { f ->
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "上次輸出：${f.name}",
                    color = Color(0xFF6E6E6E),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
