package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.library.FilmRollPresetCatalogue

/**
 * PTC-FILM-FAMILY-02 r1 · F06 INSTANT — 機身型號與底片目錄的對齊表。
 *
 * 原規劃完整性：每部機身明示它接受的底片格式與可用預設；
 * **不允許 null 回退**——catalog 沒有的格式必須在本階段補上（instant-square），
 * 而不是讓機身拿到 null 目錄。純資料＋純函式，JVM 可測。
 */
data class BodySpec(
    val variant: String,
    /** 這台機身的底片格式標籤（與 [FilmRollPresetCatalogue] 的 filmFormat 一致）。 */
    val filmFormat: String,
    /** 該格式可用的預設 id 清單（至少一個；與目錄對齊，不許懸空）。 */
    val presetIds: List<String>,
) {
    /** 該機身的預設卷：取第一個 preset；目錄若缺該 id 則按格式預設，再缺才 135。 */
    fun defaultPreset() =
        presetIds.firstNotNullOfOrNull { FilmRollPresetCatalogue.byId(it) }
            ?: FilmRollPresetCatalogue.defaultFor(filmFormat)
}

object BodySpecs {
    /** 旁軸 135 標準機：35mm / 半格卷皆可。 */
    val rf = BodySpec(
        variant = "rf",
        filmFormat = "35mm",
        presetIds = listOf("135_36", "135_24", "135_half_72", "135_half_48"),
    )

    /** 半格機：只接受 half-frame 預設。 */
    val hf = BodySpec(
        variant = "hf",
        filmFormat = "half-frame",
        presetIds = listOf("135_half_72", "135_half_48"),
    )

    /** 單反 135：同旁軸的 35mm 目錄。 */
    val slr = BodySpec(
        variant = "slr",
        filmFormat = "35mm",
        presetIds = listOf("135_36", "135_24", "135_half_72", "135_half_48"),
    )

    /** 中片幅機：120 全數。 */
    val mf = BodySpec(
        variant = "mf",
        filmFormat = "645",
        presetIds = listOf("120_6x45_16", "120_6x45_15", "120_6x6_12", "120_6x7_10", "120_6x9_8"),
    )

    /** 數位小相機：不裝卷（單拍）；格式沿用 35mm 裁切目錄只為給預設裁切比。 */
    val ccd = BodySpec(
        variant = "ccd",
        filmFormat = "35mm",
        presetIds = listOf("135_36"),
    )

    /** 即影機：即影方片匣 instant-square，8 格。 */
    val instant = BodySpec(
        variant = "instant",
        filmFormat = "instant-square",
        presetIds = listOf("instant_square_8"),
    )

    private val byVariant: Map<String, BodySpec> =
        listOf(rf, hf, slr, mf, ccd, instant).associateBy { it.variant }

    /** 機身型號 → 對齊表；未識型號回旁軸預設（永不 null）。 */
    fun forVariant(variant: String): BodySpec = byVariant[variant] ?: rf

    val all: List<BodySpec> get() = byVariant.values.toList()
}
