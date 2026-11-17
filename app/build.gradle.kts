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
        versionCode = 14
        versionName = "R9.4.0-alpha"
        // R9.4-A1: real Git HEAD at configure time; empty -> "UNKNOWN" (never fabricated).
        buildConfigField("String", "GIT_SHA", "\"${gitHeadSha()}\"")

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

    // V19-06: `assembleRelease` produced `app-release-unsigned.apk`, which cannot be
    // installed and does not verify. The documented release identity has always been
    // "debug keystore, INTERNAL_TEST_ONLY" — that signing was done by hand outside
    // Gradle, so a clean `assembleRelease` never reproduced the artifact the gate and
    // the docs described. Wire the debug keystore into the release build type so the
    // identity is reproducible from source.
    //
    // This is explicitly NOT a production signing configuration: no release keystore,
    // no secrets in the repository, and the output is labelled INTERNAL_TEST_ONLY.
    signingConfigs {
        getByName("debug") {
            // AGP already points this at ~/.android/debug.keystore; naming it here
            // documents the intent rather than changing it.
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // INTERNAL_TEST_ONLY: debug keystore, reproducible from a clean checkout.
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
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



