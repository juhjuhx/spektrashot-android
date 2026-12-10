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
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.camera.core.CameraSelector
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.ui.theme.CameraSkin
import java.util.Locale
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.ManualCaptureRequest
import com.spektrashoot.app.camera.ManualStartValuePolicy
import com.spektrashoot.app.camera.CaptureQualityDecision
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ZoomState
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ManualMode
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.FlashMode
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

/**
 * 主相機取景畫面（G3 & G4 Material 3 Responsive Viewfinder）
 */
@Composable
fun CameraScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    windowSizeClass: WindowSizeClass,
    captureFeedback: CaptureQueuePolicy.Feedback,
    /**
     * R9.9-A / B01 — 相機狀態修訂號。
     *
     * `catalog` / `activeLens` / `qualityDecision` / `focusStatus` 都是
     * CameraManager 上的非 observable plain var；它們變動時不會觸發重組。
     * 由 [CameraRouteStateHolder] 產生的 revision 是唯一的變更訊號：
     * 它變了，這個畫面（以及下面兩個讀 plain var 的子元件）就必須重畫。
     */
    cameraRevision: Int = 0,
    onPickGallery: () -> Unit,
    onLaunchOem: () -> Unit,
    onRequestPermission: () -> Unit,
    onCycleSkin: () -> Unit,
    onOpenRollList: () -> Unit
) {
    val context = LocalContext.current
    val skin: CameraSkin = LocalCameraSkin.current
    // 讀取 revision 建立訂閱：值本身不參與運算，關鍵是它變化時本 composable
    // 與下面兩個以 plain var 為資料來源的子元件都會重跑。
    @Suppress("UNUSED_VARIABLE")
    val observedRevision = cameraRevision
    // R9.1：預覽外框跟著所選輸出比例走（4:3 / 3:2 / 1:1 / 16:9）。
    // 縱向取景時 CameraX 的 4:3 是寬:高=3:4，故以 1/ratio 做為高:寬。
    val aspectOption = AspectRatioPolicy.fromId(viewModel.currentRecipe.outputAspectRatio)
    val previewAspectRatio = AspectRatioPolicy.ratio(aspectOption)?.let { 1f / it } ?: (3f / 4f)
    val aspectLabel = if (aspectOption == AspectRatioPolicy.Option.STOCK) "原始比例"
        else aspectOption.label
    var tapFocusOffset by remember { mutableStateOf<Offset?>(null) }
    // R9.9-A / B03：閃光燈初值取自可觀察快照，而不是 CameraManager 的
    // plain var。快照未刷新時退回 manager 當下值，避免首次組合顯示錯的圖示。
    val cameraUi = viewModel.cameraUiState
    var flashMode by remember(cameraUi.flashMode) { mutableStateOf(cameraUi.flashMode) }

    // B03：鏡頭目錄與變焦檔位改讀可觀察快照。`cameraManager.catalog` 與
    // `activeLens` 都是 plain var，過去直接讀、只靠 revision 整數硬逼重組；
    // 現在檔位清單由 ViewModel 在刷新快照時算好，畫面只取結果。
    //
    // 誠實原則不變：uiZoomStops() 在「零可綁後置鏡」時會退回 lenses，可能
    // 混入前置鏡，所以 ViewModel 那邊同樣只保留後置鏡；前置鏡絕不能冒充
    // 光學變焦檔位。
    val lensUi = cameraUi.lens
    val isBackFacing = lensUi.isBackFacing
    val zoomStops: List<LensDescriptor> = lensUi.availableLenses
    val mainEq = lensUi.mainEquivalentMm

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
                    // R99 Feature State: icon/tint now derive from the same typed
                    // FlashMode authority that drives the cycle, so the displayed
                    // state cannot drift from the hardware state.
                    val currentMode = FlashMode.from(flashMode)
                    val icon: ImageVector = when (currentMode) {
                        FlashMode.ON -> Icons.Default.FlashOn
                        FlashMode.AUTO -> Icons.Default.FlashAuto
                        FlashMode.OFF -> Icons.Default.FlashOff
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "閃光燈 (${com.spektrashoot.app.camera.FlashModePolicy.label(currentMode)})",
                        tint = if (currentMode != FlashMode.OFF) skin.accentColor else skin.secondaryTextColor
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
                QualityModeChip(cameraManager = cameraManager, skin = skin, revision = cameraRevision,
                    decision = cameraUi.qualityDecision)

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
                if (cameraUi.cameraState == CameraState.CAMERA_PERMISSION_REQUESTED) {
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
                    activeCameraId = lensUi.confirmedCameraId,
                    skin = skin,
                    onSelect = { lens -> cameraManager.selectLens(lens.cameraId) }
                )
            } else if (lensUi.catalogReady && isBackFacing && zoomStops.isNotEmpty()) {
                // 目錄就緒但只有一顆可綁後置鏡：誠實顯示單一光學焦距，不生假按鈕。
                Text(
                    text = "單一光學鏡頭 · ${lensUi.mainBackLensLabel ?: "1.0×"}",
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
            CameraControlStrip(cameraManager = cameraManager, skin = skin, revision = cameraRevision,
                focusStatus = cameraUi.focusStatus, zoom = cameraUi.zoom, exposure = cameraUi.exposure)

            // R9.8-C3-04：手動曝光／對焦。選項全部由硬體能力產生；
            // 沒有能力時顯示原因，不顯示灰掉的假滑桿。
            com.spektrashoot.app.ui.components.ManualControlPanel(
                state = viewModel.manualState,
                previewPlan = viewModel.manualState.previewPlan,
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
            // R9.9/R04：共用 ShutterBar 是快門列的單一規格來源（52/78/52dp、
            // 觸覺、按下變色、忙碌進度）。此處只提供「按下當下要做什么」——
            // 凍結不可變 Capture Context 後拍攝；視覺與觸覺交給共用元件。
            com.spektrashoot.app.ui.components.ShutterBar(
                recentPhotoFile = viewModel.recentPhotoFile,
                captureFeedback = captureFeedback,
                onShutterClick = {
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
                onPickGallery = onPickGallery,
                onSwitchCamera = {
                    cameraManager.switchCamera(context as androidx.lifecycle.LifecycleOwner)
                }
            )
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
private fun QualityModeChip(
    cameraManager: CameraManager,
    skin: CameraSkin,
    revision: Int,
    decision: CaptureQualityDecision?
) {
    // B03：品質決策改由呼叫端從可觀察快照傳入。過去這裡直接讀
    // `cameraManager.qualityDecision`（plain var），只靠 revision 參數硬逼
    // 重組；現在資料本身就是 Compose state，重組條件不再依賴一個
    // 「說好會變」的整數。revision 仍保留在簽名裡當作次要訊號。
    @Suppress("UNUSED_VARIABLE")
    val observedRevision = revision
    val d = decision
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
private fun CameraControlStrip(
    cameraManager: CameraManager,
    skin: CameraSkin,
    revision: Int,
    focusStatus: CameraControlPolicy.FocusStatus,
    zoom: ZoomState,
    exposure: EvState
) {
    // B03：對焦狀態與 zoom/EV 三件套改由呼叫端從可觀察快照傳入。這些值
    // 過去是 plain var，只有 revision 變化才會重畫；現在它們是 Compose
    // state，資料變動即重組。
    @Suppress("UNUSED_VARIABLE")
    val observedRevision = revision
    // RG-R99: bind to the honest requested/confirmed/status triple derived by
    // CameraControlStatePolicy, not the raw confirmed-only values. The thumb
    // follows the user's request; the label reports only hardware-confirmed
    // facts plus an honest PENDING/FAILED/UNSUPPORTED suffix.
    val zoomUi = zoom
    val evUi = exposure
    val zoomMin = zoomUi.minRatio
    val zoomMax = zoomUi.maxRatio
    val zoomUsable = CameraControlDisplayPolicy.zoomUsable(zoomUi)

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
                    text = "${CameraControlDisplayPolicy.zoomValueText(zoomUi)} " +
                        "(${CameraControlPolicy.zoomLabel(zoomMin)}~${CameraControlPolicy.zoomLabel(zoomMax)})",
                    color = skin.accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            } else {
                Text(
                    text = CameraControlDisplayPolicy.zoomUnavailableText(),
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (zoomUsable) {
            Slider(
                value = CameraControlDisplayPolicy.zoomSliderValue(zoomUi),
                onValueChange = { cameraManager.setZoomRatio(it) },
                valueRange = zoomMin..zoomMax,
                colors = SliderDefaults.colors(
                    thumbColor = skin.primaryColor,
                    activeTrackColor = skin.primaryColor
                ),
                modifier = Modifier.fillMaxWidth().height(24.dp)
            )
        }

        if (CameraControlDisplayPolicy.evUsable(evUi)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "曝光 ${CameraControlDisplayPolicy.evValueText(evUi)}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(96.dp)
                )
                Slider(
                    value = CameraControlDisplayPolicy.evSliderValue(evUi),
                    onValueChange = { cameraManager.setEvOffset(it) },
                    valueRange = evUi.minEv..evUi.maxEv,
                    colors = SliderDefaults.colors(
                        thumbColor = skin.accentColor,
                        activeTrackColor = skin.accentColor
                    ),
                    modifier = Modifier.weight(1f).height(24.dp)
                )
            }
        } else {
            Text(
                text = CameraControlDisplayPolicy.evUnavailableText(),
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
