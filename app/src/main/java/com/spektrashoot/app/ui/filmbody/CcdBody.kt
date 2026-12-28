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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * PTC-FILM-FAMILY-02 r1 · F05 CCD — 緊湊數位小相機機身。
 *
 * 與 135 膠片機身（RF/HF/SLR/MF）完全不同：
 *  * 緊湊橫向機身，後方 4:3 LCD 由呼叫端填入**真實 PreviewView**（取景內容）。
 *  * W/T rocker（寬/遠變焦搖桿）走既有 cameraController.requestZoomRatio，
 *    真實鏡頭／數位變焦由呼叫端明示；此層只發意圖，不造數。
 *  * 三個真正不同的控制：拍攝／回放／選單。快門半按／確認。
 *  * 電池／容量資訊：只有呼叫端真的從裝置 API 讀到才顯示；此層不造數。
 *  * 無卷、無上弦要求：單拍走既有持久化流程（VM/Room），回放走真實 photoId。
 *  * 純繪製＋命中層，不含相機／資料邏輯；不使用第三方機身圖、商標或品牌素材。
 *  * 不假造 CCD sensor／像素／EXIF，不把 JPEG 當 RAW；可選 CCD-inspired recipe
 *    由既有 RenderCoordinator 承擔（呼叫端決定），此層與之解耦。
 */

object CcdBodyLayout {
    // 橫向緊湊機身：LCD 佔後方大半（4:3），W/T rocker 在右、三按鍵在左下。
    val shell     = Rect(0.02f, 0.06f, 0.98f, 0.94f)
    val lcd       = Rect(0.06f, 0.14f, 0.62f, 0.78f)   // 4:3 LCD（呼叫端填真 PreviewView）
    val wtRock    = Rect(0.68f, 0.14f, 0.94f, 0.40f)    // W 上 / T 下
    val capture   = Rect(0.68f, 0.46f, 0.86f, 0.62f)     // 拍攝
    val playback  = Rect(0.70f, 0.68f, 0.84f, 0.80f)     // 回放
    val menu      = Rect(0.86f, 0.68f, 0.98f, 0.80f)     // 選單
    val battery   = Rect(0.06f, 0.84f, 0.30f, 0.94f)     // 電池/容量指示（呼叫端填真值）
    val shutterBtn = Rect(0.64f, 0.10f, 0.90f, 0.16f)    // 頂部快門鈕

    fun hit(r: Rect, p: Offset, width: Float, height: Float): Boolean =
        p.x in r.left * width..r.right * width &&
            p.y in r.top * height..r.bottom * height
}

data class CcdBodyPalette(
    val paint: Color = Color(0xFF2A2C2E),
    val paintEdge: Color = Color(0xFF3A3C3F),
    val lcdPanel: Color = Color(0xFF111318),
    val lcdFrame: Color = Color(0xFF4A4C4E),
    val metal: Color = Color(0xFFB9BCC0),
    val metalDark: Color = Color(0xFF6A6E73),
    val engrave: Color = Color(0xFFEDE8DC),
    val accent: Color = Color(0xFFC9A56D),
    val wtW: Color = Color(0xFF5A7A9A),   // 寬（W）藍調
    val wtT: Color = Color(0xFF9A6A5A),   // 遠（T）暖調
)

object CcdBodyPaletteDefaults {
    val graphite = CcdBodyPalette()
}

@Composable
fun CcdBody(
    visuals: FilmBodyVisuals,
    palette: CcdBodyPalette,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    motion: Boolean = true,
    // 呼叫端填入：電池百分比（0..100，null=未讀到、不顯示）與容量張數（null=不顯示）。
    onWtWide: () -> Unit = {},
    onWtTele: () -> Unit = {},
    onCapture: () -> Unit = {},
    onPlayback: () -> Unit = {},
    onMenu: () -> Unit = {},
    onShutter: () -> Unit = {},
) {
    Box(modifier.semantics { contentDescription = "數位小相機機身" }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(enabled) {
                detectTapGestures { p ->
                    if (!enabled) return@detectTapGestures
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    when {
                        CcdBodyLayout.hit(CcdBodyLayout.wtRock, p, w, h) -> {
                            val isW = p.y < CcdBodyLayout.wtRock.center.y * h
                            if (isW) onWtWide() else onWtTele()
                        }
                        CcdBodyLayout.hit(CcdBodyLayout.capture, p, w, h) -> onCapture()
                        CcdBodyLayout.hit(CcdBodyLayout.playback, p, w, h) -> onPlayback()
                        CcdBodyLayout.hit(CcdBodyLayout.menu, p, w, h) -> onMenu()
                        CcdBodyLayout.hit(CcdBodyLayout.shutterBtn, p, w, h) -> onShutter()
                    }
                }
            }
        ) { drawCcd(visuals, palette, motion) }
    }
}

private fun DrawScope.drawCcd(v: FilmBodyVisuals, p: CcdBodyPalette, motion: Boolean) {
    val w = size.width
    val h = size.height
    fun x(n: Float) = n * w
    fun y(n: Float) = n * h
    fun r(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))

    // 機身外殼（緊湊橫向）
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(p.paintEdge, p.paint, p.paint)),
        topLeft = Offset(x(CcdBodyLayout.shell.left), y(CcdBodyLayout.shell.top)),
        size = Size(x(CcdBodyLayout.shell.width), y(CcdBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.03f, h * 0.02f),
    )
    drawRoundRect(
        color = p.metalDark, topLeft = Offset(x(CcdBodyLayout.shell.left), y(CcdBodyLayout.shell.top)),
        size = Size(x(CcdBodyLayout.shell.width), y(CcdBodyLayout.shell.height)),
        cornerRadius = CornerRadius(w * 0.03f, h * 0.02f), style = Stroke(w * 0.002f),
    )

    // LCD 外框 + 暗屏（呼叫端疊真實 PreviewView）
    val lcd = r(CcdBodyLayout.lcd)
    drawRoundRect(
        color = p.lcdFrame, topLeft = lcd.topLeft, size = lcd.size,
        cornerRadius = CornerRadius(w * 0.008f, h * 0.008f),
    )
    val lcdInner = Rect(
        lcd.left + lcd.width * 0.04f, lcd.top + lcd.height * 0.04f,
        lcd.right - lcd.width * 0.04f, lcd.bottom - lcd.height * 0.04f,
    )
    drawRoundRect(
        color = p.lcdPanel, topLeft = lcdInner.topLeft, size = lcdInner.size,
        cornerRadius = CornerRadius(w * 0.004f, h * 0.004f),
    )

    // W/T rocker：上 W（藍）／下 T（暖）
    val wt = r(CcdBodyLayout.wtRock)
    val wtSplit = wt.top + wt.height / 2f
    drawRoundRect(
        color = p.wtW,
        topLeft = Offset(wt.left, wt.top),
        size = Size(wt.width, wtSplit - wt.top),
        cornerRadius = CornerRadius(w * 0.008f, 0f),
    )
    drawRoundRect(
        color = p.wtT,
        topLeft = Offset(wt.left, wtSplit),
        size = Size(wt.width, wt.bottom - wtSplit),
        cornerRadius = CornerRadius(0f, w * 0.008f),
    )
    drawLine(p.metalDark, Offset(wt.left, wtSplit), Offset(wt.right, wtSplit), w * 0.002f)

    // 三按鍵：拍攝／回放／選單
    fun key(rect: Rect, label: String) {
        val k = r(rect)
        drawRoundRect(
            color = p.metalDark, topLeft = k.topLeft, size = k.size,
            cornerRadius = CornerRadius(w * 0.006f, h * 0.006f),
        )
        drawRoundRect(
            color = p.metal, topLeft = k.topLeft, size = k.size,
            cornerRadius = CornerRadius(w * 0.006f, h * 0.006f), style = Stroke(w * 0.0015f),
        )
    }
    key(CcdBodyLayout.capture, "CAPTURE")
    key(CcdBodyLayout.playback, "PLAYBACK")
    key(CcdBodyLayout.menu, "MENU")

    // 電池/容量指示區（呼叫端填真值；此處只畫指示槽）
    val bat = r(CcdBodyLayout.battery)
    drawRoundRect(
        color = p.metalDark, topLeft = bat.topLeft, size = bat.size,
        cornerRadius = CornerRadius(w * 0.004f, h * 0.004f),
    )
    val batTerm = Rect(bat.right + w * 0.004f, bat.center.y - bat.height * 0.18f,
        bat.right + w * 0.012f, bat.center.y + bat.height * 0.18f)
    drawRect(p.metalDark, batTerm.topLeft, Size(batTerm.width, batTerm.height))

    // 頂部快門鈕
    drawCircle(
        color = p.metalDark,
        radius = x(CcdBodyLayout.shutterBtn.width / 2f) * 0.55f,
        center = Offset(x(CcdBodyLayout.shutterBtn.center.x), y(CcdBodyLayout.shutterBtn.center.y)),
        style = Stroke(w * 0.006f),
    )
    drawCircle(
        color = p.metal,
        radius = x(CcdBodyLayout.shutterBtn.width / 2f) * 0.35f,
        center = Offset(x(CcdBodyLayout.shutterBtn.center.x), y(CcdBodyLayout.shutterBtn.center.y)),
        style = Stroke(w * 0.003f),
    )
}
