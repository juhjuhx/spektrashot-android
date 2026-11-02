package com.spektrashoot.app.model

import android.content.Context
import org.json.JSONObject

enum class ProfileClassification(val label: String) {
    VERIFIED_PROFILE("實測物理光譜模型 (VERIFIED_PROFILE)"),
    ARTISTIC_APPROXIMATION("藝術/矩陣模擬 (ARTISTIC_APPROXIMATION)"),
    MISSING_RESOURCE("缺少資源檔案 (MISSING_RESOURCE)"),
    UNSUPPORTED("不支援的設定檔 (UNSUPPORTED)")
}

data class ProfileManifestEntry(
    val profileId: String,
    val name: String,
    val assetPath: String,
    val sourceRepo: String,
    val sourceCommit: String,
    val contentHashSha256: String,
    val licence: String,
    val nativeCompatibility: String,
    val loadStatus: String,
    val classification: ProfileClassification,
    val validationResult: String
)

object ProfileManifestCatalogue {

    val auditedFilms: List<ProfileManifestEntry> = listOf(
        ProfileManifestEntry(
            profileId = "kodak_portra_400",
            name = "Kodak Portra 400",
            assetPath = "resources/profiles/kodak_portra_400.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "140c49bbff44bb688e40f3dd01ea7a5611488c5efb4e4be203598d1d86d5256e",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_gold_200",
            name = "Kodak Gold 200",
            assetPath = "resources/profiles/kodak_gold_200.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "8190c24d1e2e13fa5c1b698282367793d56d15bfa4a6135dd697fdb57d77b8b7",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektar_100",
            name = "Kodak Ektar 100",
            assetPath = "resources/profiles/kodak_ektar_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "f2a8c909212c40be44bbbbceba62d3a778e384501a37c35f29911e389e1ba43f",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_c200",
            name = "Fujifilm C200",
            assetPath = "resources/profiles/fujifilm_c200.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "33c1acc77c6da9a7384a3294c6f9661448b1d9df597fb80a22a2e4d9c79f3ce1",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_pro_400h",
            name = "Fujifilm Pro 400H",
            assetPath = "resources/profiles/fujifilm_pro_400h.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "beff34f309b60e65306637eec9ba4e3c545464166297394bb765bbf1c70e28f7",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_160",
            name = "Kodak Portra 160",
            assetPath = "resources/profiles/kodak_portra_160.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "54caffc424d9c9a3ce4fb6fb092df4c22a361bc4c802e3a73ff255b66d482da2",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "ilford_hp5_plus_400",
            name = "Ilford HP5 Plus 400",
            assetPath = "resources/profiles/ilford_hp5_plus_400.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "a09ccdb5786ee62923bc60a76a5b81bf66236b2d137b01859bf5d554a9d06697",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_tri_x_400",
            name = "Kodak Tri-X 400",
            assetPath = "resources/profiles/kodak_tri_x_400.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "a54be071c67d1d234a938c82ce04ffafcc87b9278ceb1a13e2bb97f516641b31",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_tmax_100",
            name = "Kodak T-Max 100",
            assetPath = "resources/profiles/kodak_tmax_100.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "c9160236873528b3b44c8bc46654e69b8fe3c9ea5aa27ff777c5cb0f9f302b11",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektachrome_100",
            name = "Kodak Ektachrome 100",
            assetPath = "resources/profiles/kodak_ektachrome_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "3113bde02c2e92cff8c0a969b7c8449c259837a7f45778a876798032ba0646c0",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_velvia_100",
            name = "Fujifilm Velvia 100",
            assetPath = "resources/profiles/fujifilm_velvia_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "4678399aaf47ee191fc11a7db8e895c1c05d7b5f548d8b6719a64e1cff9ec080",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_provia_100f",
            name = "Fujifilm Provia 100F",
            assetPath = "resources/profiles/fujifilm_provia_100f.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "04c42273d8b13dbe927a44f9c5208f0da7be3c36c64601bc093e84a29a67e163",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        )
    )

    val auditedPapers: List<ProfileManifestEntry> = listOf(
        ProfileManifestEntry(
            profileId = "kodak_portra_endura",
            name = "Kodak Professional Portra Endura",
            assetPath = "resources/profiles/kodak_portra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "28bee93950ef37397b97c0c16fbfe0132ca4d88e441ea6cb669f9e57833a6932",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_endura_premier",
            name = "Kodak Professional Endura Premier",
            assetPath = "resources/profiles/kodak_endura_premier.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "3f63b8c5a53648ebc505374e621ea41e064032d80d2fcffef1f5cfbe21bc7878",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_supra_endura",
            name = "Kodak Professional Supra Endura",
            assetPath = "resources/profiles/kodak_supra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "b3ea5143e1d17dbb1fdf4d53c55ee98a39e3ec0159dbb3b429188e63cebe031f",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ultra_endura",
            name = "Kodak Professional Ultra Endura",
            assetPath = "resources/profiles/kodak_ultra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "c92bcbcb01d0191c9aa12965381fceee98083a216443cff6c8cb81a2f9a7407d",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektacolor_edge",
            name = "Kodak Ektacolor Edge",
            assetPath = "resources/profiles/kodak_ektacolor_edge.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "d05b37d8434ce8a8e3fce7ca31013444eb747a83d47f9f30b91dbe6f00c73307",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_crystal_archive_typeii",
            name = "Fujifilm Crystal Archive Type II",
            assetPath = "resources/profiles/fujifilm_crystal_archive_typeii.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "8aa83ca1d16a19f44358ce74ca4bfd193d5f3964db73d6bb64c39c8eb01e4a3b",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "ilford_multigrade_iv_rc",
            name = "Ilford Multigrade IV RC",
            assetPath = "resources/profiles/ilford_multigrade_iv_rc.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "0f776f1f269ba170fe732fb170c061aa612f02905fb55cf55d1ecb684cb63dd6",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_2383",
            name = "Kodak Vision 2383",
            assetPath = "resources/profiles/kodak_2383.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "a7a494c593c683b516147413693e2b202e0df406e9389f4b50c05988d8b49749",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_2393",
            name = "Kodak Vision Premier 2393",
            assetPath = "resources/profiles/kodak_2393.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "db1d293d5fcbfb5145b23d937a0664b3aa6f15ca8fb9622d05777ce3fef39ff4",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (81 wavelength samples)"
        ),
        ProfileManifestEntry(
            profileId = "scan_direct",
            name = "Direct Slide / Reversal Scan",
            assetPath = "internal/direct_reversal_scan",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "INTERNAL_ENGINE_TARGET",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_INTERNAL",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Direct positive slide scan target without print paper"
        )
    )

    fun filmEntry(id: String): ProfileManifestEntry? = auditedFilms.find { it.profileId == id }
    fun paperEntry(id: String): ProfileManifestEntry? = auditedPapers.find { it.profileId == id }

    fun toJson(context: Context? = null): JSONObject {
        val root = JSONObject()
        val filmsArray = org.json.JSONArray()
        auditedFilms.forEach { f ->
            filmsArray.put(JSONObject().apply {
                put("profileId", f.profileId)
                put("name", f.name)
                put("assetPath", f.assetPath)
                put("sourceRepo", f.sourceRepo)
                put("sourceCommit", f.sourceCommit)
                put("contentHashSha256", f.contentHashSha256)
                put("licence", f.licence)
                put("nativeCompatibility", f.nativeCompatibility)
                put("loadStatus", f.loadStatus)
                put("classification", f.classification.name)
                put("validationResult", f.validationResult)
            })
        }
        val papersArray = org.json.JSONArray()
        auditedPapers.forEach { p ->
            papersArray.put(JSONObject().apply {
                put("profileId", p.profileId)
                put("name", p.name)
                put("assetPath", p.assetPath)
                put("sourceRepo", p.sourceRepo)
                put("sourceCommit", p.sourceCommit)
                put("contentHashSha256", p.contentHashSha256)
                put("licence", p.licence)
                put("nativeCompatibility", p.nativeCompatibility)
                put("loadStatus", p.loadStatus)
                put("classification", p.classification.name)
                put("validationResult", p.validationResult)
            })
        }
        root.put("filmCount", auditedFilms.size)
        root.put("paperCount", auditedPapers.size)
        root.put("films", filmsArray)
        root.put("papers", papersArray)
        return root
    }
}
