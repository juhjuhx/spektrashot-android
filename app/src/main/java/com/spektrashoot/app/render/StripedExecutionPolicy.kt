package com.spektrashoot.app.render

import org.json.JSONObject

/**
 * U03b（性能三參數）：native 分帶執行器（`settings.striped`、
 * `settings.strip_rows`、`settings.strip_budget_bytes`）的 typed render-policy。
 *
 * 這三個是「執行」設定而不是「外觀」設定（native `params.hpp`）：影像
 * bit-identical，所以它們不進 recipe 指紋／快取鍵；舊 recipe 的預設值不變
 * （native 預設 striped=false、strip_rows=0、strip_budget_bytes=0）。
 *
 * 政策（#43 U03b 工單：性能 3 歸 render policy，依 parity、p50/p95、peak RAM
 * 決定，非使用者亂填）：
 *  - 只有 FULL 匯出會話（[RenderCoordinator.RenderTier.SPECTRAL_FULL]）才可能開啟；
 *  - 只有已具備 bit-identical parity 證據（真機比對 hash，P02）才開啟；
 *  - 預算來自 M01 的統一記憶體帳本（[MemoryBudgetController.effectiveCeilingBytes]）；
 *    預算容納的 strip 高度必須小於整個平面，否則等同未分帶 → OFF。
 *  - 真機 parity 證據尚未取得（DEVICE_PENDING）以前，呼叫端傳
 *    `parityVerified = false` → 一律 [OFF]，不送任何 delta，舊路徑完全不變。
 *
 * 注意：這三個鍵永不進入 [com.spektrashoot.app.model.FilmRecipe.toSpektraLabParamsJson]
 * 的 26 鍵配方 JSON（R5UpstreamCoverageTest 斷言 native-only 鍵不得由 recipe
 * JSON 送出），只能經 [SpectralSession.applyStripedExecution] 的獨立 delta 送。
 */
object StripedExecutionPolicy {
    /** native schema 範圍 [0, 16384]（params.cpp kFields）。 */
    const val MAX_STRIP_ROWS = 16384

    /** native schema 範圍 [0, 8e9]（params.cpp kFields）。 */
    const val MAX_STRIP_BUDGET_BYTES = 8_000_000_000L

    /** 一條分帶一個像素的 working unit：三個 float32 平面。 */
    const val PLANES_PER_PIXEL = 3
    const val BYTES_PER_FLOAT = 4

    /**
     * 政策決定。`stripRows` 永遠送 0：高度由引擎的 `choose_strip_height`
     * 從預算決定（params.hpp：計數是政策，不該從 app 傳）。
     */
    data class StripedExecution(
        val striped: Boolean,
        val stripRows: Int,
        val stripBudgetBytes: Long,
        val reason: String
    ) {
        /** 只輸出三個 native 執行鍵的 delta JSON。 */
        fun toDeltaJson(): String = JSONObject().apply {
            put("striped", striped)
            put("strip_rows", stripRows)
            put("strip_budget_bytes", stripBudgetBytes)
        }.toString()
    }

    val OFF = StripedExecution(false, 0, 0L, "off")

    /** 一列分帶的位元組數：`width * 3 * sizeof(float)`，與 native 同一公式。 */
    fun rowBytes(width: Int): Long =
        if (width <= 0) 0L else width.toLong() * PLANES_PER_PIXEL * BYTES_PER_FLOAT

    /**
     * 預算容納的分帶高度（mirror native `choose_strip_height` 的預算路徑）：
     * `budget / row_bytes`，夾在 [1, height]；預算為 0 或寬度非法 → 整個平面。
     */
    fun stripRowsFor(width: Int, height: Int, budgetBytes: Long): Int {
        if (height <= 0) return 0
        val rb = rowBytes(width)
        if (budgetBytes <= 0L || rb == 0L) return height
        val rows = budgetBytes / rb
        return when {
            rows <= 0L -> 1
            rows >= height -> height
            else -> rows.toInt()
        }
    }

    /**
     * @param parityVerified 真機 bit-identical parity 證據是否已取得。
     *        目前 DEVICE_PENDING → 一律 false。
     */
    fun decide(
        tier: RenderCoordinator.RenderTier,
        width: Int,
        height: Int,
        budgetBytes: Long,
        parityVerified: Boolean
    ): StripedExecution {
        if (width <= 0 || height <= 0) return OFF.copy(reason = "invalid_dimensions")
        if (tier != RenderCoordinator.RenderTier.SPECTRAL_FULL) return OFF.copy(reason = "tier_not_eligible")
        if (!parityVerified) return OFF.copy(reason = "parity_unverified")
        val budget = budgetBytes.coerceAtMost(MAX_STRIP_BUDGET_BYTES)
        if (budget < rowBytes(width)) return OFF.copy(reason = "budget_below_one_row")
        val rows = stripRowsFor(width, height, budget)
        if (rows >= height) return OFF.copy(reason = "single_strip")
        // strip_rows 送 0（由引擎從 budget 決定）；schema 範圍 [0, 16384] 仍成立。
        return StripedExecution(
            striped = true,
            stripRows = 0,
            stripBudgetBytes = budget,
            reason = "memory_bounded"
        )
    }
}
