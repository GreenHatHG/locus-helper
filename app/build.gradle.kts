plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.locushelper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.locushelper"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    signingConfigs {
        getByName("debug") {
            // Optional user-local override; needed in sandboxes where ~/.android is read-only.
            (project.findProperty("locusHelperDebugKeystore") as String?)?.let {
                storeFile = file(it)
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // Newest versions compatible with compileSdk 35 + AGP 8.7.3; latest BOM/activity
    // need compileSdk 37 + AGP 9.x, so revisit when the toolchain moves.
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("com.github.asamm.locus-api:locus-api-android:0.11.1")
}
