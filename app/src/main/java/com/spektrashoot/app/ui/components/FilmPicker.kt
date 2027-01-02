package com.spektrashoot.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * 水平單行穩定滾動底片選擇列（解決 SPK-P1-007 / 1000034530.jpg 底片列擠壓與重疊）。
 *
 * 規格不變式：
 * 1. 單行水平穩定排列，選中項目自動平滑置中顯示。
 * 2. 具有「全部底片」操作入口；由呼叫端在 R5Panel.STOCK 內展開同層全列表（不開第二層）。
 * 3b. 每個項目帶 selected / stateDescription 語義，TalkBack 可讀出已選狀態。
 * 3. 觸控區域至少 48dp，遵守無障礙規範。
 */
@Composable
fun FilmPicker(
    presets: List<FilmPreset>,
    selectedId: String,
    onSelect: (FilmPreset) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val skin = LocalCameraSkin.current
    val listState = rememberLazyListState()

    // 選中項目變更時自動平滑滾動至可見區域
    val canonicalSelectedId = FilmStockCatalogue.canonicalIdOrSelf(selectedId)
    LaunchedEffect(canonicalSelectedId) {
        val index = presets.indexOfFirst { FilmStockCatalogue.canonicalIdOrSelf(it.id) == canonicalSelectedId }
        if (index >= 0) {
            listState.animateScrollToItem(index)
        }
    }

    LazyRow(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp)
    ) {
        item {
            Surface(
                onClick = onOpenAll,
                shape = RoundedCornerShape(12.dp),
                color = skin.surfaceHighlightColor,
                border = BorderStroke(1.dp, skin.secondaryTextColor.copy(alpha = 0.3f)),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = "全部底片：在面板內展開完整清單" }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.List,
                        contentDescription = "瀏覽所有底片",
                        tint = skin.accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "全部",
                        color = skin.onSurfaceColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        items(presets, key = { it.id }) { preset ->
            val isSelected = FilmStockCatalogue.canonicalIdOrSelf(preset.id) == canonicalSelectedId
            Surface(
                onClick = { onSelect(preset) },
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected) skin.primaryColor else skin.surfaceColor,
                border = BorderStroke(
                    1.dp,
                    if (isSelected) skin.accentColor else skin.surfaceHighlightColor
                ),
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = preset.name
                        this.selected = isSelected
                        stateDescription = if (isSelected) "已選" else "未選"
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = skin.backgroundColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = preset.name,
                        color = if (isSelected) skin.backgroundColor else skin.onSurfaceColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}
