pluginManagement {
    repositories {
        google()
        // Maven Central 的谷歌镜像：GitHub 的编译机器访问官方 Maven Central 时常被限流（429）
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Maven Central 的谷歌镜像：GitHub 的编译机器访问官方 Maven Central 时常被限流（429）
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "TranscriptGrab"
include(":app")
