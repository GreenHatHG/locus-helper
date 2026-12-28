plugins {
    // AGP 9 has built-in Kotlin; no org.jetbrains.kotlin.android. The compose plugin
    // version pins the built-in Kotlin to the same version.
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    // KSP 2.3.x is decoupled from Kotlin versions and supports AGP 9 built-in Kotlin.
    id("com.google.devtools.ksp") version "2.3.16" apply false
    // Hilt Gradle plugin requires AGP 9.0+ since 2.59; 2.58 and earlier break on AGP 9.
    id("com.google.dagger.hilt.android") version "2.61" apply false
}

buildscript {
    repositories {
        google()
        maven("https://repo.huaweicloud.com/repository/maven")
    }
}
