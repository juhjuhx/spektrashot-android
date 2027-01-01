package com.spektrashoot.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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

    private var returningRoll: String? = null
    private var returningSheet = false

    private fun editFrame(photo: com.spektrashoot.app.library.PhotoEntity) {
        if (viewModel.openFrameInDarkroom(photo)) {
            returningRoll = photo.rollId
            returningSheet = showContactSheet
            closeRollScreens()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("film.roll", selectedRollId ?: contactSheetRollId ?: returningRoll)
        outState.putBoolean("film.sheet", showContactSheet || returningSheet)
        outState.putBoolean("film.list", showRollList)
        super.onSaveInstanceState(outState)
    }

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
        savedInstanceState?.let { saved ->
            if (saved.getBoolean("film.list")) openRollList()
            saved.getString("film.roll")?.let { id ->
                val sheet = saved.getBoolean("film.sheet")
                if (viewModel.resultPhoto != null) {
                    returningRoll = id
                    returningSheet = sheet
                } else if (sheet) openContactSheet(id) else openRollDetail(id)
            }
        }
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

                // R9.9-A / RG-R99: Activity-coupled launchers + initial permission
                // check now live in CameraRoute; MainActivity is an App Shell.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(activeSkin.backgroundColor)
                ) {
                    // R8 導航：底片卷清單 / 卷內容 / 接觸印相優先顯示
                    val filmScreens = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    androidx.activity.compose.BackHandler(showRollList || selectedRollId != null || showContactSheet) {
                        when {
                            showContactSheet -> contactSheetRollId?.let(::openRollDetail)
                            selectedRollId != null -> openRollList()
                            else -> closeRollScreens()
                        }
                    }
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
                        val id = selectedRollId ?: return@Box
                        filmScreens.SaveableStateProvider("roll:$id") {
                            RollDetailScreen(viewModel, id, onBack = ::openRollList,
                                onOpenFrame = ::editFrame, onContactSheet = { openContactSheet(id) },
                                onResumeCapture = {
                                    viewModel.selectRollForCapture(id) { accepted ->
                                        if (selectedRollId == id && accepted) closeRollScreens()
                                        if (!accepted) viewModel.errorMessage = "此卷不可拍攝，請重新選卷"
                                    }
                                })
                        }
                    } else if (showContactSheet) {
                        val id = contactSheetRollId ?: return@Box
                        filmScreens.SaveableStateProvider("sheet:$id") {
                            ContactSheetScreen(viewModel, id, onBack = { openRollDetail(id) }, onOpenFrame = ::editFrame)
                        }
                    } else if (viewModel.resultPhoto != null &&
                        viewModel.resultRoute == SpektraShotViewModel.ResultRoute.Darkroom) {
                        // A1: 明確路由意圖：直出（Finder）留在 finder，不強迫進暗房；
                        // 只有卷格 / 匯入 / 重新處理明確回看才進 Darkroom。
                        // 不再依賴黏著的舊 capture-kind 旗標（單拍一次後會永久擋掉回看／匯入）。
                        // R9.9-B / R04: Activity-coupled share logic lives in
                        // DarkroomRoute; MainActivity stays an App Shell.
                        DarkroomRoute(viewModel, cameraManager) {
                            returningRoll?.let { id ->
                                if (returningSheet) openContactSheet(id) else openRollDetail(id)
                            }
                            returningRoll = null
                            returningSheet = false
                        }
                    } else {
                        // R9.9-A / RG-R99: all Activity-coupled launchers and the
                        // permission check are encapsulated in CameraRoute.
    CameraRoute(
        viewModel = viewModel,
        cameraManager = cameraManager,
        lifecycleOwner = this@MainActivity,
        windowSizeClass = windowSizeClass,
        onCycleSkin = { activeSkin = CameraSkinCatalog.next(activeSkin) },
        onOpenRollList = { openRollList() },
        onOpenFrame = { photo -> editFrame(photo) }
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
                                    modifier = Modifier.size(48.dp)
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
                            onOperationTracingChanged = { setOperationTracing(it) },
                            hapticFeedbackEnabled = viewModel.hapticFeedbackEnabled,
                            onHapticFeedbackChanged = { viewModel.setHapticFeedback(it) },
                            soundFeedbackEnabled = viewModel.soundFeedbackEnabled,
                            onSoundFeedbackChanged = { viewModel.setSoundFeedback(it) },
                            motionFeedbackEnabled = viewModel.motionFeedbackEnabled,
                            onMotionFeedbackChanged = { viewModel.setMotionFeedback(it) }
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
     * 關閉時清除本次追蹤紀錄，從乾淨狀態開始（與 UI 文字「關閉時清除」一致）。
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
            // R5 C1a1：displayName 已含 ISO（例「Portra 400」）時不再重複印一次 boxIso。
            val isoText = "${stock.boxIso}"
            if (!stock.displayName.contains(isoText)) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = isoText,
                    color = if (isSelected) skin.backgroundColor.copy(alpha = 0.75f) else skin.accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1
                )
            }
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
            // R11 follow-up：Vulkan 不可用時不顯示 SPECTRAL，避免把請求當成已可用。
            val engineBadgeSpectral = com.spektrashoot.app.ui.state.EngineDisplayPolicy.isSpectralBadge(
                viewModel.activeEngine,
                SpectralEngine.isVulkanAvailable
            )
            Surface(
                onClick = {
                    if (SpectralEngine.isVulkanAvailable) {
                        viewModel.toggleEngineType()
                    } else {
                        Toast.makeText(context, "Vulkan 核心未初始化，僅支援 FAST 模式", Toast.LENGTH_SHORT).show()
                    }
                },
                shape = RoundedCornerShape(14.dp),
                color = if (engineBadgeSpectral) Color(0xFF1B5E20) else Color(0xFF424242),
                border = BorderStroke(1.dp, if (engineBadgeSpectral) Color(0xFF4CAF50) else Color(0xFF757575))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (engineBadgeSpectral) Color(0xFF69F0AE) else skin.accentColor)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (engineBadgeSpectral) "SPECTRAL" else "FAST",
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
    onOperationTracingChanged: (Boolean) -> Unit = {},
    // DOTS-13：快門回饋狀態（ViewModel 持有並持久化）
    hapticFeedbackEnabled: Boolean = true,
    onHapticFeedbackChanged: (Boolean) -> Unit = {},
    soundFeedbackEnabled: Boolean = true,
    onSoundFeedbackChanged: (Boolean) -> Unit = {},
    motionFeedbackEnabled: Boolean = true,
    onMotionFeedbackChanged: (Boolean) -> Unit = {}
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
                text = "設定與關於 · SpektraShot",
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
                    // DOTS-13：既有「設定與關於」面板內集中拍攝設定（不新增第二個設定畫面）。
                    val availableQualityModes = cameraManager.availableQualityModes()
                    var qualityMode by remember { mutableStateOf(cameraManager.qualityMode) }
                    Text(
                        text = "【拍攝設定】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "拍攝品質：${com.spektrashoot.app.ui.SettingsPanelPolicy.qualityLabel(qualityMode)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val next = com.spektrashoot.app.ui.SettingsPanelPolicy.nextQualityMode(
                                    qualityMode,
                                    cameraManager.availableQualityModes()
                                )
                                if (next != qualityMode) {
                                    cameraManager.applyQualityMode(next)
                                    qualityMode = next
                                }
                            },
                            enabled = availableQualityModes.size > 1
                        ) {
                            Text(text = "切換", color = skin.primaryColor)
                        }
                    }
                    Text(
                        text = "品質切換會重新綁定相機；RAW / RAW+JPEG 只在硬體與 HAL 實際支援時提供。",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "【快門回饋】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "觸感（馬達）",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = hapticFeedbackEnabled,
                            onCheckedChange = onHapticFeedbackChanged,
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "音效",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = soundFeedbackEnabled,
                            onCheckedChange = onSoundFeedbackChanged,
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "動態",
                            style = MaterialTheme.typography.bodySmall,
                            color = skin.onSurfaceColor,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = motionFeedbackEnabled,
                            onCheckedChange = onMotionFeedbackChanged,
                            colors = SwitchDefaults.colors(checkedThumbColor = skin.primaryColor)
                        )
                    }
                    Text(
                        text = "系統靜音或沒有馬達時不會假裝有回饋。",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "【儲存位置】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    val freeBytes = remember {
                        runCatching {
                            context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)?.usableSpace ?: -1L
                        }.getOrDefault(-1L)
                    }
                    Text(
                        text = com.spektrashoot.app.ui.SettingsPanelPolicy.storageSummary(freeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.secondaryTextColor
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }
                item {
                    Text("Film Body R2 · 離線底片相機\n從 GitHub Releases 下載 internalQa APK（Pre-release，需 GitHub 帳號），核對 SHA256SUMS。非正式版、非商業穩定版。鏡頭 ID 是綁定讀回，不代表實體換鏡。X200 Pro／MIAD01 實拍待驗；備份含原片與中繼資料，請私下保存。\nApp Apache-2.0 · SpektraLab / JNI 與整合 APK GPL-3.0-or-later · 光譜資料 CC BY-SA", color = skin.onSurfaceColor)
                    androidx.compose.material3.TextButton(onClick = {
                        val uri = android.net.Uri.parse("https://github.com/juhjuhx/spektrashot-android/blob/main/THIRD_PARTY_NOTICES.md")
                        try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                        catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(context, uri.toString(), android.widget.Toast.LENGTH_LONG).show()
                        }
                    }) { Text("開源致謝 ↗") }
                }
                item {
                    // DOTS-20：隱私與權限摘要（誠實版；完整內容見 PRIVACY.md）。
                    Text(
                        text = "【隱私與權限】",
                        style = MaterialTheme.typography.labelLarge,
                        color = skin.primaryColor
                    )
                    Text(
                        text = "本 App 未宣告網際網路權限：沒有帳號、分析或雲端上傳。原片存於 App 專屬目錄（移除 App 會清除，請匯出保存）；成片匯出至 Pictures/SpektraShot。權限只用於相機、震動回饋與相簿匯入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = skin.onSurfaceColor
                    )
                    androidx.compose.material3.TextButton(onClick = {
                        val uri = android.net.Uri.parse("https://github.com/juhjuhx/spektrashot-android/blob/main/PRIVACY.md")
                        try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                        catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(context, uri.toString(), android.widget.Toast.LENGTH_LONG).show()
                        }
                    }) { Text("隱私說明 ↗") }
                }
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

