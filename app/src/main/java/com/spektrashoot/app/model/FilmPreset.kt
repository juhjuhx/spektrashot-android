package com.spektrashoot.app.model

/**
 * 底片風格預設。每個預設包含：
 * - id: 獨立識別碼
 * - name: 顯示名稱
 * - lutName: 資產目錄下的 LUT 檔案名稱（若無則使用內建矩陣）
 * - matrix: 3x3 色彩轉換矩陣（內建後備，確保離線可運作）
 * - strength: 預設強度 (0-1)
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
    val strength: Float = 1.0f
)

/** 預設底片風格清單（至少 6 種，全部離線可用） */
object FilmPresets {
    val all: List<FilmPreset> = listOf(
        FilmPreset(
            id = "kodak_portra_400",
            name = "Kodak Portra 400",
            matrix = floatArrayOf(
                1.05f, 0.02f, -0.02f,
                -0.02f, 1.03f, 0.01f,
                -0.01f, -0.01f, 1.02f
            ),
            strength = 0.9f
        ),
        FilmPreset(
            id = "fuji_superia_xtra_400",
            name = "Fuji Superia X-TRA 400",
            matrix = floatArrayOf(
                1.03f, -0.01f, 0.02f,
                0.01f, 1.02f, -0.02f,
                0.02f, -0.01f, 1.01f
            ),
            strength = 0.9f
        ),
        FilmPreset(
            id = "ilford_hp5_plus",
            name = "Ilford HP5 Plus (B&W)",
            matrix = floatArrayOf(
                0.30f, 0.59f, 0.11f,
                0.30f, 0.59f, 0.11f,
                0.30f, 0.59f, 0.11f
            ),
            strength = 1.0f
        ),
        FilmPreset(
            id = "kodak_trix_400",
            name = "Kodak Tri-X 400 (B&W)",
            matrix = floatArrayOf(
                0.25f, 0.65f, 0.10f,
                0.25f, 0.65f, 0.10f,
                0.25f, 0.65f, 0.10f
            ),
            strength = 1.0f
        ),
        FilmPreset(
            id = "kodak_ektar_100",
            name = "Kodak Ektar 100",
            matrix = floatArrayOf(
                1.08f, -0.02f, 0.01f,
                -0.01f, 1.06f, -0.01f,
                0.01f, 0.01f, 1.04f
            ),
            strength = 0.95f
        ),
        FilmPreset(
            id = "fuji_provia_100f",
            name = "Fuji Provia 100F",
            matrix = floatArrayOf(
                1.04f, 0.01f, -0.01f,
                -0.01f, 1.05f, 0.01f,
                -0.01f, 0.01f, 1.03f
            ),
            strength = 0.9f
        ),
        FilmPreset(
            id = "warm_vintage",
            name = "Warm Vintage",
            matrix = floatArrayOf(
                1.10f, 0.03f, -0.03f,
                -0.02f, 1.02f, 0.02f,
                -0.03f, -0.01f, 1.05f
            ),
            strength = 0.85f
        ),
        FilmPreset(
            id = "cool_teal",
            name = "Cool Teal",
            matrix = floatArrayOf(
                0.98f, -0.02f, 0.04f,
                -0.01f, 1.01f, -0.03f,
                0.03f, -0.02f, 1.02f
            ),
            strength = 0.85f
        )
    )

    fun byId(id: String): FilmPreset? = all.find { it.id == id }
}
