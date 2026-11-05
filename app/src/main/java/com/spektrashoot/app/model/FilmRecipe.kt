package com.spektrashoot.app.model

import org.json.JSONArray
import org.json.JSONObject

enum class EngineType(val label: String) {
    FAST("FAST (ColorMatrix)"),
    SPECTRAL("SPECTRAL (SpektraLab Vulkan)")
}

/**
 * Five evenly spaced output control points for a display-space tone curve.
 * Point x positions are fixed at 0, .25, .5, .75 and 1 so recipes stay compact
 * and interpolation remains deterministic across preview and export.
 */
data class ToneCurve(
    val point0: Float = 0f,
    val point1: Float = 0.25f,
    val point2: Float = 0.5f,
    val point3: Float = 0.75f,
    val point4: Float = 1f
) {
    fun pointAt(index: Int): Float = when (index) {
        0 -> point0
        1 -> point1
        2 -> point2
        3 -> point3
        4 -> point4
        else -> throw IndexOutOfBoundsException("Tone curve point $index")
    }

    fun withPoint(index: Int, value: Float): ToneCurve {
        val clamped = value.coerceIn(0f, 1f)
        return when (index) {
            0 -> copy(point0 = clamped)
            1 -> copy(point1 = clamped)
            2 -> copy(point2 = clamped)
            3 -> copy(point3 = clamped)
            4 -> copy(point4 = clamped)
            else -> throw IndexOutOfBoundsException("Tone curve point $index")
        }
    }

    fun map(input: Float): Float {
        val scaled = input.coerceIn(0f, 1f) * 4f
        val left = scaled.toInt().coerceAtMost(3)
        val amount = scaled - left
        return (pointAt(left) * (1f - amount) + pointAt(left + 1) * amount).coerceIn(0f, 1f)
    }

    fun toJsonArray(): JSONArray = JSONArray()
        .put(point0.toDouble())
        .put(point1.toDouble())
        .put(point2.toDouble())
        .put(point3.toDouble())
        .put(point4.toDouble())

    companion object {
        val IDENTITY = ToneCurve()

        fun fromJsonArray(points: JSONArray?): ToneCurve {
            fun read(index: Int, fallback: Float): Float =
                points?.optDouble(index, fallback.toDouble())?.toFloat()?.coerceIn(0f, 1f) ?: fallback
            return ToneCurve(read(0, 0f), read(1, 0.25f), read(2, 0.5f), read(3, 0.75f), read(4, 1f))
        }
    }
}

/**
 * 全域 Post-Print 調色參數。這些值只作用於完成底片／相紙渲染後的影像，
 * 不寫入 SpektraLab Native 參數。
 */
data class PostPrintTone(
    val exposureEv: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val masterCurve: ToneCurve = ToneCurve.IDENTITY,
    val redCurve: ToneCurve = ToneCurve.IDENTITY,
    val greenCurve: ToneCurve = ToneCurve.IDENTITY,
    val blueCurve: ToneCurve = ToneCurve.IDENTITY
) {
    val isNeutral: Boolean get() = this == DEFAULT

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("exposureEv", exposureEv.toDouble())
        put("brightness", brightness.toDouble())
        put("contrast", contrast.toDouble())
        put("highlights", highlights.toDouble())
        put("shadows", shadows.toDouble())
        put("whites", whites.toDouble())
        put("blacks", blacks.toDouble())
        put("saturation", saturation.toDouble())
        put("vibrance", vibrance.toDouble())
        put("temperature", temperature.toDouble())
        put("tint", tint.toDouble())
        put("masterCurve", masterCurve.toJsonArray())
        put("redCurve", redCurve.toJsonArray())
        put("greenCurve", greenCurve.toJsonArray())
        put("blueCurve", blueCurve.toJsonArray())
    }

    companion object {
        val DEFAULT = PostPrintTone()

        fun fromJsonObject(json: JSONObject?): PostPrintTone {
            if (json == null) return DEFAULT
            return PostPrintTone(
                exposureEv = json.optDouble("exposureEv", 0.0).toFloat().coerceIn(-5f, 5f),
                brightness = json.optDouble("brightness", 0.0).toFloat().coerceIn(-1f, 1f),
                contrast = json.optDouble("contrast", 0.0).toFloat().coerceIn(-1f, 1f),
                highlights = json.optDouble("highlights", 0.0).toFloat().coerceIn(-1f, 1f),
                shadows = json.optDouble("shadows", 0.0).toFloat().coerceIn(-1f, 1f),
                whites = json.optDouble("whites", 0.0).toFloat().coerceIn(-1f, 1f),
                blacks = json.optDouble("blacks", 0.0).toFloat().coerceIn(-1f, 1f),
                saturation = json.optDouble("saturation", 0.0).toFloat().coerceIn(-1f, 1f),
                vibrance = json.optDouble("vibrance", 0.0).toFloat().coerceIn(-1f, 1f),
                temperature = json.optDouble("temperature", 0.0).toFloat().coerceIn(-1f, 1f),
                tint = json.optDouble("tint", 0.0).toFloat().coerceIn(-1f, 1f),
                masterCurve = ToneCurve.fromJsonArray(json.optJSONArray("masterCurve")),
                redCurve = ToneCurve.fromJsonArray(json.optJSONArray("redCurve")),
                greenCurve = ToneCurve.fromJsonArray(json.optJSONArray("greenCurve")),
                blueCurve = ToneCurve.fromJsonArray(json.optJSONArray("blueCurve"))
            )
        }
    }
}

/**
 * 底片與暗房配方。
 *
 * Film／Print 渲染參數會寫入 Native `spk_set_params()`；Post-Print 色調與輸出構圖
 * 保存在 Recipe 並套用於 Native 輸出之後。新增欄位時請提升 [SCHEMA_VERSION]，
 * 並在 [fromJsonString] 補上向後相容的預設值。
 */
data class FilmRecipe(
    val recipeId: String = "recipe_${System.currentTimeMillis()}",
    val recipeName: String = "Untitled",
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
    val outputColorSpace: String = "sRGB",
    // R8.3: Film Format / Film Edge / Date Imprint — output composition fields,
    // applied AFTER native spectral render (not in Vulkan kernel).
    val filmEdge: Boolean = false,
    val dateImprint: Boolean = false,
    val dateFormat: String = "yyyy-MM-dd",
    val borderStyle: String = "none", // none / white / black / film-grain
    val borderWidthPx: Int = 0,
    val frameNumberOverlay: Boolean = false,
    // R8.4: Exposure metadata captured at shutter time (Film Roll mode records these per frame).
    val iso: Int = 400,
    val shutterSpeed: String = "1/125",
    // R9.1 geometry is downstream of the spectral engine.
    val captureAspectRatioId: String = CaptureAspectRatio.FOUR_THREE.id,
    val paperAspectRatioId: String = PaperAspectRatio.CAPTURE.id,
    val paperFitModeId: String = PaperFitMode.FILL.id,
    val postPrintTone: PostPrintTone = PostPrintTone.DEFAULT
) {

    /**
     * 送給 Native 引擎的參數 JSON。
     * 每個值都在 Native schema 宣告的合法範圍內。
     */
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

        // Push/pull 走顯影曲線 gamma（Development Emulation），與曝光補償互相獨立。
        val gamma = (densityCurveGamma + pushPullStops * 0.3f).coerceIn(0.2f, 4.0f)
        root.put("density_curve_gamma", gamma.toDouble())

        root.put("film_format_mm", filmFormatMm.toDouble())

        root.put("halation_active", halationActive)
        root.put("halation_amount", halationStrength.coerceIn(0.0f, 4.0f).toDouble())
        root.put("halation_boost_ev", halationBoostEv.coerceIn(0.0f, 8.0f).toDouble())
        // Native schema: halation_scatter_amount 合法範圍 0.0 - 1.0
        root.put("halation_scatter_amount", halationScatter.coerceIn(0.0f, 1.0f).toDouble())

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
        // Native schema: preflash_exposure 合法範圍 0.0 - 1.0
        root.put("preflash_exposure", preflashExposure.coerceIn(0.0f, 1.0f).toDouble())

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

    /**
     * 本地保存格式（含 schemaVersion，可載入舊配方）。
     */
    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("schemaVersion", SCHEMA_VERSION)
        obj.put("recipeId", recipeId)
        obj.put("recipeName", recipeName)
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
        // R8.3 output composition fields
        obj.put("filmEdge", filmEdge)
        obj.put("dateImprint", dateImprint)
        obj.put("dateFormat", dateFormat)
        obj.put("borderStyle", borderStyle)
        obj.put("borderWidthPx", borderWidthPx)
        obj.put("frameNumberOverlay", frameNumberOverlay)
        // R8.4 exposure metadata
        obj.put("iso", iso)
        obj.put("shutterSpeed", shutterSpeed)
        obj.put("captureAspectRatioId", captureAspectRatioId)
        obj.put("paperAspectRatioId", paperAspectRatioId)
        obj.put("paperFitModeId", paperFitModeId)
        obj.put("postPrintTone", postPrintTone.toJsonObject())
        return obj.toString()
    }

    /**
     * 影響最終成像的參數集合（用於判斷是否需要重新渲染）。
     * 不含 recipeId / recipeName 等純識別欄位。
     */
    fun imagingFingerprint(): Int {
        var h = 17
        fun mix(v: Int) { h = h * 31 + v }
        mix(engineType.ordinal)
        mix(filmProfileId.hashCode())
        mix(paperProfileId.hashCode())
        mix(filmFormatMm.toRawBits())
        mix(filmExposureEV.toRawBits())
        mix(pushPullStops.toRawBits())
        mix(densityCurveGamma.toRawBits())
        mix(printExposure.toRawBits())
        mix(mFilterShift.toRawBits())
        mix(yFilterShift.toRawBits())
        mix(preflashExposure.toRawBits())
        mix(grainActive.hashCode())
        mix(grainStrength.toRawBits())
        mix(halationActive.hashCode())
        mix(halationStrength.toRawBits())
        mix(halationBoostEv.toRawBits())
        mix(halationScatter.toRawBits())
        mix(glareActive.hashCode())
        mix(glareStrength.toRawBits())
        mix(dirCouplersActive.hashCode())
        mix(dirCouplersAmount.toRawBits())
        return h
    }

    /**
     * 影響底片（負片）的參數集合。這些改變必須重跑 Film Development。
     * 若只有印相側參數改變，則可以走 `spk_reprint()`。
     */
    fun filmFingerprint(): Int {
        var h = 31
        fun mix(v: Int) { h = h * 37 + v }
        mix(filmProfileId.hashCode())
        mix(filmFormatMm.toRawBits())
        mix(filmExposureEV.toRawBits())
        mix(pushPullStops.toRawBits())
        mix(densityCurveGamma.toRawBits())
        mix(grainActive.hashCode())
        mix(grainStrength.toRawBits())
        mix(halationActive.hashCode())
        mix(halationStrength.toRawBits())
        mix(halationBoostEv.toRawBits())
        mix(halationScatter.toRawBits())
        mix(dirCouplersActive.hashCode())
        mix(dirCouplersAmount.toRawBits())
        return h
    }

    companion object {
        const val SCHEMA_VERSION = 7

        fun fromJsonString(json: String): FilmRecipe {
            val obj = JSONObject(json)
            // 舊版（schemaVersion 1）沒有以下欄位，全部給預設值。
            val default = defaultFor(FilmStockCatalogue.byId("kodak_portra_400") ?: FilmStockCatalogue.all.first())
            return FilmRecipe(
                recipeId = obj.optString("recipeId", "recipe_${System.currentTimeMillis()}"),
                recipeName = obj.optString("recipeName", obj.optString("name", "Untitled")),
                engineType = runCatching {
                    EngineType.valueOf(obj.optString("engineType", EngineType.SPECTRAL.name))
                }.getOrDefault(EngineType.SPECTRAL),
                engineVersion = obj.optString("engineVersion", "1.0.0"),
                filmProfileId = obj.optString("filmProfileId", default.filmProfileId),
                paperProfileId = obj.optString("paperProfileId", default.paperProfileId),
                filmFormat = obj.optString("filmFormat", default.filmFormat),
                filmFormatMm = obj.optDouble("filmFormatMm", default.filmFormatMm.toDouble()).toFloat(),
                filmExposureEV = obj.optDouble("filmExposureEV", 0.0).toFloat(),
                pushPullStops = obj.optDouble("pushPullStops", 0.0).toFloat(),
                densityCurveGamma = obj.optDouble("densityCurveGamma", 1.0).toFloat(),
                printExposure = obj.optDouble("printExposure", 1.0).toFloat(),
                mFilterShift = obj.optDouble("mFilterShift", 0.0).toFloat(),
                yFilterShift = obj.optDouble("yFilterShift", 0.0).toFloat(),
                preflashExposure = obj.optDouble("preflashExposure", 0.0).toFloat(),
                grainActive = obj.optBoolean("grainActive", true),
                grainStrength = obj.optDouble("grainStrength", 0.8).toFloat(),
                grainScale = obj.optDouble("grainScale", 1.0).toFloat(),
                halationActive = obj.optBoolean("halationActive", true),
                halationStrength = obj.optDouble("halationStrength", 1.0).toFloat(),
                halationBoostEv = obj.optDouble("halationBoostEv", 1.5).toFloat(),
                halationScatter = obj.optDouble("halationScatter", 0.5).toFloat(),
                glareActive = obj.optBoolean("glareActive", true),
                glareStrength = obj.optDouble("glareStrength", 1.0).toFloat(),
                dirCouplersActive = obj.optBoolean("dirCouplersActive", false),
                dirCouplersAmount = obj.optDouble("dirCouplersAmount", 0.5).toFloat(),
                renderQuality = obj.optString("renderQuality", "full"),
                outputColorSpace = obj.optString("outputColorSpace", "sRGB"),
                // R8.3 output composition fields (backward-compatible defaults)
                filmEdge = obj.optBoolean("filmEdge", false),
                dateImprint = obj.optBoolean("dateImprint", false),
                dateFormat = obj.optString("dateFormat", "yyyy-MM-dd"),
                borderStyle = obj.optString("borderStyle", "none"),
                borderWidthPx = obj.optInt("borderWidthPx", 0),
                frameNumberOverlay = obj.optBoolean("frameNumberOverlay", false),
                // R8.4 exposure metadata (backward-compatible defaults)
                iso = obj.optInt("iso", 400),
                shutterSpeed = obj.optString("shutterSpeed", "1/125"),
                // Old recipes preserve their physical-film crop until the user changes it.
                captureAspectRatioId = CaptureAspectRatio.fromId(
                    obj.optString("captureAspectRatioId", CaptureAspectRatio.FOUR_THREE.id)
                ).id,
                paperAspectRatioId = PaperAspectRatio.fromId(
                    obj.optString("paperAspectRatioId", PaperAspectRatio.LEGACY_FILM.id)
                ).id,
                paperFitModeId = PaperFitMode.fromId(
                    obj.optString("paperFitModeId", PaperFitMode.FILL.id)
                ).id,
                postPrintTone = PostPrintTone.fromJsonObject(obj.optJSONObject("postPrintTone"))
            )
        }

        fun defaultFor(stock: FilmStock): FilmRecipe {
            return FilmRecipe(
                filmProfileId = stock.id,
                recipeName = stock.displayName,
                paperProfileId = stock.defaultPrintMedium,
                filmFormat = stock.defaultFilmFormat,
                filmFormatMm = when (stock.defaultFilmFormat) {
                    "half" -> 17.5f
                    "35mm" -> 35.0f
                    "645" -> 56.0f
                    "6x6" -> 56.0f
                    "6x7" -> 70.0f
                    else -> 35.0f
                },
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

        /** 可選底片格式（UI 用）。 */
        val filmFormats: List<Pair<String, Float>> = listOf(
            "half" to 17.5f,
            "35mm" to 35.0f,
            "645" to 56.0f,
            "6x6" to 56.0f,
            "6x7" to 70.0f
        )
    }
}
