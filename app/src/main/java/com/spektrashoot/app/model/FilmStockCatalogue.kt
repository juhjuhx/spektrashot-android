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

/**
 * 單一 canonical 可用性狀態。
 * - VERIFIED：已打包且通過 manifest/資產對帳的 native profile（FAST 矩陣是否存在看 supportsFast）。
 * - FAST_ONLY：只有 FAST 色彩矩陣，無 native profile，不得宣稱 FULL。
 * - UNAVAILABLE：未知、未授權、缺表或不是底片；reason 必須可診斷。
 * - INTERNAL：引擎內部目標（scan_direct），不是可選底片/紙張檔。
 */
enum class FilmAssetStatus {
    VERIFIED,
    FAST_ONLY,
    UNAVAILABLE,
    INTERNAL
}

/** 紙張 / print target 的解析結果，與底片解析同一組狀態語意。 */
data class PrintTargetResolution(
    val requestedPaperId: String,
    val logicalPaperId: String,
    val nativePrintStock: String,
    val status: FilmAssetStatus,
    val reason: String?,
) {
    val isAvailable: Boolean
        get() = status == FilmAssetStatus.VERIFIED || status == FilmAssetStatus.INTERNAL
    val isInternalTarget: Boolean
        get() = status == FilmAssetStatus.INTERNAL
}

/**
 * stored preference（last_stock_id / last_preset_id）的解析結果：
 * - MIGRATED：舊等價 alias 已 canonical 化，可安全寫回 canonical id。
 * - UNCHANGED：已是 canonical 且可用。
 * - UNAVAILABLE：未知/未授權/ISO 不符/內部目標；不得替換成預設卷，保留原 ID 與 reason。
 */
enum class StoredFilmIdStatus { MIGRATED, UNCHANGED, UNAVAILABLE }

data class StoredFilmIdResolution(
    val requestedId: String?,
    val canonicalId: String?,
    val status: StoredFilmIdStatus,
    val migrated: Boolean,
    val film: FilmCanonicalResolution?,
    val reason: String?,
) {
    val isAvailable: Boolean
        get() = status != StoredFilmIdStatus.UNAVAILABLE
}

/** canonical ID / availability 的單一結果，所有 resolver 與 UI 都讀這份。 */
data class FilmCanonicalResolution(
    val requestedId: String,
    val canonicalId: String,
    val status: FilmAssetStatus,
    val stock: FilmStock?,
    val preset: FilmPreset?,
    val nativeProfileId: String?,
    val migrated: Boolean,
    val reason: String?,
    val supportsFast: Boolean,
    val supportsFull: Boolean,
    val isReversal: Boolean,
) {
    val isAvailable: Boolean
        get() = status == FilmAssetStatus.VERIFIED || status == FilmAssetStatus.FAST_ONLY
    val isInternalTarget: Boolean
        get() = status == FilmAssetStatus.INTERNAL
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
    ),
    /** FAST 矩陣預設強度；與舊 FilmPresets 對齊。 */
    val fastStrength: Float = 1.0f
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
            ),
            fastStrength = 0.9f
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
            ),
            fastStrength = 0.92f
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
            ),
            fastStrength = 0.95f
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
            ),
            fastStrength = 0.88f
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
            ),
            fastStrength = 0.9f
        ),
        // --- 已對帳打包的補充 kernel：X-Tra 400（manifest LOADED_VALID、stage=filming） ---
        FilmStock(
            id = "fujifilm_xtra_400",
            displayName = "Fujifilm X-Tra 400",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 400,
            profileAsset = "resources/profiles/fujifilm_xtra_400.json",
            defaultPrintMedium = "fujifilm_crystal_archive_typeii",
            supportedPapers = listOf("fujifilm_crystal_archive_typeii", "kodak_endura_premier"),
            licence = "CC BY-SA 4.0 (spektrafilm)",
            description = "Superia X-Tra 400：高寬容度日常彩色負片",
            fastMatrix = floatArrayOf(
                1.03f, -0.01f, 0.02f,
                0.01f, 1.02f, -0.02f,
                0.02f, -0.01f, 1.01f
            ),
            fastStrength = 0.9f
        )
    )

    /** 引擎內部直掃目標；不是 profile 檔，也不是缺紙。 */
    const val INTERNAL_SCAN_DIRECT = "scan_direct"

    /**
     * 只在同一款底片且資產可證時才合併的舊 id。
     * 刻意不含 Velvia 50（ISO 50）↔ Velvia 100（ISO 100）等不同 ISO/推片。
     */
    val LEGACY_EQUIVALENT_ALIASES: Map<String, String> = mapOf(
        "fuji_c200" to "fujifilm_c200",
        "fuji_superia_xtra_400" to "fujifilm_xtra_400",
        "fuji_provia_100f" to "fujifilm_provia_100f",
        "ilford_hp5_plus" to "ilford_hp5_plus_400",
        "kodak_trix_400" to "kodak_tri_x_400",
    )

    /**
     * alias 等價證據。legacyBoxIso 來源為 base 8245a37 的
     * app/src/main/java/com/spektrashoot/app/model/FilmPreset.kt（FilmPresets.all 的
     * FilmPreset.id / FilmPreset.iso）；canonicalAssetSha256 為已打包 canonical profile
     * 在 profiles_manifest.json 與磁碟檔案的 SHA-256。兩者一致才允許自動遷移。
     */
    const val LEGACY_ALIAS_SOURCE_REF =
        "8245a37:app/src/main/java/com/spektrashoot/app/model/FilmPreset.kt"

    data class FilmAliasEvidence(
        val legacyId: String,
        val canonicalId: String,
        val legacyBoxIso: Int,
        val canonicalBoxIso: Int,
        val canonicalAssetSha256: String,
        val legacySourceRef: String = LEGACY_ALIAS_SOURCE_REF,
    )

    val LEGACY_ALIAS_EVIDENCE: Map<String, FilmAliasEvidence> = mapOf(
        "fuji_c200" to FilmAliasEvidence(
            legacyId = "fuji_c200",
            canonicalId = "fujifilm_c200",
            legacyBoxIso = 200,
            canonicalBoxIso = 200,
            canonicalAssetSha256 = "30db07d88090aadc62e03d18c2c51f67a20a1673390c69f99933b7ed5406d2c8",
        ),
        "fuji_superia_xtra_400" to FilmAliasEvidence(
            legacyId = "fuji_superia_xtra_400",
            canonicalId = "fujifilm_xtra_400",
            legacyBoxIso = 400,
            canonicalBoxIso = 400,
            canonicalAssetSha256 = "5f2a3642c7c8db5e750d7366c34b47d24b89ad78d2abe41da4b5282fd4286e58",
        ),
        "fuji_provia_100f" to FilmAliasEvidence(
            legacyId = "fuji_provia_100f",
            canonicalId = "fujifilm_provia_100f",
            legacyBoxIso = 100,
            canonicalBoxIso = 100,
            canonicalAssetSha256 = "f061f7aa55e3fefe1c89ee2edb8555a2d44fe8167d02f663c787067d131137b6",
        ),
        "ilford_hp5_plus" to FilmAliasEvidence(
            legacyId = "ilford_hp5_plus",
            canonicalId = "ilford_hp5_plus_400",
            legacyBoxIso = 400,
            canonicalBoxIso = 400,
            canonicalAssetSha256 = "a09ccdb57816f220ab598e534318a743ef79e16a300f8bd2de7453d451fe8ec5",
        ),
        "kodak_trix_400" to FilmAliasEvidence(
            legacyId = "kodak_trix_400",
            canonicalId = "kodak_tri_x_400",
            legacyBoxIso = 400,
            canonicalBoxIso = 400,
            canonicalAssetSha256 = "a54be071c6a055a9a49acb7072d10bf0b1bcddf9c0a459b0800a9b14bb66b1f1",
        ),
    )

    /** 明確不合并的非等價 legacy id 證據（同 base 8245a37）；例如 Velvia 50 vs Velvia 100。 */
    data class LegacyNonEquivalentEvidence(
        val legacyId: String,
        val legacyBoxIso: Int,
        val closestCanonicalId: String,
        val canonicalBoxIso: Int,
        val sourceRef: String = LEGACY_ALIAS_SOURCE_REF,
    )

    val LEGACY_NON_EQUIVALENT_EVIDENCE: List<LegacyNonEquivalentEvidence> = listOf(
        LegacyNonEquivalentEvidence(
            legacyId = "fuji_velvia_50",
            legacyBoxIso = 50,
            closestCanonicalId = "fujifilm_velvia_100",
            canonicalBoxIso = 100,
        )
    )

    /**
     * 實際打包在 APK（未列 ignoreAssetsPattern）、stage=filming、type=negative/positive
     * 且非 LICENSE_PENDING 的 23 個 native 底片 profile。manifest 有列不代表這裡有。
     */
    val BUNDLED_VERIFIED_FILM_IDS: Set<String> = setOf(
        "fujifilm_c200",
        "fujifilm_pro_400h",
        "fujifilm_provia_100f",
        "fujifilm_velvia_100",
        "fujifilm_xtra_400",
        "ilford_hp5_plus_400",
        "kodak_ektachrome_100",
        "kodak_ektar_100",
        "kodak_gold_200",
        "kodak_kodachrome_64",
        "kodak_portra_160",
        "kodak_portra_400",
        "kodak_portra_800",
        "kodak_portra_800_push1",
        "kodak_portra_800_push2",
        "kodak_tmax_100",
        "kodak_tri_x_400",
        "kodak_ultramax_400",
        "kodak_verita_200d",
        "kodak_vision3_200t",
        "kodak_vision3_250d",
        "kodak_vision3_500t",
        "kodak_vision3_50d",
    )

    /** 實際打包的 9 個 stage=printing 紙張 profile；scan_direct 走 INTERNAL 不算在此。 */
    val BUNDLED_VERIFIED_PAPER_IDS: Set<String> = setOf(
        "fujifilm_crystal_archive_typeii",
        "ilford_multigrade_iv_rc",
        "kodak_2383",
        "kodak_2393",
        "kodak_ektacolor_edge",
        "kodak_endura_premier",
        "kodak_portra_endura",
        "kodak_supra_endura",
        "kodak_ultra_endura",
    )

    private val REVERSAL_FILM_IDS: Set<String> = setOf(
        "kodak_ektachrome_100",
        "fujifilm_velvia_100",
        "fujifilm_provia_100f",
        "kodak_kodachrome_64",
    )

    /** 舊版裝飾底片：只有 FAST 矩陣，沒有 native profile，不可宣稱 FULL。 */
    private val legacyFastOnlyStocks: List<FilmStock> = listOf(
        FilmStock(
            id = "warm_vintage",
            displayName = "Warm Vintage",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 200,
            profileAsset = "",
            defaultPrintMedium = "kodak_portra_endura",
            engineCompatibility = EngineCompatibility.FAST_ONLY,
            licence = "LEGACY_FAST_ONLY",
            description = "舊版 FAST 色彩矩陣裝飾底片（無 native profile）",
            fastMatrix = floatArrayOf(
                1.10f, 0.03f, -0.03f,
                -0.02f, 1.02f, 0.02f,
                -0.03f, -0.01f, 1.05f
            ),
            fastStrength = 0.85f
        ),
        FilmStock(
            id = "cool_teal",
            displayName = "Cool Teal",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 400,
            profileAsset = "",
            defaultPrintMedium = "kodak_portra_endura",
            engineCompatibility = EngineCompatibility.FAST_ONLY,
            licence = "LEGACY_FAST_ONLY",
            description = "舊版 FAST 色彩矩陣裝飾底片（無 native profile）",
            fastMatrix = floatArrayOf(
                0.98f, -0.02f, 0.04f,
                -0.01f, 1.01f, -0.03f,
                0.03f, -0.02f, 1.02f
            ),
            fastStrength = 0.85f
        )
    )

    /** 所有已驗證可選 canonical 底片（13）：與 [all] 及 [FilmPresets.all] 單一來源對齊。 */
    val verifiedStocks: List<FilmStock>
        get() = all

    fun byId(id: String): FilmStock? =
        all.find { it.id == id }
            ?: legacyFastOnlyStocks.find { it.id == id }

    fun byCategory(category: FilmCategory): List<FilmStock> = all.filter { it.category == category }

    fun presetOf(stock: FilmStock): FilmPreset = FilmPreset(
        id = stock.id,
        name = stock.displayName,
        matrix = stock.fastMatrix,
        strength = stock.fastStrength,
        iso = stock.boxIso
    )

    fun legacyAliasesFor(canonicalId: String): List<String> =
        LEGACY_EQUIVALENT_ALIASES.filterValues { it == canonicalId }.keys.sorted()

    /** 只替換已核對的等價舊 id；未知/不可用 id 原樣保留，絕不默改別款。 */
    fun canonicalIdOrSelf(rawId: String): String =
        LEGACY_EQUIVALENT_ALIASES[rawId] ?: rawId

    /** 舊配方存回時用 canonical；不可用/未知保持原 id，交由載入端明確拒絕。 */
    fun canonicalIdForRecipe(rawId: String): String {
        val resolution = resolveCanonical(rawId)
        return if (resolution.isAvailable) resolution.canonicalId else rawId
    }

    fun resolveCanonical(rawId: String): FilmCanonicalResolution {
        val requested = rawId.trim()
        if (requested.isEmpty()) {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = rawId,
                status = FilmAssetStatus.UNAVAILABLE,
                stock = null,
                preset = null,
                nativeProfileId = null,
                migrated = false,
                reason = "UNKNOWN_FILM:<blank>",
                supportsFast = false,
                supportsFull = false,
                isReversal = false,
            )
        }
        val aliasTarget = LEGACY_EQUIVALENT_ALIASES[requested]
        val canonical = aliasTarget ?: requested
        val migrated = aliasTarget != null

        if (canonical == INTERNAL_SCAN_DIRECT) {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.INTERNAL,
                stock = null,
                preset = null,
                nativeProfileId = INTERNAL_SCAN_DIRECT,
                migrated = false,
                reason = "INTERNAL_TARGET_NOT_A_FILM:scan_direct 是直掃內部目標，不是可選底片",
                supportsFast = false,
                supportsFull = false,
                isReversal = false,
            )
        }

        val manifestEntry = ProfileManifestCatalogue.filmEntry(canonical)
            ?: ProfileManifestCatalogue.paperEntry(canonical)
        if (manifestEntry?.loadStatus == "EXCLUDED_LICENSE_PENDING") {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.UNAVAILABLE,
                stock = null,
                preset = null,
                nativeProfileId = null,
                migrated = migrated,
                reason = "LICENSE_PENDING:${manifestEntry.licence}",
                supportsFast = false,
                supportsFull = false,
                isReversal = false,
            )
        }

        if (requested == "fuji_velvia_50" || canonical == "fuji_velvia_50") {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.UNAVAILABLE,
                stock = null,
                preset = null,
                nativeProfileId = null,
                migrated = false,
                reason = "UNAVAILABLE_LEGACY_ISO_MISMATCH:Velvia 50 (ISO 50) 與 Velvia 100 (ISO 100) 非同款，不自動替換",
                supportsFast = false,
                supportsFull = false,
                isReversal = true,
            )
        }

        if (PaperCatalogue.byId(canonical) != null) {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.UNAVAILABLE,
                stock = null,
                preset = null,
                nativeProfileId = null,
                migrated = migrated,
                reason = "PAPER_NOT_FILM:$canonical 是紙張/輸出介質，不是底片",
                supportsFast = false,
                supportsFull = false,
                isReversal = false,
            )
        }

        val fastOnlyStock = legacyFastOnlyStocks.find { it.id == canonical }
        if (fastOnlyStock != null) {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.FAST_ONLY,
                stock = fastOnlyStock,
                preset = presetOf(fastOnlyStock),
                nativeProfileId = null,
                migrated = migrated,
                reason = "LEGACY_FAST_ONLY:僅內建 FAST 色彩矩陣，無 native 光譜設定檔",
                supportsFast = true,
                supportsFull = false,
                isReversal = false,
            )
        }

        val stock = verifiedStocks.find { it.id == canonical }
        if (canonical in BUNDLED_VERIFIED_FILM_IDS) {
            val reversal = canonical in REVERSAL_FILM_IDS ||
                stock?.category == FilmCategory.COLOR_REVERSAL
            if (stock != null) {
                return FilmCanonicalResolution(
                    requestedId = rawId,
                    canonicalId = canonical,
                    status = FilmAssetStatus.VERIFIED,
                    stock = stock,
                    preset = presetOf(stock),
                    nativeProfileId = canonical,
                    migrated = migrated,
                    reason = null,
                    supportsFast = stock.engineCompatibility != EngineCompatibility.SPECTRAL_ONLY,
                    supportsFull = stock.engineCompatibility != EngineCompatibility.FAST_ONLY,
                    isReversal = reversal,
                )
            }
            // 已打包可被 native 載入，但尚未提供 FAST 矩陣（非產品選單）。
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.VERIFIED,
                stock = null,
                preset = null,
                nativeProfileId = canonical,
                migrated = migrated,
                reason = null,
                supportsFast = false,
                supportsFull = true,
                isReversal = reversal,
            )
        }

        if (manifestEntry != null) {
            return FilmCanonicalResolution(
                requestedId = rawId,
                canonicalId = canonical,
                status = FilmAssetStatus.UNAVAILABLE,
                stock = null,
                preset = null,
                nativeProfileId = null,
                migrated = migrated,
                reason = "NATIVE_PROFILE_NOT_PACKAGED:$canonical manifest 有列但未在已對帳打包清單",
                supportsFast = false,
                supportsFull = false,
                isReversal = false,
            )
        }

        return FilmCanonicalResolution(
            requestedId = rawId,
            canonicalId = canonical,
            status = FilmAssetStatus.UNAVAILABLE,
            stock = null,
            preset = null,
            nativeProfileId = null,
            migrated = migrated,
            reason = "UNKNOWN_FILM:$requested",
            supportsFast = false,
            supportsFull = false,
            isReversal = false,
        )
    }

    /** 只列出確定有打包、可被 native 載入但沒有 FAST 矩陣/目錄 metadata 的 10 個底片分類。 */
    private val NATIVE_ONLY_FILM_CATEGORIES: Map<String, FilmCategory> = mapOf(
        "kodak_kodachrome_64" to FilmCategory.COLOR_REVERSAL,
        "kodak_portra_800" to FilmCategory.COLOR_NEGATIVE,
        "kodak_portra_800_push1" to FilmCategory.COLOR_NEGATIVE,
        "kodak_portra_800_push2" to FilmCategory.COLOR_NEGATIVE,
        "kodak_ultramax_400" to FilmCategory.COLOR_NEGATIVE,
        "kodak_verita_200d" to FilmCategory.COLOR_NEGATIVE,
        "kodak_vision3_200t" to FilmCategory.COLOR_NEGATIVE,
        "kodak_vision3_250d" to FilmCategory.COLOR_NEGATIVE,
        "kodak_vision3_500t" to FilmCategory.COLOR_NEGATIVE,
        "kodak_vision3_50d" to FilmCategory.COLOR_NEGATIVE,
    )

    /**
     * 純函式：解析已儲存的底片/預設 id。
     * rawId == null 代表偏好鍵不存在（首次啟動），才接受 defaultId；
     * 有 stored id 但未知/不可用時回 UNAVAILABLE 且 canonicalId 保留原 ID，不默改預設卷。
     */
    fun resolveStoredFilmId(
        rawId: String?,
        defaultId: String = "kodak_portra_400",
    ): StoredFilmIdResolution {
        val candidate = if (rawId == null) defaultId else rawId
        val resolution = resolveCanonical(candidate)
        if (!resolution.isAvailable) {
            return StoredFilmIdResolution(
                requestedId = rawId,
                canonicalId = resolution.canonicalId,
                status = StoredFilmIdStatus.UNAVAILABLE,
                migrated = resolution.migrated,
                film = resolution,
                reason = resolution.reason ?: "UNAVAILABLE_FILM:${resolution.canonicalId}",
            )
        }
        return StoredFilmIdResolution(
            requestedId = rawId,
            canonicalId = resolution.canonicalId,
            status = if (resolution.migrated) StoredFilmIdStatus.MIGRATED else StoredFilmIdStatus.UNCHANGED,
            migrated = resolution.migrated,
            film = resolution,
            reason = null,
        )
    }

    /** 不可用 stored id 的 UI placeholder：保留原 ID、不冒充任何可用底片或預設卷。 */
    fun unavailableFilmPlaceholder(rawId: String, reason: String?): FilmStock =
        FilmStock(
            id = rawId.trim().ifEmpty { rawId },
            displayName = "$rawId（不可用）",
            category = FilmCategory.COLOR_NEGATIVE,
            boxIso = 0,
            profileAsset = "",
            defaultPrintMedium = "kodak_portra_endura",
            supportedPapers = emptyList(),
            licence = "UNAVAILABLE",
            description = reason ?: "UNAVAILABLE_FILM:$rawId",
        )

    /**
     * 相容紙張清單：有明確 supportedPapers 的底片以其白名單為準，仍做類別/紙張類型交叉檢查；
     * native-only 或 FAST_ONLY 無 supportedPapers 者，才依底片分類推導同類紙張。
     */
    fun compatiblePapersFor(filmProfileId: String): Set<String> {
        val resolution = resolveCanonical(filmProfileId)
        if (!resolution.isAvailable) return emptySet()
        val stock = resolution.stock
        val category = stock?.category ?: NATIVE_ONLY_FILM_CATEGORIES[resolution.canonicalId]
            ?: if (resolution.isReversal) FilmCategory.COLOR_REVERSAL else null
        if (category == null) return emptySet()
        val base = if (stock != null && stock.supportedPapers.isNotEmpty()) {
            stock.supportedPapers.toSet()
        } else {
            when (category) {
                FilmCategory.COLOR_NEGATIVE -> PaperCatalogue.allPapers
                    .filter { it.type == "color" || it.type == "cinema" }
                    .map { it.id }.toSet()
                FilmCategory.BW_NEGATIVE -> PaperCatalogue.allPapers
                    .filter { it.type == "bw" }.map { it.id }.toSet()
                FilmCategory.COLOR_REVERSAL -> setOf(INTERNAL_SCAN_DIRECT, "kodak_2383")
            }
        }
        return base.filterTo(linkedSetOf()) { paperId ->
            if (paperId == INTERNAL_SCAN_DIRECT) {
                true
            } else {
                val paperType = PaperCatalogue.byId(paperId)?.type ?: return@filterTo false
                when (category) {
                    FilmCategory.COLOR_NEGATIVE -> paperType == "color" || paperType == "cinema"
                    FilmCategory.BW_NEGATIVE -> paperType == "bw"
                    FilmCategory.COLOR_REVERSAL -> paperType == "direct" || paperType == "cinema"
                }
            }
        }
    }

    /**
     * 解析 print target。
     * - 必須同時符合 supportedPapers（或 native-only 分類推導）與底片/紙張分類；
     *   不相容回 UNAVAILABLE + PAPER_INCOMPATIBLE 原因，不宣稱 VERIFIED。
     * - 明確未知紙張保持原 id（native 會回報缺檔），但狀態為 UNAVAILABLE。
     * - scan_direct 是 INTERNAL 目標，native print_stock 會映射到可載入印紙。
     */
    fun resolvePrintTarget(filmProfileId: String, requestedPaperId: String): PrintTargetResolution {
        val film = resolveCanonical(filmProfileId)
        val requested = requestedPaperId.trim()
        if (!film.isAvailable) {
            val logical = requested.ifEmpty { "kodak_portra_endura" }
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = logical,
                status = FilmAssetStatus.UNAVAILABLE,
                reason = "FILM_UNAVAILABLE_FOR_PRINT:${film.reason ?: film.canonicalId}",
            )
        }
        val stock = film.stock
        val category = stock?.category ?: NATIVE_ONLY_FILM_CATEGORIES[film.canonicalId]
            ?: if (film.isReversal) FilmCategory.COLOR_REVERSAL else FilmCategory.COLOR_NEGATIVE
        val defaultLogical = stock?.defaultPrintMedium?.takeIf { it.isNotBlank() }
            ?: if (film.isReversal) INTERNAL_SCAN_DIRECT else "kodak_portra_endura"
        val logical = if (requested.isEmpty()) defaultLogical else requested

        if (logical == INTERNAL_SCAN_DIRECT) {
            val stockDefault = stock?.defaultPrintMedium?.takeIf {
                it.isNotBlank() && it != INTERNAL_SCAN_DIRECT
            }
            val native = stockDefault ?: when (category) {
                FilmCategory.BW_NEGATIVE -> "ilford_multigrade_iv_rc"
                FilmCategory.COLOR_REVERSAL -> "kodak_2383"
                FilmCategory.COLOR_NEGATIVE -> "kodak_portra_endura"
            }
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = native,
                status = FilmAssetStatus.INTERNAL,
                reason = "INTERNAL_SCAN_TARGET:scan_direct 不是缺紙；native print_stock=$native",
            )
        }

        val manifestEntry = ProfileManifestCatalogue.paperEntry(logical)
        if (manifestEntry?.loadStatus == "EXCLUDED_LICENSE_PENDING") {
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = logical,
                status = FilmAssetStatus.UNAVAILABLE,
                reason = "LICENSE_PENDING:${manifestEntry.licence}",
            )
        }
        val paper = PaperCatalogue.byId(logical)
        if (paper == null) {
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = logical,
                status = FilmAssetStatus.UNAVAILABLE,
                reason = "MISSING_PAPER_PROFILE:$logical",
            )
        }
        if (logical !in BUNDLED_VERIFIED_PAPER_IDS) {
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = logical,
                status = FilmAssetStatus.UNAVAILABLE,
                reason = "PAPER_ASSET_NOT_PACKAGED:$logical",
            )
        }
        val categoryCompatible = when (category) {
            FilmCategory.COLOR_NEGATIVE -> paper.type == "color" || paper.type == "cinema"
            FilmCategory.BW_NEGATIVE -> paper.type == "bw"
            FilmCategory.COLOR_REVERSAL -> paper.type == "direct" || paper.type == "cinema"
        }
        val compatible = categoryCompatible && logical in compatiblePapersFor(film.canonicalId)
        if (!compatible) {
            return PrintTargetResolution(
                requestedPaperId = requestedPaperId,
                logicalPaperId = logical,
                nativePrintStock = logical,
                status = FilmAssetStatus.UNAVAILABLE,
                reason = "PAPER_INCOMPATIBLE_FOR_FILM:${film.canonicalId} ($category) 不支援紙張 $logical (${paper.type})",
            )
        }
        return PrintTargetResolution(
            requestedPaperId = requestedPaperId,
            logicalPaperId = logical,
            nativePrintStock = logical,
            status = FilmAssetStatus.VERIFIED,
            reason = null,
        )
    }

    fun nativePaperFor(filmProfileId: String, requestedPaperId: String): String =
        resolvePrintTarget(filmProfileId, requestedPaperId).nativePrintStock
}
