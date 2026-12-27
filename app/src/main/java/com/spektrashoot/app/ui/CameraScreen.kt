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
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.ui.components.ManualControlPanel
import com.spektrashoot.app.ui.components.ShutterBar
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.EvState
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
    var modular by rememberSaveable { mutableStateOf(false) }
    var focus by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(focus) { delay(1500); focus = null }
    androidx.activity.compose.BackHandler(tray.isNotEmpty()) { tray = "" }

    BoxWithConstraints(Modifier.fillMaxSize().background(skin.backgroundColor).safeDrawingPadding()) {
        val side = maxWidth > maxHeight && maxWidth >= 480.dp
        val ratio = AspectRatioPolicy.ratio(aspect) ?: (4f / 3f)
        val frameRatio = if (side) ratio else 1f / ratio
        val finder: @Composable (Modifier) -> Unit = { area ->
            Box(area.padding(5.dp).clipToBounds(), contentAlignment = Alignment.Center) {
                if (ui.cameraState == CameraState.CAMERA_PERMISSION_REQUESTED) {
                    Button(onClick = onRequestPermission) { Text("授予相機權限") }
                } else {
                    // No fillMaxWidth: aspectRatio may fit to either bound. Never round off corners.
                    Box(Modifier.aspectRatio(frameRatio).background(Color.Black).clipToBounds()
                        .pointerInput(cameraManager) {
                            detectTapGestures { p ->
                                focus = p
                                cameraManager.focusAndMeter(p.x / size.width, p.y / size.height)
                            }
                        }.pointerInput(cameraManager) {
                            detectTransformGestures { _, _, zoom, _ -> cameraManager.applyPinchZoom(zoom) }
                        }) {
                        AndroidView(factory = { cameraManager.previewView }, modifier = Modifier.fillMaxSize())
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
                TextButton(onClick = onOpenRollList) {
                    Text(if (!rollMode) "裝卷" else loaded?.let { "${it.rollName}  ${it.exposedCount}/${it.capacity} · ${it.status}" } ?: "選卷")
                }
                TextButton(onClick = {
                    if (rollMode) viewModel.switchCaptureMode(CaptureMode.SingleShot)
                    else if (loaded != null && viewModel.hasResumableRoll()) viewModel.enterFilmRollMode(loaded.rollId)
                    else onOpenRollList()
                }) { Text(if (rollMode) "切單拍" else "單拍 · 換卷") }
                TextButton(onClick = { viewModel.showSettingsDialog = true }) { Text("設定") }
                TextButton(onClick = { modular = !modular }) { Text(if (modular) "機背" else "旁軸") }
                Text("${aspect.label} · 拍後顯影", color = skin.secondaryTextColor)
            }
        }
        val deck: @Composable (Modifier) -> Unit = { area ->
            Column(area.background(skin.surfaceColor)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        val lens = ui.lens
                        lens.availableLenses.forEach { stop ->
                            val main = lens.mainEquivalentMm
                            val mm = stop.equivalentFocalLengthMm
                            val label = if (main != null && main > 0f && mm != null)
                                String.format(Locale.US, "%.1f×", mm / main) else stop.shortLabel()
                            Stop(label, stop.cameraId == lens.confirmedCameraId) { cameraManager.selectLens(stop.cameraId) }
                        }
                        listOf("手動", "底片", "工具").forEach { name ->
                            Stop(name, tray == name) { tray = if (tray == name) "" else name }
                        }
                    }
                    if (!modular || tray == "手動") ExposureWheel(ui.exposure, cameraController::requestEvOffset)
                    when (tray) {
                        "手動" -> {
                            Text(CameraControlPolicy.focusLabel(ui.focusStatus), color = skin.secondaryTextColor)
                            ManualControlPanel(
                                state = viewModel.manualState, previewPlan = viewModel.manualState.previewPlan,
                                onModeChange = cameraController::setManualMode, onIsoChange = cameraController::requestIso,
                                onExposureChange = cameraController::requestExposureTimeNs,
                                onFocusChange = cameraController::requestFocusDiopters
                            )
                        }
                        "底片" -> {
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
                                TextButton(onClick = { cameraManager.cycleFlashMode() }) {
                                    Text("閃燈 ${FlashModePolicy.label(FlashMode.from(ui.flashMode))}")
                                }
                                TextButton(onClick = { cameraManager.cycleQualityMode() }) { Text(ui.qualityDecision?.mode?.name ?: "AUTO") }
                                TextButton(onClick = onPickGallery) { Text("匯入") }
                                TextButton(onClick = onLaunchOem) { Text("系統相機") }
                                TextButton(onClick = onCycleSkin) { Text("外觀") }
                            }
                            if (CameraControlDisplayPolicy.zoomUsable(ui.zoom)) {
                                Text(CameraControlDisplayPolicy.zoomValueText(ui.zoom), color = skin.onSurfaceColor)
                                Slider(value = CameraControlDisplayPolicy.zoomSliderValue(ui.zoom),
                                    onValueChange = { cameraController.requestZoomRatio(it) },
                                    valueRange = ui.zoom.minRatio..ui.zoom.maxRatio,
                                    modifier = Modifier.semantics { contentDescription = "連續變焦" })
                            }
                        }
                    }
                }
                HorizontalDivider(color = skin.surfaceHighlightColor)
                ShutterBar(
                    recentPhotoFile = if (rollMode) previous?.originalAssetUri?.let { java.io.File(it) } else viewModel.recentPhotoFile,
                    captureFeedback = captureFeedback,
                    onShutterClick = {
                        val frozen = viewModel.beginShutterCapture(cameraManager)
                        viewModel.latestManualCapture = cameraManager.takePhoto(
                            onSuccess = { file -> viewModel.processCapturedFile(file, context, cameraManager, frozen) },
                            onError = { viewModel.errorMessage = it }
                        )
                    },
                    onPickGallery = {
                        val frame = previous
                        if (frame != null && frame.rollId == loaded?.rollId) viewModel.openFrameInDarkroom(frame)
                        else if (rollMode) onOpenRollList() else onPickGallery()
                    },
                    onSwitchCamera = { cameraManager.switchCamera(context as LifecycleOwner) }
                )
            }
        }
        if (side) {
            Row(Modifier.fillMaxSize()) {
                finder(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width((maxWidth * 0.43f).coerceIn(244.dp, 376.dp))) {
                    header()
                    deck(Modifier.weight(1f).fillMaxWidth())
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                header()
                finder(Modifier.weight(1f).fillMaxWidth())
                val height = if (tray.isEmpty()) 206.dp else 356.dp
                deck(Modifier.fillMaxWidth().height(minOf(height, maxHeight * 0.55f)))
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
    if (!state.isUsable || state.step <= 0f) {
        Text(CameraControlDisplayPolicy.evUnavailableText(), color = skin.secondaryTextColor)
        return
    }
    val index = state.requestedIndex.coerceIn(state.lowerIndex, state.upperIndex)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { request((index - 1) * state.step) }, enabled = index > state.lowerIndex,
            modifier = Modifier.semantics { contentDescription = "曝光減一格" }) { Text("−") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(CameraControlDisplayPolicy.evValueText(state), color = skin.primaryColor,
                style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            Slider(value = index.toFloat(), onValueChange = { request(kotlin.math.round(it) * state.step) },
                valueRange = state.lowerIndex.toFloat()..state.upperIndex.toFloat(),
                steps = state.upperIndex - state.lowerIndex - 1,
                modifier = Modifier.semantics { contentDescription = "曝光補償 EV" })
        }
        IconButton(onClick = { request((index + 1) * state.step) }, enabled = index < state.upperIndex,
            modifier = Modifier.semantics { contentDescription = "曝光加一格" }) { Text("+") }
    }
}
