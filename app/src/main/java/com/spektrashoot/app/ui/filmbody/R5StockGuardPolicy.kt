package com.spektrashoot.app.ui.filmbody

/**
 * R5 C1a1：已裝卷時的底片風格守門。
 *
 * 載入中的底片卷其片種已固定；在底片風格面板點選其他片種時，不能直接
 * 改寫 currentRecipe 假裝成功。直出模式可自由換片（ALLOW）；已裝卷且
 * 要求的是不同片種 → BLOCK_ROLL_LOCKED（UI 顯示明確訊息，使用者需收卷
 * 或切回直出）。
 */
enum class StockChangeDecision { ALLOW, BLOCK_ROLL_LOCKED }

object R5StockGuardPolicy {
    const val ROLL_LOCKED_MESSAGE = "已裝卷：底片不可中途更換，請先收卷或切換直出模式"

    fun decide(
        rollLoaded: Boolean,
        loadedFilmStock: String?,
        requestedPresetId: String
    ): StockChangeDecision {
        if (!rollLoaded) return StockChangeDecision.ALLOW
        if (loadedFilmStock == null) return StockChangeDecision.ALLOW
        // 舊卷可能存 legacy id；只把已核對的等價 alias 正規化後視為同款。
        val loaded = com.spektrashoot.app.model.FilmStockCatalogue.canonicalIdOrSelf(loadedFilmStock)
        val requested = com.spektrashoot.app.model.FilmStockCatalogue.canonicalIdOrSelf(requestedPresetId)
        return if (loaded == requested) {
            StockChangeDecision.ALLOW
        } else {
            StockChangeDecision.BLOCK_ROLL_LOCKED
        }
    }
}
