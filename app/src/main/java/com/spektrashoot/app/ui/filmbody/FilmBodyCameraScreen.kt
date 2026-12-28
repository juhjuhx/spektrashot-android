package com.spektrashoot.app.ui.filmbody

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.ui.CameraRouteController
import com.spektrashoot.app.ui.CaptureMode
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.ui.components.ManualControlPanel
import com.spektrashoot.app.ui.SpektraShotViewModel
import com.spektrashoot.app.ui.state.CameraControlDisplayPolicy
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.finderRatio
import com.spektrashoot.app.ui.state.offsetForStop
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * PTC-FILM-MECHANISM-01 — 135 旁軸機身（Film Body）。
 *
 * 與 R2 的差別：這裡沒有「水平文字列 + 滑桿 + 底部圓形快門 bar」的 deck。
 * 手機就是機身背面：真實取景窗在構圖位置，機械部件（鎖扣、暗盒、撥桿、
 * 快門、刻度輪、卷窗）佔下半部，全部由 [RangefinderBody] 以原創分件繪製。
 *
 * 單一所有者不變：
 *  * 快門意圖仍走 `viewModel.beginShutterCapture` + `cameraManager.takePhoto`
 *    （凍結 Capture Context），本檔不新增第二個拍攝路徑。
 *  * 卷／格數只讀 `viewModel.rollList` / `activeRollId`；裝片儀式不提交任何
 *    持久化狀態，只有合背上鎖才 `selectRollForCapture`。
 *  * 硬體請求全部經 `cameraController` / `cameraManager`，不另開 Camera2 session。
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
    onOpenFrame: (com.spektrashoot.app.library.PhotoEntity) -> Unit,
    onLaunchOem: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    val context = LocalContext.current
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
    // F02: 機身型號切換（rf=旁軸 / hf=半格）。開背空機時可切換；裝卷後由 loaded 卷決定。
    var bodyVariant by rememberSaveable { mutableStateOf("rf") }
    // F04: 120 中片幅裝片儀式狀態（純暫態，重啟回 Closed；不持久化裝片中狀態）。
    var mfState by remember { mutableStateOf(Mf120State()) }
    var showConfig by rememberSaveable { mutableStateOf(false) }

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
        if (commitRoll && step.first.bay == Bay.Closed) {
            step.first.loadedRollId?.let { viewModel.selectRollForCapture(it) }
        }
    }

    // 已提交的卷被 ViewModel 還原後，機身視為已裝卷上弦（避免要求重裝）。
    LaunchedEffect(loaded?.rollId, loaded?.status) {
        if (rollMode && loaded != null && body.bay == Bay.Closed &&
            (body.loadedRollId == null || body.loadedRollId != loaded.rollId)
        ) {
            body = body.copy(loadedRollId = loaded.rollId, cocked = true)
        }
    }

    val previous by produceState<com.spektrashoot.app.library.PhotoEntity?>(
        null, rollMode, loaded?.rollId, loaded?.exposedCount
    ) {
        value = null
        if (rollMode && loaded != null) {
            try {
                value = viewModel.lastNegative(loaded.rollId)
            } catch (e: android.database.SQLException) {
                viewModel.errorMessage = "無法讀取上一格，請重新開啟底片卷"
            }
        }
    }

    // ── 視覺姿態（動畫只改變位移，不改命中區）──────────────────────────
    val doorTarget = if (body.bay == Bay.Closed) 0f else 1f
    val doorOpen by animateFloatAsState(
        targetValue = doorTarget,
        animationSpec = if (motionOn) tween(260) else tween(0),
        label = "door"
    )
    val cartTarget = when (body.bay) {
        Bay.Seated, Bay.Threaded -> 1f
        else -> 0f
    }
    val cartridgeIn by animateFloatAsState(cartTarget,
        if (motionOn) tween(180) else tween(0), label = "cartridge")
    val leaderTarget = if (body.bay == Bay.Threaded) 1f else 0f
    val leader by animateFloatAsState(leaderTarget,
        if (motionOn) tween(220) else tween(0), label = "leader")
    var windKick by remember { mutableStateOf(0f) }
    var shutterKick by remember { mutableStateOf(0f) }
    var printKick by remember { mutableStateOf(0f) } // F06: 即影出片滑出（存檔成功後才動）

    // 半按：真的對中央測光並鎖定，與快門釋放分離。
    fun halfPress() {
        apply(FilmBodyMechanism.halfPress(body))
        if (body.bay == Bay.Closed) cameraManager.focusAndMeter(0.5f, 0.5f, !ui.finder.hold)
    }

    // 快門按到底：只發一次既有拍攝意圖；busy 時不重送。
    fun pressShutter() {
        val remaining = loaded?.remainingCount ?: 0
        val step = FilmBodyMechanism.pressShutter(body, busy, remaining, loaded?.rollId)
        apply(step)
        if (step.second != Cue.Shutter) return
        shutterKick = 1f
        val frozen = viewModel.beginShutterCapture(cameraManager)
        viewModel.latestManualCapture = cameraManager.takePhoto(
            onSuccess = { file -> viewModel.processCapturedFile(file, context, cameraManager, frozen) },
            onError = { viewModel.errorMessage = it }
        )
    }

    // 寫入結果：成功才增格並進入下一格；失敗停在原格。
    LaunchedEffect(captureFeedback, rollMode, loaded?.exposedCount) {
        if (!rollMode) return@LaunchedEffect
        when (captureFeedback) {
            CaptureQueuePolicy.Feedback.COMMITTED -> {
                if (body.exposing) apply(FilmBodyMechanism.committed(body, bodyVariant, loaded?.exposedCount ?: 0, body.manualAdvance))
                // F06: 即影機身存檔成功才出片一張（動畫不增格、不重拍）
                if (bodyVariant == "instant") printKick = 1f
            }
            CaptureQueuePolicy.Feedback.FAILED -> {
                if (body.exposing) apply(FilmBodyMechanism.failed(body, "寫入失敗：停在原格"))
            }
            else -> Unit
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
        label = "printSlide",
    )
    LaunchedEffect(printKick) {
        if (printKick > 0f) { delay(900); printKick = 0f }
    }

    val counter = loaded?.exposedCount ?: 0
    val visuals = FilmBodyVisuals(
        doorOpen = doorOpen,
        cartridgeIn = cartridgeIn,
        leaderPulled = leader,
        latchTurned = if (body.bay == Bay.Closed) 0f else 1f,
        cocked = if (body.cocked) 1f else 0f,
        shutterPressed = shutterKick,
        windProgress = windKick,
        rewindSpin = 0f,
        counterValue = counter,
        capacity = loaded?.capacity ?: 36,
    )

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
        val frameRatio = finderRatio(AspectRatioPolicy.ratio(aspect), portrait)
        val bodyHeight = if (landscape) boxH * 0.92f else boxH * 0.52f
        val bodyWidth = if (landscape) boxW * 0.46f else boxW

        val finder: @Composable (Modifier) -> Unit = { area ->
            Box(area.clipToBounds(), contentAlignment = Alignment.Center) {
                if (ui.cameraState == CameraState.CAMERA_PERMISSION_REQUESTED) {
                    Button(onClick = onRequestPermission) { Text("授予相機權限") }
                } else {
                    Box(
                        Modifier.aspectRatio(frameRatio).background(Color.Black).clipToBounds()
                            .semantics { contentDescription = "取景窗" }
                            .pointerInput(cameraManager) {
                                detectTapGestures(
                                    onLongPress = { p ->
                                        cameraManager.focusAndMeter(
                                            p.x / size.width, p.y / size.height, hold = true
                                        )
                                    }
                                ) { p ->
                                    // 取景窗點按＝半按：在該位置測光並鎖 AE，
                                    // 同時發一次輕量機械半按回饋（Cue.HalfPress）。
                                    apply(FilmBodyMechanism.halfPress(body))
                                    if (body.bay == Bay.Closed)
                                        cameraManager.focusAndMeter(p.x / size.width, p.y / size.height)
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
                                preview.scaleType = if (aspect == AspectRatioPolicy.Option.STOCK)
                                    androidx.camera.view.PreviewView.ScaleType.FIT_CENTER
                                else androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
                            }
                        )
                        FinderMarks(skin.viewfinderCornerColor)
                        // 不可用狀態明確寫在取景窗上，不假裝可以拍。
                        val why = when {
                            !viewModel.destinationReady -> "讀取拍攝目的地…"
                            !rollMode -> "單拍模式 · 開背裝卷可拍整卷"
                            body.bay != Bay.Closed -> "機身未合蓋"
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

        val shell: @Composable (Modifier) -> Unit = { area ->
            if (bodyVariant == "mf") {
                Mf67Body(
                    mfState = mfState,
                    visuals = visuals,
                    palette = Mf67PaletteDefaults.black,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onOpen = { mfState = Mf120Mechanism.open(mfState) },
                    onSeatSupply = {
                        val pick = loaded?.rollId
                        mfState = if (pick == null) Mf120Mechanism.seatSupply(mfState, null)
                                 else Mf120Mechanism.seatSupply(mfState, pick)
                    },
                    onThreadBacking = { mfState = Mf120Mechanism.threadBacking(mfState) },
                    onAlignStart = { mfState = Mf120Mechanism.alignStart(mfState) },
                    onClose = { mfState = Mf120Mechanism.close(mfState) },
                    onWindTo1 = { mfState = Mf120Mechanism.windTo1(mfState) },
                    onAdvance = {
                        mfState = Mf120Mechanism.advance(mfState)
                        windKick = if (mfState.bay == Mf120Bay.Ready) 1f else 0f
                        if (mfState.hint != null) sounds.detent(null, 0, soundAllowed)
                        haptics.play(if (mfState.hint != null) Cue.Reject else Cue.Tick, hapticOn)
                    },
                    onShutter = {
                        // 120 Ready 後快門仍走既有拍攝管線（成功才由 committed 增格）。
                        if (mfState.bay == Mf120Bay.Ready) pressShutter()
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
                    visuals = visuals,
                    palette = CcdBodyPaletteDefaults.graphite,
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
                // F06: 即影方片匣機身（原創 square instant pack，非品牌）。
                InstantBody(
                    visuals = visuals,
                    palette = InstantBodyPaletteDefaults.cream,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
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
                    visuals = visuals,
                    palette = SlrBodyPaletteDefaults.black,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    mirrorBlackout = false,
                    onUnlock = { apply(FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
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
                    visuals = visuals,
                    palette = HfBodyPaletteDefaults.chrome,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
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
                    visuals = visuals,
                    palette = BodyPaletteDefaults.graphite,
                    modifier = area,
                    enabled = !busy,
                    motion = motionOn,
                    onUnlock = { apply(FilmBodyMechanism.unlock(body)) },
                    onSeat = {
                        val pick = loaded?.rollId
                        if (pick == null) {
                            apply(body.copy(hint = FilmBodyMechanism.HINT_NEED_ROLL) to Cue.Reject)
                        } else apply(FilmBodyMechanism.seat(body, pick))
                    },
                    onThread = { apply(FilmBodyMechanism.thread(body)) },
                    onLatch = { apply(FilmBodyMechanism.latch(body), commitRoll = true) },
                    onWind = {
                        val step = FilmBodyMechanism.wind(body, loaded?.remainingCount ?: 0)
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

        // 機身狀態列：誠實顯示卷／格／上弦，以及「查看中 vs 拍攝中」。
        val status: @Composable () -> Unit = {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(enabled = !busy, onClick = onOpenRollList) {
                    Text(
                        loaded?.let { "${it.rollName} · ${it.exposedCount}/${it.capacity}" }
                            ?: "裝卷"
                    )
                }
                Text(
                    when {
                        body.bay != Bay.Closed -> "開背 · ${body.bay.name}"
                        !body.cocked -> "未上弦"
                        else -> "已上弦 · 可拍"
                    },
                    color = skin.primaryColor, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall
                )
                // 檢視上一格：有上一格就打開該負片，沒有則打開卷列表。
                // v16 缺陷修正：不再誤觸發_gallery import_。
                TextButton(enabled = !busy, onClick = {
                    val p = previous
                    if (p != null) onOpenFrame(p) else onOpenRollList()
                }) {
                    Text(previous?.let { "第 ${it.frameNumber} 格" } ?: "底片卷")
                }
                TextButton(onClick = { showConfig = !showConfig }) {
                    Text(if (showConfig) "收起" else "設定")
                }
                TextButton(onClick = onOpenSettings) { Text("診斷") }
                TextButton(enabled = !busy, onClick = onLaunchOem) { Text("系統相機") }
            }
        }

        // 機身設定：拍攝／聲振／卷與資料。不藏常用實體操作，但也不佔取景。
        val config: @Composable (Modifier) -> Unit = { area ->
            Column(area.verticalScroll(rememberScrollState())) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        hapticOn = !hapticOn; prefs.edit().putBoolean("haptic", hapticOn).apply()
                    }) { Text(if (hapticOn) "震動：開" else "震動：關") }
                    TextButton(onClick = {
                        soundOn = !soundOn; prefs.edit().putBoolean("sound", soundOn).apply()
                    }) { Text(if (soundOn) "機身聲：開" else "機身聲：關") }
                    TextButton(onClick = {
                        motionOn = !motionOn; prefs.edit().putBoolean("motion", motionOn).apply()
                    }) { Text(if (motionOn) "動效：開" else "動效：關") }
                    TextButton(onClick = {
                        val next = !body.manualAdvance
                        body = body.copy(manualAdvance = next)
                    }) { Text(if (body.manualAdvance) "過片：手動" else "過片：自動") }
                    TextButton(onClick = {
                        bodyVariant = when (bodyVariant) {
                            "rf" -> "hf"
                            "hf" -> "slr"
                            "slr" -> "mf"
                            "mf" -> "ccd"
                            "ccd" -> "instant"
                            else -> "rf"
                        }
                    }) { Text(when (bodyVariant) {
                        "hf" -> "半格：開"
                        "slr" -> "單反：開"
                        "mf" -> "中片幅：開"
                        "ccd" -> "數位：開"
                        "instant" -> "即影：開"
                        else -> "旁軸：開"
                    }) }
                }
                // 曝光刻度：只在硬體回報可用時顯示為可轉。
                val ev = ui.exposure
                if (ev.offsetForStop(0f) != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("EV", color = skin.secondaryTextColor,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall)
                        IconButton(
                            onClick = { ev.offsetForStop(ev.requestedIndex - 1f)?.let(cameraController::requestEvOffset) },
                            enabled = ev.requestedIndex > ev.lowerIndex
                        ) { Text("−") }
                        Text(CameraControlDisplayPolicy.evValueText(ev), color = skin.primaryColor,
                            fontFamily = FontFamily.Monospace)
                        IconButton(
                            onClick = { ev.offsetForStop(ev.requestedIndex + 1f)?.let(cameraController::requestEvOffset) },
                            enabled = ev.requestedIndex < ev.upperIndex
                        ) { Text("+") }
                    }
                } else Text(CameraControlDisplayPolicy.evUnavailableText(),
                    color = skin.secondaryTextColor)
                TextButton(enabled = !busy && !viewModel.manualState.previewPlan.applyExposure &&
                    !(ui.qualityDecision?.requiresDngPath == true),
                    onClick = { cameraManager.requestAutoOptions(lock = ui.finder.locked != true) }
                ) {
                    Text(when {
                        ui.finder.locked == true -> "AE 已鎖 · 解除"
                        else -> "鎖定 AE"
                    })
                }
                TextButton(enabled = !busy && ui.finder.flash,
                    onClick = { cameraManager.cycleFlashMode() }) {
                    Text(if (ui.finder.flash) "閃燈 ${FlashModePolicy.label(FlashMode.from(ui.flashMode))}" else "無閃燈")
                }
                TextButton(enabled = !busy && ui.lens.availableLenses.size > 1,
                    onClick = { cameraManager.switchCamera(context as LifecycleOwner) }) {
                    Text("切換鏡頭（${ui.lens.availableLenses.size}）")
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AspectRatioPolicy.Option.values().forEach { option ->
                        TextButton(onClick = {
                            viewModel.setOutputAspectRatio(option.id)
                            cameraManager.applyAspectRatio(option.id)
                        }) { Text(option.label, fontFamily = FontFamily.Monospace) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    FilmPresets.all.forEach { preset ->
                        TextButton(onClick = { viewModel.selectPreset(preset) }) { Text(preset.name) }
                    }
                }
                ManualControlPanel(
                    state = viewModel.manualState,
                    previewPlan = viewModel.manualState.previewPlan,
                    onModeChange = cameraController::setManualMode,
                    onIsoChange = cameraController::requestIso,
                    onExposureChange = cameraController::requestExposureTimeNs,
                    onFocusChange = cameraController::requestFocusDiopters
                )
                Text(
                    "CameraX ${ui.finder.cameraX} · 綁定 ${ui.finder.facts.boundCameraId ?: "?"}\n" +
                        FinderPolicy.describe(
                            ui.finder.facts.boundCameraId, ui.finder.logical,
                            ui.finder.physical, ui.zoom.confirmedRatio
                        ) + "\n觸感：${haptics.capabilityReport()}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                finder(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(bodyWidth).fillMaxHeight()) {
                    status()
                    Box(Modifier.weight(1f).fillMaxWidth()) { shell(Modifier.fillMaxSize()) }
                    config(Modifier.heightIn(max = boxH * 0.26f).fillMaxWidth())
                }
            }
        } else {
            // F01 P0 實拍優先：取景窗佔主視覺 60–70% 高度；底部為可辨識控制帶，
            // 不再保留大型空背板。背蓋只在裝片流程展開（shell 僅於非 Closed 狀態顯示）。
            Column(Modifier.fillMaxSize()) {
                status()
                finder(Modifier.weight(1f).fillMaxWidth())
                // 底部控制帶：卷 / 快門 / 設定 / 檢視。
                Row(
                    Modifier.fillMaxWidth().height(64.dp)
                        .background(skin.surfaceColor)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(enabled = !busy, onClick = onOpenRollList) {
                        Text(loaded?.let { "${it.exposedCount}/${it.capacity}" } ?: "裝卷")
                    }
                    Box(
                        Modifier.size(56.dp).clip(CircleShape)
                            .background(if (busy) Color.Gray else skin.primaryColor)
                            .clickable(enabled = !busy) { pressShutter() },
                        contentAlignment = Alignment.Center
                    ) { Text("●", color = Color.Black, fontSize = 20.sp) }
                    TextButton(onClick = { showConfig = !showConfig }) {
                        Text(if (showConfig) "收起" else "設定")
                    }
                    TextButton(enabled = !busy, onClick = onPickGallery) { Text("檢視") }
                }
                // 開背裝片流程：只有裝片時才展開完整機身腔室。
                if (body.bay != Bay.Closed) {
                    Box(Modifier.fillMaxWidth().height(boxH * 0.45f)) {
                        shell(Modifier.fillMaxSize())
                    }
                }
            }
            if (showConfig) {
                Surface(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .heightIn(max = boxH * 0.58f),
                    color = skin.surfaceColor,
                    shadowElevation = 8.dp
                ) { config(Modifier.fillMaxSize()) }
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
    restore = { FilmBodyState(manualAdvance = it.firstOrNull() as? Boolean ?: true) }
)
