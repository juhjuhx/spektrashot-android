package com.spektrashoot.app.model

/**
 * 底片風格預設。每個預設包含：
 * - id: canonical 識別碼（與 FilmStockCatalogue 對齊）
 * - name: 顯示名稱
 * - lutName: 資產目錄下的 LUT 檔案名稱（若無則使用內建矩陣）
 * - matrix: 3x3 色彩轉換矩陣（內建後備，確保離線可運作）
 * - strength: 預設強度 (0-1)
 * - iso: 模擬底片感光度 (ISO)
 */
data class FilmPreset(
    val id: String,
    val name: String,
    val lutName: String? = null,
    val matrix: FloatArray = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    ),
    val strength: Float = 1.0f,
    val iso: Int = 400
)

/**
 * 相機/暗房共用底片預設。清單由 [FilmStockCatalogue] 的 verified canonical 清單推導，
 * 不再維護第二份 legacy id 清單；等價舊 id 透過 canonical resolver 解析。
 */
object FilmPresets {
    val all: List<FilmPreset> by lazy {
        FilmStockCatalogue.verifiedStocks.map { FilmStockCatalogue.presetOf(it) }
    }

    /**
     * canonical id 或明確等價的舊 id（例如 fuji_c200）解析到同一 canonical preset。
     * FAST_ONLY 舊版裝飾底片仍可解析（供舊配方），不可用/未知 id 回 null。
     */
    fun byId(id: String): FilmPreset? =
        FilmStockCatalogue.resolveCanonical(id).preset
}
