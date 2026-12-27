package com.spektrashoot.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.FlashMode
import com.spektrashoot.app.camera.FlashModePolicy
import com.spektrashoot.app.camera.FinderPolicy
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.ui.components.ManualControlPanel
import com.spektrashoot.app.ui.components.ShutterBar
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.finderRatio
import com.spektrashoot.app.ui.state.offsetForStop
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CameraScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    cameraController: CameraRouteController,
    windowSizeClass: WindowSizeClass,
    captureFeedback: CaptureQueuePolicy.Feedback,
    cameraRevision: Int = 0,
    onPickGallery: () -> Unit,
    onLaunchOem: () -> Unit,
    onRequestPermission: () -> Unit,
    onCycleSkin: () -> Unit,
    onOpenRollList: () -> Unit
) {
    val context = LocalContext.current
    val skin = LocalCameraSkin.current
    val ui = viewModel.cameraUiState
    val loaded = viewModel.rollList.firstOrNull { it.rollId == viewModel.activeRollId }
    val rollMode = viewModel.captureMode == CaptureMode.FilmRoll
    val previous by produceState<com.spektrashoot.app.library.PhotoEntity?>(null, rollMode, loaded?.rollId, loaded?.exposedCount) {
        value = null
        if (rollMode && loaded != null) {
            try {
                value = viewModel.lastNegative(loaded.rollId)
            } catch (e: android.database.SQLException) {
                viewModel.errorMessage = "無法讀取上一格，請重新開啟底片卷"
            }
        }
    }
    val aspect = AspectRatioPolicy.fromId(viewModel.currentRecipe.outputAspectRatio)
    var tray by rememberSaveable { mutableStateOf("") }
    val feedbackPrefs = remember(context) { context.getSharedPreferences("camera_feedback", 0) }
    var haptics by remember { mutableStateOf(feedbackPrefs.getBoolean("haptic", true)) }
    var sound by remember { mutableStateOf(feedbackPrefs.getBoolean("sound", false)) }
    var motion by remember { mutableStateOf(feedbackPrefs.getBoolean("motion", true)) }
    var singles by rememberSaveable { mutableStateOf(false) }
    var recipeName by rememberSaveable { mutableStateOf("") }
    if (singles) Singles(viewModel) { singles = false }
    val keyView = androidx.compose.ui.platform.LocalView.current
    val activePhoto = previous?.takeIf { rollMode && it.rollId == loaded?.rollId }
    val canExpose = !rollMode || viewModel.hasResumableRoll()
    val busy = CaptureQueuePolicy.isBusy(captureFeedback) || viewModel.isProcessing
    val ccd = skin.id == "polaroid" // keep the persisted skin key
    val manual = viewModel.manualState.previewPlan
    val readback = ui.finder
    val bound = readback.facts
    val zoom = ui.zoom
    val raw = ui.qualityDecision?.requiresDngPath == true
    val cameraLabel = FinderPolicy.describe(bound.boundCameraId, readback.logical,
        readback.physical, zoom.confirmedRatio)
    var focus by remember(readback.epoch) { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focus) { delay(1500); focus = null }
    androidx.activity.compose.BackHandler(tray.isNotEmpty()) { tray = "" }

    BoxWithConstraints(Modifier.fillMaxSize().background(skin.backgroundColor).safeDrawingPadding()) {
        val landscape = maxWidth > maxHeight
        val side = landscape && maxWidth >= 400.dp
        val deckWidth = (maxWidth * 0.43f).coerceIn(214.dp, 376.dp)
        val deckLimit = maxHeight * 0.43f
        val rotation = (context as? android.app.Activity)?.window?.decorView?.display?.rotation
        val portrait = when (rotation) {
            android.view.Surface.ROTATION_90, android.view.Surface.ROTATION_270 -> false
            android.view.Surface.ROTATION_0, android.view.Surface.ROTATION_180 -> true
            else -> !landscape
        }
        val frameRatio = finderRatio(AspectRatioPolicy.ratio(aspect), portrait)
        val finder: @Composable (Modifier) -> Unit = { area ->
            Box(area.padding(5.dp).clipToBounds(), contentAlignment = Alignment.Center) {
                if (ui.cameraState == CameraState.CAMERA_PERMISSION_REQUESTED) {
                    Button(onClick = onRequestPermission) { Text("授予相機權限") }
                } else {
                    // No fillMaxWidth: aspectRatio may fit to either bound. Never round off corners.
                    Box(Modifier.aspectRatio(frameRatio).background(Color.Black).clipToBounds()
                        .pointerInput(cameraManager) {
                            detectTapGestures(onLongPress = { p ->
                                focus = p
                                cameraManager.focusAndMeter(p.x / size.width, p.y / size.height, hold = true)
                            }) { p ->
                                focus = p
                                cameraManager.focusAndMeter(p.x / size.width, p.y / size.height)
                            }
                        }.pointerInput(cameraManager, raw) {
                            detectTransformGestures { _, _, scale, _ ->
                                if (scale != 1f && !raw)
                                    cameraManager.applyPinchZoom(scale)
                            }
                        }) {
                        AndroidView(factory = { cameraManager.previewView }, modifier = Modifier.fillMaxSize(),
                            update = { preview ->
                                // CameraX transforms taps through the same PreviewView metering factory.
                                preview.scaleType = if (aspect == AspectRatioPolicy.Option.STOCK)
                                    androidx.camera.view.PreviewView.ScaleType.FIT_CENTER
                                else androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
                            })
                        focus?.let { point ->
                            Canvas(Modifier.fillMaxSize()) {
                                drawCircle(skin.accentColor, 23.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                            }
                        }
                    }
                }
            }
        }
        val header: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = onOpenRollList) {
                    Text(if (!rollMode) "裝卷" else loaded?.let { "${it.rollName} · ${it.exposedCount}/${it.capacity} · 餘 ${it.remainingCount}" } ?: "選卷")
                }
                TextButton(onClick = {
                    if (rollMode) viewModel.switchCaptureMode(CaptureMode.SingleShot)
                    else if (loaded != null && viewModel.hasResumableRoll()) viewModel.enterFilmRollMode(loaded.rollId)
                    else onOpenRollList()
                }) { Text(if (rollMode) "切單拍" else "單拍 · 換卷") }
                TextButton(enabled = !busy, onClick = { singles = true }) { Text("查單張") }
                TextButton(onClick = { viewModel.showSettingsDialog = true }) { Text("進階") }
                TextButton(onClick = onCycleSkin) { Text(skin.name) }
                TextButton(onClick = {
                    sound = !sound; feedbackPrefs.edit().putBoolean("sound", sound).apply()
                }) { Text(if (sound) "按鍵音：開" else "按鍵音：關") }
                TextButton(onClick = {
                    motion = !motion; feedbackPrefs.edit().putBoolean("motion", motion).apply()
                }) { Text(if (motion) "動效：開" else "動效：關") }
                TextButton(onClick = {
                    haptics = !haptics
                    feedbackPrefs.edit().putBoolean("haptic", haptics).apply()
                }) { Text(if (haptics) "震動：開" else "震動：關") }
                Text("${aspect.label} · 構圖參考 · ${if (rollMode) "存底片" else "單張顯影"}", color = skin.secondaryTextColor)
            }
        }
        val deck: @Composable (Modifier) -> Unit = { area ->
            Column(area.background(skin.surfaceColor)) {
                if (!readback.ready && ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED && !busy) {
                    TextButton(onClick = { cameraManager.retryPreview() }) {
                        Text(if (ui.cameraState == CameraState.ERROR) "相機失敗 · 重試" else "等待預覽 · 重新連接")
                    }
                }
                Text(when {
                    !viewModel.destinationReady -> "讀取拍攝目的地…"
                    !canExpose -> "不可曝光 · 請切單張或裝卷"
                    busy -> "正在拍攝／寫入…"
                    bound.selectionFellBack -> "切換失敗 · 已退回 ID ${bound.boundCameraId ?: "?"}"
                    raw -> "RAW · 另開會話，預覽倍率不適用"
                    else -> "$cameraLabel · ${CameraControlDisplayPolicy.zoomValueText(zoom)}"
                }, color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp))
                val controlsScroll = rememberScrollState()
                LaunchedEffect(tray) { controlsScroll.scrollTo(0) }
                Column(Modifier.weight(1f).verticalScroll(controlsScroll)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        val tabs = if (ccd) listOf("變焦", "底片", "工具", "手動") else listOf("變焦", "手動", "底片", "工具")
                        tabs.forEach { name ->
                            Stop(name, tray == name) { tray = if (tray == name) "" else name }
                        }
                    }
                    if (tray.isEmpty() || tray == "變焦") {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if (!raw) FinderPolicy.stops(zoom.minRatio, zoom.maxRatio).forEach { ratio ->
                                Stop(ratio.toString().removeSuffix(".0") + "×",
                                    kotlin.math.abs(ratio - zoom.confirmedRatio) < 0.01f) {
                                    if (!busy) cameraController.requestZoomRatio(ratio)
                                }
                            }
                            if (ui.lens.availableLenses.size > 1) ui.lens.availableLenses.forEach { stop ->
                                Stop("ID ${stop.cameraId}", stop.cameraId == bound.boundCameraId) {
                                    if (!busy) cameraManager.selectLens(stop.cameraId)
                                }
                            }
                            if (!zoom.isUsable && ui.lens.availableLenses.size <= 1) Text("未公開其他變焦選項", color = skin.onSurfaceColor)
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(enabled = !busy && !manual.applyFocus && !manual.applyExposure, onClick = {
                                cameraManager.focusAndMeter(0.5f, 0.5f, !readback.hold)
                            }) { Text(if (readback.hold) "解除定點" else "半按 · 中央測光") }
                            Text(CameraControlPolicy.focusLabel(ui.focusStatus), color = skin.onSurfaceColor)
                        }
                        if (!raw && zoom.isUsable && (tray == "變焦" || ccd)) {
                            Slider(value = CameraControlDisplayPolicy.zoomSliderValue(zoom),
                                onValueChange = cameraController::requestZoomRatio,
                                valueRange = zoom.minRatio..zoom.maxRatio,
                                modifier = Modifier.semantics { contentDescription = "連續變焦" })
                        }
                        if (!manual.applyExposure && !raw && readback.locked != true)
                            ExposureWheel(ui.exposure, cameraController::requestEvOffset)
                        else Text("AE 鎖定、手動曝光或 RAW 接管 · EV 不適用", color = skin.onSurfaceColor)
                    }
                    when (tray) {
                        "手動" -> if (!busy) {
                            Text(if (manual.applyFocus || manual.applyExposure) "手動接管 · 點測光停用" else
                            CameraControlPolicy.focusLabel(ui.focusStatus), color = skin.secondaryTextColor)
                            ManualControlPanel(
                                state = viewModel.manualState, previewPlan = viewModel.manualState.previewPlan,
                                onModeChange = cameraController::setManualMode, onIsoChange = cameraController::requestIso,
                                onExposureChange = cameraController::requestExposureTimeNs,
                                onFocusChange = cameraController::requestFocusDiopters
                            )
                        }
                        "底片" -> if (!busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(value = recipeName, onValueChange = { recipeName = it.take(48) },
                                    singleLine = true, label = { Text("個人配方") }, modifier = Modifier.weight(1f))
                                TextButton(enabled = recipeName.isNotBlank(), onClick = {
                                    viewModel.saveCurrentRecipe(recipeName); recipeName = ""
                                }) { Text("儲存") }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                viewModel.savedRecipes.forEach { saved ->
                                    Stop(saved.name, saved.id == viewModel.currentRecipe.recipeId) {
                                        viewModel.loadRecipe(saved.recipe)
                                        cameraManager.applyAspectRatio(saved.recipe.outputAspectRatio)
                                    }
                                }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                AspectRatioPolicy.Option.values().forEach { option ->
                                    Stop(option.label, aspect == option) {
                                        viewModel.setOutputAspectRatio(option.id)
                                        cameraManager.applyAspectRatio(option.id)
                                    }
                                }
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                FilmPresets.all.forEach { preset ->
                                    FilmPresetBadge(preset = preset, isSelected = preset.id == viewModel.currentPreset.id,
                                        onClick = { viewModel.selectPreset(preset) })
                                }
                            }
                        }
                        "工具" -> {
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                val lock = readback.locked
                                val sun = readback.daylight
                                TextButton(enabled = readback.lockSupported && !busy && !manual.applyExposure && !raw,
                                    onClick = { cameraManager.requestAutoOptions(lock = lock != true) }) {
                                    Text(when {
                                        !readback.lockSupported || raw || manual.applyExposure -> "AE 鎖定不可用"
                                        lock == null -> "鎖定 AE · 未讀回"
                                        lock -> "AE 已鎖 · 解除"
                                        else -> "鎖定 AE"
                                    })
                                }
                                TextButton(enabled = readback.daylightSupported && !busy && !raw,
                                    onClick = { cameraManager.requestAutoOptions(sun = sun != true) }) {
                                    Text(when {
                                        !readback.daylightSupported || raw -> "WB 不可調"
                                        sun == null -> "日光 WB · 未讀回"
                                        sun -> "日光 WB · 轉自動"
                                        else -> "改日光 WB"
                                    })
                                }
                                Text(readback.note, color = skin.onSurfaceColor)
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton(enabled = readback.flash && !manual.applyExposure && !readback.torch && !raw && !busy,
                                    onClick = { cameraManager.cycleFlashMode() }) {
                                    Text(when {
                                        !readback.flash -> "無閃燈"
                                        manual.applyExposure || raw -> "手動／RAW 停用閃燈"
                                        readback.torch -> "補光優先"
                                        else -> "閃燈 ${FlashModePolicy.label(FlashMode.from(ui.flashMode))}"
                                    })
                                }
                                TextButton(enabled = readback.flash && !raw && !busy, onClick = { cameraManager.toggleTorch() }) {
                                    Text(if (readback.torch) "補光：開" else "補光：關")
                                }
                                TextButton(enabled = !busy, onClick = { cameraManager.cycleQualityMode() }) { Text(ui.qualityDecision?.mode?.name ?: "AUTO") }
                                TextButton(enabled = !busy, onClick = onPickGallery) { Text("匯入") }
                                TextButton(enabled = !busy, onClick = onLaunchOem) { Text("系統相機") }
                                TextButton(onClick = onCycleSkin) { Text("外觀") }
                            }
                            Text("CameraX ${readback.cameraX} · 要求 ${bound.requestedCameraId ?: "自動"} → 綁定 ${bound.boundCameraId ?: "?"}\n" +
                                "Camera2 ${readback.camera2} · ${zoom.minRatio}–${zoom.maxRatio}×\n" +
                                (readback.still ?: "無成片請求讀回") + "\n實體鏡頭與成片待交叉驗證", color = skin.onSurfaceColor)
                        }
                    }
                }
                HorizontalDivider(color = skin.surfaceHighlightColor)
                ShutterBar(
                    ready = viewModel.destinationReady && canExpose && readback.ready && !busy,
                    motion = motion,
                    recentPhotoFile = if (rollMode) activePhoto?.originalAssetUri?.let { java.io.File(it) } else viewModel.recentPhotoFile,
                    captureFeedback = captureFeedback,
                    haptics = haptics,
                    galleryLabel = if (!rollMode) "查單張" else activePhoto?.let { "開啟第 ${it.frameNumber} 格" } ?: "底片卷",
                    onShutterClick = {
                        if (viewModel.captureMode == CaptureMode.FilmRoll && !viewModel.hasResumableRoll()) return@ShutterBar
                        if (sound) keyView.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                        val frozen = viewModel.beginShutterCapture(cameraManager)
                        viewModel.latestManualCapture = cameraManager.takePhoto(
                            onSuccess = { file -> viewModel.processCapturedFile(file, context, cameraManager, frozen) },
                            onError = { viewModel.errorMessage = it }
                        )
                    },
                    onPickGallery = {
                        if (busy) return@ShutterBar
                        val frame = activePhoto
                        if (frame != null && frame.rollId == loaded?.rollId) viewModel.openFrameInDarkroom(frame)
                        else if (rollMode) onOpenRollList() else singles = true
                    },
                    onSwitchCamera = { cameraManager.switchCamera(context as LifecycleOwner) }
                )
            }
        }
        if (side) {
            Row(Modifier.fillMaxSize()) {
                finder(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(deckWidth)) {
                    header()
                    deck(Modifier.weight(1f).fillMaxWidth())
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                header()
                finder(Modifier.weight(1f).fillMaxWidth())
                val height = 294.dp
                deck(Modifier.fillMaxWidth().height(minOf(height, deckLimit)))
            }
        }
    }
}

@Composable
private fun Stop(label: String, selected: Boolean, onClick: () -> Unit) {
    val skin = LocalCameraSkin.current
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(if (selected) "▴ $label" else label, color = if (selected) skin.primaryColor else skin.onSurfaceColor,
            fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun ExposureWheel(state: EvState, request: (Float) -> Unit) {
    val skin = LocalCameraSkin.current
    if (state.offsetForStop(0f) == null) {
        Text(CameraControlDisplayPolicy.evUnavailableText(), color = skin.secondaryTextColor)
        return
    }
    val index = state.requestedIndex.coerceIn(state.lowerIndex, state.upperIndex)
    fun setStop(stop: Float) { state.offsetForStop(stop)?.let(request) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { setStop(index - 1f) }, enabled = index > state.lowerIndex,
            modifier = Modifier.semantics { contentDescription = "曝光減一格" }) { Text("−") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(CameraControlDisplayPolicy.evValueText(state), color = skin.primaryColor,
                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            Canvas(Modifier.fillMaxWidth().height(9.dp).padding(horizontal = 10.dp)) {
                val span = state.upperIndex - state.lowerIndex
                val divisions = span.coerceIn(1, 48)
                for (i in 0..divisions) {
                    val x = size.width * i / divisions
                    val offset = state.lowerIndex + i.toFloat() / divisions * span
                    val major = kotlin.math.abs(offset * state.step - kotlin.math.round(offset * state.step)) < 0.01f
                    drawLine(if (major) skin.onSurfaceColor else skin.secondaryTextColor,
                        Offset(x, if (major) 0f else size.height * 0.55f), Offset(x, size.height), 1.dp.toPx())
                }
            }
            Slider(value = index.toFloat(), onValueChange = ::setStop,
                valueRange = state.lowerIndex.toFloat()..state.upperIndex.toFloat(),
                steps = state.upperIndex - state.lowerIndex - 1,
                modifier = Modifier.semantics { contentDescription = "曝光補償 EV" })
        }
        IconButton(onClick = { setStop(index + 1f) }, enabled = index < state.upperIndex,
            modifier = Modifier.semantics { contentDescription = "曝光加一格" }) { Text("+") }
    }
}
