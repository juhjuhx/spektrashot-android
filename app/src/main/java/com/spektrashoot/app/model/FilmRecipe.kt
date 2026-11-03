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
    val filmFormatMm: Float = 35.0f,
    val filmExposureEV: Float = 0.0f,
    val pushPullStops: Float = 0.0f,
    val densityCurveGamma: Float = 1.0f,
    val printExposure: Float = 1.0f,
    val mFilterShift: Float = 0.0f,
    val yFilterShift: Float = 0.0f,
    val preflashExposure: Float = 0.0f,
    val grainActive: Boolean = true,
    val grainStrength: Float = 0.8f,
    val grainScale: Float = 1.0f,
    val halationActive: Boolean = true,
    val halationStrength: Float = 1.0f,
    val halationBoostEv: Float = 1.5f,
    val halationScatter: Float = 0.5f,
    val glareActive: Boolean = true,
    val glareStrength: Float = 1.0f,
    val dirCouplersActive: Boolean = false,
    val dirCouplersAmount: Float = 0.5f,
    val renderQuality: String = "full",
    val outputColorSpace: String = "sRGB"
) {

    fun toSpektraLabParamsJson(): String {
        val root = JSONObject()

        root.put("film_stock", filmProfileId)
        val paper = if (paperProfileId == "scan_direct" || paperProfileId.isEmpty()) {
            val stock = FilmStockCatalogue.byId(filmProfileId)
            stock?.defaultPrintMedium ?: "kodak_portra_endura"
        } else {
            paperProfileId
        }
        root.put("print_stock", paper)

        root.put("exposure_compensation_ev", filmExposureEV.coerceIn(-8.0f, 8.0f).toDouble())
        root.put("auto_exposure", false)

        val gamma = (densityCurveGamma + pushPullStops * 0.3f).coerceIn(0.2f, 4.0f)
        root.put("density_curve_gamma", gamma.toDouble())

        root.put("film_format_mm", filmFormatMm.toDouble())

        root.put("halation_active", halationActive)
        root.put("halation_amount", halationStrength.coerceIn(0.0f, 4.0f).toDouble())
        root.put("halation_boost_ev", halationBoostEv.coerceIn(0.0f, 8.0f).toDouble())
        root.put("halation_scatter_amount", halationScatter.coerceIn(0.0f, 4.0f).toDouble())

        root.put("grain_active", grainActive)
        root.put("grain_amount", grainStrength.coerceIn(0.0f, 2.0f).toDouble())
        root.put("grain_sublayers_active", true)

        root.put("dir_couplers_active", dirCouplersActive)
        root.put("dir_couplers_amount", dirCouplersAmount.coerceIn(0.0f, 4.0f).toDouble())

        root.put("glare_active", glareActive)
        root.put("glare_amount", (glareStrength * 2.0f).coerceIn(0.0f, 30.0f).toDouble())

        root.put("print_exposure", printExposure.coerceIn(0.05f, 20.0f).toDouble())
        root.put("m_filter_shift", mFilterShift.coerceIn(-1.0f, 1.0f).toDouble())
        root.put("y_filter_shift", yFilterShift.coerceIn(-1.0f, 1.0f).toDouble())
        root.put("preflash_exposure", preflashExposure.toDouble())

        root.put("input_color_space", "sRGB")
        root.put("input_cctf_decoding", true)
        root.put("output_color_space", outputColorSpace)
        root.put("output_cctf_encoding", true)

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
        obj.put("filmFormatMm", filmFormatMm.toDouble())
        obj.put("filmExposureEV", filmExposureEV.toDouble())
        obj.put("pushPullStops", pushPullStops.toDouble())
        obj.put("densityCurveGamma", densityCurveGamma.toDouble())
        obj.put("printExposure", printExposure.toDouble())
        obj.put("mFilterShift", mFilterShift.toDouble())
        obj.put("yFilterShift", yFilterShift.toDouble())
        obj.put("preflashExposure", preflashExposure.toDouble())
        obj.put("grainActive", grainActive)
        obj.put("grainStrength", grainStrength.toDouble())
        obj.put("grainScale", grainScale.toDouble())
        obj.put("halationActive", halationActive)
        obj.put("halationStrength", halationStrength.toDouble())
        obj.put("halationBoostEv", halationBoostEv.toDouble())
        obj.put("halationScatter", halationScatter.toDouble())
        obj.put("glareActive", glareActive)
        obj.put("glareStrength", glareStrength.toDouble())
        obj.put("dirCouplersActive", dirCouplersActive)
        obj.put("dirCouplersAmount", dirCouplersAmount.toDouble())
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
