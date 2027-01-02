package com.spektrashoot.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * 畫幅比例選擇列（SPK-P1-005 / SPK-P1-007）。
 *
 * 支援 原始 (STOCK)、4:3、3:2、1:1、16:9。
 * 觸控面積保證 48dp，選中狀態高亮，不與取景器重疊。
 */
@Composable
fun AspectRatioPicker(
    selectedOption: AspectRatioPolicy.Option,
    onSelect: (AspectRatioPolicy.Option) -> Unit,
    modifier: Modifier = Modifier,
    // G2：已裝卷時畫幅凍結，由呼叫端傳 false 並顯示鎖定原因。
    enabled: Boolean = true
) {
    val skin = LocalCameraSkin.current
    val options = listOf(
        AspectRatioPolicy.Option.STOCK,
        AspectRatioPolicy.Option.FOUR_THREE,
        AspectRatioPolicy.Option.THREE_TWO,
        AspectRatioPolicy.Option.SQUARE,
        AspectRatioPolicy.Option.SIXTEEN_NINE
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { option ->
            val isSelected = option == selectedOption
            val label = if (option == AspectRatioPolicy.Option.STOCK) "原始" else option.label
            Surface(
                onClick = { onSelect(option) },
                enabled = enabled,
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) skin.primaryColor else skin.surfaceHighlightColor,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) skin.accentColor else skin.surfaceHighlightColor
                ),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        this.selected = isSelected
                        stateDescription = if (isSelected) "已選" else "未選"
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) skin.backgroundColor else skin.onSurfaceColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
