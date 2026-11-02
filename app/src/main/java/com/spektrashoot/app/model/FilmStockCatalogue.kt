package com.spektrashoot.app.model

import org.json.JSONObject

enum class FilmCategory(val label: String) {
    COLOR_NEGATIVE("彩色負片"),
    BW_NEGATIVE("黑白負片"),
    COLOR_REVERSAL("正片 / 反轉")
}

enum class EngineCompatibility {
    FAST_ONLY,
    SPECTRAL_ONLY,
    BOTH
}

enum class FilmEffect {
    GRAIN,
    HALATION,
    GLARE,
    PUSH_PULL,
    EXPOSURE
}

data class PaperProfile(
    val id: String,
    val name: String,
    val type: String // "color", "bw", "cinema", "direct"
)

data class FilmStock(
    val id: String,
    val displayName: String,
    val category: FilmCategory,
    val boxIso: Int,
    val profileAsset: String,
    val profileVersion: String = "0.3.2",
    val defaultPrintMedium: String,
    val supportedPapers: List<String> = emptyList(),
    val defaultFilmFormat: String = "35mm",
    val engineCompatibility: EngineCompatibility = EngineCompatibility.BOTH,
    val availableEffects: Set<FilmEffect> = setOf(
        FilmEffect.GRAIN,
        FilmEffect.HALATION,
        FilmEffect.GLARE,
        FilmEffect.PUSH_PULL,
        FilmEffect.EXPOSURE
    ),
    val licence: String = "CC BY-SA 4.0 (spektrafilm)",
    val description: String = "",
    val fastMatrix: FloatArray = floatArrayOf(
        1f, 0f, 0f,
        0f, 1f, 0f,
        0f, 0f, 1f
    )
)

object PaperCatalogue {
    val allPapers: List<PaperProfile> = listOf(
        PaperProfile("kodak_portra_endura", "Kodak Portra Endura", "color"),
        PaperProfile("kodak_endura_premier", "Kodak Endura Premier", "color"),
        PaperProfile("kodak_supra_endura", "Kodak Supra Endura", "color"),
        PaperProfile("kodak_ultra_endura", "Kodak Ultra Endura", "color"),
        PaperProfile("kodak_ektacolor_edge", "Kodak Ektacolor Edge", "color"),
        PaperProfile("fujifilm_crystal_archive_typeii", "Fujifilm Crystal Archive II", "color"),
        PaperProfile("ilford_multigrade_iv_rc", "Ilford Multigrade IV RC", "bw"),
        PaperProfile("kodak_2383", "Kodak 2383 Motion Picture", "cinema"),
        PaperProfile("kodak_2393", "Kodak 2393 Motion Picture", "cinema"),
        PaperProfile("scan_direct", "Direct Slide / Scan", "direct")
    )

    fun byId(id: String): PaperProfile? = allPapers.find { it.id == id }

    fun papersForCategory(category: FilmCategory): List<PaperProfile> {
        return when (category) {
            FilmCategory.COLOR_NEGATIVE -> allPapers.filter { it.type == "color" || it.type == "cinema" }
            FilmCategory.BW_NEGATIVE -> allPapers.filter { it.type == "bw" }
            FilmCategory.COLOR_REVERSAL -> allPapers.filter { it.type == "direct" || it.type == "cinema" }
        }
    }
}

object FilmStockCatalogue {

    val all: List<FilmStock> = listOf(
        // --- 彩色負片 ---
        FilmStock(
            id = "kodak_portra_400",
            displayName = "Portra 400",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 400,
            profileAsset = "resources/profiles/kodak_portra_400.json",
            defaultPrintMedium = "kodak_portra_endura",
            supportedPapers = listOf("kodak_portra_endura", "kodak_endura_premier", "fujifilm_crystal_archive_typeii", "kodak_2383"),
            description = "柯達專業人像底片，溫潤膚色與寬廣寬容度",
            fastMatrix = floatArrayOf(
                1.05f, 0.02f, -0.02f,
                -0.02f, 1.03f, 0.01f,
                -0.01f, -0.01f, 1.02f
            )
        ),
        FilmStock(
            id = "kodak_gold_200",
            displayName = "Gold 200",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 200,
            profileAsset = "resources/profiles/kodak_gold_200.json",
            defaultPrintMedium = "kodak_endura_premier",
            supportedPapers = listOf("kodak_endura_premier", "kodak_portra_endura", "kodak_ektacolor_edge"),
            description = "經典暖黃色調，陽光感與生活寫實顆粒",
            fastMatrix = floatArrayOf(
                1.08f, 0.04f, -0.04f,
                -0.01f, 1.04f, 0.01f,
                -0.03f, -0.02f, 0.98f
            )
        ),
        FilmStock(
            id = "kodak_ektar_100",
            displayName = "Ektar 100",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 100,
            profileAsset = "resources/profiles/kodak_ektar_100.json",
            defaultPrintMedium = "kodak_endura_premier",
            supportedPapers = listOf("kodak_endura_premier", "kodak_ultra_endura", "fujifilm_crystal_archive_typeii"),
            description = "超細緻顆粒與鮮豔飽和度，風光攝影首選",
            fastMatrix = floatArrayOf(
                1.08f, -0.02f, 0.01f,
                -0.01f, 1.06f, -0.01f,
                0.01f, 0.01f, 1.04f
            )
        ),
        FilmStock(
            id = "fujifilm_c200",
            displayName = "Fujifilm C200",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 200,
            profileAsset = "resources/profiles/fujifilm_c200.json",
            defaultPrintMedium = "fujifilm_crystal_archive_typeii",
            supportedPapers = listOf("fujifilm_crystal_archive_typeii", "kodak_endura_premier"),
            description = "清新日系青綠調性，自然透亮",
            fastMatrix = floatArrayOf(
                1.02f, -0.01f, 0.03f,
                0.02f, 1.03f, -0.02f,
                0.01f, -0.01f, 1.02f
            )
        ),
        FilmStock(
            id = "fujifilm_pro_400h",
            displayName = "Fujifilm Pro 400H",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 400,
            profileAsset = "resources/profiles/fujifilm_pro_400h.json",
            defaultPrintMedium = "fujifilm_crystal_archive_typeii",
            supportedPapers = listOf("fujifilm_crystal_archive_typeii", "kodak_portra_endura"),
            description = "空氣感薄荷綠與通透陰影，唯美人像經典",
            fastMatrix = floatArrayOf(
                1.01f, 0.01f, 0.02f,
                0.01f, 1.04f, -0.01f,
                -0.01f, 0.01f, 1.03f
            )
        ),
        FilmStock(
            id = "kodak_portra_160",
            displayName = "Portra 160",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 160,
            profileAsset = "resources/profiles/kodak_portra_160.json",
            defaultPrintMedium = "kodak_portra_endura",
            supportedPapers = listOf("kodak_portra_endura", "kodak_endura_premier"),
            description = "細膩極致膚質與柔和對比",
            fastMatrix = floatArrayOf(
                1.04f, 0.01f, -0.01f,
                -0.01f, 1.02f, 0.01f,
                -0.01f, 0.00f, 1.02f
            )
        ),

        // --- 黑白負片 ---
        FilmStock(
            id = "ilford_hp5_plus_400",
            displayName = "Ilford HP5+ 400",
            category = FilmCategory.BW_NEGATIVE,
            boxIso = 400,
            profileAsset = "resources/profiles/ilford_hp5_plus_400.json",
            defaultPrintMedium = "ilford_multigrade_iv_rc",
            supportedPapers = listOf("ilford_multigrade_iv_rc"),
            description = "英國傳統黑白底片，銀鹽顆粒渾厚，寬容度極高",
            fastMatrix = floatArrayOf(
                0.30f, 0.59f, 0.11f,
                0.30f, 0.59f, 0.11f,
                0.30f, 0.59f, 0.11f
            )
        ),
        FilmStock(
            id = "kodak_tri_x_400",
            displayName = "Kodak Tri-X 400",
            category = FilmCategory.BW_NEGATIVE,
            boxIso = 400,
            profileAsset = "resources/profiles/kodak_tri_x_400.json",
            defaultPrintMedium = "ilford_multigrade_iv_rc",
            supportedPapers = listOf("ilford_multigrade_iv_rc"),
            description = "街頭紀實傳奇，硬朗高反差與標誌性顆粒",
            fastMatrix = floatArrayOf(
                0.25f, 0.65f, 0.10f,
                0.25f, 0.65f, 0.10f,
                0.25f, 0.65f, 0.10f
            )
        ),
        FilmStock(
            id = "kodak_tmax_100",
            displayName = "Kodak T-Max 100",
            category = FilmCategory.BW_NEGATIVE,
            boxIso = 100,
            profileAsset = "resources/profiles/kodak_tmax_100.json",
            defaultPrintMedium = "ilford_multigrade_iv_rc",
            supportedPapers = listOf("ilford_multigrade_iv_rc"),
            description = "T-Grain 平板晶體顆粒，超高解像力與線性漸層",
            fastMatrix = floatArrayOf(
                0.28f, 0.60f, 0.12f,
                0.28f, 0.60f, 0.12f,
                0.28f, 0.60f, 0.12f
            )
        ),

        // --- 正片 / 反轉片 ---
        FilmStock(
            id = "kodak_ektachrome_100",
            displayName = "Ektachrome E100",
            category = FilmCategory.COLOR_REVERSAL,
            boxIso = 100,
            profileAsset = "resources/profiles/kodak_ektachrome_100.json",
            defaultPrintMedium = "scan_direct",
            supportedPapers = listOf("scan_direct", "kodak_2383"),
            description = "現代專業彩色正片，中性色彩，純淨藍天與極致細節",
            fastMatrix = floatArrayOf(
                1.06f, 0.01f, -0.01f,
                -0.01f, 1.05f, 0.01f,
                -0.02f, 0.01f, 1.04f
            )
        ),
        FilmStock(
            id = "fujifilm_velvia_100",
            displayName = "Velvia 100",
            category = FilmCategory.COLOR_REVERSAL,
            boxIso = 100,
            profileAsset = "resources/profiles/fujifilm_velvia_100.json",
            defaultPrintMedium = "scan_direct",
            supportedPapers = listOf("scan_direct", "kodak_2383"),
            description = "極致飽和與高銳利度，風景大師的最愛",
            fastMatrix = floatArrayOf(
                1.12f, 0.02f, -0.02f,
                -0.01f, 1.10f, 0.02f,
                0.02f, -0.02f, 1.08f
            )
        ),
        FilmStock(
            id = "fujifilm_provia_100f",
            displayName = "Provia 100F",
            category = FilmCategory.COLOR_REVERSAL,
            boxIso = 100,
            profileAsset = "resources/profiles/fujifilm_provia_100f.json",
            defaultPrintMedium = "scan_direct",
            supportedPapers = listOf("scan_direct", "kodak_2383"),
            description = "標準真實色彩，全能型通用正片",
            fastMatrix = floatArrayOf(
                1.04f, 0.01f, -0.01f,
                -0.01f, 1.05f, 0.01f,
                -0.01f, 0.01f, 1.03f
            )
        )
    )

    fun byId(id: String): FilmStock? = all.find { it.id == id }

    fun byCategory(category: FilmCategory): List<FilmStock> = all.filter { it.category == category }
}
