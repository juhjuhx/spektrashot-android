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
 * PTC-FILM-FAMILY-02 r1 · F03 SLR135 — 原創單反機身。
 *
 * 與 RangefinderBody（旁軸，平頂，無突起）不同：
 *  * 突起五稜鏡（pentaprism），中央取景窗。
 *  * 較深手柄（深 grip）。
 *  * 快門速度撥輪（dial）+ 鏡頭環（lens ring）。
 *  * 物理指標：速度輪位置與測光讀數由呼叫端傳入。
 *  * 純繪製＋命中層，不含相機／資料邏輯；不使用第三方機身圖或品牌素材。
 *  * 反光鏡黑視覺由呼叫端控制（mirrorBlackout），不在此層阻塞拍攝。
 */

object SlrBodyLayout {
    val shell     = Rect(0.03f, 0.04f, 0.97f, 0.97f)
    val prism     = Rect(0.30f, 0.00f, 0.70f, 0.14f) // 突起五稜鏡
    val backDoor  = Rect(0.08f, 0.16f, 0.92f, 0.60f)
    val latch     = Rect(0.86f, 0.20f, 0.95f, 0.30f)
    val cartridge = Rect(0.12f, 0.22f, 0.30f, 0.56f)
    val spool     = Rect(0.70f, 0.22f, 0.88f, 0.56f)
    val leader    = Rect(0.30f, 0.32f, 0.70f, 0.40f)
    val advance   = Rect(0.04f, 0.66f, 0.22f, 0.76f)
    val shutter   = Rect(0.72f, 0.64f, 0.96f, 0.80f)
    val dial      = Rect(0.28f, 0.64f, 0.68f, 0.78f) // 速度撥輪
    val lensRing  = Rect(0.34f, 0.80f, 0.66f, 0.94f) // 鏡頭環
    val counter   = Rect(0.60f, 0.84f, 0.98f, 0.96f)
    val finder    = Rect(0.32f, 0.02f, 0.68f, 0.12f) // 中央取景
    val grip      = Rect(0.82f, 0.40f, 0.96f, 0.92f) // 深手柄

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

data class SlrBodyPalette(
    val paint: Color = Color(0xFF1C1E22),
    val paintEdge: Color = Color(0xFF2A2D33),
    val leather: Color = Color(0xFF232529),
    val metal: Color = Color(0xFFB9BCC0),
    val metalDark: Color = Color(0xFF6A6E73),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFC9A56D),
    val bay: Color = Color(0xFF0C0C0D),
    val filmBase: Color = Color(0xFF6B4A2F),
    val prismGlass: Color = Color(0xFF2C3A4A),
)

object SlrBodyPaletteDefaults {
    val black = SlrBodyPalette()
}

@Composable
fun SlrBody(
    visuals: FilmBodyVisuals,
    palette: SlrBodyPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motion: Boolean = true,
    mirrorBlackout: Boolean = false,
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
    Box(modifier.semantics { contentDescription = "單反機身" }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(enabled, visuals.doorOpen, mirrorBlackout) {
                detectTapGestures { p ->
                    if (!enabled || mirrorBlackout) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    when {
                        SlrBodyLayout.hit(SlrBodyLayout.backDoor, p, w, h) && visuals.doorOpen < 0.5f -> onUnlock()
                        SlrBodyLayout.hit(SlrBodyLayout.backDoor, p, w, h) -> onLatch()
                        SlrBodyLayout.hit(SlrBodyLayout.cartridge, p, w, h) && visuals.doorOpen > 0.5f -> onSeat()
                        SlrBodyLayout.hit(SlrBodyLayout.leader, p, w, h) && visuals.doorOpen > 0.5f -> onThread()
                        SlrBodyLayout.hit(SlrBodyLayout.advance, p, w, h) -> onWind()
                        SlrBodyLayout.hit(SlrBodyLayout.shutter, p, w, h) -> onShutter()
                        SlrBodyLayout.hit(SlrBodyLayout.dial, p, w, h) -> {
                            val dir = if (p.x > SlrBodyLayout.dial.center.x * w) 1 else -1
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
        ) { drawBody(visuals, palette, motion, mirrorBlackout) }
    }
}

private fun DrawScope.drawBody(
    v: FilmBodyVisuals,
    p: SlrBodyPalette,
    motion: Boolean,
    mirrorBlackout: Boolean,
) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 突起五稜鏡（pentaprism）— 單反最顯著特徵。
    val prism = r(SlrBodyLayout.prism)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint)),
        topLeft = prism.topLeft,
        size = prism.size,
        cornerRadius = CornerRadius(w * 0.02f, h * 0.01f),
    )
    drawRoundRect(
        color = p.metalDark, topLeft = prism.topLeft, size = prism.size,
        cornerRadius = CornerRadius(w * 0.02f, h * 0.01f), style = Stroke(w * 0.0018f),
    )
    // 稜鏡玻璃窗
    val glass = Rect(prism.left + prism.width * 0.30f, prism.top + prism.height * 0.35f,
        prism.right - prism.width * 0.30f, prism.bottom - prism.height * 0.15f)
    drawRoundRect(
        color = p.prismGlass, topLeft = glass.topLeft, size = glass.size,
        cornerRadius = CornerRadius(w * 0.005f, h * 0.005f),
    )

    // 機身外殼
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint, p.paint)),
        topLeft = Offset(x(SlrBodyLayout.shell.left), y(SlrBodyLayout.shell.top)),
        size = Size(x(SlrBodyLayout.shell.width), y(SlrBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.022f, h * 0.014f),
    )
    drawRoundRect(
        color = p.metalDark, topLeft = Offset(x(SlrBodyLayout.shell.left), y(SlrBodyLayout.shell.top)),
        size = Size(x(SlrBodyLayout.shell.width), y(SlrBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.022f, h * 0.014f), style = Stroke(w * 0.002f),
    )

    // 深手柄（grip）— 右側深色皮革區。
    val grip = r(SlrBodyLayout.grip)
    drawRoundRect(
        color = p.leather, topLeft = grip.topLeft, size = grip.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )

    // 背蓋：左鉸鏈向右掀開。
    val door = r(SlrBodyLayout.backDoor)
    val swing = v.doorOpen.coerceIn(0f, 1f)
    rotate(degrees = -62f * swing, pivot = Offset(door.left, door.center.y)) {
        drawRoundRect(
            color = p.leather, topLeft = door.topLeft, size = door.size,
            cornerRadius = CornerRadius(w * 0.010f, h * 0.006f),
        )
        var i = 0
        while (i < 18) {
            val ox = door.left + i * door.width / 18f
            drawLine(
                p.paintEdge.copy(alpha = 0.5f),
                Offset(ox, door.top + 4.dp.toPx()), Offset(ox, door.bottom - 4.dp.toPx()),
                strokeWidth = 0.8.dp.toPx(),
            )
            i++
        }
    }

    // 暗盒空腔
    if (swing > 0.05f) {
        drawRoundRect(
            color = p.bay,
            topLeft = Offset(door.left + door.width * 0.02f, door.top + door.height * 0.02f),
            size = Size(door.width * 0.96f, door.height * 0.96f),
            cornerRadius = CornerRadius(w * 0.006f, h * 0.005f),
        )
        val sp = r(SlrBodyLayout.spool)
        drawCircle(
            color = p.metalDark, radius = sp.width / 2f, center = sp.center,
            style = Stroke(w * 0.006f),
        )
        drawLine(
            p.metal, Offset(sp.center.x, sp.top + sp.height * 0.25f),
            Offset(sp.center.x, sp.bottom - sp.height * 0.25f), w * 0.004f,
        )
        rotate(degrees = 360f * v.rewindSpin, pivot = sp.center) {
            drawLine(
                p.metal, Offset(sp.left + sp.width * 0.2f, sp.center.y),
                Offset(sp.right - sp.width * 0.2f, sp.center.y), w * 0.003f,
            )
        }
    }

    // 暗盒遮蓋
    if (swing < 0.95f && v.doorOpen < 0.5f) {
        drawRoundRect(
            color = p.paint, topLeft = Offset(x(SlrBodyLayout.cartridge.left), y(SlrBodyLayout.cartridge.top)),
            size = Size(x(SlrBodyLayout.cartridge.width), y(SlrBodyLayout.cartridge.height)),
            cornerRadius = CornerRadius(w * 0.006f, h * 0.006f),
        )
    }

    // 收片軸標記
    drawCircle(
        color = p.metalDark,
        radius = x(SlrBodyLayout.spool.width / 2f),
        center = Offset(x(SlrBodyLayout.spool.center.x), y(SlrBodyLayout.spool.center.y)),
        style = Stroke(w * 0.004f),
    )

    // 快門速度撥輪（比旁軸更大，有刻度）
    val dial = r(SlrBodyLayout.dial)
    drawRoundRect(
        color = p.metalDark, topLeft = dial.topLeft, size = dial.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )
    drawRoundRect(
        color = p.metal, topLeft = dial.topLeft, size = dial.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f), style = Stroke(w * 0.002f),
    )
    // 撥輪刻度線
    var t = 0
    while (t < 6) {
        val tx = dial.left + dial.width * (t + 1) / 7f
        drawLine(
            p.engrave, Offset(tx, dial.top + dial.height * 0.2f),
            Offset(tx, dial.bottom - dial.height * 0.2f), w * 0.0015f,
        )
        t++
    }

    // 鏡頭環（lens ring）— 較大圓環，指示對焦距離。
    val ring = r(SlrBodyLayout.lensRing)
    drawCircle(
        color = p.metalDark, radius = ring.width / 2f,
        center = Offset(ring.center.x, ring.center.y), style = Stroke(w * 0.010f),
    )
    drawCircle(
        color = p.metal, radius = ring.width / 2f * 0.85f,
        center = Offset(ring.center.x, ring.center.y), style = Stroke(w * 0.002f),
    )
    rotate(degrees = 360f * v.rewindSpin, pivot = Offset(ring.center.x, ring.center.y)) {
        drawLine(
            p.metal, Offset(ring.left + ring.width * 0.1f, ring.center.y),
            Offset(ring.right - ring.width * 0.1f, ring.center.y), w * 0.003f,
        )
    }

    // 快門鈕（單反較小，較深）
    drawCircle(
        color = p.metalDark,
        radius = x(SlrBodyLayout.shutter.width / 2f) * 0.55f,
        center = Offset(x(SlrBodyLayout.shutter.center.x), y(SlrBodyLayout.shutter.center.y)),
        style = Stroke(w * 0.006f),
    )

    // 過片撥桿
    drawRoundRect(
        color = p.metalDark,
        topLeft = Offset(x(SlrBodyLayout.advance.left), y(SlrBodyLayout.advance.top)),
        size = Size(x(SlrBodyLayout.advance.width), y(SlrBodyLayout.advance.height)),
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )

    // 中央取景窗（五稜鏡下方）
    val finder = r(SlrBodyLayout.finder)
    drawRoundRect(
        color = Color.Black, topLeft = finder.topLeft, size = finder.size,
        cornerRadius = CornerRadius(w * 0.006f, h * 0.006f),
    )
    drawRoundRect(
        color = p.engrave.copy(alpha = 0.7f),
        topLeft = Offset(finder.left + finder.width * 0.05f, finder.top + finder.height * 0.05f),
        size = Size(finder.width * 0.9f, finder.height * 0.9f),
        cornerRadius = CornerRadius(w * 0.004f, h * 0.004f),
    )

    // 反光鏡黑視覺（mirrorBlackout）：整個機身蓋一層黑色遮罩。
    if (mirrorBlackout) {
        drawRect(color = Color.Black.copy(alpha = 0.92f), topLeft = Offset.Zero, size = size)
    }
}
