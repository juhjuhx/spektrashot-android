package com.spektrashoot.app.ui.components

// R5 presentation seed: move this into app/src/main only when PI binds real
// CameraManager / SpektraShotViewModel state. All data and effects supplied by caller.
// No second camera session, renderer, persistence store, or optimistic capture state.

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.spektrashoot.app.camera.FlashMode
import com.spektrashoot.app.ui.theme.R5Palette

private val R5Bg = R5Palette.bg
private val R5Surface = R5Palette.surface
private val R5Line = R5Palette.line
private val R5Ink = R5Palette.ink
private val R5Muted = R5Palette.muted
private val R5Amber = R5Palette.amber
private val R5Jade = R5Palette.jade

enum class R5Panel { BODY, STOCK, ROLL, ASPECT, EXPOSURE, ISO, SHUTTER, SETTINGS, LENS }
enum class R5Mode { DIRECT, ROLL }
data class R5LensStop(
    val id: String, val label: String, val description: String,
    val enabled: Boolean, val confirmed: Boolean, val pending: Boolean
)
data class R5ChromeState(
    val bodyName: String,
    val filmName: String,
    val mode: R5Mode,
    val rollCount: String?,
    val rollLabel: String?,
    val aspectLabel: String,
    val evLabel: String,
    val isoLabel: String,
    val shutterLabel: String,
    val lensStops: List<R5LensStop>,
    val lensStatus: String?,
    val busy: Boolean,
    val cameraReady: Boolean,
    val hasPreviousPhoto: Boolean,
    val canFlip: Boolean,
    val hasFastPreview: Boolean,
    val previewLabel: String, // confirmed FAST / 原始 / 預覽不可用; do not infer from export mode
    val panel: R5Panel? = null,
    val shootEnabled: Boolean = cameraReady,
    val shootReason: String? = null,
    // P0 #107 lane D：取景層 + 像素證據（誠實狀態，不是像素保證）。
    val previewStatusLine: String? = null,
    // P0 #107 C/D：控制被拒／未支援的明示原因（ui.controlNote，非空時顯示）。
    val controlNote: String? = null,
    // vc91：取景單一短狀態列（降級只給短狀態，長文收在可展開詳情／重試）。
    val finderStatus: R5FinderStatus? = null,
    // vc91：預覽開關改由「要求 enabled + busy」決定，不再被 hasFastPreview 卡死。
    val previewToggleEnabled: Boolean = true,
    // vc91：底片選擇狀態（選中／套用中／已套用／原生降級）。
    val filmStateLabel: String? = null,
    // vc91：EV 滑桿／重置／點測光（與 EV 數值分開）。
    val evControl: R5EvControl? = null,
    // vc91：閃燈 OFF/AUTO/ON 與常亮 torch ON/OFF，各自獨立按鈕。
    val flashTorch: R5FlashTorchControl? = null,
    // G2：引擎 requested/actual/fallback 一行（ChromeStatusPolicy.engineLine）。
    val engineStatus: String? = null,
    // G2：渲染狀態一行（ChromeStatusPolicy.renderStateLine：處理中／失敗／逾時／未套用）。
    val renderState: String? = null
)

data class R5FinderStatus(
    val line: String,
    val detail: String? = null,
    val retryEnabled: Boolean = false
)

data class R5EvControl(
    val label: String,
    val sliderValue: Float,
    val min: Float,
    val max: Float,
    val step: Float,
    val enabled: Boolean,
    val resetEnabled: Boolean,
    val failed: Boolean,
    val meteringLabel: String,
    val meteringEnabled: Boolean,
    val meteringLocked: Boolean,
    val blockedReason: String? = null
)

data class R5FlashTorchControl(
    val flashLabel: String,
    val flashEnabled: Boolean,
    val flashModeLabel: String,
    val flashConfirmed: Boolean,
    val torchLabel: String,
    val torchEnabled: Boolean,
    val torchOn: Boolean,
    val flashRequestedMode: Int = -1,
    val flashConfirmedMode: Int = -1
)
data class R5ChromeActions(
    val openPanel: (R5Panel) -> Unit,
    val dismissPanel: () -> Unit,
    val selectMode: (R5Mode) -> Unit,
    val selectLens: (String) -> Unit,
    val togglePreview: () -> Unit,
    val shoot: () -> Unit,
    val review: () -> Unit,
    val flip: () -> Unit,
    // vc91：EV／點測光／閃燈／常亮各自獨立入口；重試走既有 cameraManager.retryPreview()。
    val requestEv: (Float) -> Unit = {},
    val resetEv: () -> Unit = {},
    val toggleAeLock: () -> Unit = {},
    val toggleFlash: () -> Unit = {},
    val setFlashMode: (Int) -> Unit = {},
    val toggleTorch: () -> Unit = {},
    val retryPreview: () -> Unit = {}
)

@Composable
fun CameraFirstChromeR5(
    state: R5ChromeState,
    actions: R5ChromeActions,
    finder: @Composable (Modifier) -> Unit, // exactly one real CameraX preview slot
    panel: @Composable (R5Panel) -> Unit, // one panel at a time; caller owns confirmed state
    previousThumbnail: @Composable () -> Unit = {
        Icon(Icons.Default.PhotoLibrary, null, tint = R5Ink, modifier = Modifier.size(23.dp))
    },
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize().background(R5Bg).safeDrawingPadding()) {
        val landscape = maxWidth > maxHeight
        val panelMax = if (landscape) maxHeight * 0.82f else maxHeight * 0.40f
        val finderSlot: @Composable (Modifier) -> Unit = { slot ->
            var detailExpanded by rememberSaveable { mutableStateOf(false) }
            Box(slot.background(Color.Black).clip(RoundedCornerShape(0.dp))) {
                finder(Modifier.fillMaxSize())
                // vc91：取景只留「一個預覽開關 + 一條短狀態列」。開關只受 busy 影響，
                // 關掉或尚無首幀時仍可再開；實際效果狀態獨立顯示在按鈕文字上。
                Row(
                    Modifier.align(Alignment.TopStart).padding(6.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(
                        onClick = actions.togglePreview,
                        enabled = state.previewToggleEnabled && !state.busy,
                        colors = ButtonDefaults.textButtonColors(contentColor = R5Jade),
                        modifier = Modifier.heightIn(min = 48.dp)
                            .background(R5Bg.copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                            .semantics { contentDescription = "即時取景開關：${state.previewLabel}" }
                    ) { Text(state.previewLabel, maxLines = 1, fontSize = 11.sp) }
                    state.finderStatus?.let { st ->
                        Row(
                            Modifier.weight(1f, fill = false)
                                .background(R5Bg.copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                                .semantics { contentDescription = st.line },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                st.line,
                                color = R5Amber,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)
                            )
                            if (st.detail != null) {
                                TextButton(
                                    onClick = { detailExpanded = !detailExpanded },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                        .semantics {
                                            contentDescription = if (detailExpanded) "收起取景狀態詳情" else "展開取景狀態詳情"
                                        }
                                ) { Text(if (detailExpanded) "收起" else "詳情", fontSize = 11.sp, color = R5Jade) }
                            }
                        }
                    }
                }
                // G2：引擎 requested/actual/fallback 與渲染狀態各佔一行，只在有值時顯示，
                // 不與上方短狀態列搶位置；點一下開 SETTINGS 看完整原因。
                state.engineStatus?.let { line ->
                    Text(
                        line,
                        color = R5Jade,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopStart)
                            .padding(start = 6.dp, top = 54.dp, end = 6.dp)
                            .background(R5Bg.copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .semantics { contentDescription = line }
                    )
                }
                state.renderState?.let { line ->
                    Text(
                        line,
                        color = R5Amber,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopStart)
                            .padding(start = 6.dp, top = if (state.engineStatus != null) 80.dp else 54.dp, end = 6.dp)
                            .background(R5Bg.copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .semantics { contentDescription = line }
                    )
                }
                // 降級／綁定失敗的展開詳情＋重試：使用者主動展開才出現，
                // 高度受限並可滾動，不覆蓋取景主體與快門。
                if (detailExpanded) {
                    state.finderStatus?.detail?.let { detail ->
                        Surface(
                            modifier = Modifier.align(Alignment.TopStart).padding(top = 54.dp, start = 6.dp, end = 6.dp)
                                .fillMaxWidth().heightIn(max = panelMax * 0.6f),
                            shape = RoundedCornerShape(6.dp),
                            color = R5Surface
                        ) {
                            Column(
                                Modifier.verticalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(detail, color = R5Ink, fontSize = 11.sp)
                                state.controlNote?.let { note ->
                                    Text(note, color = R5Amber, fontSize = 11.sp)
                                }
                                if (state.finderStatus.retryEnabled) {
                                    TextButton(
                                        onClick = actions.retryPreview,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                            .semantics { contentDescription = "重試預覽綁定" }
                                    ) { Text("重試", color = R5Jade) }
                                }
                            }
                        }
                    }
                }
                // This occupies the finder only. It never pushes/overlaps the shutter,
                // status bar or another setting panel; use a single scrolling content.
                state.panel?.let { selected ->
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth().heightIn(max = panelMax),
                        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
                        color = R5Surface
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(panelTitle(selected), Modifier.weight(1f), color = R5Ink,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = actions.dismissPanel, modifier = Modifier.heightIn(min = 48.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = R5Amber)) { Text("完成") }
                            }
                            Box(Modifier.weight(1f, fill = false)) { panel(selected) }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize()) {
            R5Top(state, actions)
            HorizontalDivider(color = R5Line, thickness = 1.dp)
            if (landscape) {
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    finderSlot(Modifier.weight(1f).fillMaxHeight())
                    R5Controls(state, actions, previousThumbnail, Modifier.width(248.dp).fillMaxHeight())
                }
            } else {
                finderSlot(Modifier.fillMaxWidth().weight(1f))
                R5Controls(state, actions, previousThumbnail, Modifier.fillMaxWidth())
            }
        }
    }
}

private fun panelTitle(p: R5Panel) = when (p) {
    R5Panel.BODY -> "選擇機身"; R5Panel.STOCK -> "底片風格"; R5Panel.ROLL -> "拍攝中的底片卷"
    R5Panel.ASPECT -> "畫幅"; R5Panel.EXPOSURE -> "曝光補償"; R5Panel.ISO -> "ISO"
    R5Panel.SHUTTER -> "快門"; R5Panel.SETTINGS -> "相機設定"; R5Panel.LENS -> "焦段與鏡頭"
}

@Composable private fun R5Top(s: R5ChromeState, a: R5ChromeActions) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        R5Field("機身", s.bodyName, !s.busy, { a.openPanel(R5Panel.BODY) }, Modifier.weight(1f), true, selected = s.panel == R5Panel.BODY)
        Box(Modifier.size(1.dp, 32.dp).background(R5Line))
        R5Field("底片風格", s.filmName, !s.busy, { a.openPanel(R5Panel.STOCK) }, Modifier.weight(1.35f), true, selected = s.panel == R5Panel.STOCK)
        IconButton(onClick = { a.openPanel(R5Panel.SETTINGS) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Settings, "相機設定", tint = R5Ink)
        }
    }
}

@Composable private fun R5Field(label: String, value: String, enabled: Boolean, click: () -> Unit,
                               modifier: Modifier = Modifier, arrow: Boolean = false,
                               selected: Boolean = false) {
    Surface(onClick = click, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).semantics {
            contentDescription = "$label：$value"
            this.selected = selected
            stateDescription = if (selected) "面板已開啟" else "面板未開啟"
        },
        color = Color.Transparent) {
        Column(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
            Text(label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = R5Muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value, Modifier.weight(1f, fill = true), fontWeight = FontWeight.SemiBold,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = R5Ink)
                if (arrow) Icon(Icons.Default.KeyboardArrowDown, null, modifier = Modifier.size(15.dp), tint = R5Muted)
            }
        }
    }
}

@Composable private fun R5Controls(s: R5ChromeState, a: R5ChromeActions,
                                  thumb: @Composable () -> Unit, modifier: Modifier) {
    Column(modifier.background(R5Bg).padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center) {
        // Stable IDs. Even one exposed logical CameraX ID may have multiple supported zoom stops.
        LazyRow(Modifier.fillMaxWidth().heightIn(min = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            items(s.lensStops, key = { it.id }) { stop ->
                Surface(onClick = { a.selectLens(stop.id) }, enabled = stop.enabled && !s.busy,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics {
                            contentDescription = stop.description
                            this.selected = stop.confirmed
                            stateDescription = if (stop.confirmed) "已選" else if (stop.pending) "切換中" else "未選"
                        },
                    shape = CircleShape, color = if (stop.confirmed) R5Surface else Color.Transparent,
                    border = if (stop.confirmed) androidx.compose.foundation.BorderStroke(1.dp, R5Amber) else null) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
                        Text(if (stop.pending) "${stop.label} …" else stop.label,
                            maxLines = 1, color = if (stop.confirmed) R5Ink else R5Muted, fontSize = 12.sp)
                    }
                }
            }
            if (s.lensStatus != null) item {
                TextButton(onClick = { a.openPanel(R5Panel.LENS) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "開啟鏡頭設定：${s.lensStatus}" }) {
                    Text(s.lensStatus, maxLines = 1, overflow = TextOverflow.Ellipsis, color = R5Muted, fontSize = 10.sp)
                }
            }
        }
        HorizontalDivider(color = R5Line)
        if (s.shootReason != null && s.shootReason != s.finderStatus?.line) {
            Text(s.shootReason, color = R5Muted, fontSize = 10.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            R5Field("畫幅", s.aspectLabel, !s.busy, { a.openPanel(R5Panel.ASPECT) }, Modifier.weight(1f), selected = s.panel == R5Panel.ASPECT)
            R5Field("EV", s.evLabel, !s.busy, { a.openPanel(R5Panel.EXPOSURE) }, Modifier.weight(1f), selected = s.panel == R5Panel.EXPOSURE)
            R5Field("ISO", s.isoLabel, !s.busy, { a.openPanel(R5Panel.ISO) }, Modifier.weight(1f), selected = s.panel == R5Panel.ISO)
            R5Field("快門", s.shutterLabel, !s.busy, { a.openPanel(R5Panel.SHUTTER) }, Modifier.weight(1f), selected = s.panel == R5Panel.SHUTTER)
        }
        HorizontalDivider(color = R5Line)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            listOf(R5Mode.DIRECT to "直出", R5Mode.ROLL to "整卷").forEach { (mode, title) ->
                TextButton(onClick = { a.selectMode(mode) }, enabled = !s.busy,
                    colors = ButtonDefaults.textButtonColors(contentColor = if (s.mode == mode) R5Amber else R5Muted),
                    modifier = Modifier.heightIn(min = 48.dp)
                        .semantics { contentDescription = if (s.mode == mode) "$title，已選" else title }) {
                    Text(title, fontWeight = if (s.mode == mode) FontWeight.Bold else FontWeight.Normal)
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (s.mode == R5Mode.ROLL) TextButton(
                    onClick = { a.openPanel(R5Panel.ROLL) }, enabled = !s.busy,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = s.rollLabel ?: "選擇拍攝卷" }
                ) { Text(s.rollCount ?: "選卷", color = R5Amber, fontSize = 11.sp, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 78.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Surface(onClick = a.review, enabled = s.hasPreviousPhoto && !s.busy,
                    modifier = Modifier.size(54.dp).semantics { contentDescription = "檢視上一張" },
                    shape = RoundedCornerShape(9.dp), color = R5Surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, R5Line)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { thumb() }
                }
            }
            Surface(onClick = a.shoot, enabled = s.shootEnabled && !s.busy,
                modifier = Modifier.size(72.dp).semantics { contentDescription = "拍攝" },
                shape = CircleShape, color = R5Bg, border = androidx.compose.foundation.BorderStroke(2.dp, R5Ink)) {
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(56.dp).background(if (s.shootEnabled && !s.busy) R5Ink else R5Line, CircleShape))
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                IconButton(onClick = a.flip, enabled = s.canFlip && !s.busy,
                    modifier = Modifier.size(48.dp).border(1.dp, R5Line, CircleShape)) {
                    Icon(Icons.Default.Refresh, "切換前後相機", tint = R5Ink)
                }
            }
        }
    }
}

@Composable fun R5DarkroomHeader(
    engineLabel: String, busy: Boolean, back: () -> Unit, toggleEngine: () -> Unit,
    share: () -> Unit, modifier: Modifier = Modifier
) {
    Row(modifier.fillMaxWidth().heightIn(min = 54.dp).background(R5Bg),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.ArrowBack, "返回取景", tint = R5Ink) }
        Text("暗房 · 檢視", Modifier.weight(1f), maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis, fontSize = 16.sp, color = R5Ink, fontWeight = FontWeight.SemiBold)
        TextButton(onClick = toggleEngine, enabled = !busy,
            modifier = Modifier.heightIn(min = 48.dp)) {
            Text(engineLabel, maxLines = 1, fontSize = 11.sp, color = R5Jade)
        }
        IconButton(onClick = share, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Share, "分享或匯出", tint = R5Ink)
        }
    }
}

// G2：EV 滑桿／歸零／點測光 與 閃燈 OFF/AUTO/ON／常亮 從 R5Controls 抽出，
// 改由 R5Panel.EXPOSURE 面板呼叫；取景器只剩鏡頭 rail、必要控制與快門。
@Composable
fun R5ExposureStrip(
    state: R5ChromeState,
    actions: R5ChromeActions,
    modifier: Modifier = Modifier
) {
    val s = state
    val a = actions
    Column(modifier.fillMaxWidth()) {
        // vc91：曝光入口——EV 滑桿／歸零與點測光明確分開，不把測光當成已確認 EV。
        s.evControl?.let { ev ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    ev.label,
                    color = if (ev.failed) R5Amber else R5Muted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = "曝光補償：${ev.label}" }
                )
                ev.blockedReason?.let { blocked ->
                    Text(blocked, color = R5Amber, fontSize = 10.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { a.requestEv(ev.sliderValue - ev.step) },
                        enabled = ev.enabled && ev.sliderValue > ev.min + 0.001f,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = "降低曝光補償" }
                    ) { Text("−") }
                    Slider(
                        value = ev.sliderValue.coerceIn(ev.min, ev.max),
                        onValueChange = { a.requestEv(it) },
                        valueRange = ev.min..ev.max,
                        enabled = ev.enabled,
                        modifier = Modifier.weight(1f)
                            .semantics { contentDescription = "曝光補償滑桿，要求 ${ev.sliderValue} EV" }
                    )
                    TextButton(
                        onClick = { a.requestEv(ev.sliderValue + ev.step) },
                        enabled = ev.enabled && ev.sliderValue < ev.max - 0.001f,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = "提高曝光補償" }
                    ) { Text("+") }
                    TextButton(
                        onClick = a.resetEv,
                        enabled = ev.resetEnabled,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .semantics { contentDescription = "曝光補償歸零" }
                    ) { Text("歸零", fontSize = 11.sp) }
                }
                TextButton(
                    onClick = a.toggleAeLock,
                    enabled = ev.meteringEnabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .semantics { contentDescription = ev.meteringLabel }
                ) {
                    Text(
                        ev.meteringLabel,
                        color = if (ev.meteringLocked) R5Jade else R5Muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        // vc91：閃燈 OFF/AUTO/ON 與常亮 ON/OFF 是兩個獨立按鈕，不藏在 EV 文字面板。
        s.flashTorch?.let { ft ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // vc91：OFF / AUTO / ON 三顆直接按鈕，各自指定目標模式；
                // 是否真的確認仍只由 flashConfirmedMode 回讀決定。
                listOf(
                    FlashMode.OFF to "關",
                    FlashMode.AUTO to "自動",
                    FlashMode.ON to "開"
                ).forEach { (mode, label) ->
                    val selected = if (ft.flashConfirmedMode >= 0)
                        ft.flashConfirmedMode == mode.toCameraXValue()
                    else
                        ft.flashRequestedMode == mode.toCameraXValue()
                    TextButton(
                        onClick = { a.setFlashMode(mode.toCameraXValue()) },
                        enabled = ft.flashEnabled,
                        modifier = Modifier.heightIn(min = 48.dp)
                            .semantics {
                                contentDescription = if (selected) "閃燈 $label，已選" else "閃燈 $label"
                            }
                    ) {
                        Text(
                            label,
                            color = if (selected) R5Jade else R5Muted,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    ft.flashLabel,
                    color = if (ft.flashConfirmed) R5Jade else R5Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(
                    onClick = a.toggleTorch,
                    enabled = ft.torchEnabled,
                    modifier = Modifier.heightIn(min = 48.dp)
                        .semantics { contentDescription = "常亮補光：${ft.torchLabel}" }
                ) {
                    Text(
                        ft.torchLabel,
                        color = if (ft.torchOn) R5Jade else R5Muted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
