plugins {
    // AGP 9 has built-in Kotlin; no org.jetbrains.kotlin.android. The compose plugin
    // version pins the built-in Kotlin to the same version.
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}

buildscript {
    repositories {
        google()
        maven("https://repo.huaweicloud.com/repository/maven")
    }
}
