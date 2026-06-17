pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_SETTINGS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "WebViewify"

include(":code:app")
include(":plugin")

val appsDir = file("apps")
if (appsDir.isDirectory) {
    for (child in appsDir.listFiles().orEmpty().sortedBy { it.name }) {
        if (!child.isDirectory) continue
        val configFile = file("${child.absolutePath}/config.yaml")
        if (!configFile.isFile) continue
        val slug = child.name
        include("generated:$slug")
        project(":generated:$slug").projectDir = file("generated/$slug")
    }
}
