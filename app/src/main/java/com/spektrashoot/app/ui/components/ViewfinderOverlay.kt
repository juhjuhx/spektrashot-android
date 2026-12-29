package com.spektrashoot.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * 取景器裁切導引與幾何投影遮罩（SPK-P1-005 / SPK-P1-007）。
 *
 * 規格不變式：
 * 1. 嚴格讀取 [CropSpec]，與後端 OutputComposition 共享同一套幾何數學。
 * 2. 在非全螢幕比例（如 3:2、1:1、16:9）時，以半透明遮罩清楚標示輸出裁切界線。
 * 3. 四角描繪直角標尺，輔助精確構圖。
 * 4. 顯示已確認倍率與比例標籤，不擋住畫面主體。
 */
@Composable
fun ViewfinderOverlay(
    cropSpec: CropSpec,
    aspectOption: AspectRatioPolicy.Option,
    confirmedZoomRatio: Float,
    tapFocusOffset: Offset?,
    modifier: Modifier = Modifier,
    /** C1：直握時把 normalizedCropRect 轉到螢幕座標（旋轉 90 度）。 */
    portrait: Boolean = false,
    /** C1：即時底片預覽的誠實標籤（null 用預設文字）。 */
    livePreviewLabel: String? = null
) {
    val skin = LocalCameraSkin.current
    val aspectLabel = if (aspectOption == AspectRatioPolicy.Option.STOCK) "原始比例" else aspectOption.label

    Box(modifier = modifier.fillMaxSize()) {
        // 幾何裁切遮罩與四角標尺
        Canvas(modifier = Modifier.fillMaxSize()) {
            val norm = cropSpec.displayNormalizedRect(portrait)
            val cropLeft = norm.left * size.width
            val cropTop = norm.top * size.height
            val cropWidth = norm.width * size.width
            val cropHeight = norm.height * size.height
            // 尚未收到第一幀分析影格時 cropSpec 為 0×0：不畫零尺寸遮罩/標尺，
            // 避免把構圖導引擠成一團或讓 viewport 跳動。
            if (cropWidth <= 0f || cropHeight <= 0f) return@Canvas

            // 繪製半透明遮罩（若需要裁切）
            if (cropSpec.requiresCrop) {
                val scrimColor = Color(0x66000000)
                // 上方遮罩
                if (cropTop > 0) {
                    drawRect(scrimColor, Offset.Zero, Size(size.width, cropTop))
                }
                // 下方遮罩
                val bottomStart = cropTop + cropHeight
                if (bottomStart < size.height) {
                    drawRect(scrimColor, Offset(0f, bottomStart), Size(size.width, size.height - bottomStart))
                }
                // 左方遮罩
                if (cropLeft > 0) {
                    drawRect(scrimColor, Offset(0f, cropTop), Size(cropLeft, cropHeight))
                }
                // 右方遮罩
                val rightStart = cropLeft + cropWidth
                if (rightStart < size.width) {
                    drawRect(scrimColor, Offset(rightStart, cropTop), Size(size.width - rightStart, cropHeight))
                }
            }

            // 繪製四角對焦指引直角標尺
            val cornerLen = 20.dp.toPx()
            val stroke = Stroke(width = 2.dp.toPx())
            val cornerColor = Color(0xCCFFFFFF)

            // 左上角
            drawLine(cornerColor, Offset(cropLeft, cropTop), Offset(cropLeft + cornerLen, cropTop), stroke.width)
            drawLine(cornerColor, Offset(cropLeft, cropTop), Offset(cropLeft, cropTop + cornerLen), stroke.width)
            // 右上角
            val right = cropLeft + cropWidth
            drawLine(cornerColor, Offset(right, cropTop), Offset(right - cornerLen, cropTop), stroke.width)
            drawLine(cornerColor, Offset(right, cropTop), Offset(right, cropTop + cornerLen), stroke.width)
            // 左下角
            val bottom = cropTop + cropHeight
            drawLine(cornerColor, Offset(cropLeft, bottom), Offset(cropLeft + cornerLen, bottom), stroke.width)
            drawLine(cornerColor, Offset(cropLeft, bottom), Offset(cropLeft, bottom - cornerLen), stroke.width)
            // 右下角
            drawLine(cornerColor, Offset(right, bottom), Offset(right - cornerLen, bottom), stroke.width)
            drawLine(cornerColor, Offset(right, bottom), Offset(right, bottom - cornerLen), stroke.width)
        }

        // 頂部標籤：比例與確認倍率
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = aspectLabel,
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .background(Color(0x77000000), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )

            if (confirmedZoomRatio > 1.05f || confirmedZoomRatio < 0.95f) {
                Text(
                    text = "%.1f×".format(confirmedZoomRatio),
                    color = skin.accentColor,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .background(Color(0x77000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // 底部說明標籤（C1：改為即時底片預覽的誠實標籤）
        Text(
            text = livePreviewLabel ?: "即時取景 · 拍攝後成片",
            color = skin.primaryColor,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .background(Color(0x88000000), RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )

        // 點擊對焦動畫標記
        tapFocusOffset?.let { pos ->
            Box(
                modifier = Modifier
                    .padding(
                        start = (pos.x.dp - 32.dp).coerceAtLeast(0.dp),
                        top = (pos.y.dp - 32.dp).coerceAtLeast(0.dp)
                    )
                    .size(64.dp)
                    .border(1.5.dp, skin.accentColor, CircleShape)
            )
        }
    }
}
