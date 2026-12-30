plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // The Java runtime loads libpojavexec.so by file path, so the libraries must be unpacked on install.
    packaging { jniLibs { useLegacyPackaging = true } }
    namespace = "dev.swift.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.swift.android"
        minSdk = 26
        targetSdk = 35
        versionCode = 36
        versionName = "0.5.12"
        ndk { abiFilters += "arm64-v8a" }
    }
    // Release signing comes from the environment (CI secrets). Nothing secret is stored in the repo.
    val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false // JNI method names are looked up by name, so no shrinking
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // libswift_android.so is produced by `cargo ndk` into src/main/jniLibs/arm64-v8a (see README).
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
}
