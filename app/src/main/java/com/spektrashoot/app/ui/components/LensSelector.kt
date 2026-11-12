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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * 實體光學鏡頭選擇器（SPK-P1-006 / SPK-P1-007）。
 *
 * 規格不變式：
 * 1. 僅顯示實體後置鏡頭檔位，絕不將數位變焦或前置鏡混為光學鏡頭。
 * 2. 選中狀態由真實確認的 confirmedCameraId 驅動，不因點擊立即樂觀高亮。
 * 3. 只有單顆鏡頭時，誠實顯示資訊，不生成虛假光學倍率按鈕。
 * 4. 觸控高度保證 48dp，遵守無障礙規範。
 */
@Composable
fun LensSelector(
    lenses: List<LensDescriptor>,
    activeCameraId: String?,
    mainEquivalentMm: Float?,
    onSelectLens: (LensDescriptor) -> Unit,
    modifier: Modifier = Modifier
) {
    val skin = LocalCameraSkin.current

    if (lenses.size >= 2) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                lenses.forEach { lens ->
                    val isSelected = lens.cameraId == activeCameraId
                    val eq = lens.equivalentFocalLengthMm
                    val stopLabel = if (mainEquivalentMm != null && mainEquivalentMm > 0f && eq != null) {
                        String.format(java.util.Locale.US, "%.1f×", eq / mainEquivalentMm)
                    } else {
                        lens.shortLabel()
                    }
                    Surface(
                        onClick = { onSelectLens(lens) },
                        shape = RoundedCornerShape(20.dp),
                        color = if (isSelected) skin.primaryColor else skin.surfaceHighlightColor,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) skin.accentColor else skin.surfaceHighlightColor
                        ),
                        modifier = Modifier.defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stopLabel,
                                color = if (isSelected) skin.backgroundColor else skin.onSurfaceColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    } else if (lenses.isNotEmpty()) {
        val single = lenses.first()
        Text(
            text = "單一光學鏡頭 · ${single.shortLabel()}",
            color = skin.secondaryTextColor,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            textAlign = TextAlign.Center
        )
    }
}
