package com.spektrashoot.app.ui.filmbody

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * PTC-FILM-FAMILY-02 r1 · F06 INSTANT — 原創即影方片匣機身（square instant pack）。
 *
 * 與 135 膠片機身共用既有裝片儀式（開背→入匣→拉片頭→合蓋→上弦），
 * 差異集中在**出片**：儲存成功（既有管線 durable commit）後，白邊相紙才從
 * 出片口滑出一張——動畫不增格、不重拍；剩餘窗顯示匣內未出片數（8 起）。
 *
 * 誠實邊界：
 *  * 白邊／日期排版由 OutputComposition 承擔，此層只畫「相紙從出片口滑出」的
 *    視覺與命中，不模擬化學顯影、不生成像素。
 *  * 不仿任何既有即影品牌；「square instant pack」是原創設定。
 *  * 純繪製＋命中層，不含相機／資料邏輯。
 */

object InstantBodyLayout {
    // 方形機身：片匣座（左）、出片口（右，白邊相紙由此滑出）、剩餘窗（上）、
    // 快門（下中）、卡榫鎖（右下）。
    val shell     = Rect(0.04f, 0.04f, 0.96f, 0.96f)
    val cartridge = Rect(0.08f, 0.30f, 0.46f, 0.78f)  // 片匣座
    val lockTab   = Rect(0.48f, 0.62f, 0.60f, 0.78f)   // 卡榫
    val ejectPort = Rect(0.62f, 0.30f, 0.92f, 0.62f)   // 出片口
    val remainWin = Rect(0.62f, 0.08f, 0.92f, 0.24f)   // 剩餘窗
    val shutter   = Rect(0.30f, 0.80f, 0.50f, 0.94f)   // 快門
    val printArea = Rect(0.64f, 0.34f, 0.90f, 0.58f)   // 出片口內的白邊相紙

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

data class InstantBodyPalette(
    val shellPaint: Color = Color(0xFF232426),
    val shellEdge: Color = Color(0xFF3A3B3E),
    val cartridgeBody: Color = Color(0xFFC8BFA8),
    val cartridgeLabel: Color = Color(0xFF3B4A5A),
    val printPaper: Color = Color(0xFFFAF7EF),
    val printBorder: Color = Color(0xFFF2EEE2),
    val printImage: Color = Color(0xFFB9B2A4),
    val windowGlass: Color = Color(0xFF2E333B),
    val metal: Color = Color(0xFFB9BCC0),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFC9A56D),
)

object InstantBodyPaletteDefaults {
    val cream = InstantBodyPalette()
}

@Composable
fun InstantBody(
    visuals: FilmBodyVisuals,
    palette: InstantBodyPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motion: Boolean = true,
    onUnlock: () -> Unit = {},
    onSeat: () -> Unit = {},
    onThread: () -> Unit = {},
    onLatch: () -> Unit = {},
    onWind: () -> Unit = {},
    onShutter: () -> Unit = {},
    /** 出片口／剩餘窗被點：請求回看最近一張白邊相紙（既有成片，不重拍）。 */
    onReviewPrint: () -> Unit = {},
    /** 相紙滑出進度 0..1：呼叫端在「存檔成功」後動畫推進；動畫不增格、不重拍。 */
    printSlideOut: Float = 0f,
) {
    Box(
        modifier.semantics { contentDescription = "即影方片匣機身" }
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(enabled) {
                    detectTapGestures { p ->
                        if (!enabled) return@detectTapGestures
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        when {
                            InstantBodyLayout.hit(InstantBodyLayout.cartridge, p, w, h) -> onSeat()
                            InstantBodyLayout.hit(InstantBodyLayout.lockTab, p, w, h) -> onLatch()
                            InstantBodyLayout.hit(InstantBodyLayout.shutter, p, w, h) -> onShutter()
                            InstantBodyLayout.hit(InstantBodyLayout.remainWin, p, w, h) -> onReviewPrint()
                            InstantBodyLayout.hit(InstantBodyLayout.ejectPort, p, w, h) -> onReviewPrint()
                            else -> onUnlock()
                        }
                    }
                }
        ) { drawInstant(visuals, palette, motion, printSlideOut) }
    }
}

private fun DrawScope.drawInstant(v: FilmBodyVisuals, p: InstantBodyPalette, motion: Boolean, printSlideOut: Float) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 機身外殼（方）
    val shell = r(InstantBodyLayout.shell)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.shellEdge, p.shellPaint, p.shellPaint)),
        topLeft = shell.topLeft, size = shell.size,
        cornerRadius = CornerRadius(w * 0.03f, h * 0.03f),
    )

    // 片匣座：匣體 + 標貼
    val cart = r(InstantBodyLayout.cartridge)
    val cartIn = v.cartridgeIn // 入匣進度 0..1
    drawRoundRect(
        color = p.cartridgeBody,
        topLeft = Offset(cart.left, cart.top + (1f - cartIn.coerceIn(0f, 1f)) * cart.height * 0.25f),
        size = Size(cart.width, (if (cartIn <= 0f) 0f else cartIn.coerceIn(0f, 1f)) * cart.height),
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )
    if (cartIn > 0.5f) {
        val label = Rect(cart.left + cart.width * 0.15f, cart.top + cart.height * 0.2f,
            cart.right - cart.width * 0.15f, cart.top + cart.height * 0.5f)
        drawRoundRect(
            color = p.cartridgeLabel, topLeft = label.topLeft, size = label.size,
            cornerRadius = CornerRadius(w * 0.005f, h * 0.005f),
        )
    }

    // 卡榫
    val lock = r(InstantBodyLayout.lockTab)
    val latched = v.latchTurned > 0.5f
    drawRoundRect(
        color = if (latched) p.accent else p.metal,
        topLeft = lock.topLeft, size = lock.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )

    // 出片口：槽 + 白邊相紙（存檔成功後才滑出）
    val port = r(InstantBodyLayout.ejectPort)
    drawRoundRect(
        color = p.windowGlass, topLeft = port.topLeft, size = port.size,
        cornerRadius = CornerRadius(w * 0.01f, h * 0.01f),
    )
    // 剩餘格數：容量 - 已拍（存檔成功才少一張，動畫不增格）
    val remaining = (v.capacity - v.counterValue).coerceAtLeast(0)
    val printOut = if (v.counterValue > 0 && motion) printSlideOut.coerceIn(0f, 1f) else 0f
    if (printOut > 0f) {
        val paper = r(InstantBodyLayout.printArea)
        val travel = (1f - printOut) * paper.height * 0.4f
        val sheet = Rect(paper.left, paper.top + travel, paper.right, paper.bottom)
        drawRoundRect(
            color = p.printPaper, topLeft = sheet.topLeft, size = sheet.size,
            cornerRadius = CornerRadius(w * 0.004f, h * 0.004f),
        )
        val border = Rect(
            sheet.left + sheet.width * 0.08f, sheet.top + sheet.height * 0.08f,
            sheet.right - sheet.width * 0.08f, sheet.bottom - sheet.height * 0.28f,
        )
        drawRoundRect(
            color = p.printImage, topLeft = border.topLeft, size = border.size,
            cornerRadius = CornerRadius(w * 0.003f, h * 0.003f),
        )
    }

    // 剩餘窗：顯示剩餘張數
    val win = r(InstantBodyLayout.remainWin)
    drawRoundRect(
        color = p.windowGlass, topLeft = win.topLeft, size = win.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )
    // 數字用細條顯示（不畫字，字由 Compose 層在呼叫端疊）
    val bars = 8
    val shown = remaining.coerceIn(0, bars)
    val barW = win.width / (bars * 1.6f)
    for (i in 0 until bars) {
        val bx = win.left + i * barW * 1.6f + barW * 0.3f
        drawRect(
            color = if (i < shown) p.accent else p.windowGlass,
            topLeft = Offset(bx, win.top + win.height * 0.35f),
            size = Size(barW, win.height * 0.3f),
        )
    }

    // 快門
    val sh = r(InstantBodyLayout.shutter)
    drawCircle(
        color = p.metal,
        radius = sh.height * 0.45f,
        center = Offset(sh.center.x, sh.center.y),
        style = Stroke(w * 0.006f),
    )
    drawCircle(
        color = if (v.shutterPressed > 0.5f) p.accent else p.metal,
        radius = sh.height * 0.32f,
        center = Offset(sh.center.x, sh.center.y),
    )
}
