import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Outside git. Made once by new-signing-key.sh; without it a release cannot be signed.
val signing = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "uk.co.ekult.ping"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "uk.co.ekult.ping"
        // Target phone: Android 14 (API 34). Development phone: Android 16 (API 36). Rehearsal phone: Android 12.
        minSdk = 31
        targetSdk = 36
        versionCode = 12
        versionName = "0.12"
    }

    signingConfigs {
        if (!signing.isEmpty) create("ping") {
            storeFile = file(signing.getProperty("file"))
            storePassword = signing.getProperty("password")
            keyAlias = "ping"
            keyPassword = signing.getProperty("password")
        }
    }

    buildTypes {
        // The same key for both, so one can be installed over the other. -PtestSigning uses the PC's debug
        // key instead: only to update a phone that still has a build signed with it.
        val own = if (hasProperty("testSigning")) null else signingConfigs.findByName("ping")
        debug { own?.let { signingConfig = it } }
        release {
            signingConfig = own ?: if (hasProperty("testSigning")) signingConfigs.getByName("debug") else null
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Both phones; the Samsung is 32-bit only.
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.location)
    implementation(libs.maplibre)

    testImplementation(libs.junit)
}
