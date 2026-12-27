plugins {
    // AGP 9 built-in Kotlin compiles Kotlin sources; kotlinOptions DSL is gone.
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.locushelper"
    // Compose ui 1.13.1 requires compiling against API 37.1+.
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.example.locushelper"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("com.github.asamm.locus-api:locus-api-android:0.11.1")
}
