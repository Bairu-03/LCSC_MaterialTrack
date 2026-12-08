pluginManagement {
    repositories {
        // 腾讯云聚合仓库，代理 Maven Central 与 Google Maven
        maven { url = uri("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") }
        // foojay 工具链插件只发布在 Gradle Plugin Portal，保留官方源兜底
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") }
    }
}

rootProject.name = "Material Track"
include(":app")
