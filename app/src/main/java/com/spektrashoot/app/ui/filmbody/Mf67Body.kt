package com.spektrashoot.app.ui.filmbody

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * PTC-FILM-FAMILY-02 r1 · F04 MF67 — 120 中片幅機身。
 *
 * 與 135（RF/HF/SLR）完全不同：
 *  * 供片軸／收片軸兩邊（左供片、右收片），紙背（backing paper）起始線。
 *  * 裝片儀式 120 獨有：Open→SeatSupply→ThreadBacking→AlignStart→Close→WindTo1→Ready。
 *  * 大機身、正面突出取景、較大輪鈕。
 *  * 純 Kotlin reducer（[Mf120Mechanism]）+ 純繪製機身（[Mf67Body]），不含相機／資料邏輯。
 *  * 不使用第三方機身圖、商標或品牌素材。
 */

/** 120 裝片儀式狀態（純 Kotlin，無 android import）。 */
enum class Mf120Bay {
    /** 背蓋合上並上鎖。 */
    Closed,
    /** 背蓋開啟，供片暗盒為空。 */
    Open,
    /** 供片軸已落座（尚未拉紙背）。 */
    SupplySeated,
    /** 紙背已拉到收片軸。 */
    BackingThreaded,
    /** 紙背起始線已對齊。 */
    StartAligned,
    /** 已合蓋，尚未上弦到第 1 格。 */
    ClosedTo1,
    /** 已上弦到第 1 格，可拍。 */
    Ready,
}

data class Mf120State(
    val bay: Mf120Bay = Mf120Bay.Closed,
    /** 已裝入的 120 卷；null = 空機。 */
    val rollId: String? = null,
    /** 10 格卷的已拍格數（1-based ready 後為 0）。 */
    val exposedCount: Int = 0,
    /** 卷容量（120_6x7_10 = 10）。 */
    val capacity: Int = 10,
    val hint: String? = null,
)

object Mf120Mechanism {
    const val HINT_NEED_ROLL = "供片軸是空的：先選一卷 120 再裝入"
    const val HINT_NOT_SEATED = "先落座供片軸"
    const val HINT_NOT_THREADED = "紙背還沒拉到收片軸"
    const val HINT_NOT_ALIGNED = "起始線還沒對齊"

    /** 開背解扣。 */
    fun open(s: Mf120State): Mf120State = when (s.bay) {
        Mf120Bay.Closed -> s.copy(bay = Mf120Bay.Open, hint = null)
        else -> s
    }

    /** 供片軸落座：必須先開背且指定卷。 */
    fun seatSupply(s: Mf120State, rollId: String?): Mf120State = when {
        s.bay != Mf120Bay.Open -> s.copy(hint = HINT_NOT_SEATED)
        rollId.isNullOrBlank() -> s.copy(hint = HINT_NEED_ROLL)
        else -> s.copy(bay = Mf120Bay.SupplySeated, rollId = rollId, hint = null)
    }

    /** 拉紙背過收片軸。 */
    fun threadBacking(s: Mf120State): Mf120State = when (s.bay) {
        Mf120Bay.SupplySeated -> s.copy(bay = Mf120Bay.BackingThreaded, hint = null)
        Mf120Bay.Open -> s.copy(hint = HINT_NOT_SEATED)
        else -> s
    }

    /** 對齊紙背起始線。 */
    fun alignStart(s: Mf120State): Mf120State = when (s.bay) {
        Mf120Bay.BackingThreaded -> s.copy(bay = Mf120Bay.StartAligned, hint = null)
        Mf120Bay.SupplySeated -> s.copy(hint = HINT_NOT_THREADED)
        else -> s
    }

    /** 合蓋 → 待上弦到第 1 格。 */
    fun close(s: Mf120State): Mf120State = when (s.bay) {
        Mf120Bay.StartAligned -> s.copy(bay = Mf120Bay.ClosedTo1, hint = null)
        Mf120Bay.BackingThreaded -> s.copy(hint = HINT_NOT_ALIGNED)
        else -> s
    }

    /** 上弦到第 1 格（可拍）。 */
    fun windTo1(s: Mf120State): Mf120State = when (s.bay) {
        Mf120Bay.ClosedTo1 -> s.copy(bay = Mf120Bay.Ready, hint = null)
        Mf120Bay.StartAligned -> s.copy(hint = HINT_NOT_ALIGNED)
        else -> s
    }

    /** 過片：拍完一格，進下一格。 */
    fun advance(s: Mf120State): Mf120State = when {
        s.bay != Mf120Bay.Ready -> s
        s.exposedCount >= s.capacity -> s.copy(hint = "本卷已拍完：請回卷")
        else -> s.copy(exposedCount = s.exposedCount + 1, hint = null)
    }

    /** 回卷＝封卷，不是刪除。 */
    fun rewind(s: Mf120State): Mf120State =
        s.copy(bay = Mf120Bay.Closed, hint = null)

    /** 半途放棄：回到合蓋空機，不新增空卷、不動任何底片。 */
    fun abandon(s: Mf120State): Mf120State =
        if (s.bay == Mf120Bay.Closed) s else Mf120State()
}

object Mf67Layout {
    // 120 中片幅：較大機身、兩邊軸。
    val shell     = Rect(0.02f, 0.02f, 0.98f, 0.98f)
    val frontBulge = Rect(0.30f, 0.02f, 0.70f, 0.12f) // 正面突出取景
    val backDoor  = Rect(0.06f, 0.12f, 0.94f, 0.62f)
    val supplySpool = Rect(0.08f, 0.20f, 0.26f, 0.56f) // 左供片軸
    val takeupSpool = Rect(0.74f, 0.20f, 0.92f, 0.56f) // 右收片軸
    val backing   = Rect(0.26f, 0.30f, 0.74f, 0.38f)    // 紙背
    val startLine = Rect(0.44f, 0.56f, 0.56f, 0.62f)     // 起始線對齊
    val advance   = Rect(0.04f, 0.66f, 0.24f, 0.78f)
    val shutter   = Rect(0.74f, 0.64f, 0.96f, 0.80f)
    val dial      = Rect(0.30f, 0.64f, 0.70f, 0.80f)    // 較大輪鈕
    val counter   = Rect(0.62f, 0.84f, 0.98f, 0.96f)
    val finder    = Rect(0.34f, 0.02f, 0.66f, 0.10f)

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

data class Mf67Palette(
    val paint: Color = Color(0xFF1A1B1D),
    val paintEdge: Color = Color(0xFF2A2D33),
    val leather: Color = Color(0xFF232529),
    val metal: Color = Color(0xFFB9BCC0),
    val metalDark: Color = Color(0xFF6A6E73),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFC9A56D),
    val bay: Color = Color(0xFF0C0C0D),
    val paper: Color = Color(0xFFD8CFB8), // 紙背
    val backingPaper: Color = Color(0xFFB8A878),
)

object Mf67PaletteDefaults {
    val black = Mf67Palette()
}

@Composable
fun Mf67Body(
    mfState: Mf120State,
    visuals: FilmBodyVisuals,
    palette: Mf67Palette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motion: Boolean = true,
    onOpen: () -> Unit = {},
    onSeatSupply: () -> Unit = {},
    onThreadBacking: () -> Unit = {},
    onAlignStart: () -> Unit = {},
    onClose: () -> Unit = {},
    onWindTo1: () -> Unit = {},
    onAdvance: () -> Unit = {},
    onShutter: () -> Unit = {},
    onDialTurn: (Int) -> Unit = {},
) {
    var dialAccum by remember { mutableFloatStateOf(0f) }
    var dialStops by remember { mutableFloatStateOf(0f) }
    Box(modifier.semantics { contentDescription = "中片幅 120 機身" }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(enabled, mfState.bay) {
                detectTapGestures { p ->
                    if (!enabled) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    when {
                        Mf67Layout.hit(Mf67Layout.backDoor, p, w, h) && mfState.bay == Mf120Bay.Closed -> onOpen()
                        Mf67Layout.hit(Mf67Layout.supplySpool, p, w, h) && mfState.bay == Mf120Bay.Open -> onSeatSupply()
                        Mf67Layout.hit(Mf67Layout.backing, p, w, h) && mfState.bay == Mf120Bay.SupplySeated -> onThreadBacking()
                        Mf67Layout.hit(Mf67Layout.startLine, p, w, h) && mfState.bay == Mf120Bay.BackingThreaded -> onAlignStart()
                        Mf67Layout.hit(Mf67Layout.backDoor, p, w, h) && mfState.bay == Mf120Bay.StartAligned -> onClose()
                        Mf67Layout.hit(Mf67Layout.advance, p, w, h) -> {
                            if (mfState.bay == Mf120Bay.ClosedTo1) onWindTo1()
                            else onAdvance()
                        }
                        Mf67Layout.hit(Mf67Layout.shutter, p, w, h) -> onShutter()
                        Mf67Layout.hit(Mf67Layout.dial, p, w, h) -> {
                            val dir = if (p.x > Mf67Layout.dial.center.x * w) 1 else -1
                            onDialTurn(dir)
                        }
                    }
                }
            }.pointerInput(enabled) {
                detectHorizontalDragGestures(
                    onDragStart = { dialAccum = 0f; dialStops = 0f },
                    onDragEnd = { dialAccum = 0f; dialStops = 0f }
                ) { change, dragAmount ->
                    if (!enabled) return@detectHorizontalDragGestures
                    change.consume()
                    dialAccum += dragAmount
                    val stops = (dialAccum / 30f).toInt()
                    if (stops != dialStops.toInt()) {
                        onDialTurn(stops - dialStops.toInt())
                        dialStops = stops.toFloat()
                    }
                }
            }
        ) { drawMf67(mfState, visuals, palette) }
    }
}

private fun DrawScope.drawMf67(s: Mf120State, v: FilmBodyVisuals, p: Mf67Palette) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 正面突出取景（120 中片幅較大）
    val bulge = r(Mf67Layout.frontBulge)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint)),
        topLeft = bulge.topLeft, size = bulge.size,
        cornerRadius = CornerRadius(w * 0.02f, h * 0.012f),
    )

    // 機身外殼（較大）
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint, p.paint)),
        topLeft = Offset(x(Mf67Layout.shell.left), y(Mf67Layout.shell.top)),
        size = Size(x(Mf67Layout.shell.width), y(Mf67Layout.shell.height)),
        cornerRadius = CornerRadius(w * 0.025f, h * 0.016f),
    )
    drawRoundRect(
        color = p.metalDark, topLeft = Offset(x(Mf67Layout.shell.left), y(Mf67Layout.shell.top)),
        size = Size(x(Mf67Layout.shell.width), y(Mf67Layout.shell.height)),
        cornerRadius = CornerRadius(w * 0.025f, h * 0.016f), style = Stroke(w * 0.002f),
    )

    // 背蓋
    val door = r(Mf67Layout.backDoor)
    val swing = v.doorOpen.coerceIn(0f, 1f)
    rotate(degrees = -62f * swing, pivot = Offset(door.left, door.center.y)) {
        drawRoundRect(
            color = p.leather, topLeft = door.topLeft, size = door.size,
            cornerRadius = CornerRadius(w * 0.012f, h * 0.008f),
        )
    }

    // 暗盒空腔（開背時）：左供片軸、右收片軸。
    if (swing > 0.05f) {
        drawRoundRect(
            color = p.bay, topLeft = Offset(door.left + door.width * 0.02f, door.top + door.height * 0.02f),
            size = Size(door.width * 0.96f, door.height * 0.96f),
            cornerRadius = CornerRadius(w * 0.008f, h * 0.006f),
        )
        val ss = r(Mf67Layout.supplySpool)
        drawCircle(color = p.metalDark, radius = ss.width / 2f, center = ss.center, style = Stroke(w * 0.008f))
        val ts = r(Mf67Layout.takeupSpool)
        drawCircle(color = p.metalDark, radius = ts.width / 2f, center = ts.center, style = Stroke(w * 0.008f))
        // 紙背
        if (s.bay == Mf120Bay.BackingThreaded || s.bay == Mf120Bay.StartAligned || s.bay == Mf120Bay.Ready) {
            drawLine(
                p.backingPaper, Offset(ss.center.x, ss.center.y), Offset(ts.center.x, ts.center.y),
                w * 0.006f,
            )
        }
        // 起始線對齊標記
        if (s.bay == Mf120Bay.StartAligned || s.bay == Mf120Bay.Ready) {
            val sl = r(Mf67Layout.startLine)
            drawLine(p.paper, Offset(sl.center.x, sl.top), Offset(sl.center.x, sl.bottom), w * 0.003f)
        }
    }

    // 輪鈕（較大）
    val dial = r(Mf67Layout.dial)
    drawRoundRect(
        color = p.metalDark, topLeft = dial.topLeft, size = dial.size,
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )
    // 快門
    drawCircle(
        color = p.metalDark,
        radius = x(Mf67Layout.shutter.width / 2f) * 0.5f,
        center = Offset(x(Mf67Layout.shutter.center.x), y(Mf67Layout.shutter.center.y)),
        style = Stroke(w * 0.008f),
    )
    // 過片
    drawRoundRect(
        color = p.metalDark,
        topLeft = Offset(x(Mf67Layout.advance.left), y(Mf67Layout.advance.top)),
        size = Size(x(Mf67Layout.advance.width), y(Mf67Layout.advance.height)),
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )
    // 取景
    val finder = r(Mf67Layout.finder)
    drawRoundRect(
        color = Color.Black, topLeft = finder.topLeft, size = finder.size,
        cornerRadius = CornerRadius(w * 0.006f, h * 0.006f),
    )
}
