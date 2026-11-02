package com.spektrashoot.app.model

import org.json.JSONObject

enum class EngineType(val label: String) {
    FAST("FAST (ColorMatrix)"),
    SPECTRAL("SPECTRAL (SpektraLab Vulkan)")
}

data class FilmRecipe(
    val recipeId: String = "recipe_${System.currentTimeMillis()}",
    val engineType: EngineType = EngineType.SPECTRAL,
    val engineVersion: String = "1.0.0",
    val filmProfileId: String = "kodak_portra_400",
    val paperProfileId: String = "kodak_portra_endura",
    val filmFormat: String = "35mm",
    val filmExposureEV: Float = 0.0f,
    val pushPullStops: Float = 0.0f,
    val printExposure: Float = 1.0f,
    val grainActive: Boolean = true,
    val grainStrength: Float = 0.8f,
    val grainScale: Float = 1.0f,
    val halationActive: Boolean = true,
    val halationStrength: Float = 1.0f,
    val glareActive: Boolean = true,
    val glareStrength: Float = 1.0f,
    val renderQuality: String = "full",
    val outputColorSpace: String = "sRGB"
) {

    /**
     * 產生 SpektraLab C++ 核心引擎所需的 JSON 參數字串。
     * 欄位鍵名完全對照 params.cpp 的 kFields 綱要。
     */
    fun toSpektraLabParamsJson(): String {
        val root = JSONObject()

        // 底片與相紙設定
        root.put("film_stock", filmProfileId)
        val paper = if (paperProfileId == "scan_direct" || paperProfileId.isEmpty()) {
            // 正片模式下，若無相紙則由 engine 處理或使用預設
            val stock = FilmStockCatalogue.byId(filmProfileId)
            stock?.defaultPrintMedium ?: "kodak_portra_endura"
        } else {
            paperProfileId
        }
        root.put("print_stock", paper)

        // 曝光控制：底片曝光補償 (包含 Push/Pull)
        val totalExposureEv = (filmExposureEV + pushPullStops).coerceIn(-8.0f, 8.0f)
        root.put("exposure_compensation_ev", totalExposureEv.toDouble())
        root.put("auto_exposure", false)

        // 底片片幅 (35mm)
        root.put("film_format_mm", 35.0)

        // 空間高光光暈 (Halation)
        root.put("halation_active", halationActive)
        root.put("halation_amount", halationStrength.coerceIn(0.0f, 4.0f).toDouble())
        root.put("halation_boost_ev", 1.5)
        root.put("halation_scatter_amount", 0.5)

        // 物理銀鹽顆粒 (Grain)
        root.put("grain_active", grainActive)
        root.put("grain_amount", grainStrength.coerceIn(0.0f, 2.0f).toDouble())
        root.put("grain_sublayers_active", true)

        // 光學暗房眩光 (Glare)
        root.put("glare_active", glareActive)
        root.put("glare_amount", (glareStrength * 2.0f).coerceIn(0.0f, 30.0f).toDouble())

        // 沖印放大機曝光
        root.put("print_exposure", printExposure.coerceIn(0.05f, 20.0f).toDouble())

        // 色彩管理：輸入與輸出標準 sRGB
        root.put("input_color_space", "sRGB")
        root.put("input_cctf_decoding", true)
        root.put("output_color_space", outputColorSpace)
        root.put("output_cctf_encoding", true)

        // 針對正片（反轉片），開啟 scan_film 模式
        val stock = FilmStockCatalogue.byId(filmProfileId)
        if (stock?.category == FilmCategory.COLOR_REVERSAL || paperProfileId == "scan_direct") {
            root.put("scan_film", true)
        } else {
            root.put("scan_film", false)
        }

        return root.toString()
    }

    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("recipeId", recipeId)
        obj.put("engineType", engineType.name)
        obj.put("engineVersion", engineVersion)
        obj.put("filmProfileId", filmProfileId)
        obj.put("paperProfileId", paperProfileId)
        obj.put("filmFormat", filmFormat)
        obj.put("filmExposureEV", filmExposureEV.toDouble())
        obj.put("pushPullStops", pushPullStops.toDouble())
        obj.put("printExposure", printExposure.toDouble())
        obj.put("grainActive", grainActive)
        obj.put("grainStrength", grainStrength.toDouble())
        obj.put("grainScale", grainScale.toDouble())
        obj.put("halationActive", halationActive)
        obj.put("halationStrength", halationStrength.toDouble())
        obj.put("glareActive", glareActive)
        obj.put("glareStrength", glareStrength.toDouble())
        obj.put("renderQuality", renderQuality)
        obj.put("outputColorSpace", outputColorSpace)
        return obj.toString()
    }

    companion object {
        fun defaultFor(stock: FilmStock): FilmRecipe {
            return FilmRecipe(
                filmProfileId = stock.id,
                paperProfileId = stock.defaultPrintMedium,
                grainActive = true,
                grainStrength = when (stock.category) {
                    FilmCategory.BW_NEGATIVE -> 1.0f
                    FilmCategory.COLOR_NEGATIVE -> 0.8f
                    FilmCategory.COLOR_REVERSAL -> 0.4f
                },
                halationActive = stock.category != FilmCategory.BW_NEGATIVE,
                halationStrength = 1.0f,
                glareActive = true,
                glareStrength = 0.8f
            )
        }
    }
}
