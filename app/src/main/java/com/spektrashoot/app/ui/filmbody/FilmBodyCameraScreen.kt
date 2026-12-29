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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.render.LiveFilmPreview
import com.spektrashoot.app.ui.CaptureMode
import com.spektrashoot.app.ui.CameraRouteController
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.ui.SpektraShotViewModel
import com.spektrashoot.app.ui.components.AspectRatioPicker
import com.spektrashoot.app.ui.components.FilmPicker
import com.spektrashoot.app.ui.components.LensSelector
import com.spektrashoot.app.ui.components.ManualControlPanel
import com.spektrashoot.app.ui.components.ViewfinderOverlay
import com.spektrashoot.app.ui.components.ZoomEVControl
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.ManualControlDisplay
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.finderRatio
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
    val loaded = viewModel.rollList.firstOrNull { it.rollId == viewModel.activeRollId }
    val rollMode = viewModel.captureMode == CaptureMode.FilmRoll
    val busy = CaptureQueuePolicy.isBusy(captureFeedback) || viewModel.isProcessing

    // ── 機械狀態（UI 暫態，不持久化）──────────────────────────────────
    var body by rememberSaveable(stateSaver = FilmBodySaver) { mutableStateOf(FilmBodyMechanism.restore()) }
    val haptics = remember(context) { MechanicalHaptics(context) }
    val sounds = remember(context) { MechanicalSounds(context) }
    val prefs = remember(context) { context.getSharedPreferences("camera_feedback", 0) }
    var hapticOn by remember { mutableStateOf(prefs.getBoolean("haptic", true)) }
    var soundOn by remember { mutableStateOf(prefs.getBoolean("sound", true)) }
    var motionOn by remember { mutableStateOf(prefs.getBoolean("motion", true)) }

    // F02–F06：機身型號切換（rf=旁軸 / hf=半格 / slr=單反 / mf=中片幅 / ccd=數位 / instant=即影）。
    // 開背空機時可切換；裝卷後由 loaded 卷決定。單張直出不依賴機身。
    var bodyVariant by rememberSaveable { mutableStateOf("rf") }

    // F04: 120 中片幅裝片儀式狀態（純暫態，重啟回 Closed；不持久化裝片中狀態）。
    var mfState by remember { mutableStateOf(Mf120State()) }

    var showConfig by rememberSaveable { mutableStateOf(false) }
    var showQuickPicker by rememberSaveable { mutableStateOf(false) } // 直出：膠卷/畫幅/鏡頭快捷小型選擇帶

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
        val frameRatio = if (srcW > 0 && srcH > 0) {
            val r = srcW.toFloat() / srcH.toFloat()
            if (portrait) 1f / r else r
        } else {
            finderRatio(AspectRatioPolicy.ratio(aspect), portrait)
        }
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
                            modifier = Modifier.fillMaxSize(),
                            update = { preview ->
                                // C1：viewport 比例 = 來源影格比例（共用 CropSpec 的
                                // sourceWidth/Height），所以永遠 FIT_CENTER（不畸變、
                                // 不再用 FILL_CENTER 偷偷裁第二刀）；裁切由 overlay 遮罩
                                // 與輸出端同一份 CropSpec 負責。
                                preview.scaleType = androidx.camera.view.PreviewView.ScaleType.FIT_CENTER
                            }
                        )
                        // C1：同一 CameraX session 的即時底片效果（矩陣預覽）。
                        // 沒收到影格時不顯示，由下方白話標籤明示原生預覽。
                        val live = viewModel.livePreviewBitmap
                        if (live != null && !live.isRecycled) {
                            Image(
                                bitmap = live.asImageBitmap(),
                                contentDescription = "即時底片預覽",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        ViewfinderOverlay(
                            cropSpec = ui.cropSpec,
                            aspectOption = aspect,
                            confirmedZoomRatio = ui.zoom.confirmedRatio,
                            tapFocusOffset = tapFocusOffset,
                            modifier = Modifier.fillMaxSize(),
                            portrait = portrait,
                            livePreviewLabel = LiveFilmPreview
                                .plan(viewModel.activeEngine, ui.livePreviewActive)
                                .previewLabel
                        )
                        // 不可用狀態明確寫在取景窗上，不假裝可以拍。
                        val why = when {
                            !viewModel.destinationReady -> "讀取拍攝目的地…"
                            !rollMode -> "單拍模式 · 開背裝卷可拍整卷"
                            body.bay != com.spektrashoot.app.ui.filmbody.Bay.Closed -> "機身未合蓋"
                            !body.cocked -> "未上弦 · 撥桿過片"
                            busy -> "寫入中…"
                            else -> null
                        }
                        if (why != null) {
                            Text(
                                why,
                                color = skin.primaryColor,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }

        // ── 底部控制帶（只留直出／整卷切換、快門、設定、檢視） ──
        val controlBar: @Composable () -> Unit = {
            Row(
                Modifier.fillMaxWidth().height(64.dp)
                    .background(skin.surfaceColor)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                // 直出・整卷切換（按 Owner：快拍預設 AUTO，整卷可一拍一格）
                TextButton(
                    enabled = !busy,
                    onClick = { viewModel.switchCaptureMode(if (rollMode) CaptureMode.SingleShot else CaptureMode.FilmRoll) }
                ) { Text(if (rollMode) "直出" else "整卷", fontFamily = FontFamily.Monospace) }

                // 格數／餘張
                Text(
                    loaded?.let { "${it.exposedCount}/${it.capacity}" } ?: "--/--",
                    color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelMedium
                )

                // 主快門：48dp hit target，busy 時不可點
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(28.dp))
                        .background(if (busy) Color.Gray else skin.primaryColor)
                        .clickable(enabled = !busy) { pressShutter() },
                    contentAlignment = Alignment.Center
                ) { Text("●", color = Color.Black, fontSize = 20.sp) }

                // 設定（進階面板，不佔一級）
                TextButton(onClick = { showConfig = !showConfig }) {
                    Text(if (showConfig) "收起" else "設定")
                }

                // 檢視上一格：有上一格就打開該負片，沒有則打開卷列表；不誤觸 gallery import
                TextButton(enabled = !busy, onClick = {
                    val p = previous
                    if (p != null) onOpenFrame(p) else onOpenRollList()
                }) { Text("檢視") }
            }
        }

        // ── 機身殼（只在裝片流程展開；單張直出不顯示） ──
        val shell: @Composable (Modifier) -> Unit = { area ->
            if (bodyVariant == "mf") {
                Mf67Body(
                    mfState = mfState,
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 10,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.Mf67PaletteDefaults.black,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onOpen = { mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.open(mfState) },
                    onSeatSupply = {
                        val pick = loaded?.rollId
                        mfState = if (pick == null)
                            com.spektrashoot.app.ui.filmbody.Mf120Mechanism.seatSupply(mfState, null)
                        else com.spektrashoot.app.ui.filmbody.Mf120Mechanism.seatSupply(mfState, pick)
                    },
                    onThreadBacking = { mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.threadBacking(mfState) },
                    onAlignStart = { mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.alignStart(mfState) },
                    onClose = { mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.close(mfState) },
                    onWindTo1 = { mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.windTo1(mfState) },
                    onAdvance = {
                        mfState = com.spektrashoot.app.ui.filmbody.Mf120Mechanism.advance(mfState)
                        windKick = if (mfState.bay == com.spektrashoot.app.ui.filmbody.Mf120Bay.Ready) 1f else 0f
                        if (mfState.hint != null) sounds.detent(null, 0, soundAllowed)
                        haptics.play(
                            if (mfState.hint != null) Cue.Reject else Cue.Tick, hapticOn
                        )
                    },
                    onShutter = {
                        if (mfState.bay == com.spektrashoot.app.ui.filmbody.Mf120Bay.Ready) pressShutter()
                    },
                    onDialTurn = { dir ->
                        if (dir != 0) {
                            val ev = ui.exposure
                            val step = if (dir > 0) 1f else -1f
                            var idx = ev.requestedIndex.toFloat()
                            repeat(kotlin.math.abs(dir)) {
                                val next = ev.offsetForStop(idx + step)
                                if (next != null) {
                                    cameraController.requestEvOffset(next)
                                    idx += step
                                }
                            }
                            sounds.detent(null, dir, soundAllowed)
                            haptics.play(Cue.Tick, hapticOn)
                        }
                    },
                )
            } else if (bodyVariant == "ccd") {
                CcdBody(
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 36,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.CcdBodyPaletteDefaults.graphite,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onWtWide = {
                        val z = ui.zoom
                        val next = (z.requestedRatio * 0.75f).coerceIn(z.minRatio, z.maxRatio)
                        cameraController.requestZoomRatio(next)
                    },
                    onWtTele = {
                        val z = ui.zoom
                        val next = (z.requestedRatio * 1.25f).coerceIn(z.minRatio, z.maxRatio)
                        cameraController.requestZoomRatio(next)
                    },
                    onCapture = {},
                    onPlayback = {},
                    onMenu = {},
                    onShutter = { pressShutter() },
                )
            } else if (bodyVariant == "instant") {
                InstantBody(
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 8,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.InstantBodyPaletteDefaults.cream,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
                        windKick = if (step.second == Cue.Tick) 1f else 0f
                        apply(step)
                    },
                    onShutter = { pressShutter() },
                    onReviewPrint = {
                        val p = previous
                        if (p != null) onOpenFrame(p) else onOpenRollList()
                    },
                    printSlideOut = printSlide,
                )
            } else if (bodyVariant == "slr") {
                SlrBody(
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 36,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.SlrBodyPaletteDefaults.black,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    mirrorBlackout = false,
                    onUnlock = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
                        windKick = if (step.second == Cue.Tick) 1f else 0f
                        apply(step)
                    },
                    onShutter = { pressShutter() },
                    onDialTurn = { dir ->
                        if (dir != 0) {
                            val ev = ui.exposure
                            val step = if (dir > 0) 1f else -1f
                            var idx = ev.requestedIndex.toFloat()
                            repeat(kotlin.math.abs(dir)) {
                                val next = ev.offsetForStop(idx + step)
                                if (next != null) {
                                    cameraController.requestEvOffset(next)
                                    idx += step
                                }
                            }
                            sounds.detent(null, dir, soundAllowed)
                            haptics.play(Cue.Tick, hapticOn)
                        }
                    },
                )
            } else if (bodyVariant == "hf") {
                HalfFrameBody(
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 72,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.HfBodyPaletteDefaults.chrome,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
                        windKick = if (step.second == Cue.Tick) 1f else 0f
                        apply(step)
                    },
                    onShutter = { pressShutter() },
                    onDialTurn = { dir ->
                        if (dir != 0) {
                            val ev = ui.exposure
                            val step = if (dir > 0) 1f else -1f
                            var idx = ev.requestedIndex.toFloat()
                            repeat(kotlin.math.abs(dir)) {
                                val next = ev.offsetForStop(idx + step)
                                if (next != null) {
                                    cameraController.requestEvOffset(next)
                                    idx += step
                                }
                            }
                            sounds.detent(null, dir, soundAllowed)
                            haptics.play(Cue.Tick, hapticOn)
                        }
                    },
                )
            } else {
                RangefinderBody(
                    visuals = FilmBodyVisuals(
                        doorOpen = doorOpen,
                        cartridgeIn = cartridgeIn,
                        leaderPulled = leader,
                        latchTurned = if (body.bay == com.spektrashoot.app.ui.filmbody.Bay.Closed) 0f else 1f,
                        cocked = if (body.cocked) 1f else 0f,
                        shutterPressed = shutterKick,
                        windProgress = windKick,
                        rewindSpin = 0f,
                        counterValue = loaded?.exposedCount ?: 0,
                        capacity = loaded?.capacity ?: 36,
                    ),
                    palette = com.spektrashoot.app.ui.filmbody.BodyPaletteDefaults.graphite,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = com.spektrashoot.app.ui.filmbody.FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
                        windKick = if (step.second == Cue.Tick) 1f else 0f
                        apply(step)
                    },
                    onShutter = { pressShutter() },
                    onDialTurn = { dir ->
                        if (dir != 0) {
                            val ev = ui.exposure
                            val step = if (dir > 0) 1f else -1f
                            var idx = ev.requestedIndex.toFloat()
                            repeat(kotlin.math.abs(dir)) {
                                val next = ev.offsetForStop(idx + step)
                                if (next != null) {
                                    cameraController.requestEvOffset(next)
                                    idx += step
                                }
                            }
                            sounds.detent(null, dir, soundAllowed)
                            haptics.play(Cue.Tick, hapticOn)
                        }
                    },
                )
            }
        }

        // A2: 狀態列（一級資訊誠實來源）：機型/膠卷名/畫幅/鏡頭等效焦距/變焦倍率/EV/ISO/快門。
        // 不再硬編機型、不拿 rollId 當膠卷、不把等效焦距當變焦倍率、不顯示假 ISO 0。
        val bodyDisplayName = when (bodyVariant) {
            "hf" -> "半格"; "slr" -> "單反"; "mf" -> "中片幅 6×7"
            "ccd" -> "數位 CCD"; "instant" -> "即影"; else -> "135 旁軸 Graphite"
        }
        val me = viewModel.manualState.exposure
        val lensText = ui.lens.mainEquivalentMm?.let {
            "等效 ${String.format(java.util.Locale.US, "%.0f", it)}mm"
        } ?: "鏡頭 --mm"
        val zoomText = String.format(java.util.Locale.US, "%.1f×", ui.zoom.confirmedRatio)
        val rollText = if (rollMode) loaded?.rollName ?: "未裝卷" else "直出"
        val statusRow: @Composable (Modifier) -> Unit = { mod ->
            Row(
                mod.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("$bodyDisplayName · ${ui.activePreset.name}",
                    color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                Text(rollText,
                    color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                Text(if (aspect == AspectRatioPolicy.Option.STOCK) "原始比例" else aspect.label,
                    color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                Text(lensText,
                    color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                Text(zoomText,
                    color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val ev = ui.exposure
                    if (ev.offsetForStop(0f) != null) {
                        Text(CameraControlDisplayPolicy.evValueText(ev),
                            color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall)
                    } else {
                        Text(CameraControlDisplayPolicy.evUnavailableText(),
                            color = skin.secondaryTextColor, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(ManualControlDisplay.iso(me),
                        color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall)
                    Text(ManualControlDisplay.shutter(me),
                        color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        // ── 主畫面：上部列（機型／膠卷／快捷）／取景窗／底部控制帶 ──
        if (landscape) {
            // A2: 橫向＝Column(狀態列) + Row(取景窗 weight(1f) + 控制側欄)；不留 0 寬、不重複 finder。
            Column(Modifier.fillMaxSize()) {
                statusRow(Modifier)
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.width(bodyWidth).fillMaxHeight()) {
                        controlBar()
                        if (body.bay != com.spektrashoot.app.ui.filmbody.Bay.Closed) {
                            Box(Modifier.weight(1f).fillMaxWidth()) { shell(Modifier.fillMaxSize()) }
                        }
                    }
                    finder(Modifier.weight(1f).fillMaxHeight())
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                statusRow(Modifier)
                // ── 取景窗：主視覺，佔盡可用空間，中間不畸變 ──
                Box(Modifier.fillMaxWidth().weight(1f).fillMaxHeight()) {
                    finder(Modifier.fillMaxSize())
                    // A2: 快捷帶在取景窗上方浮層（點展開／收，不跳長設定頁；直接回取景）
                    if (showQuickPicker) {
                        Surface(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            color = skin.surfaceColor,
                            shadowElevation = 8.dp
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text("畫幅", style = MaterialTheme.typography.labelSmall,
                                    color = skin.secondaryTextColor)
                                AspectRatioPicker(
                                    selectedOption = ui.selectedAspectRatio,
                                    onSelect = { option ->
                                        viewModel.setOutputAspectRatio(option.id)
                                        cameraManager.applyAspectRatio(option.id)
                                        showQuickPicker = false
                                    }
                                )
                                Text("膠卷／配方", style = MaterialTheme.typography.labelSmall,
                                    color = skin.secondaryTextColor)
                                FilmPicker(
                                    presets = FilmPresets.all,
                                    selectedId = ui.activePreset.id,
                                    onSelect = { viewModel.selectPreset(it); showQuickPicker = false },
                                    onOpenAll = { showQuickPicker = false }
                                )
                                Text("鏡頭", style = MaterialTheme.typography.labelSmall,
                                    color = skin.secondaryTextColor)
                                LensSelector(
                                    lenses = ui.lens.availableLenses,
                                    activeCameraId = ui.lens.confirmedCameraId,
                                    mainEquivalentMm = ui.lens.mainEquivalentMm,
                                    onSelectLens = { lens ->
                                        cameraManager.selectLens(lens.cameraId)
                                        showQuickPicker = false
                                    }
                                )
                                // A2: 即時預覽顯影引擎，獨立兩種顯式選擇（不與機身/畫幅綁定）；
                                // 經 ViewModel.toggleEngineType（更新 recipe／暗房／Vulkan 可用性檢查），不繞過。
                                FilterChip(
                                    selected = viewModel.activeEngine == EngineType.SPECTRAL,
                                    onClick = { viewModel.toggleEngineType() },
                                    label = { Text(if (viewModel.activeEngine == EngineType.SPECTRAL) "完整光譜" else "FAST 快顯") }
                                )
                                // A2: 過片模式 SAFE AUTO 預設 / 使用者明確選 Manual
                                FilterChip(
                                    selected = body.manualAdvance,
                                    onClick = { body = body.copy(manualAdvance = !body.manualAdvance) },
                                    label = { Text(if (body.manualAdvance) "MANUAL" else "SAFE AUTO") }
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // 機型快捷（選完即回取景，不跳長設定頁）
                    TextButton(enabled = !busy, onClick = {
                        bodyVariant = when (bodyVariant) {
                            "rf" -> "hf"; "hf" -> "slr"; "slr" -> "mf"
                            "mf" -> "ccd"; "ccd" -> "instant"; else -> "rf"
                        }
                    }) { Text(when (bodyVariant) {
                        "hf" -> "半格：開"; "slr" -> "單反：開"; "mf" -> "中片幅：開"
                        "ccd" -> "數位：開"; "instant" -> "即影：開"; else -> "旁軸：開"
                    }, fontFamily = FontFamily.Monospace) }

                    // 快捷小型選擇帶開關（展/收，不進長設定頁）
                    IconButton(onClick = { showQuickPicker = !showQuickPicker }) {
                        Text("▾", fontFamily = FontFamily.Monospace)
                    }

                    // 膠卷／預覽效果快捷小型選擇帶（點「畫幅」「焦段」「膠卷」可一指展，選完即回）
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AspectRatioPolicy.Option.values().forEach { option ->
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    viewModel.setOutputAspectRatio(option.id)
                                    cameraManager.applyAspectRatio(option.id)
                                }
                            ) { Text(option.label, fontFamily = FontFamily.Monospace) }
                        }
                        FilmPresets.all.forEach { preset ->
                            TextButton(
                                enabled = !busy,
                                onClick = { viewModel.selectPreset(preset) }
                            ) { Text(preset.name, fontFamily = FontFamily.Monospace) }
                        }
                        TextButton(
                            enabled = !busy && ui.lens.availableLenses.size > 1,
                            onClick = { showQuickPicker = true }
                        ) { Text("鏡頭(${ui.lens.availableLenses.size})", fontFamily = FontFamily.Monospace) }
                    }

                    // 快捷小型選擇帶開關（展/收，不進長設定頁）
                    IconButton(onClick = { showQuickPicker = !showQuickPicker }) {
                        Text("▾", fontFamily = FontFamily.Monospace)
                    }
                }

                // 取景窗：主視覺，大面積，中間不畸變

                // 曝光／對焦一級參數：實際焦段 | 畫幅 | EV / ISO | 快門速度 | WB/AF（按需顯示）
                Row(
                    Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // 實際鏡頭／等效視角（單一光學鏡頭時誠實顯示，不冒充多鏡）
                    Text(
                        ui.lens.mainBackLensLabel?.let { "等效 ${it}" } ?: "單一光學鏡頭",
                        color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        if (aspect == AspectRatioPolicy.Option.STOCK) "原始比例" else aspect.label,
                        color = skin.secondaryTextColor, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val ev = ui.exposure
                        if (ev.offsetForStop(0f) != null) {
                            IconButton(
                                onClick = { ev.offsetForStop(ev.requestedIndex - 1f)?.let(cameraController::requestEvOffset) },
                                enabled = ev.requestedIndex.compareTo(ev.lowerIndex) > 0
                            ) { Text("−") }
                            Text(CameraControlDisplayPolicy.evValueText(ev),
                                color = skin.primaryColor, fontFamily = FontFamily.Monospace)
                            IconButton(
                                onClick = { ev.offsetForStop(ev.requestedIndex + 1f)?.let(cameraController::requestEvOffset) },
                                enabled = ev.requestedIndex.compareTo(ev.upperIndex) < 0
                            ) { Text("+") }
                        } else Text(CameraControlDisplayPolicy.evUnavailableText(),
                            color = skin.secondaryTextColor, style = MaterialTheme.typography.labelSmall)
                    }
                    // AE 鎖定／閃燈（依能力顯示，超出能力停用並附原因）
                    TextButton(
                        enabled = !busy && ui.finder.lockSupported && ui.qualityDecision?.requiresDngPath != true,
                        onClick = { cameraManager.requestAutoOptions(lock = ui.finder.locked != true) }
                    ) { Text(if (ui.finder.locked == true) "AE 已鎖 · 解除" else "鎖定 AE",
                        fontFamily = FontFamily.Monospace) }
                    TextButton(
                        enabled = !busy && ui.finder.flash,
                        onClick = { cameraManager.cycleFlashMode() }
                    ) { Text(if (ui.finder.flash) "閃燈 ${FlashModePolicy.label(FlashMode.from(ui.flashMode))}" else "無閃燈",
                        fontFamily = FontFamily.Monospace) }
                }

                // 底部控制帶
                controlBar()

                // 開背裝片流程：只有裝片時才展開完整機身腔室（可選體驗，不擋住快拍）
                if (body.bay != com.spektrashoot.app.ui.filmbody.Bay.Closed) {
                    Box(Modifier.fillMaxWidth().height(boxH * 0.45f)) {
                        shell(Modifier.fillMaxSize())
                    }
                }

                // 進階設定面板（解析度、RAW 品質、聲振、儲存、診斷）—— 拍攝必用功能不藏在此處
                if (showConfig) {
                    Surface(
                        Modifier.fillMaxWidth().heightIn(max = boxH * 0.58f),
                        color = skin.surfaceColor,
                        shadowElevation = 8.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("進階設定", style = MaterialTheme.typography.labelLarge,
                                color = skin.primaryColor)
                            ManualControlPanel(
                                state = viewModel.manualState,
                                previewPlan = viewModel.manualState.previewPlan,
                                onModeChange = cameraController::setManualMode,
                                onIsoChange = cameraController::requestIso,
                                onExposureChange = cameraController::requestExposureTimeNs,
                                onFocusChange = cameraController::requestFocusDiopters,
                            )
                            TextButton(onClick = { showConfig = false }) {
                                Text("收起")
                            }
                        }
                    }
                }
            }
        }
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
