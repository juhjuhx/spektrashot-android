package com.spektrashoot.app.model

import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.render.SourceEncoding
import org.json.JSONObject

enum class EngineType(val label: String) {
    FAST("FAST (ColorMatrix)"),
    SPECTRAL("SPECTRAL (SpektraLab Vulkan)")
}

/**
 * 底片與暗房配方。
 *
 * 所有欄位都會寫入 Native `spk_set_params()` JSON（見 [toSpektraLabParamsJson]），
 * 也會被 [toJsonString] 保存成本地 Recipe。新增欄位時請提升 [SCHEMA_VERSION]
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
    // R9.1: 使用者在相機頁選的輸出畫幅比例（AspectRatioPolicy.Option.id）。
    // 與 filmFormatMm（底片物理片幅 / 容量）刻意分離；存進 Recipe Snapshot，
    // 讓整卷批次顯影與單張匯出都沿用同一決定，重新載入配方也不會走樣。
    val outputAspectRatio: String = "stock",
    // R9.2：Post-Print Tone（輸出後的非破壞式色調），以 JSON 存進 Recipe / Snapshot。
    // 刻意不加入 imagingFingerprint() / filmFingerprint()：
    // 調整亮度不該讓 Native 負片失效、也不該觸發完整光譜重新顯影。
    val postPrintToneJson: String = "",
    // vc91-C：FAST 矩陣的套用強度（0..1），與即時預覽使用同一個值。
    // 只影響 FAST 色彩矩陣路徑，不送入 Native 光譜參數（toSpektraLabParamsJson）。
    val filmStrength: Float = 1.0f
) {

    /**
     * 送給 Native 引擎的參數 JSON。
     * 每個值都在 Native schema 宣告的合法範圍內。
     */
    fun toSpektraLabParamsJson(sourceEncoding: SourceEncoding = SourceEncoding.DEFAULT): String {
        val root = JSONObject()

        // canonical resolver：等價舊 id → canonical；未知/不可用 id 保留原樣，
        // 讓 native 回報可診斷的缺表錯誤，絕不靜默替換成預設或他款。
        val resolution = FilmPresetResolver.resolveCanonical(filmProfileId)
        val canonicalFilmId = resolution.canonicalId
        root.put("film_stock", canonicalFilmId)
        // scan_direct 是內部掃描目標、不是 profile 檔；recipe 仍保留 scan_direct 語意，
        // 只在送往 native 時映射到可載入印紙（明選的其他紙張保持原樣）。
        root.put("print_stock", FilmStockCatalogue.nativePaperFor(canonicalFilmId, paperProfileId))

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

        // Source encoding is an ingress contract fixed by the session that opened the pixels,
        // never by the recipe (RAW linear ProPhoto must not be re-labelled as encoded sRGB).
        root.put("input_color_space", sourceEncoding.colorSpace)
        root.put("input_cctf_decoding", sourceEncoding.cctfDecoding)
        root.put("output_color_space", outputColorSpace)
        root.put("output_cctf_encoding", true)

        if (resolution.isReversal || paperProfileId == FilmStockCatalogue.INTERNAL_SCAN_DIRECT) {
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
        obj.put("outputAspectRatio", outputAspectRatio)
        obj.put("postPrintToneJson", postPrintToneJson)
        obj.put("filmStrength", filmStrength.toDouble())
        return obj.toString()
    }

    /**
     * 影響最終成像的參數集合（用於判斷是否需要重新渲染）。
     * R9.2：Post-Print Tone 刻意不列入——它是輸出後的顯示域調整，
     * 不改變 Native 負片或印相結果，因此不應使 Session / Reprint 失效。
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
                filmProfileId = FilmPresetResolver.canonicalRecipeFilmId(
                    obj.optString("filmProfileId", default.filmProfileId)
                ),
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
                // R9.1 舊配方無此欄 → 原始比例（不裁切），向後相容。
                outputAspectRatio = obj.optString("outputAspectRatio", "stock"),
            // R9.2 舊配方無此欄 → 中性色調，向後相容。
            postPrintToneJson = obj.optString("postPrintToneJson", ""),
            // vc91-C 舊配方無此欄 → 1.0（與過去 FAST 匯出固定強度一致）。
            filmStrength = obj.optDouble("filmStrength", 1.0).toFloat().coerceIn(0f, 1f)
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
                glareStrength = 0.8f,
                filmStrength = stock.fastStrength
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
