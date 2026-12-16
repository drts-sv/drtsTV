// drtsTV — личный IPTV-плеер для Mi TV.
// Версии тулчейна по проверенной сборке: Gradle 8.10.2 + AGP 8.7.2 + Kotlin 2.0.21 + Compose BOM 2024.09.00.
pluginManagement {
    repositories {
        // dl.google.com из этой сети недоступен, зеркало aliyun первое, origin — запас.
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        google()
        mavenCentral()
    }
}

rootProject.name = "drtsTV"
include(":app")
