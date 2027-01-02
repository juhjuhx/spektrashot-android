package com.spektrashoot.app.ui.filmbody

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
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
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.render.LiveFilmPreview
import com.spektrashoot.app.ui.CaptureMode
import com.spektrashoot.app.ui.CameraRouteController
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.ui.SpektraShotViewModel
import com.spektrashoot.app.camera.R5CameraCandidate
import com.spektrashoot.app.camera.R5LensRoute
import com.spektrashoot.app.camera.R5LensRoutePolicy
import com.spektrashoot.app.camera.R5LogicalZoom
import com.spektrashoot.app.camera.R5PhysicalVerdict
import com.spektrashoot.app.camera.LensSelectOutcome
import com.spektrashoot.app.camera.PendingLensZoom
import com.spektrashoot.app.camera.PendingZoomAction
import com.spektrashoot.app.camera.R5LensApplyPolicy
import com.spektrashoot.app.ui.components.CameraFirstChromeR5
import com.spektrashoot.app.ui.components.R5ChromeActions
import com.spektrashoot.app.ui.components.R5ChromeState
import com.spektrashoot.app.ui.components.R5ExposureStrip
import com.spektrashoot.app.ui.components.R5EvControl
import com.spektrashoot.app.ui.components.R5FinderStatus
import com.spektrashoot.app.ui.components.R5FlashTorchControl
import com.spektrashoot.app.ui.components.R5LensStop
import com.spektrashoot.app.ui.components.R5Mode
import com.spektrashoot.app.ui.components.R5Panel
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.render.SpectralEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.spektrashoot.app.ui.components.AspectRatioPicker
import com.spektrashoot.app.ui.components.FilmPicker
import com.spektrashoot.app.ui.components.FilmStockSheet
import com.spektrashoot.app.ui.components.LensSelector
import com.spektrashoot.app.ui.components.ManualControlPanel
import com.spektrashoot.app.ui.components.ViewfinderOverlay
import com.spektrashoot.app.ui.components.ZoomEVControl
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.ManualControlDisplay
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.finderRatio
import coil.compose.AsyncImage
import com.spektrashoot.app.ui.state.offsetForStop
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * PTC-FILM-FAMILY-02 r2｜Camera-first 一級拍攝介面（R2-A）。
 *
 * Owner 實拍拒絕 v19：取景區上下大片空白、頂/底列重複設定、畫幅/膠卷名稱截斷、
 * AE/ISO/快門數字長時間「要求/套用中」、沒有過片入口。
 *
 * r2 取代以「機身 Canvas 外形數量」為完成標準：一級頁面只保留**一個取景窗＋一個快門**，
 * 不另畫黑色相機背板；手機就是取景介面。裝片/過片僅為可選體驗，不擋住快拍。
 * 機型/膠卷獨立選擇，畫幅/焦段/曝光參數即時回讀，真實取景對應成片，
 * 直接回看成片而非匯入。
 *
 * 單一所有者不變（與 F00–F06 共用）：
 *  * 快門意圖仍走 `viewModel.beginShutterCapture` + `cameraManager.takePhoto`
 *    （凍結 Capture Context），本檔不新增第二個拍攝路徑。
 *  * 卷／格數只讀 `viewModel.rollList` / `activeRollId`；裝片儀式不提交任何
 *    持久化狀態，只有合背上鎖才 `selectRollForCapture`。
 *  * 硬體請求全部經 `cameraController` / `cameraManager`，不另開 Camera2 session。
 *  * `CaptureMode.SingleShot`：單張始終可拍（不需卷/上弦）。`CaptureMode.FilmRoll`：
 *    整卷一拍一格、原片 durable commit 才增格；手動過片為額外模式。
 *
 * 回饋分離：半按＝[Cue.HalfPress]，快門＝[Cue.Shutter]，寫入成功＝[Cue.Confirm]，
 * 失敗＝[Cue.Reject]。三者不同聲音、不同觸感、不同時機。
 */
@Composable
fun FilmBodyCameraScreen(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    cameraController: CameraRouteController,
    captureFeedback: CaptureQueuePolicy.Feedback,
    onPickGallery: () -> Unit,
    onOpenRollList: () -> Unit,
    onOpenFrame: (PhotoEntity) -> Unit,
    onLaunchOem: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var tapFocusOffset by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(tapFocusOffset) {
        if (tapFocusOffset != null) { delay(900); tapFocusOffset = null }
    }
    val skin = LocalCameraSkin.current
    val ui = viewModel.cameraUiState
    val gpuPreviewActive = viewModel.gpuPreviewStatus.isGpuActive
    val loaded = viewModel.rollList.firstOrNull { it.rollId == viewModel.activeRollId }
    val rollMode = viewModel.captureMode == CaptureMode.FilmRoll
    val busy = CaptureQueuePolicy.isBusy(captureFeedback) || viewModel.isProcessing

    // ── 機械狀態（UI 暫態，不持久化）──────────────────────────────────
    var body by rememberSaveable(stateSaver = FilmBodySaver) { mutableStateOf(FilmBodyMechanism.restore()) }
    val haptics = remember(context) { MechanicalHaptics(context) }
    val sounds = remember(context) { MechanicalSounds(context) }
    // DOTS-13：回饋偏好由 ViewModel 持有（設定面板可即時切換；不在畫面內另存一份）。
    val hapticOn = viewModel.hapticFeedbackEnabled
    val soundOn = viewModel.soundFeedbackEnabled
    val motionOn = viewModel.motionFeedbackEnabled

    // R5 C1a1：機身選擇由 ViewModel 持有（applyBodyDefaults 真的把片幅/焦距/輸出畫幅
    // 寫進 Recipe）；已裝卷時 BodyDefaultsPolicy 拒絕變更。
    val bodyVariant = viewModel.bodyVariant
    val bodyDisplayName = BodyDefaultsPolicy.defaultsFor(bodyVariant).label

    // F04: 120 中片幅裝片儀式狀態（純暫態，重啟回 Closed；不持久化裝片中狀態）。
    var mfState by remember { mutableStateOf(Mf120State()) }

    // R11 C：預覽開關由 ViewModel 單一持有；不在此存第二份本地狀態。
    val showLivePreview = viewModel.previewEnabled
    // P0 #107 lane D / R11 C：取景層 + 像素證據誠實呈現（NONE / STREAM_ONLY 不得宣稱即時底片；
    // FULL 但只有 FAST 預覽效果時以實際回報的 FAST 顯示，不假稱光譜）。
    val previewStatus = PreviewStatusPolicy.status(
        engine = viewModel.previewEffectiveEngine ?: viewModel.previewRequestedEngine,
        stageName = ui.previewStage,
        evidence = ui.previewEvidence,
        liveActive = ui.livePreviewActive && showLivePreview,
        effectApplied = (viewModel.livePreviewEffectApplied || gpuPreviewActive) && showLivePreview,
        previewEnabled = showLivePreview
    )
    val controlNoteLine = PreviewStatusPolicy.controlNoteLine(ui.controlNote)

    // 系統靜音時音效層靜默（不假裝有聲音）。
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val soundAllowed = soundOn && sounds.loaded && sounds.systemAllows(audio)

    DisposableEffect(Unit) { onDispose { sounds.release() } }

    /** 派送一次 cue：音＋觸感同時，且只在狀態邊緣呼叫。 */
    fun emit(cue: Cue?) {
        if (cue == null) return
        sounds.play(cue, soundAllowed)
        haptics.play(cue, hapticOn)
    }

    /** 套用一次轉移，並在需要時通知既有的拍攝卷所有者。 */
    fun apply(step: Pair<FilmBodyState, Cue?>, commitRoll: Boolean = false) {
        body = step.first
        emit(step.second)
        if (commitRoll && step.first.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) {
            step.first.loadedRollId?.let { viewModel.selectRollForCapture(it) }
        }
    }

    // 已提交的卷被 ViewModel 還原後，機身視為已裝卷上弦（避免要求重裝）。
    LaunchedEffect(loaded?.rollId, loaded?.status) {
        if (rollMode && loaded != null && body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed &&
            (body.loadedRollId == null || body.loadedRollId != loaded.rollId)
        ) {
            body = body.copy(loadedRollId = loaded.rollId, cocked = true)
        }
    }

    // A1: 回看直連真正同 ID 原片——整卷取該卷上一格；直出取最近未分配原片。
    // A1: key 用 resultPhoto（非黏著舊 capture-kind 旗標）：連拍第二張時 resultPhoto 換新物件，
    // produceState 必定重跑，不會沿用上一張的縮圖。
    val previous by produceState<PhotoEntity?>(
        null, rollMode, loaded?.rollId, loaded?.exposedCount, viewModel.resultPhoto
    ) {
        value = null
        if (rollMode && loaded != null) {
            try {
                value = viewModel.lastNegative(loaded.rollId)
            } catch (e: android.database.SQLException) {
                viewModel.errorMessage = "無法讀取上一格，請重新開啟底片卷"
            }
        } else if (!rollMode) {
            try {
                value = viewModel.lastSingleNegative()
            } catch (e: android.database.SQLException) {
                viewModel.errorMessage = "無法讀取上一張，請重新開啟底片卷"
            }
        }
    }

    // ── 視覺姿態（動畫只改變位移，不改命中區）──────────────────────────
    val doorTarget = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f
    val doorOpen by animateFloatAsState(
        targetValue = doorTarget,
        animationSpec = if (motionOn) tween(260) else tween(0),
        label = "door"
    )
    val cartTarget = when (body.bay) {
        com.spektrashoot.app.ui.filmbody.Bay.Seated, com.spektrashoot.app.ui.filmbody.Bay.Threaded -> 1f
        else -> 0f
    }
    val cartridgeIn by animateFloatAsState(cartTarget,
        if (motionOn) tween(180) else tween(0), label = "cartridge")
    val leaderTarget = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Threaded) 1f else 0f
    val leader by animateFloatAsState(leaderTarget,
        if (motionOn) tween(220) else tween(0), label = "leader")
    var windKick by remember { mutableStateOf(0f) }
    var shutterKick by remember { mutableStateOf(0f) }
    var printKick by remember { mutableStateOf(0f) } // F06: 即影出片滑出（存檔成功後才動）

    // 半按：使用取景器上的實際觸點，與快門釋放分離。
    fun halfPress(normX: Float, normY: Float) {
        apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.halfPress(body))
        if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed)
            cameraManager.focusAndMeter(normX, normY, !ui.finder.hold)
    }

    // 快門按到底：只發一次既有拍攝意圖；busy 時不重送。
    // SingleShot（rollId==null、bay Closed）：直接拍，不需卷/上弦（F01 P0）。
    fun pressShutter() {
        val targetRoll = loaded.takeIf { rollMode }
        if (rollMode && targetRoll == null) {
            viewModel.errorMessage = "請先選擇可拍攝的底片卷"
            emit(Cue.Reject)
            return
        }
        val step = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.pressShutter(
            body, busy, targetRoll?.remainingCount ?: 0, targetRoll?.rollId
        )
        // A1: 非快門轉移直接套用（上弦／拒絕）。
        if (step.second != Cue.Shutter) {
            apply(step)
            return
        }
        val frozen = viewModel.beginShutterCapture(cameraManager)
        // A1: 先驗 admission，再依 plan 套用機械轉移；被拒絕時 body 保持原狀（不留下 exposing）。
        val admitted = viewModel.registerPendingCapture(frozen)
        val plan = com.spektrashoot.app.ui.filmbody.ShutterAdmission.plan(body, step, admitted)
        apply(plan.body to plan.cue)
        if (!plan.proceed) return
        shutterKick = 1f
        viewModel.latestManualCapture = cameraManager.takePhoto(
            onSuccess = { file -> viewModel.processCapturedFile(file, context, cameraManager, frozen) },
            onError = {
                // A1: 早退 / 快門未就緒也必須釋放同 ID terminal。
                viewModel.finishCapture(frozen, it)
                viewModel.errorMessage = it
            }
        )
        // A1: takePhoto 早退（回 null）時 onError 已回呼；若未回呼則在此釋放。
        if (viewModel.latestManualCapture == null && viewModel.pendingCapture?.photoId == frozen.photoId) {
            viewModel.finishCapture(frozen, "CAPTURE_NOT_ADMITTED")
        }
    }

    // A1: 唯一 terminal 權威。成功才增格並進入下一格；失敗停在原格。
    LaunchedEffect(viewModel.captureTerminal) {
        val terminal = viewModel.captureTerminal ?: return@LaunchedEffect
        if (!viewModel.consumeCaptureTerminal(terminal.photoId)) return@LaunchedEffect
        if (terminal.isFilmRoll) {
            if (terminal.reason == null) {
                if (body.exposing) apply(
                    com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.committed(
                        body, bodyVariant, loaded?.exposedCount ?: 0, body.manualAdvance
                    )
                )
                // F06: 即影機身存檔成功才出片一張（動畫不增格、不重拍）
                if (bodyVariant == "instant") printKick = 1f
            } else {
                // 卷失敗：MANUAL 保持原失敗規則（cocked=false，需撥桿）；
                // AUTO 可直接 retry（重新上弦）。
                if (body.exposing) {
                    val step = if (body.manualAdvance)
                        com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.failed(
                            body, "寫入失敗：停在原格")
                    else
                        body.copy(exposing = false, cocked = true, hint = "寫入失敗：停在原格") to Cue.Reject
                    apply(step)
                }
            }
        } else {
            // 單張：成功清 exposing/hint，不改 cocked、卷 ID 或格數。
            if (terminal.reason == null) {
                if (body.exposing) apply(body.copy(exposing = false, hint = null) to Cue.Confirm)
            } else {
                if (body.exposing) apply(body.copy(exposing = false, hint = terminal.reason) to Cue.Reject)
            }
        }
    }

    // 撥桿動畫回位（視覺），不改變狀態。
    LaunchedEffect(windKick) {
        if (windKick > 0f) { delay(120); windKick = 0f }
    }
    LaunchedEffect(shutterKick) {
        if (shutterKick > 0f) { delay(90); shutterKick = 0f }
    }
    // F06: 即影出片滑出動畫。printKick 由存檔成功脈動推進，約 0.9s 後回零（不重拍、不增格）。
    val printSlide by animateFloatAsState(
        targetValue = if (printKick > 0f) 1f else 0f,
        animationSpec = if (motionOn) tween(900) else tween(0),
        label = "printSlide"
    )
    LaunchedEffect(printKick) {
        if (printKick > 0f) { delay(900); printKick = 0f }
    }

    val rotation = (context as? android.app.Activity)?.window?.decorView?.display?.rotation
    LaunchedEffect(rotation) {
        val degrees = when (rotation) {
            android.view.Surface.ROTATION_90 -> 90
            android.view.Surface.ROTATION_180 -> 180
            android.view.Surface.ROTATION_270 -> 270
            else -> 0
        }
        cameraManager.onPreviewDisplayRotationChanged(degrees)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(skin.backgroundColor).safeDrawingPadding()) {
        // 一般區域取用，避免 nested lambda 觸發 LayoutScopeMarker 限制。
        val boxW = maxWidth
        val boxH = maxHeight
        val landscape = boxW > boxH
        val portrait = when (rotation) {
            android.view.Surface.ROTATION_90, android.view.Surface.ROTATION_270 -> false
            android.view.Surface.ROTATION_0, android.view.Surface.ROTATION_180 -> true
            else -> !landscape
        }
        val aspect = AspectRatioPolicy.fromId(viewModel.currentRecipe.outputAspectRatio)
        // C1：取景窗 viewport 用共用 CropSpec 的來源尺寸（同 CameraX session 的
        // ImageAnalysis 影格）；尚未收到影格前沿用既有比例。
        val srcW = ui.cropSpec.sourceWidth
        val srcH = ui.cropSpec.sourceHeight
        // A02-R：取景框比例＝CropSpec 的 ROI 顯示比例（唯一裁切權威）。
        val cropW = ui.cropSpec.cropRect.width
        val cropH = ui.cropSpec.cropRect.height
        val geometryReady = srcW > 0 && srcH > 0 && cropW > 0 && cropH > 0
        val frameRatio = if (cropW > 0 && cropH > 0) {
            val r = cropW.toFloat() / cropH.toFloat()
            if (portrait) 1f / r else r
        } else if (srcW > 0 && srcH > 0) {
            val r = srcW.toFloat() / srcH.toFloat()
            if (portrait) 1f / r else r
        } else {
            finderRatio(AspectRatioPolicy.ratio(aspect), portrait)
        }
        // A02-R：ROI 顯示座標（Display-oriented）。GPU / 原生預覽 / CPU 影格
        // 三者共用同一份 ROI；幾何未確認時不假裝 WYSIWYG。
        val displayRoi = ui.cropSpec.displayNormalizedRect(
            cameraManager.lastPreviewImageRotation,
            ui.cropSpec.isMirrored
        )
        // CPU 即時影格 bitmap 已旋轉但未鏡像：srcRect 取未鏡像顯示座標的 ROI，
        // 前鏡再於 Canvas 水平翻轉，與 GPU 的 unmirror 取樣逐像素一致。
        val unmirroredDisplayRoi = ui.cropSpec.displayNormalizedRect(
            cameraManager.lastPreviewImageRotation,
            false
        )
        // 取景框本身就是 ROI：overlay 只畫裝飾，不再畫第二層遮罩。
        val overlayCropSpec = ui.cropSpec.copy(
            cropRect = AspectRatioPolicy.CropRect(0, 0, srcW.coerceAtLeast(1), srcH.coerceAtLeast(1)),
            normalizedCropRect = com.spektrashoot.app.finish.CropSpec.NormalizedRect(0f, 0f, 1f, 1f)
        )
        val bodyHeight = if (landscape) boxH * 0.92f else boxH * 0.52f
        val bodyWidth = if (landscape) boxW * 0.46f else boxW

        // ── 取景窗：主視覺，佔盡可用空間，中間不畸變 ──
        val finder: @Composable (Modifier) -> Unit = { area ->
            Box(area.clipToBounds(), contentAlignment = Alignment.Center) {
                if (ui.cameraState == CameraState.CAMERA_PERMISSION_REQUESTED) {
                    Button(onClick = onRequestPermission) { Text("授予相機權限") }
                } else {
                    Box(
                        Modifier.aspectRatio(frameRatio).background(Color.Black).clipToBounds()
                            .semantics { contentDescription = "取景窗" }
                            .pointerInput(cameraManager, ui.finder.hold, density) {
                                detectTapGestures(
                                    onLongPress = { p ->
                                        if (size.width > 0 && size.height > 0) {
                                            tapFocusOffset = with(density) { Offset(p.x.toDp().value, p.y.toDp().value) }
                                            cameraManager.focusAndMeter(
                                                (p.x / size.width).coerceIn(0f, 1f),
                                                (p.y / size.height).coerceIn(0f, 1f), hold = true
                                            )
                                        }
                                    }
                                ) { p ->
                                    // 取景窗點按＝半按：在該位置測光並鎖 AE，
                                    // 同時發一次輕量機械半按回饋（Cue.HalfPress）。
                                    if (size.width > 0 && size.height > 0) {
                                        tapFocusOffset = with(density) { Offset(p.x.toDp().value, p.y.toDp().value) }
                                        halfPress((p.x / size.width).coerceIn(0f, 1f),
                                            (p.y / size.height).coerceIn(0f, 1f))
                                    }
                                }
                            }
                            .pointerInput(cameraManager, ui.qualityDecision?.requiresDngPath) {
                                detectTransformGestures { _, _, scale, _ ->
                                    if (scale != 1f && ui.qualityDecision?.requiresDngPath != true)
                                        cameraManager.applyPinchZoom(scale)
                                }
                            }
                    ) {
                        AndroidView(
                            factory = { cameraManager.previewView },
                            // A02-R：GPU 生效時 PreviewView 以 FILL_CENTER 貼滿 ROI 比例框，
                            // 由 FilmPreviewEffect 的 letterbox viewport 精準裁切；
                            // 無 GPU（原生預覽）時以 layout-crop 放大子視圖再負偏移，
                            // 讓 ROI 剛好落在取景框內（不靠 ContentScale.Crop 粗裁）。
                            modifier = Modifier.fillMaxSize().then(
                                if (geometryReady && !gpuPreviewActive) {
                                    Modifier.layout { measurable, constraints ->
                                        val w = constraints.maxWidth.coerceAtLeast(1)
                                        val h = constraints.maxHeight.coerceAtLeast(1)
                                        val roi = displayRoi
                                        val cw = (w / roi.width.coerceAtLeast(0.0001f))
                                            .roundToInt().coerceAtLeast(1)
                                        val ch = (h / roi.height.coerceAtLeast(0.0001f))
                                            .roundToInt().coerceAtLeast(1)
                                        val placeable = measurable.measure(Constraints.fixed(cw, ch))
                                        layout(w, h) {
                                            placeable.place(
                                                (-roi.left * cw).roundToInt(),
                                                (-roi.top * ch).roundToInt()
                                            )
                                        }
                                    }
                                } else {
                                    Modifier
                                }
                            ),
                            update = { preview ->
                                preview.scaleType = if (gpuPreviewActive) {
                                    androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
                                } else {
                                    androidx.camera.view.PreviewView.ScaleType.FIT_CENTER
                                }
                            }
                        )
                        // C1：同一 CameraX session 的即時底片效果（矩陣預覽）。
                        // 沒收到影格時不顯示，由下方白話標籤明示原生預覽。
                        // DOTS-02：GPU PREVIEW 生效時由 CameraX 預覽 surface 直接呈現底片效果，
                        // 不再疊 CPU 影格（避免雙覆蓋層）。
                        val live = if (showLivePreview && !gpuPreviewActive) viewModel.livePreviewBitmap else null
                        if (live != null && !live.isRecycled) {
                            // A02-R：CPU 即時影格已 rotate 到顯示方向（未鏡像）；
                            // 以 CropSpec 的實際 ROI 作 srcRect 畫滿取景框，前鏡再水平翻轉。
                            if (geometryReady) {
                                val image = live.asImageBitmap()
                                val roi = unmirroredDisplayRoi
                                Canvas(Modifier.fillMaxSize()) {
                                    val sx = (roi.left * live.width).roundToInt()
                                        .coerceIn(0, (live.width - 1).coerceAtLeast(0))
                                    val sy = (roi.top * live.height).roundToInt()
                                        .coerceIn(0, (live.height - 1).coerceAtLeast(0))
                                    val sw = (roi.width * live.width).roundToInt()
                                        .coerceIn(1, live.width - sx)
                                    val sh = (roi.height * live.height).roundToInt()
                                        .coerceIn(1, live.height - sy)
                                    val dw = size.width.roundToInt().coerceAtLeast(1)
                                    val dh = size.height.roundToInt().coerceAtLeast(1)
                                    if (ui.cropSpec.isMirrored) {
                                        withTransform({
                                            scale(scaleX = -1f, scaleY = 1f, pivot = center)
                                        }) {
                                            drawImage(
                                                image = image,
                                                srcOffset = IntOffset(sx, sy),
                                                srcSize = IntSize(sw, sh),
                                                dstSize = IntSize(dw, dh)
                                            )
                                        }
                                    } else {
                                        drawImage(
                                            image = image,
                                            srcOffset = IntOffset(sx, sy),
                                            srcSize = IntSize(sw, sh),
                                            dstSize = IntSize(dw, dh)
                                        )
                                    }
                                }
                            } else {
                                Image(
                                    bitmap = live.asImageBitmap(),
                                    contentDescription = "即時底片預覽",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        // vc91：取景只留單一短狀態列（chrome 內的 finderStatus）與可展開詳情／重試；
                        // 不再在畫面上疊原生預覽／比例／降級長文／單拍模式文字。
                        ViewfinderOverlay(
                            cropSpec = overlayCropSpec,
                            aspectOption = aspect,
                            confirmedZoomRatio = ui.zoom.confirmedRatio,
                            tapFocusOffset = tapFocusOffset,
                            modifier = Modifier.fillMaxSize(),
                            portrait = portrait,
                            livePreviewLabel = previewStatus.liveLabel
                        )
                    }
                }
            }
        }

        // ── R5 CAMERA-FIRST chrome（Owner R5 契約；一級：機身／底片／直出整卷／快門／檢視）──
        var r5PanelName by rememberSaveable { mutableStateOf<String?>(null) }
        val r5Panel = r5PanelName?.let { runCatching { R5Panel.valueOf(it) }.getOrNull() }
        // G2：底片「全部」清單在 STOCK 面板內展開（單層），收起時清空搜尋字。
        var stockSheetOpen by rememberSaveable { mutableStateOf(false) }
        var stockQuery by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(r5PanelName) {
            if (r5PanelName != R5Panel.STOCK.name) {
                stockSheetOpen = false
                stockQuery = ""
            }
        }
        val me = viewModel.manualState.exposure
        val streaming = ui.cameraState == CameraState.PREVIEW_STREAMING ||
            ui.cameraState == CameraState.FRAME_RECEIVED ||
            ui.cameraState == CameraState.SESSION_CONFIGURED
        val backLenses = ui.lens.availableLenses.filter {
            it.lensFacing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
        }
        val frontLens = ui.lens.availableLenses.firstOrNull {
            it.lensFacing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT && it.bindable
        }
        val candidates = remember(ui.lens.availableLenses) {
            val logicalParents = backLenses.filter { it.isLogicalCamera }
                .associate { l -> l.cameraId to l.physicalCameraIds }
            val exposed = backLenses.map { l ->
                R5CameraCandidate(
                    id = l.cameraId,
                    parentLogicalId = logicalParents.entries
                        .firstOrNull { (_, ids) -> l.cameraId in ids }?.key,
                    backFacing = true,
                    equivalentMm = l.equivalentFocalLengthMm?.takeIf { it.isFinite() && it > 0f },
                    directlyExposed = l.bindable,
                    logical = l.isLogicalCamera
                )
            }
            // R5 C1a2：從公開 Camera2 特性讀到的 logical 實體子鏡頭（不猜 OEM 隱藏 id）。
            val exposedIds = exposed.map { it.id }.toSet()
            val hiddenChildren = backLenses.filter { it.isLogicalCamera }.flatMap { parent ->
                parent.physicalChildEquivalentMm
                    .filterKeys { it !in exposedIds }
                    .map { (childId, eq) ->
                        R5CameraCandidate(
                            id = childId,
                            parentLogicalId = parent.cameraId,
                            backFacing = true,
                            equivalentMm = eq,
                            directlyExposed = false,
                            logical = false
                        )
                    }
            }
            exposed + hiddenChildren
        }
        val baseCameraId = ui.lens.confirmedCameraId
            ?: backLenses.firstOrNull()?.cameraId ?: ""
        val actualZoom = R5LogicalZoom(
            baseCameraId = baseCameraId,
            min = ui.zoom.minRatio,
            max = ui.zoom.maxRatio,
            confirmedDefaultEquivalentMm = ui.lens.mainEquivalentMm
        )
        val lensStops = R5LensRoutePolicy.stops(candidates, actualZoom)
        val confirmedRatio = ui.zoom.confirmedRatio
        val ratioConfirmed = ui.zoom.status == ControlStatus.CONFIRMED
        val currentBindEpoch = cameraManager.bindEpoch
        val r5LensStops = run {
            val verdicts = lensStops.associate { stop ->
                stop.stableId to R5LensRoutePolicy.verdict(
                    route = stop.route,
                    streaming = streaming,
                    // R5 C1a2：epochMatches 必須是 ui 上次回讀的 epoch 與目前 bindEpoch 的
                    // 真比對（不再是 confirmedCameraId != null 的假確認）。
                    epochMatches = ui.finder.epoch == currentBindEpoch && currentBindEpoch > 0L,
                    boundLogicalOrDirect = ui.lens.confirmedCameraId,
                    confirmedRatio = if (ratioConfirmed) confirmedRatio else null,
                    // 實際服務的實體鏡頭 id（CameraManager capture result 讀回；讀不到→null，
                    // verdict 誠實回 SYSTEM_SELECTED／PENDING，不假裝 CONFIRMED_PHYSICAL）。
                    actualPhysicalId = ui.finder.physical
                )
            }
            val listed = LensEnumerationPolicy.stops(lensStops, verdicts)
            listed.map { stop ->
                val route = lensStops.firstOrNull { it.stableId == stop.id }?.route
                val isConfirmed = when (route) {
                    is R5LensRoute.DirectExposed ->
                        ui.lens.confirmedCameraId == route.id &&
                            verdicts[stop.id] != R5PhysicalVerdict.UNAVAILABLE
                    is R5LensRoute.LogicalZoom ->
                        ui.lens.confirmedCameraId == route.id && ratioConfirmed &&
                            kotlin.math.abs(confirmedRatio - route.ratio) <= 0.08f
                    is R5LensRoute.DigitalCrop ->
                        ui.lens.confirmedCameraId == route.id && ratioConfirmed &&
                            kotlin.math.abs(confirmedRatio - route.ratio) <= 0.08f
                    is R5LensRoute.Unavailable -> false
                    null -> stop.confirmed
                }
                R5LensStop(
                    id = stop.id,
                    label = stop.label,
                    description = stop.description,
                    enabled = stop.enabled,
                    confirmed = isConfirmed,
                    pending = streaming && !isConfirmed
                )
            }
        }
        var pendingLensZoom by remember { mutableStateOf<PendingLensZoom?>(null) }
        val selectLens: (String) -> Unit = { stopId ->
            val stop = lensStops.firstOrNull { it.stableId == stopId }
            when (val route = stop?.route) {
                is R5LensRoute.DirectExposed -> {
                    pendingLensZoom = null
                    cameraManager.selectLens(route.id)
                }
                is R5LensRoute.LogicalZoom, is R5LensRoute.DigitalCrop -> when (
                    val outcome = R5LensApplyPolicy.onSelect(
                        route, ui.lens.confirmedCameraId, cameraManager.bindEpoch
                    )
                ) {
                    is LensSelectOutcome.Direct -> cameraManager.selectLens(outcome.cameraId)
                    is LensSelectOutcome.ZoomOnly -> cameraController.requestZoomRatio(outcome.ratio)
                    is LensSelectOutcome.RebindThenZoom -> {
                        // 先 selectLens；等新綁定回讀（epoch 變更 + confirmed 相符）才送 zoom ratio，
                        // 不對舊綁定搶送。
                        pendingLensZoom = outcome.pending
                        cameraManager.selectLens(outcome.cameraId)
                    }
                    is LensSelectOutcome.Unavailable -> {
                        pendingLensZoom = null
                        viewModel.errorMessage = "鏡頭不可用（${outcome.reason}）"
                    }
                }
                is R5LensRoute.Unavailable -> {
                    // R5 C1b：不送 bind/zoom，只回報原因；其他可用 stop 仍在清單中可選。
                    pendingLensZoom = null
                    viewModel.errorMessage = "鏡頭不可用（${route.reason}）"
                }
                null -> Unit
            }
        }
        LaunchedEffect(ui.lens.confirmedCameraId, ui.finder.epoch) {
            when (
                val action = R5LensApplyPolicy.onBindUpdate(
                    pendingLensZoom, ui.lens.confirmedCameraId, currentBindEpoch
                )
            ) {
                is PendingZoomAction.Apply -> {
                    pendingLensZoom = null
                    cameraController.requestZoomRatio(action.ratio)
                }
                PendingZoomAction.Clear -> pendingLensZoom = null
                PendingZoomAction.Keep -> Unit
            }
        }
        val eqText = ui.lens.mainEquivalentMm?.let { "等效 ${it.toInt()}mm" } ?: "鏡頭 --mm"
        val lensStatus = when {
            ui.lens.availableLenses.isEmpty() -> "鏡頭清單未就緒"
            !ui.lens.catalogReady -> "鏡頭掃描中"
            else -> "$eqText · " + LensEnumerationPolicy.zoomStatusText(
                ui.zoom.requestedRatio, ui.zoom.confirmedRatio,
                ui.zoom.status.name, ui.zoom.minRatio, ui.zoom.maxRatio
            )
        }
        val r5State = R5ChromeState(
            bodyName = bodyDisplayName,
            filmName = ui.activePreset.name,
            mode = if (rollMode) R5Mode.ROLL else R5Mode.DIRECT,
            rollCount = loaded?.let { "${it.exposedCount}/${it.capacity}" },
            rollLabel = loaded?.rollName,
            aspectLabel = aspect.label,
            evLabel = if (ui.exposure.isUsable) CameraControlDisplayPolicy.evValueText(ui.exposure)
                else CameraControlDisplayPolicy.evUnavailableText(),
            isoLabel = ManualControlDisplay.iso(me),
            shutterLabel = ManualControlDisplay.shutter(me),
            lensStops = r5LensStops,
            lensStatus = lensStatus,
            busy = busy,
            cameraReady = ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED &&
                ui.cameraState != CameraState.ERROR &&
                ui.cameraState != CameraState.INITIALIZING,
            shootEnabled = CameraFeedbackPolicy.shootEnabled(
                ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED &&
                    ui.cameraState != CameraState.ERROR &&
                    ui.cameraState != CameraState.INITIALIZING,
                ui.finder.ready && geometryReady
            ),
            shootReason = CameraFeedbackPolicy.shootBlockReason(
                ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED &&
                    ui.cameraState != CameraState.ERROR &&
                    ui.cameraState != CameraState.INITIALIZING,
                ui.finder.ready && geometryReady
            ),
            hasPreviousPhoto = previous != null,
            canFlip = frontLens != null,
            hasFastPreview = ui.livePreviewActive && (viewModel.livePreviewEffectApplied || gpuPreviewActive),
            previewLabel = previewStatus.liveLabel,
            previewStatusLine = previewStatus.line,
            controlNote = controlNoteLine,
            panel = r5Panel,
            finderStatus = FinderControlUiPolicy.finderStatusLine(
                cameraStateName = ui.cameraState.name,
                geometryReady = geometryReady,
                degradedReason = ui.previewDegradedReason,
                bindError = ui.bindError,
                shootBlockReason = CameraFeedbackPolicy.shootBlockReason(
                    ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED &&
                        ui.cameraState != CameraState.ERROR &&
                        ui.cameraState != CameraState.INITIALIZING,
                    ui.finder.ready && geometryReady
                ),
                busy = busy
            )?.let { line ->
                R5FinderStatus(
                    line = line,
                    detail = FinderControlUiPolicy.degradationDetail(ui.previewDegradedReason, ui.bindError),
                    retryEnabled = CameraFeedbackPolicy.retryEnabled(ui.previewDegradedReason, ui.bindError)
                )
            } ?: if (!geometryReady && ui.cameraState != CameraState.CAMERA_PERMISSION_REQUESTED) {
                // 幾何未確認但策略回傳 null 時的退路（不遮畫面，只給短狀態）。
                R5FinderStatus(line = "取景幾何確認中…")
            } else null,
            previewToggleEnabled = FinderControlUiPolicy.previewToggleEnabled(busy),
            filmStateLabel = FinderControlUiPolicy.filmSelectionState(
                selectedName = ui.activePreset.name,
                previewEnabled = showLivePreview,
                effectApplied = viewModel.livePreviewEffectApplied || gpuPreviewActive,
                applying = busy,
                degradedReason = ui.previewDegradedReason
            ),
            evControl = if (ui.exposure.isUsable) R5EvControl(
                label = FinderControlUiPolicy.evReadbackLine(ui.exposure),
                sliderValue = ui.exposure.requestedEvOffset,
                min = ui.exposure.lowerIndex * ui.exposure.step,
                max = ui.exposure.upperIndex * ui.exposure.step,
                step = ui.exposure.step,
                enabled = !busy,
                resetEnabled = FinderControlUiPolicy.evResetEnabled(busy, ui.exposure),
                failed = FinderControlUiPolicy.evFailed(ui.exposure),
                meteringLabel = FinderControlUiPolicy.meteringLine(
                    ui.finder.lockSupported, ui.finder.locked, ui.qualityDecision?.requiresDngPath == true
                ),
                meteringEnabled = FinderControlUiPolicy.meteringEnabled(
                    busy, ui.finder.lockSupported, ui.qualityDecision?.requiresDngPath == true
                ),
                meteringLocked = ui.finder.locked == true,
                blockedReason = FinderControlUiPolicy.manualAeBlockReason(
                    ui.manualExposureActive,
                    ExposureControlPolicy.manualOverrideNote(viewModel.manualState.previewPlan.applyExposure)
                )
            ) else null,
            flashTorch = R5FlashTorchControl(
                flashLabel = FinderControlUiPolicy.flashLine(
                    hasFlash = ui.finder.flash,
                    flashRequestedMode = ui.finder.flashRequestedMode,
                    flashConfirmedMode = ui.finder.flashConfirmedMode,
                    flashStatus = ui.finder.flashStatus,
                    flashReason = ui.finder.flashReason,
                    manualExposureActive = ui.manualExposureActive,
                    torchOn = ui.finder.torch
                ),
                flashEnabled = FinderControlUiPolicy.flashControlEnabled(
                    busy, ui.finder.flash, ui.manualExposureActive, ui.finder.torch
                ),
                flashModeLabel = FlashModePolicy.label(
                    FinderControlUiPolicy.flashEffectiveMode(
                        ui.finder.flashConfirmedMode, ui.finder.flashRequestedMode
                    )
                ),
                flashConfirmed = FinderControlUiPolicy.flashConfirmed(ui.finder.flashConfirmedMode),
                torchLabel = ExposureControlPolicy.torchLine(
                    hasFlash = ui.finder.flash,
                    torchOn = ui.finder.torch,
                    requestedOn = ui.finder.torchRequested,
                    status = ui.finder.torchStatus,
                    reason = ui.finder.torchReason
                ),
                torchEnabled = PreviewStatusPolicy.torchEnabled(busy, ui.finder.flash, ui.finder.torch),
                torchOn = ui.finder.torch,
                flashRequestedMode = ui.finder.flashRequestedMode,
                flashConfirmedMode = ui.finder.flashConfirmedMode
            ),
            // G2：引擎 requested/actual/fallback 與渲染狀態（載入/FAILED/逾時/未套用）。
            engineStatus = ChromeStatusPolicy.engineLine(
                requestedEngine = viewModel.lastRenderRequestedEngine,
                actualEngine = viewModel.lastRenderEngine,
                fallbackReason = viewModel.lastRenderFallbackReason,
                applyStatus = viewModel.lastRenderApplyStatus,
                applyReason = viewModel.lastRenderApplyReason,
                tier = viewModel.lastRenderTier.name
            ),
            renderState = ChromeStatusPolicy.renderStateLine(
                busy = busy,
                errorMessage = viewModel.errorMessage,
                applyStatus = viewModel.lastRenderApplyStatus,
                applyReason = viewModel.lastRenderApplyReason,
                degradedReason = ui.previewDegradedReason
            )
        )
        var lastBackCameraId by rememberSaveable { mutableStateOf<String?>(null) }
        val flipLens: () -> Unit = {
            if (ui.lens.isBackFacing) {
                lastBackCameraId = ui.lens.confirmedCameraId ?: backLenses.firstOrNull()?.cameraId
                frontLens?.let { cameraManager.selectLens(it.cameraId) }
            } else {
                // 真正前後切換：回上一個後鏡（若已不在目錄才退回第一個後鏡）。
                val back = lastBackCameraId?.takeIf { id -> backLenses.any { it.cameraId == id } }
                    ?: backLenses.firstOrNull()?.cameraId
                if (back != null) cameraManager.selectLens(back)
            }
        }
        val r5Actions = R5ChromeActions(
            openPanel = { p -> r5PanelName = p.name },
            dismissPanel = { r5PanelName = null },
            selectMode = { m ->
                val target = if (m == R5Mode.ROLL) CaptureMode.FilmRoll else CaptureMode.SingleShot
                if (viewModel.captureMode != target) viewModel.switchCaptureMode(target)
            },
            selectLens = selectLens,
            togglePreview = {
                // R11 C：切換走 VM 單一狀態；VM 會依 previewEnabled 送 preset 或 identity，
                // 並在之後的 refresh／rebind／切鏡／換卷維持同一狀態。
                viewModel.setPreviewEnabled(!viewModel.previewEnabled, cameraManager)
            },
            shoot = { pressShutter() },
            review = {
                val p = previous
                if (p != null) onOpenFrame(p) else onOpenRollList()
            },
            flip = flipLens,
            requestEv = { ev -> cameraController.requestEvOffset(ev) },
            resetEv = { cameraController.requestEvOffset(0f) },
            toggleAeLock = { cameraManager.requestAutoOptions(lock = ui.finder.locked != true) },
            toggleFlash = {
                // 兼容入口：仍由 CameraManager 單一權威循環；
                // 不在 UI 另存平行狀態，確認值只讀 ui.finder.flashConfirmedMode。
                if (FinderControlUiPolicy.flashControlEnabled(
                        busy, ui.finder.flash, ui.manualExposureActive, ui.finder.torch
                    )
                ) cameraManager.cycleFlashMode()
            },
            setFlashMode = { target ->
                if (FinderControlUiPolicy.flashControlEnabled(
                        busy, ui.finder.flash, ui.manualExposureActive, ui.finder.torch
                    )
                ) cameraManager.setFlashMode(target)
            },
            toggleTorch = { cameraManager.toggleTorch() },
            retryPreview = { cameraManager.retryPreview() }
        )
        // R5 C1a1/C1a2：上一張縮圖改由 Coil 取樣解碼到 54dp，絕不整張 decodeFile（50MP 原片會 OOM）。

        CameraFirstChromeR5(
            state = r5State,
            actions = r5Actions,
            finder = { mod -> finder(mod) },
            panel = { p ->
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    when (p) {
                        R5Panel.BODY -> {
                            BodyDefaultsPolicy.labels().forEach { (id, label) ->
                                R5RowOption(label, selected = bodyVariant == id, enabled = !busy) {
                                    if (viewModel.applyBodyDefaults(id)) {
                                        r5PanelName = null
                                    } else {
                                        viewModel.errorMessage = BodyDefaultsPolicy.ROLL_LOCKED_MESSAGE
                                    }
                                }
                            }
                        }
                        R5Panel.STOCK -> Column {
                            r5State.filmStateLabel?.let { label ->
                                Text(
                                    label,
                                    color = skin.primaryColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.semantics { contentDescription = label }
                                )
                            }
                            val rollLoaded = rollMode && loaded != null
                            // G2：已裝卷時整列停用並顯示鎖定原因，避免靜默換卷。
                            if (rollLoaded) {
                                Text(
                                    R5StockGuardPolicy.ROLL_LOCKED_MESSAGE,
                                    color = skin.errorColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            // G1 canonical：清單來源是 FilmStockCatalogue.verifiedStocks，
                            // 與 FilmPresets.all 同一份來源；可用性／原因用 planStockSelection 真實結果。
                            val verifiedStocks = FilmStockCatalogue.verifiedStocks
                            val pickStock: (FilmStock) -> Unit = { stock ->
                                val plan = FilmPresetResolver.planStockSelection(
                                    requestedId = stock.id,
                                    currentRecipe = viewModel.currentRecipe,
                                    activeEngine = viewModel.activeEngine,
                                    currentStock = viewModel.currentStock
                                )
                                when {
                                    !plan.accepted || plan.stock == null -> viewModel.errorMessage =
                                        plan.reason ?: FilmStockGuardPolicy.STOCK_LOCKED_MESSAGE
                                    FilmStockGuardPolicy.stockChangeDecision(
                                        rollLoaded = rollLoaded,
                                        loadedFilmStock = loaded?.filmStock,
                                        requestedPresetId = stock.id
                                    ) == FilmStockGuardPolicy.GuardDecision.BLOCK ->
                                        viewModel.errorMessage = R5StockGuardPolicy.ROLL_LOCKED_MESSAGE
                                    else -> {
                                        viewModel.selectFilmStock(plan.stock)
                                        stockSheetOpen = false
                                        stockQuery = ""
                                        r5PanelName = null
                                    }
                                }
                            }
                            if (stockSheetOpen) {
                                FilmStockSheet(
                                    stocks = verifiedStocks,
                                    selectedId = ui.activePreset.id,
                                    query = stockQuery,
                                    onQueryChange = { stockQuery = it },
                                    onSelect = pickStock,
                                    onDismiss = { stockSheetOpen = false; stockQuery = "" },
                                    activeEngine = viewModel.activeEngine
                                )
                            } else {
                                FilmPicker(
                                    // G1 canonical：FilmPresets.all 已由 verifiedStocks 推導，與上表同源。
                                    presets = FilmPresets.all,
                                    selectedId = ui.activePreset.id,
                                    onSelect = { preset ->
                                        when (R5StockGuardPolicy.decide(rollLoaded, loaded?.filmStock, preset.id)) {
                                            StockChangeDecision.ALLOW -> viewModel.selectPreset(preset)
                                            StockChangeDecision.BLOCK_ROLL_LOCKED ->
                                                viewModel.errorMessage = R5StockGuardPolicy.ROLL_LOCKED_MESSAGE
                                        }
                                    },
                                    // G2：全部 → 在面板內展開全列表（單層，不開第二層）。
                                    onOpenAll = { stockSheetOpen = true; stockQuery = "" }
                                )
                            }
                        }
                        R5Panel.ROLL -> {
                            if (viewModel.rollList.isEmpty()) {
                                Text("尚未建立底片卷", color = skin.primaryColor)
                            }
                            viewModel.rollList.forEach { roll ->
                                R5RowOption(
                                    "${roll.rollName} · ${roll.filmStock} · ${roll.exposedCount}/${roll.capacity}",
                                    selected = roll.rollId == viewModel.activeRollId,
                                    enabled = !busy && roll.rollId != viewModel.activeRollId
                                ) {
                                    viewModel.selectRollForCapture(roll.rollId) { ok -> if (ok) r5PanelName = null }
                                }
                            }
                            TextButton(
                                onClick = { r5PanelName = null; onOpenRollList() },
                                enabled = !busy,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("建立／管理底片卷") }
                        }
                        R5Panel.ASPECT -> Column {
                            // G2：畫幅與機身同屬「已裝卷凍結」，不再靜默改寫。
                            val aspectRollLoaded = rollMode && loaded != null
                            if (aspectRollLoaded) {
                                Text(
                                    FilmStockGuardPolicy.ASPECT_LOCKED_MESSAGE,
                                    color = skin.errorColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            AspectRatioPicker(
                                selectedOption = ui.selectedAspectRatio,
                                onSelect = { option ->
                                    if (FilmStockGuardPolicy.aspectChangeDecision(aspectRollLoaded) ==
                                        FilmStockGuardPolicy.GuardDecision.ALLOW
                                    ) {
                                        viewModel.setOutputAspectRatio(option.id)
                                        cameraManager.applyAspectRatio(option.id)
                                        r5PanelName = null
                                    }
                                },
                                enabled = !aspectRollLoaded
                            )
                        }
                        R5Panel.EXPOSURE -> Column {
                            val ev = ui.exposure
                            // G2：EV 滑桿／歸零／點測光 與 閃燈 OFF/AUTO/ON／常亮 已由
                            // R5ExposureStrip 統一提供（取景器不再放這些列）。
                            if (!ev.isUsable) {
                                Text(CameraControlDisplayPolicy.evUnavailableText(), color = skin.primaryColor)
                            }
                            R5ExposureStrip(state = r5State, actions = r5Actions)
                            Text(
                                ExposureControlPolicy.evCapability(ev),
                                color = skin.primaryColor,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                ExposureControlPolicy.faceShutterLine(supported = false),
                                color = skin.primaryColor,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        R5Panel.ISO, R5Panel.SHUTTER -> {
                            ExposureControlPolicy.exposureLines(viewModel.manualState).forEach { line ->
                                Text(
                                    line,
                                    color = skin.primaryColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            ManualControlPanel(
                                state = viewModel.manualState,
                                previewPlan = viewModel.manualState.previewPlan,
                                onModeChange = cameraController::setManualMode,
                                onIsoChange = cameraController::requestIso,
                                onExposureChange = cameraController::requestExposureTimeNs,
                                onFocusChange = cameraController::requestFocusDiopters,
                            )
                        }
                        R5Panel.SETTINGS -> {
                            // G2：引擎 requested/actual/fallback 與不支援原因（可讀、不吞錯）。
                            r5State.engineStatus?.let { line ->
                                Text(
                                    line,
                                    color = skin.primaryColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.semantics { contentDescription = line }
                                )
                            }
                            ChromeStatusPolicy.unsupportedLine(
                                ChromeStatusPolicy.unsupportedReasons(
                                    controlNote = ui.controlNote,
                                    evReason = ui.exposure.reason,
                                    flashReason = ui.finder.flashReason,
                                    torchReason = ui.finder.torchReason,
                                    lensReason = r5State.lensStatus,
                                    engineReason = EngineChoicePolicy.choices(
                                        viewModel.activeEngine,
                                        SpectralEngine.isVulkanAvailable,
                                        SpectralEngine.initError
                                    ).firstOrNull { it.reason != null }?.reason
                                )
                            )?.let { line ->
                                Text(
                                    line,
                                    color = skin.errorColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            // 引擎切換必須先出現（面板高度上限 40%，不能被 manual 面板推出去）。
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                EngineChoicePolicy.choices(
                                    viewModel.activeEngine,
                                    SpectralEngine.isVulkanAvailable,
                                    SpectralEngine.initError
                                ).forEach { choice ->
                                    FilterChip(
                                        selected = choice.selected,
                                        // 明確選取：已選中早退（點已選的 FAST 不再反轉成 FULL），
                                        // 停用項（FULL 無 Vulkan）不可觸發；必要時才 toggle（不改 ViewModel）。
                                        onClick = {
                                            if (EngineChoicePolicy.shouldToggle(viewModel.activeEngine, choice)) {
                                                viewModel.toggleEngineType()
                                            }
                                        },
                                        enabled = choice.enabled,
                                        label = { Text(choice.label) }
                                    )
                                }
                                FilterChip(
                                    selected = body.manualAdvance,
                                    onClick = { body = body.copy(manualAdvance = !body.manualAdvance) },
                                    label = { Text(if (body.manualAdvance) "MANUAL" else "SAFE AUTO") }
                                )
                            }
                            EngineChoicePolicy.choices(
                                viewModel.activeEngine,
                                SpectralEngine.isVulkanAvailable,
                                SpectralEngine.initError
                            ).firstOrNull { it.reason != null }?.let { blocked ->
                                Text(
                                    blocked.reason!!,
                                    color = skin.primaryColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            ManualControlPanel(
                                state = viewModel.manualState,
                                previewPlan = viewModel.manualState.previewPlan,
                                onModeChange = cameraController::setManualMode,
                                onIsoChange = cameraController::requestIso,
                                onExposureChange = cameraController::requestExposureTimeNs,
                                onFocusChange = cameraController::requestFocusDiopters,
                            )
                            run {
                                TextButton(
                                    onClick = { r5PanelName = null; onOpenSettings() },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("進階設定與診斷") }
                                TextButton(
                                    onClick = { r5PanelName = null; onOpenRollList() },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("底片卷列表") }
                                TextButton(
                                    onClick = { r5PanelName = null; onPickGallery() },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("從相簿匯入") }
                            }
                        }
                        R5Panel.LENS -> {
                            Text(
                                previewStatus.line,
                                color = skin.primaryColor,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                "連續倍率：" + LensEnumerationPolicy.zoomRangeText(
                                    ui.zoom.minRatio, ui.zoom.maxRatio
                                ) + " · " + LensEnumerationPolicy.zoomStatusText(
                                    ui.zoom.requestedRatio, ui.zoom.confirmedRatio,
                                    ui.zoom.status.name, ui.zoom.minRatio, ui.zoom.maxRatio
                                ),
                                color = skin.primaryColor,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            r5LensStops.forEach { stop ->
                                R5RowOption(
                                    label = stop.description,
                                    selected = stop.confirmed,
                                    enabled = stop.enabled && !busy
                                ) { selectLens(stop.id) }
                            }
                            // 連續倍率：只在本鏡頭真實 min–max 範圍內可拉，3.7× 僅硬體支援時才落在範圍內。
                            if (ui.zoom.isUsable && ui.zoom.maxRatio > ui.zoom.minRatio) {
                                Text(
                                    "連續變焦 ${String.format(Locale.US, "%.1f", ui.zoom.minRatio)}×–" +
                                        String.format(Locale.US, "%.1f", ui.zoom.maxRatio) +
                                        " · 目前要求 " + String.format(Locale.US, "%.1f", ui.zoom.requestedRatio) + "×",
                                    color = skin.primaryColor,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            val next = (ui.zoom.requestedRatio - 0.5f)
                                                .coerceAtLeast(ui.zoom.minRatio)
                                            cameraController.requestZoomRatio(next)
                                        },
                                        enabled = !busy && ui.zoom.requestedRatio > ui.zoom.minRatio,
                                        modifier = Modifier.size(48.dp)
                                    ) { Text("−") }
                                    IconButton(
                                        onClick = {
                                            val next = (ui.zoom.requestedRatio + 0.5f)
                                                .coerceAtMost(ui.zoom.maxRatio)
                                            cameraController.requestZoomRatio(next)
                                        },
                                        enabled = !busy && ui.zoom.requestedRatio < ui.zoom.maxRatio,
                                        modifier = Modifier.size(48.dp)
                                    ) { Text("+") }
                                }
                            }
                        }
                    }
                }
            },
            previousThumbnail = {
                val target = previous
                val path = target?.let { it.processedAssetUri ?: it.originalAssetUri }
                if (path != null) {
                    AsyncImage(
                        model = java.io.File(path),
                        contentDescription = "上一張",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text("檢視", color = Color(0xFFB5C0BF), fontSize = 10.sp)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

    }
}

/** 取景框四角標記（原創，對應實拍裁切比例）。 */
@Composable
private fun FinderMarks(color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val arm = minOf(size.width, size.height) * 0.06f
        val inset = 10.dp.toPx()
        val l = inset; val t = inset; val r = size.width - inset; val b = size.height - inset
        val w = 1.4.dp.toPx()
        val corners = listOf(
            Offset(l, t + arm), Offset(l, t), Offset(l + arm, t),
            Offset(r - arm, t), Offset(r, t), Offset(r, t + arm),
            Offset(r, b - arm), Offset(r, b), Offset(r - arm, b),
            Offset(l + arm, b), Offset(l, b), Offset(l, b - arm),
        )
        corners.chunked(3).forEach { (a, b2, c) -> drawLine(color, a, b2, w); drawLine(color, b2, c, w) }
    }
}

/** 機械狀態的 saveable 包裝：程序重啟回到合蓋空機，不偽造已裝卷。 */
private val FilmBodySaver = androidx.compose.runtime.saveable.Saver<FilmBodyState, List<Any>>(
    save = { listOf(it.manualAdvance) },
    restore = { FilmBodyState(manualAdvance = it.firstOrNull() as? Boolean ?: false) }
)

/** R5 panel option row: 48dp hit target, non-color selection marker (●/○). */
@Composable
private fun R5RowOption(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics {
                this.selected = selected
                stateDescription = if (selected) "已選" else "未選"
            }
    ) {
        Text(
            (if (selected) "● " else "○ ") + label,
            color = LocalCameraSkin.current.primaryColor,
            fontFamily = FontFamily.Monospace
        )
    }
}
