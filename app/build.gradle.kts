plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.everything.calculator"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.everything.calculator"
        minSdk = 26
        targetSdk = 35
        // CI passes the GitHub run number, so every build gets a higher version.
        val build = System.getenv("BUILD_NUMBER")?.toIntOrNull()
        versionCode = if (build != null) build + 10 else 3
        versionName = if (build != null) "1.$build" else "1.2"
    }

    val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = "calc"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // The permanent key (from GitHub secrets) keeps updates installable over each other.
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
}
