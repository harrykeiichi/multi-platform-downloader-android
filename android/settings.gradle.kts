pluginManagement {
    // GitHub 編譯環境優先直接用官方套件來源，避免第三方鏡像缺少套件。
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            // 直接指定 Hilt 官方 Gradle 套件，避免找不到 plugin marker。
            if (requested.id.id == "com.google.dagger.hilt.android") {
                useModule("com.google.dagger:hilt-android-gradle-plugin:${requested.version}")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "MultiPlatformDownloader"
include(":app")
