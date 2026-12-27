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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * PTC-FILM-MECHANISM-01 — 原創 135 旁軸機身（Graphite）。
 *
 * 這是純繪製＋命中層，不含任何相機／資料邏輯：
 *  * 分件：機身外殼、背蓋、鎖扣、暗盒、片頭、收片軸、撥桿、快門、刻度輪、固定指標。
 *  * 所有部件共用 [BodyLayout] 的 normalized 座標（0..1），繪圖、命中、語意、動畫
 *    使用同一份 anchor，不會出現「圖在那裡但點不到」。
 *  * 視覺位移由 [FilmBodyVisuals] 驅動（0..1 進度），動畫只改變姿態，不改變命中區。
 *  * 不使用任何第三方機身圖、商標或品牌素材；全部由程式繪製。
 *
 * 減少動態（motion=false）時所有進度直接跳終點，功能完全相同。
 */

/** 共享 normalized 佈局：繪圖、命中、語意共用。 */
object BodyLayout {
    // 直握：取景窗在上，機構在下。橫握由呼叫端旋轉整個機身。
    val shell = Rect(0.02f, 0.02f, 0.98f, 0.98f)
    val backDoor = Rect(0.08f, 0.10f, 0.92f, 0.62f)
    val latch = Rect(0.86f, 0.16f, 0.95f, 0.26f)
    val cartridge = Rect(0.12f, 0.16f, 0.30f, 0.56f)
    val spool = Rect(0.70f, 0.16f, 0.88f, 0.56f)
    val leader = Rect(0.30f, 0.30f, 0.70f, 0.38f)
    val advance = Rect(0.04f, 0.66f, 0.24f, 0.78f)
    val shutter = Rect(0.70f, 0.64f, 0.94f, 0.80f)
    val dial = Rect(0.26f, 0.64f, 0.66f, 0.80f)
    val counter = Rect(0.62f, 0.86f, 0.98f, 0.96f)
    val finder = Rect(0.10f, 0.06f, 0.62f, 0.20f)

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

/** 機身姿態：全部 0..1，由狀態機 + 動畫提供。 */
data class FilmBodyVisuals(
    val doorOpen: Float = 0f,
    val cartridgeIn: Float = 0f,
    val leaderPulled: Float = 0f,
    val latchTurned: Float = 0f,
    val cocked: Float = 0f,
    val shutterPressed: Float = 0f,
    val windProgress: Float = 0f,
    val rewindSpin: Float = 0f,
    val counterValue: Int = 0,
    val capacity: Int = 36,
)

/** 機身配色（Graphite 機身：黑漆金屬 + 白漆刻度）。 */
data class BodyPalette(
    val paint: Color = Color(0xFF1A1B1D),
    val paintEdge: Color = Color(0xFF2A2C2F),
    val leather: Color = Color(0xFF232122),
    val metal: Color = Color(0xFFB9BCC0),
    val metalDark: Color = Color(0xFF6E7276),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFC9A56D),
    val bay: Color = Color(0xFF0C0C0D),
    val filmBase: Color = Color(0xFF6B4A2F),
)

object BodyPaletteDefaults {
    val graphite = BodyPalette()
}

/**
 * 機身。`enabled` 為 false 時僅顯示（例如 busy），仍保留全部語意節點。
 */
@Composable
fun RangefinderBody(
    visuals: FilmBodyVisuals,
    palette: BodyPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motion: Boolean = true,
    onUnlock: () -> Unit = {},
    onSeat: () -> Unit = {},
    onThread: () -> Unit = {},
    onLatch: () -> Unit = {},
    onWind: () -> Unit = {},
    onShutter: () -> Unit = {},
    onDialTurn: (Int) -> Unit = {},
) {
    var dialAccum by remember { mutableFloatStateOf(0f) }
    var dialStops by remember { mutableFloatStateOf(0f) }
    Box(modifier.semantics { contentDescription = "旁軸機身" }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(enabled, visuals.doorOpen) {
                detectTapGestures { p ->
                    if (!enabled) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    when {
                        BodyLayout.hit(BodyLayout.latch, p, w, h) && visuals.doorOpen < 0.5f -> onUnlock()
                        BodyLayout.hit(BodyLayout.latch, p, w, h) -> onLatch()
                        BodyLayout.hit(BodyLayout.cartridge, p, w, h) && visuals.doorOpen > 0.5f -> onSeat()
                        BodyLayout.hit(BodyLayout.leader, p, w, h) && visuals.doorOpen > 0.5f -> onThread()
                        BodyLayout.hit(BodyLayout.advance, p, w, h) -> onWind()
                        BodyLayout.hit(BodyLayout.shutter, p, w, h) -> onShutter()
                        BodyLayout.hit(BodyLayout.dial, p, w, h) -> {
                            val dir = if (p.x > BodyLayout.dial.center.x * w) 1 else -1
                            onDialTurn(dir)
                        }
                    }
                }
            }.pointerInput(enabled) {
                // 刻度輪：水平拖動逐格旋轉。只回報「跨格」的整數差，
                // 同一格內移動不重播（限頻由音效層負責）。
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
        ) { drawBody(visuals, palette, motion) }
    }
}

private fun DrawScope.drawBody(v: FilmBodyVisuals, p: BodyPalette, motion: Boolean) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 機身外殼：黑漆金屬，邊緣高光不用模糊陰影掩飾輪廓。
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(p.paintEdge, p.paint, p.paint)
        ),
        topLeft = Offset(x(BodyLayout.shell.left), y(BodyLayout.shell.top)),
        size = Size(x(BodyLayout.shell.width), y(BodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.035f, h * 0.02f)
    )
    drawRoundRect(
        color = p.metalDark, topLeft = Offset(x(BodyLayout.shell.left), y(BodyLayout.shell.top)),
        size = Size(x(BodyLayout.shell.width), y(BodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.035f, h * 0.02f), style = Stroke(w * 0.0025f)
    )

    // 背蓋：鉸鏈在左側，向右掀開（非側開門）。
    val door = r(BodyLayout.backDoor)
    val swing = v.doorOpen.coerceIn(0f, 1f)
    rotate(degrees = -62f * swing, pivot = Offset(door.left, door.center.y)) {
        drawRoundRect(
            color = p.leather, topLeft = door.topLeft,
            size = door.size, cornerRadius = CornerRadius(w * 0.012f, h * 0.008f)
        )
        // 皮紋：細密斜線，不用模糊掩飾。
        var i = 0
        while (i < 26) {
            val ox = door.left + i * door.width / 26f
            drawLine(
                p.paintEdge.copy(alpha = 0.5f),
                Offset(ox, door.top + 4.dp.toPx()), Offset(ox, door.bottom - 4.dp.toPx()),
                strokeWidth = 0.8.dp.toPx()
            )
            i++
        }
        // 背蓋上的「無品牌」銘牌線，只畫刻線，不放任何商標。
        drawLine(p.metalDark, Offset(door.left + door.width * 0.12f, door.center.y),
            Offset(door.left + door.width * 0.42f, door.center.y), 1.dp.toPx())
    }

    // 暗盒空腔：開背時可見，深黑。
    if (swing > 0.05f) {
        drawRoundRect(
            color = p.bay, topLeft = Offset(door.left + door.width * 0.02f, door.top + door.height * 0.02f),
            size = Size(door.width * 0.96f, door.height * 0.96f),
            cornerRadius = CornerRadius(w * 0.008f, h * 0.006f)
        )
        // 收片軸
        val sp = r(BodyLayout.spool)
        drawCircle(p.metalDark, sp.width / 2f, sp.center, style = Stroke(w * 0.006f))
        drawLine(p.metal, Offset(sp.center.x, sp.top + sp.height * 0.25f),
            Offset(sp.center.x, sp.bottom - sp.height * 0.25f), w * 0.004f)
        rotate(degrees = 360f * v.rewindSpin, pivot = sp.center) {
            drawLine(p.metal, Offset(sp.left + sp.width * 0.2f, sp.center.y),
                Offset(sp.right - sp.width * 0.2f, sp.center.y), w * 0.003f)
        }
        // 暗盒（已插入時顯示卷身）
        val cart = r(BodyLayout.cartridge)
        if (v.cartridgeIn > 0.02f) {
            val dy = (1f - v.cartridgeIn.coerceIn(0f, 1f)) * cart.height * -0.6f
            drawRoundRect(
                color = p.filmBase, topLeft = Offset(cart.left, cart.top + dy),
                size = Size(cart.width, cart.height), cornerRadius = CornerRadius(w * 0.006f, h * 0.004f)
            )
            drawRoundRect(
                color = p.metal, topLeft = Offset(cart.left, cart.top + dy),
                size = Size(cart.width, cart.height * 0.16f),
                cornerRadius = CornerRadius(w * 0.004f, h * 0.003f)
            )
        }
        // 片頭：從暗盒拖到收片軸
        if (v.leaderPulled > 0.02f) {
            val start = Offset(cart.right, cart.top + cart.height * 0.62f)
            val end = Offset(
                start.x + (sp.left + sp.width * 0.35f - start.x) * v.leaderPulled.coerceIn(0f, 1f),
                start.y
            )
            drawLine(p.filmBase, start, end, h * 0.022f)
            drawLine(p.accent.copy(alpha = 0.7f), start, end, 1.dp.toPx())
        }
    }

    // 鎖扣：旋轉 90° 表示解扣。
    val la = r(BodyLayout.latch)
    rotate(degrees = 90f * v.latchTurned.coerceIn(0f, 1f), pivot = la.center) {
        drawRoundRect(
            color = p.metal, topLeft = la.topLeft, size = la.size,
            cornerRadius = CornerRadius(w * 0.008f, h * 0.006f)
        )
        drawLine(p.paint, Offset(la.center.x, la.top + la.height * 0.25f),
            Offset(la.center.x, la.bottom - la.height * 0.25f), w * 0.004f)
    }

    // 撥桿：以支點旋轉，行程由 windProgress 表示。
    val ad = r(BodyLayout.advance)
    rotate(degrees = -34f * v.windProgress.coerceIn(0f, 1f), pivot = Offset(ad.left + ad.width * 0.2f, ad.center.y)) {
        drawRoundRect(
            color = p.metal, topLeft = ad.topLeft, size = ad.size,
            cornerRadius = CornerRadius(ad.width * 0.5f, ad.height * 0.5f)
        )
        drawLine(p.paint, Offset(ad.left + ad.width * 0.2f, ad.center.y),
            Offset(ad.right - ad.width * 0.1f, ad.center.y), ad.height * 0.28f)
    }

    // 快門鈕：按下時下沉。
    val sh = r(BodyLayout.shutter)
    val sink = 2.2f * v.shutterPressed.coerceIn(0f, 1f) * h * 0.004f
    drawCircle(p.metalDark, sh.height * 0.42f, Offset(sh.center.x, sh.center.y + sink))
    drawCircle(p.metal, sh.height * 0.36f, Offset(sh.center.x, sh.center.y + sink))
    drawCircle(p.paint, sh.height * 0.12f, Offset(sh.center.x, sh.center.y + sink))
    // 快門線：解扣後若未上弦顯示紅線
    if (v.cocked < 0.5f) {
        drawCircle(p.accent, sh.height * 0.08f, Offset(sh.right - sh.width * 0.08f, sh.top + sh.height * 0.12f))
    }

    // 刻度輪：固定白指標 + 可動刻度。
    val dl = r(BodyLayout.dial)
    drawRoundRect(
        color = p.paintEdge, topLeft = dl.topLeft, size = dl.size,
        cornerRadius = CornerRadius(dl.height * 0.18f, dl.height * 0.18f)
    )
    var k = 0
    while (k <= 18) {
        val cx = dl.left + dl.width * k / 18f
        val major = k % 3 == 0
        drawLine(
            if (major) p.engrave else p.metalDark,
            Offset(cx, if (major) dl.top + dl.height * 0.22f else dl.top + dl.height * 0.38f),
            Offset(cx, dl.bottom - dl.height * 0.22f), if (major) 1.6.dp.toPx() else 1.dp.toPx()
        )
        k++
    }
    // 固定白指標
    drawLine(p.accent, Offset(dl.center.x, dl.top - dl.height * 0.10f),
        Offset(dl.center.x, dl.top + dl.height * 0.14f), 2.4.dp.toPx())

    // 卷窗／計數：顯示當前卷與格號。
    val c = r(BodyLayout.counter)
    drawRoundRect(
        color = p.paintEdge, topLeft = c.topLeft, size = c.size,
        cornerRadius = CornerRadius(c.height * 0.3f, c.height * 0.3f)
    )
    if (v.capacity > 0) {
        val frac = v.counterValue.toFloat() / v.capacity
        drawRect(
            p.accent, Offset(c.left + c.width * 0.04f, c.top + c.height * 0.62f),
            Size(c.width * 0.92f * frac.coerceIn(0f, 1f), c.height * 0.24f)
        )
    }

    // 取景窗（外框）：實際畫面由呼叫端以 PreviewView 疊在同一 anchor。
    val f = r(BodyLayout.finder)
    drawRoundRect(
        color = p.paintEdge, topLeft = f.topLeft, size = f.size,
        cornerRadius = CornerRadius(w * 0.01f, h * 0.006f)
    )
    val arm = minOf(f.width, f.height) * 0.18f
    val path = Path().apply {
        moveTo(f.left, f.top + arm); lineTo(f.left, f.top); lineTo(f.left + arm, f.top)
        moveTo(f.right - arm, f.top); lineTo(f.right, f.top); lineTo(f.right, f.top + arm)
        moveTo(f.right, f.bottom - arm); lineTo(f.right, f.bottom); lineTo(f.right - arm, f.bottom)
        moveTo(f.left + arm, f.bottom); lineTo(f.left, f.bottom); lineTo(f.left, f.bottom - arm)
    }
    drawPath(path, p.engrave, style = Stroke(1.6.dp.toPx()))
}
