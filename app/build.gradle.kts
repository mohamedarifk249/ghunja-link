plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keyFile = rootProject.file("release.jks")

android {
    namespace = "com.ghunja.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ghunja.app"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("BUILD_NUMBER") ?: "1").toInt()
        versionName = "1.0.$versionCode"
        // Public client values: they only allow the calls the server grants to every app user.
        buildConfigField("String", "SERVER", "\"https://zvgkcmhxrrzxnoeuoyyp.supabase.co\"")
        buildConfigField("String", "SERVER_KEY", "\"sb_publishable_abfJc4m-2FVVp2c3Hg3uQg_9w1H7B5I\"")
        // The invite page lives next to the code, on GitHub Pages (docs/index.html).
        val repo = System.getenv("GITHUB_REPOSITORY").orEmpty().split("/")
        val invite = if (repo.size == 2) "https://${repo[0].lowercase()}.github.io/${repo[1]}/?c=" else ""
        buildConfigField("String", "INVITE", "\"$invite\"")
        // The live-video engine comes per processor type. These two cover every phone; the test phone on GitHub needs x86_64.
        ndk { abiFilters += (System.getenv("GHUNJA_ABIS") ?: "arm64-v8a,armeabi-v7a").split(",") }
    }

    // Packed inside the app file, so the download stays small.
    packaging { jniLibs { useLegacyPackaging = true } }

    signingConfigs {
        if (keyFile.exists()) create("release") {
            storeFile = keyFile
            storePassword = System.getenv("KEY_PASSWORD")
            keyAlias = "ghunja"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            // GHUNJA_PLAIN is for the test phone: when something breaks, it tells whether shrinking the app did it.
            isMinifyEnabled = System.getenv("GHUNJA_PLAIN") == null
            isShrinkResources = isMinifyEnabled
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
}
