package com.spektrashoot.app.ui.components

// R5 presentation seed: move this into app/src/main only when PI binds real
// CameraManager / SpektraShotViewModel state. All data and effects supplied by caller.
// No second camera session, renderer, persistence store, or optimistic capture state.

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val controlNote: String? = null
)
data class R5ChromeActions(
    val openPanel: (R5Panel) -> Unit,
    val dismissPanel: () -> Unit,
    val selectMode: (R5Mode) -> Unit,
    val selectLens: (String) -> Unit,
    val togglePreview: () -> Unit,
    val shoot: () -> Unit,
    val review: () -> Unit,
    val flip: () -> Unit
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
            Box(slot.background(Color.Black).clip(RoundedCornerShape(0.dp))) {
                finder(Modifier.fillMaxSize())
                TextButton(
                    onClick = actions.togglePreview,
                    enabled = !state.busy && state.hasFastPreview,
                    colors = ButtonDefaults.textButtonColors(contentColor = R5Jade),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .heightIn(min = 48.dp)
                        .background(R5Bg.copy(alpha = 0.82f), RoundedCornerShape(5.dp))
                        .semantics { contentDescription = "即時取景：${state.previewLabel}" }
                ) { Text(state.previewLabel, maxLines = 1, fontSize = 11.sp) }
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
        R5Field("機身", s.bodyName, !s.busy, { a.openPanel(R5Panel.BODY) }, Modifier.weight(1f), true)
        Box(Modifier.size(1.dp, 32.dp).background(R5Line))
        R5Field("底片風格", s.filmName, !s.busy, { a.openPanel(R5Panel.STOCK) }, Modifier.weight(1.35f), true)
        IconButton(onClick = { a.openPanel(R5Panel.SETTINGS) }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Settings, "相機設定", tint = R5Ink)
        }
    }
}

@Composable private fun R5Field(label: String, value: String, enabled: Boolean, click: () -> Unit,
                               modifier: Modifier = Modifier, arrow: Boolean = false) {
    Surface(onClick = click, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label：$value" },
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
                        .semantics { contentDescription = stop.description },
                    shape = CircleShape, color = if (stop.confirmed) R5Surface else Color.Transparent,
                    border = if (stop.confirmed) androidx.compose.foundation.BorderStroke(1.dp, R5Amber) else null) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
                        Text(if (stop.pending) "${stop.label} …" else stop.label,
                            maxLines = 1, color = if (stop.confirmed) R5Ink else R5Muted, fontSize = 12.sp)
                    }
                }
            }
            if (s.lensStatus != null) item {
                TextButton(onClick = { a.openPanel(R5Panel.LENS) }) {
                    Text(s.lensStatus, maxLines = 1, overflow = TextOverflow.Ellipsis, color = R5Muted, fontSize = 10.sp)
                }
            }
        }
        HorizontalDivider(color = R5Line)
        if (s.shootReason != null) {
            Text(s.shootReason, color = R5Muted, fontSize = 10.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (s.controlNote != null) {
            Text(s.controlNote, color = R5Amber, fontSize = 10.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = "控制未套用：${s.controlNote}" })
        }
        if (s.previewStatusLine != null) {
            Text(s.previewStatusLine, color = R5Muted, fontSize = 10.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            R5Field("畫幅", s.aspectLabel, !s.busy, { a.openPanel(R5Panel.ASPECT) }, Modifier.weight(1f))
            R5Field("EV", s.evLabel, !s.busy, { a.openPanel(R5Panel.EXPOSURE) }, Modifier.weight(1f))
            R5Field("ISO", s.isoLabel, !s.busy, { a.openPanel(R5Panel.ISO) }, Modifier.weight(1f))
            R5Field("快門", s.shutterLabel, !s.busy, { a.openPanel(R5Panel.SHUTTER) }, Modifier.weight(1f))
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
