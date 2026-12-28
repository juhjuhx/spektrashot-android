/** R9.4-A1 / V16-04 / V19-06: read the real Git HEAD without spawning a subprocess.
 * Handles both plain repos and linked git worktrees (.git file with `gitdir:`).
 * Detached HEAD and symbolic refs both handled. Any failure returns ""
 * so BuildIdentityPolicy reports an honest UNKNOWN (never fabricated).
 *
 * V19-06: linked worktrees keep their refs in the COMMON dir, not in their own
 * gitdir. `<parent>/.git/worktrees/<name>/HEAD` contains `ref: refs/heads/<b>`
 * but `<parent>/.git/worktrees/<name>/refs/heads/<b>` does not exist — the file
 * lives at `<parent>/.git/refs/heads/<b>`, reachable via the `commondir` file.
 * The previous version read the ref straight out of the worktree gitdir, threw,
 * and returned "" — so every APK built from a worktree shipped
 * BuildConfig.GIT_SHA = "" and could not name its own source commit.
 */
fun resolveGitDir(start: File): File? {
    val dotGit = File(start, ".git")
    if (dotGit.isDirectory) return dotGit
    if (!dotGit.isFile) return null
    val content = dotGit.readText().trim()
    if (!content.startsWith("gitdir:")) return null
    val raw = content.removePrefix("gitdir:").trim()
    val asFile = File(raw)
    return if (asFile.isAbsolute) asFile else File(start, raw)
}

/** The directory that actually holds `refs/` and `packed-refs`.
 * For a linked worktree that is the commondir target, not the worktree gitdir. */
fun resolveRefsDir(gitDir: File): File {
    val commonFile = File(gitDir, "commondir")
    if (!commonFile.isFile) return gitDir
    val raw = commonFile.readText().trim()
    if (raw.isEmpty()) return gitDir
    val resolved = File(gitDir, raw).absoluteFile
    return if (resolved.isDirectory) resolved else gitDir
}

/** Resolve a ref name to a 40-hex SHA, checking loose refs then packed-refs. */
fun readRefSha(refsDir: File, ref: String): String? {
    val loose = File(refsDir, ref)
    if (loose.isFile) {
        val sha = loose.readText().trim()
        if (sha.matches(Regex("[0-9a-f]{40}"))) return sha
    }
    val packed = File(refsDir, "packed-refs")
    if (packed.isFile) {
        for (line in packed.readLines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("^")) continue
            val parts = trimmed.split(Regex("\\s+"))
            if (parts.size == 2 && parts[1] == ref && parts[0].matches(Regex("[0-9a-f]{40}"))) {
                return parts[0]
            }
        }
    }
    return null
}

fun gitHeadSha(): String = try {
    val gitDir = resolveGitDir(rootDir)
    if (gitDir == null) {
        ""
    } else {
        val headContent = File(gitDir, "HEAD").readText().trim()
        if (!headContent.startsWith("ref:")) {
            // Detached HEAD: HEAD itself holds the SHA.
            headContent.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: ""
        } else {
            val ref = headContent.removePrefix("ref:").trim()
            readRefSha(resolveRefsDir(gitDir), ref) ?: ""
        }
    }
} catch (e: Exception) { "" }

/** V20-03: single source of product/version identity. No secrets here. */
fun loadVersionProperties(): Map<String, String> {
    val f = File(rootDir, "version.properties")
    if (!f.isFile) return emptyMap()
    val out = mutableMapOf<String, String>()
    f.readLines().forEach { line ->
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("#")) return@forEach
        val i = t.indexOf('=')
        if (i > 0) out[t.substring(0, i).trim()] = t.substring(i + 1).trim()
    }
    return out
}

/** V20-02: OPTIONAL external production signing. The property file must live
 * OUTSIDE this repository (env SPEKTRASHOT_SIGNING_PROPERTIES). No key, password,
 * alias or token is ever stored in Git or in a receipt. Missing/incomplete file
 * means SIGNING_PENDING — never a debug keystore used as a production fallback. */
fun loadProductionSigning(): Map<String, String> {
    val path = System.getenv("SPEKTRASHOT_SIGNING_PROPERTIES") ?: return emptyMap()
    val f = File(path)
    if (!f.isFile) return emptyMap()
    val out = mutableMapOf<String, String>()
    f.readLines().forEach { line ->
        val t = line.trim()
        if (t.isEmpty() || t.startsWith("#")) return@forEach
        val i = t.indexOf('=')
        if (i > 0) out[t.substring(0, i).trim()] = t.substring(i + 1).trim()
    }
    return out
}

val versionProps = loadVersionProperties()
val productName = versionProps["PRODUCT_NAME"] ?: "SpektraShot"
val productVersionName = versionProps["VERSION_NAME"] ?: "UNKNOWN"
val productVersionCode = (versionProps["VERSION_CODE"] ?: "0").toIntOrNull() ?: 0
val versionChannel = versionProps["VERSION_CHANNEL"] ?: "UNKNOWN"

val productionSigning = loadProductionSigning()
val hasProductionSigning = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !productionSigning[it].isNullOrBlank() }
val releaseSigningState = if (hasProductionSigning) "PRODUCTION_SIGNED" else "SIGNING_PENDING"

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // Room 的 @Database / @Dao 產生器走 KAPT（KSP 2.3.0-1.0.29 artifact
    // 目前無法從 CI Plugin Repositories 解析，改用 KAPT 以恢復建置）。
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "com.spektrashoot.app"
    compileSdk = 36
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.spektrashoot.app"
        minSdk = 30
        targetSdk = 36
        versionCode = productVersionCode
        versionName = productVersionName
        // R9.4-A1: real Git HEAD at configure time; empty -> "UNKNOWN" (never fabricated).
        buildConfigField("String", "GIT_SHA", "\"${gitHeadSha()}\"")
        // V20-03: product/version identity generated from version.properties.
        buildConfigField("String", "PRODUCT_NAME", "\"${productName}\"")
        buildConfigField("String", "VERSION_CHANNEL", "\"${versionChannel}\"")
        // V20-02: SIGNING_STATE is declared per build type (see buildTypes).

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters.addAll(listOf("arm64-v8a"))
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // V20-02: signing architecture. Three clearly separated identities:
    //   - debug / internalQa : debug keystore, INTERNAL_TEST_ONLY (installable QA).
    //   - release            : UNSIGNED by default (SIGNING_PENDING). If, and only if,
    //                          an EXTERNAL production signing properties file is
    //                          supplied via SPEKTRASHOT_SIGNING_PROPERTIES, release is
    //                          signed with that key (PRODUCTION_SIGNED).
    // No key, password, alias or token lives in Git or in any receipt. A missing key
    // is NEVER replaced with the debug keystore as a production fallback.
    signingConfigs {
        getByName("debug") {
            // Explicitly point at the restored QA keystore so CI and local
            // builds use the same certificate (pinned SHA-256 9adcbaa9...).
            storeFile = File(File(System.getenv("HOME") ?: System.getProperty("user.home"), ".android"), "debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (hasProductionSigning) {
            create("production") {
                storeFile = File(productionSigning["storeFile"]!!)
                storePassword = productionSigning["storePassword"]
                keyAlias = productionSigning["keyAlias"]
                keyPassword = productionSigning["keyPassword"]
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "SIGNING_STATE", "\"INTERNAL_TEST_ONLY\"")
        }
        create("internalQa") {
            // Internal QA build: installable, debug-signed, distinct applicationId.
            applicationIdSuffix = ".internalqa"
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "SIGNING_STATE", "\"INTERNAL_TEST_ONLY\"")
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // UNSIGNED (SIGNING_PENDING) unless external production config supplied.
            if (hasProductionSigning) {
                signingConfig = signingConfigs.getByName("production")
            }
            buildConfigField("String", "SIGNING_STATE", "\"${releaseSigningState}\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        // Kotlin 2.x 由 org.jetbrains.kotlin.plugin.compose 決定編譯器版本，
        // 舊的 kotlinCompilerExtensionVersion 會與 Kotlin 2.3.0 衝突（AGP 直接報錯）。
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // RG21 licensing: two film profiles are `LICENSE_PENDING` (see
    // THIRD_PARTY_NOTICES.md §12) — `cinestill_800t` derives from
    // kodak_vision3_500t without a confirmed rights chain, and
    // `fujifilm_neopan_acros_100_ii` traces to a FUJIFILM data sheet whose
    // referenced NOTICE.md is absent. The notices say such assets "must be
    // excluded from the release candidate until resolved", but both were
    // shipping inside every APK. Excluded here rather than deleted, so the
    // assets stay in the tree with their provenance and can be re-enabled by
    // removing this block once the rights question is settled.
    //
    // The native loader reads `resources/profiles/<name>.json` by exact name
    // (`app/src/main/cpp/spektralab/core/profile.cpp:239`), so an excluded
    // profile fails cleanly with a missing-file error instead of silently
    // resolving to some other stock. Neither profile is referenced by any test.
    androidResources {
        ignoreAssetsPattern = "!cinestill_800t.json:!fujifilm_neopan_acros_100_ii.json"
    }

    // B-02：MigrationTestHelper 從 androidTest assets 讀取
    // {DB canonicalName}/{version}.json。三個版本集中在官方 app/schemas/：
    //  - 3.json 由 KAPT 依目前 Entity 自動匯出（真實 v3）；
    //  - 1.json / 2.json 依歷史 Git commit / Entity / MIGRATION_1_2 重建
    //    （正式舊版，不是拿 v3 冒充）。
    // 單一 assets 來源，避免重複資產合併錯誤。
    sourceSets {
        getByName("androidTest") {
            assets.srcDirs("schemas")
        }
    }
}

// B-02：Room schema 匯出位置（AGP/KAPT）。
kapt {
    arguments {
        arg("room.schemaLocation", "$projectDir/schemas")
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    // F-21-04 / B-02: 真正的 Room MigrationTestHelper（v2→v3 / v1→v2→v3 開庫驗證）。
    androidTestImplementation(libs.androidx.room.testing)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.material3.window.size)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.coil.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    kapt(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.workmanager.ktx)
}



