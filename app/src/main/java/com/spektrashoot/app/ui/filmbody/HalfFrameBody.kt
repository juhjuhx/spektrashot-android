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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * PTC-FILM-FAMILY-02 r1 · F02 HF135 — 半格機身（Pentax-style 輕巧窄身）。
 *
 * 與 RangefinderBody（旁軸，寬身，上視窗）不同：
 *  * 窄小輕便機身、直式取景窗（直握為直 18×24 窗，橫握由呼叫端旋轉）。
 * * 輸片行程更短（半格：每次前進 18mm，而非 24mm），由 visuals.windProgress 表達。
 * * 純繪製＋命中層，不含相機／資料邏輯。
 * * 不使用第三方機身圖、商標或品牌素材；全部程式繪製。
 */

object HfBodyLayout {
    // 直握：取景窗在上（直窗），機構在下；較窄，方便單手直握。
    val shell     = Rect(0.04f, 0.02f, 0.96f, 0.98f)
    val backDoor  = Rect(0.10f, 0.10f, 0.90f, 0.60f)
    val latch     = Rect(0.88f, 0.16f, 0.96f, 0.26f)
    val cartridge = Rect(0.12f, 0.18f, 0.34f, 0.58f)
    val spool     = Rect(0.66f, 0.18f, 0.88f, 0.58f)
    val leader    = Rect(0.34f, 0.30f, 0.66f, 0.38f)
    val advance   = Rect(0.04f, 0.68f, 0.28f, 0.80f) // 較短行程
    val shutter   = Rect(0.72f, 0.66f, 0.94f, 0.82f) // 較小快門鈕
    val dial      = Rect(0.30f, 0.66f, 0.68f, 0.82f) // 較小EV輪
    val counter   = Rect(0.60f, 0.84f, 0.98f, 0.96f)
    val finder    = Rect(0.10f, 0.04f, 0.40f, 0.20f)   // 直式小視窗

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

data class HfBodyPalette(
    val paint: Color = Color(0xFF2A2B2D),
    val paintEdge: Color = Color(0xFF3A3C3F),
    val leather: Color = Color(0xFF333132),
    val metal: Color = Color(0xFFC9D0D6),
    val metalDark: Color = Color(0xFF7E8286),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFB9A06D),
    val bay: Color = Color(0xFF0C0C0D),
    val filmBase: Color = Color(0xFF6B4A2F),
)

object HfBodyPaletteDefaults {
    val chrome = HfBodyPalette()
}

@Composable
fun HalfFrameBody(
    visuals: FilmBodyVisuals,
    palette: HfBodyPalette,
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
    Box(modifier.semantics { contentDescription = "半格機身" }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(enabled, visuals.doorOpen) {
                detectTapGestures { p ->
                    if (!enabled) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    when {
                        HfBodyLayout.hit(HfBodyLayout.backDoor, p, w, h) && visuals.doorOpen < 0.5f -> onUnlock()
                        HfBodyLayout.hit(HfBodyLayout.backDoor, p, w, h) -> onLatch()
                        HfBodyLayout.hit(HfBodyLayout.cartridge, p, w, h) && visuals.doorOpen > 0.5f -> onSeat()
                        HfBodyLayout.hit(HfBodyLayout.leader, p, w, h) && visuals.doorOpen > 0.5f -> onThread()
                        HfBodyLayout.hit(HfBodyLayout.advance, p, w, h) -> onWind()
                        HfBodyLayout.hit(HfBodyLayout.shutter, p, w, h) -> onShutter()
                        HfBodyLayout.hit(HfBodyLayout.dial, p, w, h) -> {
                            val dir = if (p.x > HfBodyLayout.dial.center.x * w) 1 else -1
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
        ) { drawBody(visuals, palette, motion) }
    }
}

private fun DrawScope.drawBody(v: FilmBodyVisuals, p: HfBodyPalette, motion: Boolean) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 機身外殼：窄小輕便，黑漆金屬。
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint, p.paint)),
        topLeft = Offset(x(HfBodyLayout.shell.left), y(HfBodyLayout.shell.top)),
        size = Size(x(HfBodyLayout.shell.width), y(HfBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.025f, h * 0.015f),
    )
    drawRoundRect(
        color = p.metalDark, topLeft = Offset(x(HfBodyLayout.shell.left), y(HfBodyLayout.shell.top)),
        size = Size(x(HfBodyLayout.shell.width), y(HfBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.025f, h * 0.015f), style = Stroke(w * 0.002f),
    )

    // 背蓋：左鉸鏈向右掀開。
    val door = r(HfBodyLayout.backDoor)
    val swing = v.doorOpen.coerceIn(0f, 1f)
    rotate(degrees = -62f * swing, pivot = Offset(door.left, door.center.y)) {
        drawRoundRect(
            color = p.leather, topLeft = door.topLeft, size = door.size,
            cornerRadius = CornerRadius(w * 0.012f, h * 0.008f),
        )
        var i = 0
        while (i < 20) {
            val ox = door.left + i * door.width / 20f
            drawLine(
                p.paintEdge.copy(alpha = 0.5f),
                Offset(ox, door.top + 4.dp.toPx()), Offset(ox, door.bottom - 4.dp.toPx()),
                strokeWidth = 0.8.dp.toPx(),
            )
            i++
        }
        drawLine(p.metalDark, Offset(door.left + door.width * 0.12f, door.center.y),
            Offset(door.left + door.width * 0.42f, door.center.y), 1.dp.toPx())
    }

    // 暗盒空腔：開背時可見。
    if (swing > 0.05f) {
        drawRoundRect(
            color = p.bay,
            topLeft = Offset(door.left + door.width * 0.02f, door.top + door.height * 0.02f),
            size = Size(door.width * 0.96f, door.height * 0.96f),
            cornerRadius = CornerRadius(w * 0.008f, h * 0.006f),
        )
        val sp = r(HfBodyLayout.spool)
        drawCircle(p.metalDark, sp.width / 2f, sp.center, style = Stroke(w * 0.006f))
        drawLine(p.metal, Offset(sp.center.x, sp.top + sp.height * 0.25f),
            Offset(sp.center.x, sp.bottom - sp.height * 0.25f), w * 0.004f)
        rotate(degrees = 360f * v.rewindSpin, pivot = sp.center) {
            drawLine(p.metal, Offset(sp.left + sp.width * 0.2f, sp.center.y),
                Offset(sp.right - sp.width * 0.2f, sp.center.y), w * 0.003f)
        }
    }

    // 暗盒：關閉時遮蓋暗盒口（皮革面板）。
    if (swing < 0.95f && v.doorOpen < 0.5f) {
        drawRoundRect(
            color = p.paint, topLeft = Offset(x(HfBodyLayout.cartridge.left), y(HfBodyLayout.cartridge.top)),
            size = Size(x(HfBodyLayout.cartridge.width), y(HfBodyLayout.cartridge.height)),
            cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
        )
    }

    // 收片軸標記
    drawCircle(
        color = p.metalDark,
        radius = x(HfBodyLayout.spool.width / 2f),
        center = Offset(x(HfBodyLayout.spool.center.x), y(HfBodyLayout.spool.center.y)),
        style = Stroke(w * 0.004f),
    )

    // 快門、EV輪、撥桿：半格機身皆較小
    drawCircle(
        color = p.metalDark,
        radius = x(HfBodyLayout.shutter.width / 2f),
        center = Offset(x(HfBodyLayout.shutter.center.x), y(HfBodyLayout.shutter.center.y)),
        style = Stroke(w * 0.005f),
    )
    drawCircle(
        color = p.metalDark,
        radius = x(HfBodyLayout.dial.height / 2f),
        center = Offset(x(HfBodyLayout.dial.center.x), y(HfBodyLayout.dial.center.y)),
        style = Stroke(w * 0.004f),
    )
    drawRoundRect(
        color = p.metalDark,
        topLeft = Offset(x(HfBodyLayout.advance.left), y(HfBodyLayout.advance.top)),
        size = Size(x(HfBodyLayout.advance.width), y(HfBodyLayout.advance.height)),
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )

    // 取景窗：直式小視窗（直握 18×24，橫換由呼叫端旋轉整體）。
    val finder = r(HfBodyLayout.finder)
    drawRoundRect(
        color = Color.Black, topLeft = finder.topLeft, size = finder.size,
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )
    drawRoundRect(
        color = p.engrave.copy(alpha = 0.7f),
        topLeft = Offset(finder.left + finder.width * 0.05f, finder.top + finder.height * 0.05f),
        size = Size(finder.width * 0.9f, finder.height * 0.9f),
        cornerRadius = CornerRadius(w * 0.005f, h * 0.005f),
    )
}
