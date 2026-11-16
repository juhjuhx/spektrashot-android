package com.spektrashoot.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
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
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.filled.Palette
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.font.FontFamily
import androidx.camera.core.CameraSelector
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.ui.theme.CameraSkin
import java.util.Locale
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CaptureContext
import com.spektrashoot.app.camera.CaptureResultIdentity
import com.spektrashoot.app.camera.ManualCaptureRequest
import com.spektrashoot.app.camera.ManualStartValuePolicy
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.applyManualOutcome
import com.spektrashoot.app.ui.state.ManualMode
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.camera.OemCamera
import com.spektrashoot.app.camera.QualityMode
import com.spektrashoot.app.diagnostics.DeviceDiagnostics
import com.spektrashoot.app.diagnostics.OperationTrace
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PaperCatalogue
import com.spektrashoot.app.model.PaperProfile
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmCategory
import com.spektrashoot.app.render.SpectralEngine
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import com.spektrashoot.app.perf.PerfLog
import com.spektrashoot.app.ui.theme.CameraSkinCatalog
import com.spektrashoot.app.ui.theme.DefaultMaterial3Skin
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.library.FilmRollEntity
import com.spektrashoot.app.library.FilmRollModePolicy
import com.spektrashoot.app.library.PhotoEntity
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

    // R8.5 CameraSkin：單一共用狀態，Camera / Darkroom / Dialog 全部讀同一份
    private var activeSkin: CameraSkin by mutableStateOf(DefaultMaterial3Skin)

    // R9-30：效能追蹤 opt-in。預設關閉，由 Diagnostics 的使用者開關寫入
    // SharedPreferences 並在 onCreate 還原；未開啟時 PerfLog 完全不配置物件。
    private var perfTracingEnabled by mutableStateOf(false)
    // R9.1 / DIAG-11：操作事件追蹤 opt-in（與效能追蹤獨立）。
    private var operationTracingEnabled by mutableStateOf(false)

    // R8 導航狀態：底片卷 / 接觸印相
    // 注意：採用 mutableStateOf() 而非 remember { mutableStateOf() }，因為這些是 Activity
    // 類別屬性，remember 僅能在 Composable 範圍呼叫。類別層級的 mutableStateOf 會在
    // Activity 建構時初始化一次，並在 Compose 讀取時正確觸發重組。
    private var showRollList by mutableStateOf(false)
    private var selectedRollId by mutableStateOf<String?>(null)
    private var showContactSheet by mutableStateOf(false)
    private var contactSheetRollId by mutableStateOf<String?>(null)

    private fun openRollList() {
        showRollList = true
        selectedRollId = null
        showContactSheet = false
        contactSheetRollId = null
    }

    private fun openRollDetail(rollId: String) {
        showRollList = false
        selectedRollId = rollId
        showContactSheet = false
        contactSheetRollId = null
    }

    private fun openContactSheet(rollId: String) {
        showRollList = false
        selectedRollId = null
        showContactSheet = true
        contactSheetRollId = rollId
    }

    private fun closeRollScreens() {
        showRollList = false
        selectedRollId = null
        showContactSheet = false
        contactSheetRollId = null
        // R9.5-C1-S2 / F-02：離開卷畫面只清瀏覽態，保留拍攝卷。
        viewModel.onCloseRollScreens()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        // R9-30：還原使用者上一次的 opt-in 選擇（預設 false）。
        val prefs = getSharedPreferences(PERF_PREFS_NAME, Context.MODE_PRIVATE)
        perfTracingEnabled = prefs.getBoolean(PERF_PREFS_KEY, false)
        PerfLog.setEnabled(perfTracingEnabled)
        operationTracingEnabled = prefs.getBoolean(OP_PREFS_KEY, false)
        OperationTrace.setEnabled(operationTracingEnabled)

        // R97-M01：用真實裝置能力初始化記憶體准入預算。
        // 過去 MemoryBudgetController.initialise() 沒有任何呼叫點，
        // 於是 isLowRamDevice / totalMemMb 是死參數——2GB 低階機與
        // 16GB 旗艦拿到同一份 128MB 單次配置上限。
        com.spektrashoot.app.render.MemoryBudgetController.initialiseFromContext(this)

        setContent {
            SpektraShotTheme(skin = activeSkin) {
                val context = LocalContext.current
                @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
                val windowSizeClass = calculateWindowSizeClass(this@MainActivity)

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
                        .background(activeSkin.backgroundColor)
                ) {
                    // R8 導航：底片卷清單 / 卷內容 / 接觸印相優先顯示
                    if (showRollList) {
                        FilmRollListScreen(
                            viewModel = viewModel,
                            onBack = { closeRollScreens() },
                            onOpenRoll = { rollId -> openRollDetail(rollId) },
                            onCreateRoll = { name, presetId ->
                                viewModel.createRoll(
                                    name = name,
                                    filmStockId = viewModel.currentStock.id,
                                    presetId = presetId,
                                    onDone = { newRollId ->
                                        if (newRollId != null) {
                                            // 建立後直接回到相機，以該卷的底片卷模式繼續拍攝。
                                            closeRollScreens()
                                        } else {
                                            closeRollScreens()
                                            openRollList()
                                        }
                                    }
                                )
                            }
                        )
                    } else if (selectedRollId != null) {
                        RollDetailScreen(
                            viewModel = viewModel,
                            rollId = selectedRollId ?: "",
                            onBack = { openRollList() },
                            onOpenFrame = { photo ->
                                // R9.1 / P0-03：以 Photo ID 讀真實原圖 / 成片 / Recipe Snapshot
                                // 建 PhotoResult 進入真正的 Darkroom；成功後關閉卷畫面，
                                // 導航自然走到 resultPhoto != null 的 DarkroomScreen 分支。
                                if (viewModel.openFrameInDarkroom(photo)) {
                                    closeRollScreens()
                                }
                            },
                            onContactSheet = { openContactSheet(selectedRollId ?: "") },
                            onResumeCapture = {
                                val id = selectedRollId
                                if (id != null) {
                                    viewModel.enterFilmRollMode(id)
                                    closeRollScreens()
                                }
                            }
                        )
                    } else if (showContactSheet) {
                        ContactSheetScreen(
                            viewModel = viewModel,
                            rollId = contactSheetRollId ?: "",
                            onBack = { openRollList() }
                        )
                    } else if (viewModel.resultPhoto != null) {
                        DarkroomScreen(
                            viewModel = viewModel,
                            cameraManager = cameraManager,
                            onRetake = {
                                viewModel.resultPhoto = null
                                viewModel.previewBitmap = null
                                viewModel.clearFrameEdit()
                                viewModel.renderCoordinator.releaseSession()
                            },
                            onShare = { shareCurrentPhoto() }
                        )
                    } else {
                        CameraScreen(
                            viewModel = viewModel,
                            cameraManager = cameraManager,
                            windowSizeClass = windowSizeClass,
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
                            },
                            onCycleSkin = { activeSkin = CameraSkinCatalog.next(activeSkin) },
                            onOpenRollList = { openRollList() }
                        )
                    }

                    // 錯誤提示 Toast / Banner
                    viewModel.errorMessage?.let { msg ->
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .windowInsetsPadding(WindowInsets.statusBars)
                                .padding(top = 56.dp, start = 16.dp, end = 16.dp),
                            color = activeSkin.errorColor,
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
                            onCopyJson = { copyDiagnosticsJson() },
                            onExportPerf = { exportPerfLog() },
                            perfTracingEnabled = perfTracingEnabled,
                            onPerfTracingChanged = { setPerfTracing(it) },
                            operationTracingEnabled = operationTracingEnabled,
                            onOperationTracingChanged = { setOperationTracing(it) }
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
        // 分享目前暗房看到的最新預覽（slider 調整後 processedFile 可能已過時）
        val preview = viewModel.previewBitmap
        val file: File? = if (preview != null) {
            try {
                val dir = File(cacheDir, "share").apply { mkdirs() }
                val f = File(dir, "share_${System.currentTimeMillis()}.jpg")
                java.io.FileOutputStream(f).use { out ->
                    preview.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                f
            } catch (_: Throwable) {
                photo.processedFile ?: photo.originalFile
            }
        } else {
            photo.processedFile ?: photo.originalFile
        }
        if (file == null) {
            Toast.makeText(this, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
            return
        }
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

    /** R9-11: copy the full diagnostics JSON to clipboard (share path is preserved). */
    private fun copyDiagnosticsJson() {
        try {
            val json = DeviceDiagnostics.collect(this, cameraManager).toString(2)
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("SpektraShot 裝置診斷 JSON", json))
            Toast.makeText(this, "診斷 JSON 已複製（${json.length} 字元）", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "複製失敗: ${e.message}", Toast.LENGTH_SHORT).show()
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

    /**
     * R9-30：使用者在 Diagnostics 明確切換效能追蹤。寫入偏好並同步 PerfLog。
     * 關閉時不清除既有紀錄（使用者可能仍想匯出），只是停止新增。
     */
    private fun setPerfTracing(value: Boolean) {
        perfTracingEnabled = value
        PerfLog.setEnabled(value)
        getSharedPreferences(PERF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(PERF_PREFS_KEY, value).apply()
        if (!value) PerfLog.clear() // 關閉代表這次追蹤階段結束，從乾淨狀態開始
    }

    /** R9.1 / DIAG-11：使用者明確切換操作事件追蹤。 */
    private fun setOperationTracing(value: Boolean) {
        operationTracingEnabled = value
        OperationTrace.setEnabled(value)
        getSharedPreferences(PERF_PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(OP_PREFS_KEY, value).apply()
        if (!value) OperationTrace.clear()
    }

    companion object {
        private const val PERF_PREFS_NAME = "spektrashot_settings"
        private const val PERF_PREFS_KEY = "perf_tracing_opt_in"
        private const val OP_PREFS_KEY = "operation_tracing_opt_in"
    }
}

/**
 * 主相機取景畫面（G3 & G4 Material 3 Responsive Viewfinder）
 */
@Composable
fun CameraScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    windowSizeClass: WindowSizeClass,
    onPickGallery: () -> Unit,
    onLaunchOem: () -> Unit,
    onRequestPermission: () -> Unit,
    onCycleSkin: () -> Unit,
    onOpenRollList: () -> Unit
) {
    val context = LocalContext.current
    val skin: CameraSkin = LocalCameraSkin.current
    // R9.1：預覽外框跟著所選輸出比例走（4:3 / 3:2 / 1:1 / 16:9）。
    // 縱向取景時 CameraX 的 4:3 是寬:高=3:4，故以 1/ratio 做為高:寬。
    val aspectOption = AspectRatioPolicy.fromId(viewModel.currentRecipe.outputAspectRatio)
    val previewAspectRatio = AspectRatioPolicy.ratio(aspectOption)?.let { 1f / it } ?: (3f / 4f)
    val aspectLabel = if (aspectOption == AspectRatioPolicy.Option.STOCK) "原始比例"
        else aspectOption.label
    var tapFocusOffset by remember { mutableStateOf<Offset?>(null) }
    var flashMode by remember { mutableStateOf(cameraManager.currentFlashMode) }
    // R9.2-C：擷取回饋（觸覺 + 視覺）與 SPECTRAL 顯影狀態分離，立即回應快門。
    var captureFeedback by remember { mutableStateOf(CaptureQueuePolicy.Feedback.IDLE) }

    // R9.8-C3-04：手動曝光／對焦狀態。generation 由狀態機自己維護，
    // 這裡只持有它；鏡頭切換與 session 重綁會讓舊結果自動失效。
    // R9.8-C3-04d (V13)：manualState 與 latestManualCapture 提升到
    // SpektraShotViewModel，避免拍完照進 Darkroom 後 CameraScreen
    // dispose 把 remember 重置、手動模式丟回 AUTO。
    // 直接讀取 viewModel 的 mutableStateOf 屬性（Compose 會追蹤並重組）。

    // M3：CameraManager 的 catalog / activeLens 是 plain var（非 Compose observable）。
    // logState() 一律會觸發 onStateChanged，而 scanCapabilities()/selectLens()/綁定完成
    // 都會呼叫 logState → 用一個 revision 計數器掛上 callback，讓真實鏡頭目錄與
    // 目前綁定鏡頭的任何變動都能驅動重組。Compose 退出時還原 callback，避免洩漏。
    var cameraRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(cameraManager) {
        val previous = cameraManager.onStateChanged
        val previousFeedback = cameraManager.onCaptureFeedbackChanged
        val previousManualReport = cameraManager.onManualCaptureReport
        val previousManual = cameraManager.onManualCaptureResult
        cameraManager.onStateChanged = { cameraRevision++ }
        cameraManager.onCaptureFeedbackChanged = { captureFeedback = it }
        // R9.8-C3-04：手動快門的實測結論。CONFIRMED 才寫入 confirmed 欄位；
        // Inconclusive 保持 PENDING 並附上原因 —— 「無法證實」不是「已套用」。
        // R9.8-C3-01 (V13)：用回呼帶回的快門 context，不是「當下」的狀態。
        //
        // 舊版讀 manualState.generation 與 manualState.exposure.requestedIso，
        // 於是「拍 A（ISO 400）→ 改成 ISO 1600 → A 完成」會把 1600 標成已確認。
        // 現在改成：先比對身分，相符才用 context 裡凍結的值寫入。
        cameraManager.onManualCaptureReport = { report ->
            val ctx = report.context
            val currentCamera = cameraManager.boundCameraFacts.boundCameraId
                ?: cameraManager.boundCameraFacts.requestedCameraId
                ?: ""
            val verdict = CaptureResultIdentity.match(
                resultContext = ctx,
                latestContext = viewModel.latestManualCapture,
                currentCameraId = currentCamera
            )
            if (!CaptureResultIdentity.isApplicable(verdict)) {
                Log.i(
                    "MainActivity",
                    "手動結果丟棄: capture#${ctx.captureId} verdict=$verdict " +
                        "（result camera=${ctx.cameraId} current=$currentCamera）"
                )
            } else {
                val outcome = report.outcome
                // R9.8-C3-02 (V13)：曝光與對焦各自更新，不再共用一個結論。
                //
                // 舊版只有一條路徑：outcome.isConfirmed → 更新曝光。於是
                // 「曝光成功、對焦失敗」會被報成「手動曝光失敗」，使用者
                // 去調 ISO，真正壞掉的對焦永遠沒被修。
                viewModel.manualState = applyManualOutcome(
                    state = viewModel.manualState,
                    outcome = outcome,
                    generation = ctx.requestGeneration,
                    wantsExposure = ctx.wantsManualExposure,
                    wantsFocus = ctx.wantsManualFocus,
                    plannedIso = ctx.plannedIso,
                    plannedExposureTimeNs = ctx.plannedExposureTimeNs,
                    plannedFocusDiopters = ctx.plannedFocusDiopters
                )
            }
            // 這次快門結束，之後不再有等待中的結果。
            if (viewModel.latestManualCapture?.captureId == ctx.captureId) {
                viewModel.latestManualCapture = null
            }
        }
        onDispose {
            cameraManager.onStateChanged = previous
            cameraManager.onCaptureFeedbackChanged = previousFeedback
            cameraManager.onManualCaptureReport = previousManualReport
            cameraManager.onManualCaptureResult = previousManual
        }
    }
    // 讀取 revision 以建立訂閱關係（值本身不用；關鍵是它變化時重跑整個 composable）。
    @Suppress("UNUSED_VARIABLE")
    val observedRevision = cameraRevision

    // R9.8-C3-05：進入背景就讓手動控制世代失效。
    //
    // 為什麼是 ON_STOP 而不是 ON_PAUSE：CameraX 在 STOP 才真正拆 session，
    // 而 ON_PAUSE 之後回來的畫面常常還是同一個 session，提前作廢只會讓
    // 使用者每次下拉通知欄就丟掉確認值。回來時（ON_START）重新探測能力，
    // 因為背景期間鏡頭可能被別的 App 佔走。
    // 用 LocalContext 取得 LifecycleOwner，而不是 import
    // androidx.lifecycle.compose.LocalLifecycleOwner —— 後者目前只是
    // 傳遞依賴（compose BOM 帶進來），直接 import 一個沒在 build.gradle.kts
    // 宣告的座標，上游一升版就會編譯失敗。ComponentActivity 本身就是
    // LifecycleOwner，這條路徑不依賴任何額外座標。
    val lifecycleOwner = androidx.compose.ui.platform.LocalContext.current
        as? androidx.lifecycle.LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose { }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    viewModel.manualState = ManualControlTransitions.invalidate(viewModel.manualState)
                androidx.lifecycle.Lifecycle.Event.ON_START ->
                    cameraManager.probeManualCapabilities { caps ->
                        viewModel.manualState = if (caps == null) {
                            ManualControlTransitions.invalidate(viewModel.manualState)
                        } else {
                            ManualControlTransitions.bindCapabilities(viewModel.manualState, caps)
                        }
                    }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // R9.8-C3-04：鏡頭變了就重新探測手動能力，並讓舊的確認值失效。
    // 用 cameraRevision 當 key 是因為 catalog/activeLens 不是 Compose observable。
    LaunchedEffect(cameraRevision) {
        cameraManager.probeManualCapabilities { caps ->
            // 探測失敗（caps == null）不是「沒有能力」，而是「不知道」。
            // 用 invalidate() 讓舊確認值失效但保留要求，而不是假裝不支援。
            viewModel.manualState = if (caps == null) {
                ManualControlTransitions.invalidate(viewModel.manualState)
            } else {
                ManualControlTransitions.bindCapabilities(viewModel.manualState, caps)
            }
            if (caps != null && !caps.canControlExposure) {
                // 確定沒有能力時才清掉要求，避免帶著不可能實現的值去按快門。
                cameraManager.setManualCaptureRequest(ManualCaptureRequest.NONE)
            }
        }
    }
    val catalog = cameraManager.catalog
    val activeLens = cameraManager.activeLens
    val isBackFacing = cameraManager.currentLensFacing == CameraSelector.LENS_FACING_BACK
    // 只在後置鏡頭、且目錄已掃描完成時顯示變焦檔位。
    // 額外過濾 lensFacing：uiZoomStops() 在「零可綁後置鏡」時會退回 lenses，
    // 可能混入前置鏡；前置鏡絕不能冒充光學變焦檔位（誠實原則）。
    val zoomStops: List<LensDescriptor> =
        if (isBackFacing && catalog != null) {
            catalog.uiZoomStops().filter {
                it.lensFacing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
            }
        } else emptyList()
    val mainEq = catalog?.mainBackLens?.equivalentFocalLengthMm

    // 根據視窗寬度調整間距：小螢幕較緊湊，大螢幕較寬敞
    val isCompactWidth = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Compact
    val isCompactHeight = windowSizeClass.heightSizeClass == WindowHeightSizeClass.Compact
    val isExpandedWidth = windowSizeClass.widthSizeClass == WindowWidthSizeClass.Expanded
    val horizontalPadding = AdaptiveLayoutPolicy
        .horizontalPaddingDp(compact = isCompactWidth, expanded = isExpandedWidth).dp
    // 橫向 / 短視窗：收緊上下留白，把高度留給取景器
    val verticalPadding = AdaptiveLayoutPolicy
        .verticalPaddingDp(compactHeight = isCompactHeight, compactWidth = isCompactWidth).dp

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
                .padding(horizontal = horizontalPadding, vertical = verticalPadding),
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
                // R9.1 / P0-01：單張 / 底片卷模式切換。
                // 過去 ViewModel.switchCaptureMode() 沒有任何 UI 呼叫者。
                val rollMode = viewModel.captureMode == CaptureMode.FilmRoll
                Surface(
                    onClick = {
                        if (rollMode) {
                            viewModel.switchCaptureMode(CaptureMode.SingleShot)
                        } else if (viewModel.hasResumableRoll()) {
                            viewModel.activeRollId?.let { viewModel.enterFilmRollMode(it) }
                        } else {
                            onOpenRollList()
                        }
                    },
                    color = if (rollMode) skin.primaryColor else skin.surfaceHighlightColor,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = if (rollMode) "底片卷" else "單張",
                        color = if (rollMode) skin.backgroundColor else skin.accentColor,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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

                // M4：品質模式（含 RAW 能力誠實閘門）。
                // availableQualityModes() 在鏡頭未宣告 RAW_SENSOR 時不會列出 RAW，
                // 點下去也不會把 JPEG 冒充 DNG；診斷字串由 CameraManager 提供。
                QualityModeChip(cameraManager = cameraManager, skin = skin)

                // R8.5：原創相機外觀切換（只換呈現，共用相機／配方／底片卷）
                Surface(
                    onClick = onCycleSkin,
                    shape = RoundedCornerShape(10.dp),
                    color = skin.surfaceHighlightColor,
                    modifier = Modifier.height(34.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = "切換相機外觀",
                            tint = skin.accentColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = skin.name,
                            color = skin.onSurfaceColor,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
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

        // R9.1 / P0-01：底片卷模式顯示卷名與剩餘格數；沒有可拍卷時給出明確入口。
        if (viewModel.captureMode == CaptureMode.FilmRoll) {
            val roll = viewModel.currentRoll
            val banner = roll?.let { r ->
                FilmRollModePolicy.rollBanner(r.rollName, r.capacity, r.exposedCount, r.remainingCount)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenRollList() }
                    .padding(horizontal = horizontalPadding, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = banner ?: "未選擇底片卷 · 點此選擇或建立",
                    color = skin.onSurfaceColor,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1
                )
                Text(
                    text = "底片卷清單 ›",
                    color = skin.accentColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // 中間取景畫面：維持 4:3 比例，不拉伸。
        // clipToBounds 是必要的，不是裝飾：內層 Box 用 aspectRatio 撐開，
        // 當底部控制區變高、weight(1f) 分到的高度不足以容納該比例時，
        // 內層會超出外層邊界並畫到底部控制列上面（R9.8-C3-04 手動面板
        // 加入後實際發生過：底片 chips 與畫幅 chips 被預覽影格蓋住）。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                // R9.8-C3-05 (V13)：取景畫面不得被控制區壓成一條線。
                // 手動面板展開後底部變高，weight(1f) 只剩幾十 dp，預覽
                // 就成了細帶 —— 使用者根本看不到自己在拍什麼。
                // 這裡設下限，讓控制區先擠（它可以滾動），而不是先犧牲取景。
                .heightIn(min = 200.dp)
                .clipToBounds()
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(previewAspectRatio)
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
                    // R9.1 / P1-02：雙指 pinch → 連續變焦（真實 min/max 夾限）。
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            cameraManager.applyPinchZoom(zoom)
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
                        text = aspectLabel,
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
        // R9.8-C3-05 (V13)：控制區可滾動。
        //
        // 手動面板比自動模式高很多（三個滑桿 + 提示 + 診斷訊息）。原本
        // 它是固定的 Column，展開後把 weight(1f) 的預覽壓成一條細帶。
        // 改成可滾動後，多出來的高度由使用者自己滑，預覽維持可看。
        //
        // 高度上限用 42% 螢幕：超過就滾動，而不是繼續吃掉取景畫面。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 12.dp)
        ) {
            // 可滾動的上半部：底片列 / 畫幅 / 變焦 / 控制列 / 手動面板。
            // 快門不在這裡 —— 它必須永遠可見（見下方）。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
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

            // R9.1：輸出畫幅比例（真實 crop，不是文字控制）。
            // 4:3 / 16:9 由 CameraX 原生比例提供；3:2 / 1:1 由 OutputComposition
            // 的中心裁切提供；stock = 不裁切。選擇存進 Recipe Snapshot。
            AspectRatioRow(
                selectedId = viewModel.currentRecipe.outputAspectRatio,
                skin = skin,
                onSelect = { option ->
                    viewModel.setOutputAspectRatio(option.id)
                    cameraManager.applyAspectRatio(option.id)
                }
            )

            // M3：多鏡頭變焦檔位。資料來自 CameraCatalog.uiZoomStops()——
            // 每個檔位都是「可直開的實體後置鏡頭」，標籤由真實等效焦距換算，
            // 絕不假設每支手機都有 0.6×/1×/2×/5× 四顆光學鏡頭。
            if (zoomStops.size >= 2) {
                ZoomStopRow(
                    stops = zoomStops,
                    mainEq = mainEq,
                    activeCameraId = activeLens?.cameraId,
                    skin = skin,
                    onSelect = { lens -> cameraManager.selectLens(lens.cameraId) }
                )
            } else if (catalog != null && isBackFacing && !catalog.isEmpty()) {
                // 目錄就緒但只有一顆可綁後置鏡：誠實顯示單一光學焦距，不生假按鈕。
                Text(
                    text = "單一光學鏡頭 · ${catalog.mainBackLens?.shortLabel() ?: "1.0×"}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    textAlign = TextAlign.Center
                )
            }

            // R9.1 / P1：對焦結果 + 連續變焦 + EV 控制（皆來自真實 CameraX 能力）。
            CameraControlStrip(cameraManager = cameraManager, skin = skin)

            // R9.8-C3-04：手動曝光／對焦。選項全部由硬體能力產生；
            // 沒有能力時顯示原因，不顯示灰掉的假滑桿。
            com.spektrashoot.app.ui.components.ManualControlPanel(
                state = viewModel.manualState,
                previewPlan = cameraManager.previewManualPlan,
                onModeChange = { mode ->
                    viewModel.manualState = ManualControlTransitions.setMode(viewModel.manualState, mode)
                    if (mode == ManualMode.AUTO) {
                        cameraManager.setManualCaptureRequest(ManualCaptureRequest.NONE)
                    } else {
                        // 切到手動時把要求值種在能力區間上，否則滑桿停在
                        // 起點、讀數卻是「—」，兩者互相矛盾。
                        //
                        // R9.8-C3-04 (V13)：起點不再取能力下限。舊版用
                        // isoRange.first / exposureTimeRangeNs.first，在
                        // 模擬器上那是 ISO 100 + 1000ns（1/1000000 秒）——
                        // 一張全黑的照片。下限是能力邊界，不是合理的曝光。
                        // 現在優先採用相機自己算出來的收斂曝光值。
                        val caps = viewModel.manualState.capabilities
                        val start = ManualStartValuePolicy.resolve(
                            caps,
                            observation = cameraManager.lastTrustedAutoExposure()
                        )
                        if (start != null) {
                            // R9.8-C3-04b：用 seedExposure 而不是 requestExposure，
                            // 讓「這個起點是量出來的還是我們挑的」一路帶到 UI。
                            // 只寫進 log 不算交代。
                            viewModel.manualState = ManualControlTransitions.seedExposure(viewModel.manualState, start)
                            cameraManager.setManualCaptureRequest(
                                ManualCaptureRequest(
                                    iso = start.iso,
                                    exposureTimeNs = start.exposureTimeNs,
                                    // R9.8-C3-04：對焦能力獨立判斷。只有曝光不
                                    // 可用時不得清掉整個請求，否則有 MF 但沒有
                                    // 手動曝光的機器會連對焦一起失去。
                                    focusDiopters = cameraManager
                                        .currentManualCaptureRequest().focusDiopters
                                )
                            )
                            Log.i(
                                "MainActivity",
                                "手動起始值: iso=${start.iso} exp=${start.exposureTimeNs}ns " +
                                    "source=${start.source} — ${start.explanation}"
                            )
                        } else {
                            // 連曝光能力都沒有（例如只有 MF）。此時只種對焦，
                            // 不假裝有曝光可用。
                            Log.i("MainActivity", "手動起始值: 無曝光能力，僅保留對焦")
                        }
                    }
                },
                onIsoChange = { iso ->
                    viewModel.manualState = ManualControlTransitions.requestExposure(
                        viewModel.manualState,
                        iso = iso,
                        exposureTimeNs = viewModel.manualState.exposure.requestedExposureTimeNs
                    )
                    cameraManager.setManualCaptureRequest(
                        cameraManager.currentManualCaptureRequest().copy(iso = iso)
                    )
                },
                onExposureChange = { ns ->
                    viewModel.manualState = ManualControlTransitions.requestExposure(
                        viewModel.manualState,
                        iso = viewModel.manualState.exposure.requestedIso,
                        exposureTimeNs = ns
                    )
                    cameraManager.setManualCaptureRequest(
                        cameraManager.currentManualCaptureRequest().copy(exposureTimeNs = ns)
                    )
                },
                onFocusChange = { diopters ->
                    viewModel.manualState = ManualControlTransitions.requestFocus(viewModel.manualState, diopters)
                    cameraManager.setManualCaptureRequest(
                        cameraManager.currentManualCaptureRequest().copy(focusDiopters = diopters)
                    )
                }
            )

            }  // end of scrollable section

            // 快門操作列 —— 固定在控制區底部，永不隨內容滾走。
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
                // R9.2-C：按下立即給觸覺 + 變色回饋，不再被 viewModel.isProcessing
                // （SPECTRAL 顯影）鎖住；連續點擊交給 CameraManager 擷取佇列做
                // backpressure，超過上限才明確回報，不再默默丟事件。
                val haptic = LocalHapticFeedback.current
                Box(
                    modifier = Modifier
                        .size(78.dp)
                        .clip(CircleShape)
                        .border(3.dp, skin.shutterOuterColor, CircleShape)
                        .padding(5.dp)
                        .clip(CircleShape)
                        .background(
                            if (captureFeedback == CaptureQueuePolicy.Feedback.PRESSED) skin.accentColor
                            else skin.shutterInnerColor
                        )
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            // B-04：在 shutter onClick 當下凍結不可變 Capture Context，
                            // 同一份 context 傳入 onSuccess 回呼；onSuccess 之後
                            // 不得再讀 activeRollId / captureMode 決定曝光歸屬。
                            val frozen = viewModel.beginShutterCapture(cameraManager)
                            // 先記下這次快門，再讓結果回呼比對 —— 順序顛倒會讓
                            // 極快的失敗回呼找不到對應的 context。
                            viewModel.latestManualCapture = cameraManager.takePhoto(
                                onSuccess = { file ->
                                    viewModel.processCapturedFile(file, context, cameraManager, frozen)
                                },
                                onError = { err ->
                                    viewModel.errorMessage = err
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (CaptureQueuePolicy.isBusy(captureFeedback)) {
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
 * M4 — 品質模式晶片。
 *
 * 只列出 [CameraManager.availableQualityModes] 回報的模式；鏡頭未宣告
 * RAW_SENSOR 時不會出現 RAW，點下去也不會把 JPEG 冒充 DNG。
 * 選 RAW 後由 CameraManager 走 Camera2 + DngCreator 的真正 RAW_SENSOR 路徑。
 */
@Composable
private fun QualityModeChip(cameraManager: CameraManager, skin: CameraSkin) {
    // observedRevision 由 CameraScreen 的 DisposableEffect 驅動；此處讀取
    // cameraManager 的 plain var（qualityDecision / rawCapabilityDiagnostic）會
    // 在 revision 改變時重組，反映 cycleQualityMode() → 重新 bind 後的最新決策。
    val d = cameraManager.qualityDecision
    val label = when (d?.mode ?: QualityMode.AUTO) {
        QualityMode.AUTO -> "AUTO"
        QualityMode.MAX_QUALITY -> "HQ"
        QualityMode.RAW -> "RAW"
        QualityMode.RAW_PLUS_JPEG -> "RAW+J"
        QualityMode.MANUAL -> "MANUAL"
        QualityMode.MAX_RESOLUTION -> "MAX-RES"
        QualityMode.ULTRA_HDR -> "UHDR"
    }
    val isRaw = d?.requiresDngPath == true
    Surface(
        color = if (isRaw) skin.accentColor.copy(alpha = 0.22f) else skin.surfaceHighlightColor,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.clickable { cameraManager.cycleQualityMode() }
    ) {
        Text(
            text = label,
            color = if (isRaw) skin.accentColor else skin.onSurfaceColor,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

/**
 * R9.1 / P1 — 對焦 / 連續變焦 / 曝光補償控制列。
 *
 * 全部讀 [CameraManager] 的真實能力；不支援時誠實顯示，不顯示假 slider。
 * 變動由 cameraManager.logState() → onStateChanged → cameraRevision 驅動重組。
 */
@Composable
private fun CameraControlStrip(cameraManager: CameraManager, skin: CameraSkin) {
    val focusStatus = cameraManager.focusStatus
    val evState = cameraManager.evState
    val zoomMin = cameraManager.zoomMin
    val zoomMax = cameraManager.zoomMax
    val zoomRatio = cameraManager.zoomRatio
    val zoomUsable = zoomMax > zoomMin

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = CameraControlPolicy.focusLabel(focusStatus),
                color = when (focusStatus) {
                    CameraControlPolicy.FocusStatus.SUCCESS -> Color(0xFF81C784)
                    CameraControlPolicy.FocusStatus.FAILURE,
                    CameraControlPolicy.FocusStatus.UNSUPPORTED -> skin.errorColor
                    else -> skin.secondaryTextColor
                },
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
            if (zoomUsable) {
                Text(
                    text = "${CameraControlPolicy.zoomLabel(zoomRatio)} " +
                        "(${CameraControlPolicy.zoomLabel(zoomMin)}~${CameraControlPolicy.zoomLabel(zoomMax)})",
                    color = skin.accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            } else {
                Text(
                    text = "變焦：裝置未提供範圍",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (zoomUsable) {
            Slider(
                value = zoomRatio,
                onValueChange = { cameraManager.setZoomRatio(it) },
                valueRange = zoomMin..zoomMax,
                colors = SliderDefaults.colors(
                    thumbColor = skin.primaryColor,
                    activeTrackColor = skin.primaryColor
                ),
                modifier = Modifier.fillMaxWidth().height(24.dp)
            )
        }

        val state = evState
        if (state != null && CameraControlPolicy.isEvUsable(state)) {
            val minEv = state.lower * state.step
            val maxEv = state.upper * state.step
            val currentEv = CameraControlPolicy.evIndexToOffset(cameraManager.evIndex, state.step)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "曝光 ${CameraControlPolicy.evLabel(cameraManager.evIndex, state.step)}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(96.dp)
                )
                Slider(
                    value = currentEv,
                    onValueChange = { cameraManager.setEvOffset(it) },
                    valueRange = minEv..maxEv,
                    colors = SliderDefaults.colors(
                        thumbColor = skin.accentColor,
                        activeTrackColor = skin.accentColor
                    ),
                    modifier = Modifier.weight(1f).height(24.dp)
                )
            }
        } else {
            Text(
                text = "曝光補償：本鏡頭不支援（AE 自動）",
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

/**
 * R9.1 / 實際畫幅切換 — 4:3 / 3:2 / 1:1 / 16:9 / 原始比例。
 *
 * 選擇會寫入 FilmRecipe.outputAspectRatio（存進 Recipe Snapshot），因此
 * 單張匯出與整卷批次顯影都套用同一決定；重新載入配方也不會走樣。
 */
@Composable
private fun AspectRatioRow(
    selectedId: String,
    skin: CameraSkin,
    onSelect: (AspectRatioPolicy.Option) -> Unit
) {
    val selected = AspectRatioPolicy.fromId(selectedId)
    LazyRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(AspectRatioPolicy.Option.values().toList()) { option ->
            val active = option == selected
            Surface(
                onClick = { onSelect(option) },
                color = if (active) skin.primaryColor else skin.surfaceHighlightColor,
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = option.label,
                    color = if (active) skin.backgroundColor else skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

/**
 * M3 — 多鏡頭變焦檔位列。
 *
 * 每個按鈕對應 [CameraCatalog.uiZoomStops] 回傳的一顆「可直開實體後置鏡頭」。
 * 標籤 = 該鏡等效焦距 / 主鏡等效焦距（相對倍率），不是 hard-coded 0.6×/1×/2×/5×。
 * 選中態以 [CameraManager.activeLens] 的 cameraId 判斷；若該鏡未被如願綁定
 * （CameraSelectionPolicy 退階），選中態會落在實際綁定的鏡頭上，不會說謊。
 */
@Composable
private fun ZoomStopRow(
    stops: List<LensDescriptor>,
    mainEq: Float?,
    activeCameraId: String?,
    skin: CameraSkin,
    onSelect: (LensDescriptor) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        stops.forEach { lens ->
            val eq = lens.equivalentFocalLengthMm
            val label = if (mainEq != null && mainEq > 0f && eq != null) {
                String.format(Locale.US, "%.1f×", eq / mainEq)
            } else {
                lens.shortLabel()
            }
            val selected = lens.cameraId == activeCameraId
            Surface(
                color = if (selected) skin.primaryColor else skin.surfaceColor,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    1.dp,
                    if (selected) skin.primaryColor else skin.surfaceHighlightColor
                ),
                modifier = Modifier.padding(horizontal = 3.dp)
            ) {
                Text(
                    text = label,
                    color = if (selected) skin.backgroundColor else skin.onSurfaceColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clickable { onSelect(lens) }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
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
    val skin = LocalCameraSkin.current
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

@Composable
fun FilmStockBadge(
    stock: FilmStock,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val skin = LocalCameraSkin.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) skin.primaryColor else skin.surfaceColor,
        border = BorderStroke(1.dp, if (isSelected) skin.primaryColor else skin.surfaceHighlightColor),
        modifier = Modifier.height(36.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stock.displayName,
                color = if (isSelected) skin.backgroundColor else skin.onSurfaceColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "${stock.boxIso}",
                color = if (isSelected) skin.backgroundColor.copy(alpha = 0.75f) else skin.accentColor,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        }
    }
}

@Composable
fun PaperStockBadge(
    paper: PaperProfile,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val skin = LocalCameraSkin.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) skin.accentColor else skin.surfaceColor,
        border = BorderStroke(1.dp, if (isSelected) skin.accentColor else skin.surfaceHighlightColor),
        modifier = Modifier.height(32.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = paper.name,
                color = if (isSelected) Color.Black else skin.onSurfaceColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

@Composable
fun DarkroomSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueDisplay: String,
    onValueChange: (Float) -> Unit
) {
    com.spektrashoot.app.ui.components.LabeledValueSlider(
        label = label,
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        valueDisplay = valueDisplay
    )
}

/**
 * 成片檢視與底片暗房調整頁面（R5 Material 3 數位暗房）
 */
@Composable
fun LegacyResultScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    onRetake: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    val skin = LocalCameraSkin.current
    val photo = viewModel.resultPhoto ?: return
    val displayFile = if (viewModel.showOriginal) photo.originalFile else photo.processedFile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(skin.backgroundColor)
    ) {
        // 頂部列：乾淨暗房標題與 SPECTRAL/FAST 引擎切換
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 12.dp, vertical = 6.dp),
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
                text = "暗房 (Darkroom)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = skin.onSurfaceColor
            )

            // 引擎切換鈕 [ FAST | SPECTRAL ]
            Surface(
                onClick = {
                    if (SpectralEngine.isVulkanAvailable) {
                        viewModel.toggleEngineType()
                    } else {
                        Toast.makeText(context, "Vulkan 核心未初始化，僅支援 FAST 模式", Toast.LENGTH_SHORT).show()
                    }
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
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (viewModel.activeEngine == EngineType.SPECTRAL) "SPECTRAL" else "FAST",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            IconButton(onClick = onShare) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = "分享",
                    tint = skin.primaryColor
                )
            }
        }

        // 成片預覽圖區塊
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 8.dp, vertical = 2.dp),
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

            // 狀態浮層標籤 (左上角)
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
                shape = RoundedCornerShape(12.dp),
                color = Color(0xBB000000)
            ) {
                Text(
                    text = "${photo.engineUsed.name} • ${photo.renderMs}ms",
                    color = if (photo.engineUsed == EngineType.SPECTRAL) Color(0xFF81C784) else skin.accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // 處理中遮罩
            if (viewModel.isProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x66000000)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = skin.primaryColor, modifier = Modifier.size(36.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "物理底片模擬中…",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            // 長按查看原圖按鈕 (底中央)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                viewModel.showOriginal = true
                                tryAwaitRelease()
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
                        imageVector = Icons.Default.Compare,
                        contentDescription = "比較",
                        tint = if (viewModel.showOriginal) skin.accentColor else Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (viewModel.showOriginal) "正在檢視原始影像" else "按住查看原圖",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }

        // 底部暗房控制面板 (Material 3 Tab 結構)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .background(skin.surfaceColor, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            // 目前底片標題列
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${viewModel.currentStock.displayName} • ISO ${viewModel.currentStock.boxIso}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = skin.primaryColor
                )
                Text(
                    text = viewModel.currentStock.category.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = skin.secondaryTextColor
                )
            }

            // 底片膠捲選擇 LazyRow
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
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

            // 分頁切換 (Film / Print / Detail)
            val tabs = listOf("底片 (Film)", "沖印 (Print)", "細節 (Detail)")
            TabRow(
                selectedTabIndex = viewModel.currentDarkroomTab,
                containerColor = skin.surfaceColor,
                contentColor = skin.primaryColor,
                modifier = Modifier.fillMaxWidth().height(36.dp)
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = viewModel.currentDarkroomTab == index,
                        onClick = { viewModel.currentDarkroomTab = index },
                        text = {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (viewModel.currentDarkroomTab == index) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // 依據目前 Tab 顯示專屬控制項目
            when (viewModel.currentDarkroomTab) {
                0 -> {
                    // --- 底片控制 Tab ---
                    DarkroomSliderRow(
                        label = "底片曝光",
                        value = viewModel.currentRecipe.filmExposureEV,
                        valueRange = -2.0f..2.0f,
                        valueDisplay = "%+.1f EV".format(viewModel.currentRecipe.filmExposureEV),
                        onValueChange = { ev ->
                            viewModel.updateRecipe(viewModel.currentRecipe.copy(filmExposureEV = ev))
                        }
                    )

                    DarkroomSliderRow(
                        label = "增感 / 減感",
                        value = viewModel.currentRecipe.pushPullStops,
                        valueRange = -2.0f..2.0f,
                        valueDisplay = "%+.1f Stop".format(viewModel.currentRecipe.pushPullStops),
                        onValueChange = { stops ->
                            viewModel.updateRecipe(viewModel.currentRecipe.copy(pushPullStops = stops))
                        }
                    )
                }
                1 -> {
                    // --- 沖印控制 Tab ---
                    val papers = PaperCatalogue.papersForCategory(viewModel.currentStock.category)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "相紙介質",
                            style = MaterialTheme.typography.labelSmall,
                            color = skin.secondaryTextColor,
                            modifier = Modifier.width(68.dp)
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            items(papers) { paper ->
                                PaperStockBadge(
                                    paper = paper,
                                    isSelected = paper.id == viewModel.currentRecipe.paperProfileId,
                                    onClick = {
                                        viewModel.updateRecipe(viewModel.currentRecipe.copy(paperProfileId = paper.id))
                                    }
                                )
                            }
                        }
                    }

                    DarkroomSliderRow(
                        label = "放大機曝光",
                        value = viewModel.currentRecipe.printExposure,
                        valueRange = 0.2f..3.0f,
                        valueDisplay = "%.2fx".format(viewModel.currentRecipe.printExposure),
                        onValueChange = { exp ->
                            viewModel.updateRecipe(viewModel.currentRecipe.copy(printExposure = exp))
                        }
                    )
                }
                2 -> {
                    // --- 細節效果 Tab (顆粒 / 光暈 / 眩光) ---
                    Row(
                        modifier = Modifier.fillMaxWidth().height(32.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "物理銀鹽顆粒", style = MaterialTheme.typography.labelSmall, color = skin.onSurfaceColor)
                        Switch(
                            checked = viewModel.currentRecipe.grainActive,
                            onCheckedChange = { chk ->
                                viewModel.updateRecipe(viewModel.currentRecipe.copy(grainActive = chk))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    if (viewModel.currentRecipe.grainActive) {
                        DarkroomSliderRow(
                            label = "顆粒強度",
                            value = viewModel.currentRecipe.grainStrength,
                            valueRange = 0.0f..2.0f,
                            valueDisplay = "%.2f".format(viewModel.currentRecipe.grainStrength),
                            onValueChange = { v ->
                                viewModel.updateRecipe(viewModel.currentRecipe.copy(grainStrength = v))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().height(32.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "高光暈染 (Halation)", style = MaterialTheme.typography.labelSmall, color = skin.onSurfaceColor)
                        Switch(
                            checked = viewModel.currentRecipe.halationActive,
                            onCheckedChange = { chk ->
                                viewModel.updateRecipe(viewModel.currentRecipe.copy(halationActive = chk))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 儲存至相簿按鈕 (精簡高度 46dp)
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
                    .height(46.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = skin.primaryColor),
                enabled = !viewModel.isProcessing
            ) {
                if (viewModel.isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = skin.backgroundColor,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Default.SaveAlt,
                        contentDescription = null,
                        tint = skin.backgroundColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = if (viewModel.activeEngine == EngineType.SPECTRAL) "儲存至相簿 (JPEG 4:4:4)" else "儲存至相簿 (標準 JPEG)",
                    color = skin.backgroundColor,
                    style = MaterialTheme.typography.labelMedium,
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
    onCopyJson: () -> Unit,
    onExportPerf: () -> Unit,
    // R9-30：效能追蹤 opt-in 開關（狀態由 Activity 持有，跨重組持久）
    perfTracingEnabled: Boolean = false,
    onPerfTracingChanged: (Boolean) -> Unit = {},
    // R9.1 / DIAG-11：操作事件 opt-in 開關
    operationTracingEnabled: Boolean = false,
    onOperationTracingChanged: (Boolean) -> Unit = {}
) {
    val skin = LocalCameraSkin.current
    val diag = remember { DeviceDiagnostics.collect(context, cameraManager) }
    val displayObj = diag.optJSONObject("displayAndInsets")
    val camObj = diag.optJSONObject("cameraRuntimeState")
    // R9.4-A2：顯示真實 App 版本 / Build SHA / applicationId（唯一資料來源為診斷 JSON）。
    val buildIdentity = com.spektrashoot.app.diagnostics.BuildIdentityDisplay.fromJson(
        diag.optJSONObject("buildIdentity")
    )
    // R9.4-B：顯示真正綁定的 Camera ID / 讀回驗證狀態。
    val boundCamera = com.spektrashoot.app.camera.BoundCameraDisplay.fromJson(
        diag.optJSONObject("cameraRuntimeState")?.optJSONObject("boundCamera")
    )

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
                    // R9.4-A2：App 版本 / Build SHA / 套件 ID 顯示於診斷最上方。
                    Text(
                        text = "【應用程式與建置資訊】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    buildIdentity.summaryLines().forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.secondaryTextColor
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "【實際綁定鏡頭 / 讀回驗證】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    boundCamera.summaryLines.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.secondaryTextColor
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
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
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "【效能追蹤（選用）】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (perfTracingEnabled) "已開啟 · 保留最近 256 筆，全機端" else "已關閉 · 不記錄任何資料",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = perfTracingEnabled,
                            onCheckedChange = onPerfTracingChanged,
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    Text(
                        text = "僅在使用者明確開啟後記錄，最多保留最近 256 筆；關閉時清除。匯出檔會標註是否曾被截斷。",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "【操作事件追蹤（選用）】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (operationTracingEnabled) "已開啟 · 保留最近 128 筆，全機端、無路徑/PII"
                                else "已關閉 · 不記錄任何操作",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = operationTracingEnabled,
                            onCheckedChange = onOperationTracingChanged,
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    Text(
                        text = "記錄鏡頭綁定/對焦/曝光/快門/原圖持久化/卷建立/Frame 提交/顯影/匯出等事件鏈；寫入診斷 JSON。",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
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
            Row {
                TextButton(onClick = onCopyJson) {
                    Text(text = "複製 JSON", color = skin.primaryColor)
                }
                TextButton(onClick = onDismiss) {
                    Text(text = "關閉", color = skin.secondaryTextColor)
                }
            }
        }
    )
}

