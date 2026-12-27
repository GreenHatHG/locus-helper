pluginManagement {
    repositories {
        google()
        maven("https://repo.huaweicloud.com/repository/maven")
        gradlePluginPortal()
    }
}


dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://repo.huaweicloud.com/repository/maven")
        maven("https://jitpack.io")
    }
}

rootProject.name = "locus-helper"
include(":app")
