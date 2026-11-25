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
            profileId = "cinestill_800t",
            name = "CineStill 800T",
            assetPath = "resources/profiles/cinestill_800t.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "4b5c5771a1d4755cf2f2994bbc0529387d579cc8d9fb6e23fe5d3d856fc13161",
            licence = "LICENSE_PENDING: derived stock descriptor over kodak_vision3_500t; rights chain needs owner confirmation",
            nativeCompatibility = "BOTH",
            loadStatus = "EXCLUDED_LICENSE_PENDING",
            classification = ProfileClassification.ARTISTIC_APPROXIMATION,
            validationResult = "EXCLUDED from packaged assets: redistribution right unconfirmed"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_c200",
            name = "Fujifilm C200",
            assetPath = "resources/profiles/fujifilm_c200.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "30db07d88090aadc62e03d18c2c51f67a20a1673390c69f99933b7ed5406d2c8",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_neopan_acros_100_ii",
            name = "Fujifilm Neopan 100 Acros II",
            assetPath = "resources/profiles/fujifilm_neopan_acros_100_ii.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "4429b45664a06c7ee8d16687bcc7adf656403e534fba584f83762e160abdc4f9",
            licence = "LICENSE_PENDING: FUJIFILM data sheet AF3-0258E; referenced NOTICE.md absent",
            nativeCompatibility = "BOTH",
            loadStatus = "EXCLUDED_LICENSE_PENDING",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "EXCLUDED from packaged assets: redistribution right unconfirmed"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_pro_400h",
            name = "Fujifilm Pro 400H",
            assetPath = "resources/profiles/fujifilm_pro_400h.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "da1be731ab79fb5535c43042494fa7298c942179abb68270b928aa012c629b31",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_provia_100f",
            name = "Fujifilm Provia 100F",
            assetPath = "resources/profiles/fujifilm_provia_100f.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "f061f7aa55e3fefe1c89ee2edb8555a2d44fe8167d02f663c787067d131137b6",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_velvia_100",
            name = "Fujifilm Velvia 100",
            assetPath = "resources/profiles/fujifilm_velvia_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "af696fa9662e0483cb9428d2939675044f2016fc3fad760b50a20a0a586fc04b",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "fujifilm_xtra_400",
            name = "Fujifilm X-Tra 400",
            assetPath = "resources/profiles/fujifilm_xtra_400.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "5f2a3642c7c8db5e750d7366c34b47d24b89ad78d2abe41da4b5282fd4286e58",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "ilford_hp5_plus_400",
            name = "Ilford HP5 Plus 400",
            assetPath = "resources/profiles/ilford_hp5_plus_400.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "a09ccdb57816f220ab598e534318a743ef79e16a300f8bd2de7453d451fe8ec5",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (SpektraLab product data)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_2383",
            name = "Kodak Vision 2383",
            assetPath = "resources/profiles/kodak_2383.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "273eda5e3c9f4a624c1ce65a8249e343fb227d49bcf9bab54167415ac6fd5540",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_2393",
            name = "Kodak Vision Premier 2393",
            assetPath = "resources/profiles/kodak_2393.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "11fc419921ac81bde811305c46c4bc25a833373e5378a06f3c88929b55d16b33",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektachrome_100",
            name = "Kodak Ektachrome 100",
            assetPath = "resources/profiles/kodak_ektachrome_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "ef194fd80c60a1ac42bbbf1df458b4d047fc07bc17eebce674bb3bcba2ccf62a",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektar_100",
            name = "Kodak Ektar 100",
            assetPath = "resources/profiles/kodak_ektar_100.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "60acbd46c75005771569eafb97f534a4495e9d4e1e9c1e419b90cea2676ec7cf",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_gold_200",
            name = "Kodak Gold 200",
            assetPath = "resources/profiles/kodak_gold_200.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "aa8a0c1c7851fface3752f968cdf6c6d74a26fc9756a4460d3155d2382506b7c",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_kodachrome_64",
            name = "Kodak Kodachrome 64",
            assetPath = "resources/profiles/kodak_kodachrome_64.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "f88ede487219cf75090ed6663af6923c595707b3c48819f2ccf27122130e921d",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_160",
            name = "Kodak Portra 160",
            assetPath = "resources/profiles/kodak_portra_160.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "1bc9b65a6940f3a4381e8d14d0ac43594aff9495051992ce4d7408e761549992",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_400",
            name = "Kodak Portra 400",
            assetPath = "resources/profiles/kodak_portra_400.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "b5cdc73dbec8f462f488bca70bedf23fd13ce79969c0457e8ac2a2565d92bf5d",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_800",
            name = "Kodak Portra 800",
            assetPath = "resources/profiles/kodak_portra_800.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "5b0c6e861c6273a2ecdf552525e80738037918e650a0dc206e095acfd02f8b43",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_800_push1",
            name = "Kodak Portra 800 (Push 1)",
            assetPath = "resources/profiles/kodak_portra_800_push1.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "dac9cbcd2442442d9dee90bd2d6a28dcc4b996635dcac0b44ac8ecd32c4b3a4f",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_800_push2",
            name = "Kodak Portra 800 (Push 2)",
            assetPath = "resources/profiles/kodak_portra_800_push2.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "5ee01e4a00c157721738314313a43b46fcd5dae62ed3a7e4730f9054b66f6282",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_tmax_100",
            name = "Kodak T-Max 100",
            assetPath = "resources/profiles/kodak_tmax_100.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "c9160236872034b86fb42b67be3a9252088bfa7bdbb450148b0c20ad83e3033a",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (SpektraLab product data)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_tri_x_400",
            name = "Kodak Tri-X 400",
            assetPath = "resources/profiles/kodak_tri_x_400.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "a54be071c6a055a9a49acb7072d10bf0b1bcddf9c0a459b0800a9b14bb66b1f1",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (SpektraLab product data)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ultramax_400",
            name = "Kodak Ultramax 400",
            assetPath = "resources/profiles/kodak_ultramax_400.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "248b78bdcc4fdbe864e30f193f900059ecd98cbdb276c88ad8f6f5b520137901",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_verita_200d",
            name = "Kodak Verita 200D",
            assetPath = "resources/profiles/kodak_verita_200d.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "5d71a3f544721a71cfa0b0671ce1b5eda6dc1e6a09273810793d4bc821b272fc",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_vision3_200t",
            name = "Kodak Vision3 200T",
            assetPath = "resources/profiles/kodak_vision3_200t.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "4a28f049fd6bad67be98efdb058b413c6b3c022e2932b357b346d902c4c393c8",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_vision3_250d",
            name = "Kodak Vision3 250D",
            assetPath = "resources/profiles/kodak_vision3_250d.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "9ab85c8627c0533beb925b747e441e93beabe9e98c2429695b0a53866b56fcc7",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_vision3_500t",
            name = "Kodak Vision3 500T",
            assetPath = "resources/profiles/kodak_vision3_500t.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "d7beca68bf16db88dbb7373fd13a6a1150a57a911a54bb0309a760a6f9883329",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_vision3_50d",
            name = "Kodak Vision3 50D",
            assetPath = "resources/profiles/kodak_vision3_50d.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "fd426abc9de911682080db222020978dee4e8df7ca939bfcd5c9d0f6df249fa1",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        )
    )

    val auditedPapers: List<ProfileManifestEntry> = listOf(
        ProfileManifestEntry(
            profileId = "fujifilm_crystal_archive_typeii",
            name = "Fujifilm Crystal Archive Type II",
            assetPath = "resources/profiles/fujifilm_crystal_archive_typeii.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "b613da2fc9cde092da450abe00b230c73d7ec6afc20fed2b4112e5b5fa77e80e",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "ilford_multigrade_iv_rc",
            name = "Ilford Multigrade IV RC",
            assetPath = "resources/profiles/ilford_multigrade_iv_rc.json",
            sourceRepo = "https://github.com/JamesQiu2005/SpektraLab",
            sourceCommit = "445e314e28b9b455d2457471fadaffd28c07270b",
            contentHashSha256 = "0f776f1f26f04aca4ec438ed377dc1acf4073dc1a8ae32c51607a6cb1a02521d",
            licence = "GPL-3.0-or-later",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (SpektraLab product data)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ektacolor_edge",
            name = "Kodak Ektacolor Edge",
            assetPath = "resources/profiles/kodak_ektacolor_edge.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "82af7d6f3e268f2debbf1a6993356193ac0e948f8fb9725bb8b68d75daddaef4",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_endura_premier",
            name = "Kodak Professional Endura Premier",
            assetPath = "resources/profiles/kodak_endura_premier.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "7dd0ffe44fc383aa68dc0cee85d4a7e084bec7698784675ea567ca313af00fc1",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_portra_endura",
            name = "Kodak Professional Portra Endura",
            assetPath = "resources/profiles/kodak_portra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "ad5ac4b98640c2d6ad0ba24c33ac880d927cbbf1c60551594f2a081cfc2d8d9a",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_supra_endura",
            name = "Kodak Professional Supra Endura",
            assetPath = "resources/profiles/kodak_supra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "8d49b240952c77b8302d6d7e652400e21bed595233f926bcc588481d100d2055",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
        ),
        ProfileManifestEntry(
            profileId = "kodak_ultra_endura",
            name = "Kodak Professional Ultra Endura",
            assetPath = "resources/profiles/kodak_ultra_endura.json",
            sourceRepo = "https://github.com/andreavolpato/spektrafilm",
            sourceCommit = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc",
            contentHashSha256 = "8ea5aa5643c5a27b9c189f81a5a126573484f679d4b6d37dbee1b27485b6de9a",
            licence = "CC BY-SA 4.0",
            nativeCompatibility = "BOTH",
            loadStatus = "LOADED_VALID",
            classification = ProfileClassification.VERIFIED_PROFILE,
            validationResult = "PASS: Verified physical model (CC BY-SA 4.0 spektrafilm profile)"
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
