package com.spektrashoot.app.ui.components

import com.spektrashoot.app.model.FilmStock

/**
 * G2：底片面板內的「全部底片」搜尋／分組純邏輯（JVM 可測）。
 *
 * 單層契約：這不是 ModalBottomSheet，而是 R5Panel.STOCK 內同一個 Surface 展開的
 * 全列表；同時只會有一個面板存在（由 r5PanelName 單一狀態保證）。
 *
 * G1 canonical：操作對象是 [FilmStock]（FilmStockCatalogue.verifiedStocks 的成員），
 * 分類直接取 stock.category.label，不再有恆 null 的 categoryOf。
 */
object FilmStockSheetFilterPolicy {

    const val ALL_CATEGORIES = "全部"

    fun matches(stock: FilmStock, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return stock.displayName.contains(q, ignoreCase = true) ||
            stock.id.contains(q, ignoreCase = true) ||
            stock.category.label.contains(q, ignoreCase = true)
    }

    fun filter(stocks: List<FilmStock>, query: String): List<FilmStock> =
        stocks.filter { matches(it, query) }

    /**
     * 依分類分組，保留輸入順序；categoryOf 為 null 的項目歸入 [ALL_CATEGORIES]。
     * 預設分類來源是 [FilmStock.category]（G1 canonical）。
     */
    fun group(
        stocks: List<FilmStock>,
        query: String,
        categoryOf: (FilmStock) -> String? = { it.category.label }
    ): List<Pair<String, List<FilmStock>>> {
        val filtered = filter(stocks, query)
        val order = mutableListOf<String>()
        val buckets = mutableMapOf<String, MutableList<FilmStock>>()
        filtered.forEach { stock ->
            val category = categoryOf(stock) ?: ALL_CATEGORIES
            if (!buckets.containsKey(category)) {
                order.add(category)
                buckets[category] = mutableListOf()
            }
            buckets.getValue(category).add(stock)
        }
        return order.map { it to buckets.getValue(it).toList() }
    }

    fun emptyHint(query: String): String =
        if (query.trim().isEmpty()) "沒有可用的底片" else "找不到符合「${query.trim()}」的底片"
}
