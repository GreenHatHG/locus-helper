plugins {
    // AGP 9 built-in Kotlin compiles Kotlin sources; kotlinOptions DSL is gone.
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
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
        // Personal sideload builds: sign releases with the local debug keystore.
        create("local") {
            val ks = File(System.getProperty("user.home"), ".android/debug.keystore")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (File(System.getProperty("user.home"), ".android/debug.keystore").exists()) {
                signingConfig = signingConfigs.getByName("local")
            }
        }
    }
}

// Hilt 2.61's bundled kotlin-metadata-jvm cannot read Kotlin 2.5.0 metadata yet
// (google/dagger#5415); remove this force once Dagger ships a fixed release.
configurations.configureEach {
    resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Rounded icon set (Icons.Rounded.*) used by the screens.
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.github.asamm.locus-api:locus-api-android:0.11.1")
    implementation("com.google.dagger:hilt-android:2.61")
    ksp("com.google.dagger:hilt-android-compiler:2.61")
    implementation("androidx.hilt:hilt-navigation-compose:1.4.0")

    testImplementation("junit:junit:4.13.2")
    // XmlPullParser API + impl for JVM unit tests (Android bundles them, plain JVM does not).
    testImplementation("xmlpull:xmlpull:1.1.3.1")
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}
