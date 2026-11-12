package com.spektrashoot.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.ui.AdaptiveLayoutPolicy
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * 統一的 Material 3 標籤數值滑桿（解決 SPK-P1-007 / 1000034530.jpg 排版擠壓與文字截斷）。
 *
 * 規格不變式：
 * 1. 觸控高度保證符合 WCAG / Material 3 規範（>= 48dp），隨 fontScale 動態調整。
 * 2. 中文長標籤允許自動換行或排版調整，絕不因固定 68dp 寬度或強制單行截斷。
 * 3. 數值顯示具有自適應空間，確保 "+1.5 EV"、"2.7×"、"100%" 不被省略或剪裁。
 * 4. 支援明確的停用理由（disabledReason），如「硬體不支援」時誠實顯示。
 */
@Composable
fun LabeledValueSlider(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    valueDisplay: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disabledReason: String? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color? = null
) {
    val skin = LocalCameraSkin.current
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val minHeightDp = AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(fontScale).dp
    val primaryColor = activeColor ?: skin.primaryColor
    val trackColor = if (enabled) primaryColor else skin.secondaryTextColor.copy(alpha = 0.38f)
    val thumbColor = if (enabled) primaryColor else skin.secondaryTextColor.copy(alpha = 0.38f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = minHeightDp)
            .padding(vertical = 2.dp)
    ) {
        // 標籤列：當寬度受限或文字較長時，上層放標籤與數值，下層放全寬滑桿
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) skin.onSurfaceColor else skin.secondaryTextColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )

            Text(
                text = if (enabled) valueDisplay else (disabledReason ?: "不支援"),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = if (enabled) skin.accentColor else skin.secondaryTextColor,
                textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 8.dp)
            )
        }

        Slider(
            value = if (enabled) value.coerceIn(valueRange.start, valueRange.endInclusive) else valueRange.start,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = thumbColor,
                activeTrackColor = trackColor,
                inactiveTrackColor = skin.surfaceHighlightColor,
                disabledThumbColor = thumbColor,
                disabledActiveTrackColor = trackColor,
                disabledInactiveTrackColor = skin.surfaceHighlightColor
            ),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 32.dp)
        )
    }
}
