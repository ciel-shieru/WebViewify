pluginManagement {
    includeBuild("plugin")
    repositories {
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("webviewify.settings")
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google(\\..*)?")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "WebViewify"

include(":code:app")
include(":baselineprofile")

gradle.beforeProject {
    dependencyLocking { lockAllConfigurations() }
    buildscript.configurations.configureEach { resolutionStrategy.activateDependencyLocking() }
}
