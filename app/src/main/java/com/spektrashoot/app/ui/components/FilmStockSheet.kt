package com.spektrashoot.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmCanonicalResolution
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.ui.LocalCameraSkin

/**
 * G2：底片面板內的「全部底片」全列表（單層，不另開彈出層）。
 *
 * 由 R5Panel.STOCK 的「全部」按鈕展開，與 FilmPicker 同一個 Surface、同一層；
 * 同時只有一個面板存在（r5PanelName 單一狀態）。
 *
 * G1 canonical 來源：
 * - 清單本體是 [FilmStockCatalogue.verifiedStocks]（canonical），
 *   與 FilmPresets.all 同一份來源，不再有兩清單不一致。
 * - 分類直接用 [FilmStock.category]（FilmCategory.label），不是恆 null。
 * - 可用性／不可用原因直接用 [FilmPresetResolver.resolveCanonical] 的
 *   [FilmCanonicalResolution.status] / [FilmCanonicalResolution.reason]。
 * - 選中比對用 canonical id（[FilmStockCatalogue.canonicalIdOrSelf]）。
 *
 * 捲動由外層面板（FilmBodyCameraScreen 的 verticalScroll）負責，
 * 本元件不自行建立第二層捲動，避免巢狀捲動與無限高度量測。
 */
@Composable
fun FilmStockSheet(
    stocks: List<FilmStock>,
    selectedId: String,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelect: (FilmStock) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activeEngine: EngineType = EngineType.FAST,
    resolutionOf: (FilmStock) -> FilmCanonicalResolution = { FilmPresetResolver.resolveCanonical(it.id) }
) {
    val skin = LocalCameraSkin.current
    var showAll by remember { mutableStateOf(true) }
    val canonicalSelected = FilmStockCatalogue.canonicalIdOrSelf(selectedId)
    val groups = FilmStockSheetFilterPolicy.group(stocks, query) { it.category.label }
    val visible = if (showAll || query.isNotBlank()) groups else emptyList()
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                modifier = Modifier.weight(1f)
                    .semantics { contentDescription = "搜尋底片" },
                label = { Text("搜尋底片名稱") }
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
                    .semantics { contentDescription = "收起全部底片" }
            ) { Text("收起") }
        }
        if (query.isBlank()) {
            TextButton(
                onClick = { showAll = !showAll },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { contentDescription = if (showAll) "收合底片清單" else "展開全部底片" }
            ) { Text(if (showAll) "收合全部底片" else "展開全部底片（${stocks.size}）") }
        }
        if (visible.isEmpty()) {
            Text(
                FilmStockSheetFilterPolicy.emptyHint(query),
                color = skin.primaryColor,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall
            )
        }
        visible.forEach { (category, list) ->
            Text(
                category,
                color = skin.primaryColor,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
            )
            list.forEach { stock ->
                val selected = FilmStockCatalogue.canonicalIdOrSelf(stock.id) == canonicalSelected
                val resolution = resolutionOf(stock)
                val blocked = if (resolution.isAvailable) null else (resolution.reason ?: "不可用")
                val fastOnlyNote =
                    if (blocked == null && activeEngine == EngineType.SPECTRAL && !resolution.supportsFull) {
                        "僅 FAST"
                    } else null
                Column {
                    TextButton(
                        onClick = { onSelect(stock) },
                        enabled = blocked == null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics {
                                contentDescription =
                                    (if (selected) "● " else "○ ") + stock.displayName +
                                        (if (selected) "，已選" else "") +
                                        (blocked?.let { "，不可用：$it" } ?: "")
                                this.selected = selected
                                stateDescription = if (selected) "已選" else "未選"
                            }
                    ) {
                        Text(
                            (if (selected) "● " else "○ ") + stock.displayName,
                            fontFamily = FontFamily.Monospace,
                            color = if (blocked != null) skin.secondaryTextColor else skin.onSurfaceColor,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                    if (blocked != null) {
                        Text(
                            "不可用：$blocked",
                            color = skin.errorColor,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    } else if (fastOnlyNote != null) {
                        Text(
                            fastOnlyNote,
                            color = skin.secondaryTextColor,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}
