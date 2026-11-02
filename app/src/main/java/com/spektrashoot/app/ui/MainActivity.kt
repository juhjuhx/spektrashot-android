package com.spektrashoot.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import coil.compose.AsyncImage
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.OemCamera
import com.spektrashoot.app.diagnostics.DeviceDiagnostics
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin
import kotlinx.coroutines.delay
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: SpektraShotViewModel by lazy {
        ViewModelProvider(this)[SpektraShotViewModel::class.java]
    }

    private val cameraManager: CameraManager by lazy {
        CameraManager(this)
    }

    private var oemCaptureUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            SpektraShotTheme {
                val context = LocalContext.current

                // 權限請求 Launcher
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { isGranted ->
                    if (isGranted) {
                        cameraManager.startCamera(this@MainActivity)
                    } else {
                        cameraManager.logState(
                            CameraState.ERROR,
                            errorCode = "PERMISSION_DENIED",
                            message = "未取得相機存取權限"
                        )
                        viewModel.errorMessage = "需要相機權限才能進行即時取景與拍攝"
                    }
                }

                // 相簿照片選取 Launcher
                val pickGalleryLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri: Uri? ->
                    uri?.let { viewModel.importPhotoFromGallery(it, context, cameraManager) }
                }

                // OEM 系統相機拍照 Launcher
                val oemCameraLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.TakePicture()
                ) { success ->
                    if (success) {
                        oemCaptureUri?.let { viewModel.importPhotoFromGallery(it, context, cameraManager) }
                    } else {
                        viewModel.errorMessage = "OEM 相機拍攝已取消"
                    }
                }

                LaunchedEffect(Unit) {
                    val hasCam = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasCam) {
                        cameraManager.startCamera(this@MainActivity)
                    } else {
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DefaultMaterial3Skin.backgroundColor)
                ) {
                    if (viewModel.resultPhoto != null) {
                        ResultScreen(
                            viewModel = viewModel,
                            cameraManager = cameraManager,
                            onRetake = { viewModel.resultPhoto = null },
                            onShare = { shareCurrentPhoto() }
                        )
                    } else {
                        CameraScreen(
                            viewModel = viewModel,
                            cameraManager = cameraManager,
                            onPickGallery = { pickGalleryLauncher.launch("image/*") },
                            onLaunchOem = {
                                try {
                                    val (file, uri, intent) = OemCamera.createCaptureIntent(context)
                                    oemCaptureUri = uri
                                    oemCameraLauncher.launch(uri)
                                } catch (e: Exception) {
                                    viewModel.errorMessage = "無法啟動 OEM 相機: ${e.message}"
                                }
                            },
                            onRequestPermission = {
                                permissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        )
                    }

                    // 錯誤提示 Toast / Banner
                    viewModel.errorMessage?.let { msg ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .windowInsetsPadding(WindowInsets.statusBars)
                                .padding(top = 56.dp, start = 16.dp, end = 16.dp),
                            color = DefaultMaterial3Skin.errorColor,
                            shape = RoundedCornerShape(8.dp),
                            shadowElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = msg,
                                    color = Color.White,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { viewModel.errorMessage = null },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "關閉",
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }

                    // 診斷報告與設定彈窗
                    if (viewModel.showSettingsDialog) {
                        DiagnosticsDialog(
                            context = context,
                            cameraManager = cameraManager,
                            onDismiss = { viewModel.showSettingsDialog = false },
                            onExportJson = { exportDiagnosticsJson() },
                            onExportPerf = { exportPerfLog() }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        cameraManager.release()
        super.onDestroy()
    }

    private fun shareCurrentPhoto() {
        val photo = viewModel.resultPhoto ?: return
        val file = photo.processedFile ?: photo.originalFile ?: return
        try {
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
            }
            startActivity(Intent.createChooser(intent, "分享相片"))
        } catch (e: Exception) {
            Toast.makeText(this, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportDiagnosticsJson() {
        try {
            val file = DeviceDiagnostics.exportToJsonFile(this, cameraManager)
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 裝置診斷 JSON")
            }
            startActivity(Intent.createChooser(intent, "分享診斷報告"))
        } catch (e: Exception) {
            Toast.makeText(this, "匯出失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportPerfLog() {
        try {
            val dir = File(cacheDir, "perf")
            val file = PerfLog.exportToFile(dir)
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 效能紀錄")
            }
            startActivity(Intent.createChooser(intent, "分享效能日誌"))
        } catch (e: Exception) {
            Toast.makeText(this, "匯出失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * 主相機取景畫面（G3 & G4 Material 3 Responsive Viewfinder）
 */
@Composable
fun CameraScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    onPickGallery: () -> Unit,
    onLaunchOem: () -> Unit,
    onRequestPermission: () -> Unit
) {
    val context = LocalContext.current
    val skin = DefaultMaterial3Skin
    var tapFocusOffset by remember { mutableStateOf<Offset?>(null) }
    var flashMode by remember { mutableStateOf(cameraManager.currentFlashMode) }

    // 點擊對焦框 1.5 秒後淡出
    LaunchedEffect(tapFocusOffset) {
        if (tapFocusOffset != null) {
            delay(1500)
            tapFocusOffset = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
    ) {
        // 頂部控制列（避免與開孔/狀態列重疊）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // SpektraShot 品牌字樣
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "SpektraShot",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = skin.onSurfaceColor
                )
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    color = skin.surfaceHighlightColor,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "35mm",
                        color = skin.accentColor,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            // 功能按鈕組
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 閃光燈
                IconButton(
                    onClick = {
                        flashMode = cameraManager.cycleFlashMode()
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    val icon: ImageVector = when (flashMode) {
                        androidx.camera.core.ImageCapture.FLASH_MODE_ON -> Icons.Default.FlashOn
                        androidx.camera.core.ImageCapture.FLASH_MODE_AUTO -> Icons.Default.FlashAuto
                        else -> Icons.Default.FlashOff
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "閃光燈",
                        tint = if (flashMode != androidx.camera.core.ImageCapture.FLASH_MODE_OFF) skin.accentColor else skin.secondaryTextColor
                    )
                }

                // OEM 相機切換
                IconButton(
                    onClick = onLaunchOem,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoCamera,
                        contentDescription = "OEM 相機模式",
                        tint = skin.secondaryTextColor
                    )
                }

                // 診斷與設定
                IconButton(
                    onClick = { viewModel.showSettingsDialog = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "設定與診斷",
                        tint = skin.primaryColor
                    )
                }
            }
        }

        // 中間取景畫面：維持 4:3 比例，不拉伸
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black)
                    .border(1.dp, skin.surfaceHighlightColor, RoundedCornerShape(12.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            tapFocusOffset = offset
                            val normX = (offset.x / size.width).coerceIn(0f, 1f)
                            val normY = (offset.y / size.height).coerceIn(0f, 1f)
                            cameraManager.focusAndMeter(normX, normY)
                        }
                    }
            ) {
                // 真正的 CameraX PreviewView
                AndroidView(
                    factory = { cameraManager.previewView },
                    modifier = Modifier.fillMaxSize()
                )

                // 權限未授權時的替代視圖
                if (cameraManager.currentState == CameraState.CAMERA_PERMISSION_REQUESTED) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(skin.surfaceColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = "需要相機權限以啟用即時預覽",
                                color = skin.onSurfaceColor,
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = onRequestPermission,
                                colors = ButtonDefaults.buttonColors(containerColor = skin.primaryColor)
                            ) {
                                Text(text = "授予相機權限", color = skin.backgroundColor)
                            }
                        }
                    }
                }

                // 取景器四角指引線
                Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                    Text(
                        text = "4:3",
                        color = skin.secondaryTextColor,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .background(Color(0x66000000), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )

                    Text(
                        text = "即時取景 • 拍攝後模擬",
                        color = skin.primaryColor,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .background(Color(0x88000000), RoundedCornerShape(4.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                // 點擊對焦動畫標記
                tapFocusOffset?.let { pos ->
                    Box(
                        modifier = Modifier
                            .padding(start = (pos.x.dp - 32.dp).coerceAtLeast(0.dp), top = (pos.y.dp - 32.dp).coerceAtLeast(0.dp))
                            .size(64.dp)
                            .border(1.5.dp, skin.accentColor, CircleShape)
                    )
                }
            }
        }

        // 底部控制區域（滑動底片列 + 快門控制列）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 12.dp)
        ) {
            // 橫向底片選擇列
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                items(FilmPresets.all) { preset ->
                    val isSelected = preset.id == viewModel.currentPreset.id
                    FilmPresetBadge(
                        preset = preset,
                        isSelected = isSelected,
                        onClick = { viewModel.selectPreset(preset) }
                    )
                }
            }

            // 快門操作列
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左側：最近照片縮圖 / 相簿匯入
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(skin.surfaceColor)
                        .border(1.dp, skin.surfaceHighlightColor, CircleShape)
                        .clickable { onPickGallery() },
                    contentAlignment = Alignment.Center
                ) {
                    val recentFile = viewModel.recentPhotoFile
                    if (recentFile != null && recentFile.exists()) {
                        AsyncImage(
                            model = recentFile,
                            contentDescription = "最近照片",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = "匯入照片",
                            tint = skin.onSurfaceColor,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // 中央：大型快門按鈕 (78dp)
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(CircleShape)
                        .border(3.dp, skin.shutterOuterColor, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(
                            if (viewModel.isProcessing) skin.secondaryTextColor else skin.shutterInnerColor
                        )
                        .clickable(enabled = !viewModel.isProcessing) {
                            cameraManager.takePhoto(
                                onSuccess = { file ->
                                    viewModel.processCapturedFile(file, context, cameraManager)
                                },
                                onError = { err ->
                                    viewModel.errorMessage = err
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (viewModel.isProcessing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(36.dp),
                            color = skin.backgroundColor,
                            strokeWidth = 3.dp
                        )
                    }
                }

                // 右側：前後鏡頭切換
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(skin.surfaceColor)
                        .border(1.dp, skin.surfaceHighlightColor, CircleShape)
                        .clickable {
                            cameraManager.switchCamera(context as androidx.lifecycle.LifecycleOwner)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "翻轉鏡頭",
                        tint = skin.onSurfaceColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

/**
 * 底片膠捲風格標籤按鈕
 */
@Composable
fun FilmPresetBadge(
    preset: FilmPreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val skin = DefaultMaterial3Skin
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) skin.primaryColor else skin.surfaceColor,
        border = BorderStroke(1.dp, if (isSelected) skin.primaryColor else skin.surfaceHighlightColor),
        modifier = Modifier.height(38.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = preset.name,
                color = if (isSelected) skin.backgroundColor else skin.onSurfaceColor,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "${preset.iso}",
                color = if (isSelected) skin.backgroundColor.copy(alpha = 0.7f) else skin.accentColor,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

/**
 * 成片檢視與底片調整頁面（G3 ResultScreen）
 */
@Composable
fun ResultScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    onRetake: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    val skin = DefaultMaterial3Skin
    val photo = viewModel.resultPhoto ?: return
    val displayFile = if (viewModel.showOriginal) photo.originalFile else photo.processedFile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
    ) {
        // 頂部列
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onRetake) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "返回拍攝",
                    tint = skin.onSurfaceColor
                )
            }
            Text(
                text = "${viewModel.currentPreset.name} 模擬結果",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = skin.onSurfaceColor
            )
            IconButton(onClick = onShare) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = "分享",
                    tint = skin.primaryColor
                )
            }
        }

        // 成片預覽圖
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            if (displayFile != null && displayFile.exists()) {
                AsyncImage(
                    model = displayFile,
                    contentDescription = "成片",
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Fit
                )
            } else {
                CircularProgressIndicator(color = skin.primaryColor)
            }

            // 長按查看原圖提示與按鈕
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                viewModel.showOriginal = true
                                tryAwaitRelease()
                                viewModel.showOriginal = false
                            }
                        )
                    },
                color = Color(0xAA000000),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Compare,
                        contentDescription = "比較",
                        tint = if (viewModel.showOriginal) skin.accentColor else Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (viewModel.showOriginal) "正在檢視原始照片" else "按住查看原圖",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // 底部微調與儲存列
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .background(skin.surfaceColor)
                .padding(16.dp)
        ) {
            // 底片強度微調 Slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "底片強度",
                    style = MaterialTheme.typography.labelSmall,
                    color = skin.secondaryTextColor,
                    modifier = Modifier.width(64.dp)
                )
                Slider(
                    value = viewModel.customStrength,
                    onValueChange = { viewModel.updateStrength(it) },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = skin.primaryColor,
                        activeTrackColor = skin.primaryColor
                    ),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${(viewModel.customStrength * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = skin.onSurfaceColor,
                    modifier = Modifier.width(42.dp),
                    textAlign = TextAlign.End
                )
            }

            // 切換其他底片預設
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(FilmPresets.all) { preset ->
                    FilmPresetBadge(
                        preset = preset,
                        isSelected = preset.id == viewModel.currentPreset.id,
                        onClick = { viewModel.selectPreset(preset) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 儲存至相簿按鈕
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
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = skin.primaryColor)
            ) {
                Icon(
                    imageVector = Icons.Default.SaveAlt,
                    contentDescription = null,
                    tint = skin.backgroundColor
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "儲存至相簿",
                    color = skin.backgroundColor,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * 裝置診斷與系統狀態彈窗（Section 8 擴充）
 */
@Composable
fun DiagnosticsDialog(
    context: android.content.Context,
    cameraManager: CameraManager,
    onDismiss: () -> Unit,
    onExportJson: () -> Unit,
    onExportPerf: () -> Unit
) {
    val skin = DefaultMaterial3Skin
    val diag = remember { DeviceDiagnostics.collect(context, cameraManager) }
    val displayObj = diag.optJSONObject("displayAndInsets")
    val camObj = diag.optJSONObject("cameraRuntimeState")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = skin.surfaceColor,
        title = {
            Text(
                text = "裝置診斷與系統狀態",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = skin.onSurfaceColor
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
            ) {
                item {
                    Text(
                        text = "設備型號: ${diag.optJSONObject("system")?.optString("brand")} ${diag.optJSONObject("system")?.optString("model")} (${diag.optJSONObject("system")?.optString("device")})",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.onSurfaceColor
                    )
                    Text(
                        text = "系統版本: Android ${diag.optJSONObject("system")?.optString("androidVersion")} (SDK ${diag.optJSONObject("system")?.optString("sdkInt")})",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "【DPI 與視窗配置】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Text(
                        text = "解析度: ${displayObj?.optString("displayWidthPx")}×${displayObj?.optString("displayHeightPx")} px",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.onSurfaceColor
                    )
                    Text(
                        text = "密度 Density: ${displayObj?.optDouble("density")} (${displayObj?.optInt("densityDpi")} dpi)",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "字體縮放 fontScale: ${displayObj?.optDouble("fontScale")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "可用視窗: ${displayObj?.optDouble("availableWidthDp")}×${displayObj?.optDouble("availableHeightDp")} dp",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "狀態列 Inset: ${displayObj?.optString("statusBarInsetPx")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "導覽列 Inset: ${displayObj?.optString("navigationBarInsetPx")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "螢幕開孔 Cutout: ${displayObj?.optString("displayCutout") ?: displayObj?.optString("displayCutoutSafeInsets")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "【相機執行狀態】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Text(
                        text = "當前狀態: ${camObj?.optString("currentCameraState")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.onSurfaceColor
                    )
                    Text(
                        text = "鏡頭方向: ${camObj?.optString("currentLensFacing")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "預覽尺寸: ${camObj?.optString("previewSurfaceSize")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Text(
                        text = "最後錯誤: ${camObj?.opt("lastCameraError")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.errorColor
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onExportJson,
                colors = ButtonDefaults.buttonColors(containerColor = skin.primaryColor)
            ) {
                Text(text = "匯出 JSON", color = skin.backgroundColor)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "關閉", color = skin.secondaryTextColor)
            }
        }
    )
}
