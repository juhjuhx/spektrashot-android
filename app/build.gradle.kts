/** R9.4-A1 / V16-04: read the real Git HEAD without spawning a subprocess.
 * Handles both plain repos and linked git worktrees (.git file with `gitdir:`).
 * Detached HEAD and symbolic refs both handled. Any failure returns ""
 * so BuildIdentityPolicy reports an honest UNKNOWN (never fabricated). */
fun gitHeadSha(): String = try {
    val gitFile = File(rootDir, ".git")
    val gitDir = if (!gitFile.exists() || gitFile.isDirectory) {
        gitFile
    } else {
        val content = gitFile.readText().trim()
        if (content.startsWith("gitdir:")) {
            File(content.removePrefix("gitdir:").trim())
        } else {
            gitFile
        }
    }

    val headContent = File(gitDir, "HEAD").readText().trim()
    val sha = if (headContent.startsWith("ref:")) {
        val ref = headContent.removePrefix("ref:").trim()
        File(gitDir, ref).readText().trim()
    } else headContent

    sha.takeIf { it.matches(Regex("[0-9a-f]{40}")) } ?: ""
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

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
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



