import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Signing: keystore.properties (never committed) points at the release keystore.
val signProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.johnsaad.libra"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.johnsaad.libra"
        minSdk = 26
        targetSdk = 34
        versionCode = 6
        versionName = "1.5"
        vectorDrawables { useSupportLibrary = true }
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("release") {
            if (signProps.isNotEmpty()) {
                storeFile = file(signProps.getProperty("storeFile"))
                storePassword = signProps.getProperty("storePassword")
                keyAlias = signProps.getProperty("keyAlias")
                keyPassword = signProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (signProps.isNotEmpty()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=androidx.compose.material3.ExperimentalMaterial3Api", "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi")
    }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.11" }
    packaging { resources { excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES") } }
    lint { checkReleaseBuilds = false; abortOnError = false }
    // 1.2: the source registry and curated catalogs are shared with the iOS app (repo/Shared/*.json).
    sourceSets["main"].assets.srcDirs("src/main/assets", "../../Shared", "../../LibraCore/Sources/LibraCore/Resources")
    androidResources { noCompress += listOf("ttf") }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.04.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // PDF text for the deep-mine index (display uses the platform PdfRenderer)
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Deep mine AI: Gemini Nano through ML Kit GenAI Prompt API (AICore); checked at runtime, other phones use the extractive fallback
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    // 1.2: on-device translation (no cloud keys) and language identification
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    // 1.5: QuickJS for LNReader plugins and Paperback extensions (Asabunko formats); every request goes through PluginGuard.
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    // 1.2: daily update check
    implementation("androidx.work:work-runtime-ktx:2.9.0")
}
