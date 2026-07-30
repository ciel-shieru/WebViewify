pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        mavenLocal()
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
include(":baselineprofile")
includeBuild("plugin")

fun readApplicationIdFromConfig(configFile: File): String? {
    try {
        val content = configFile.readText()
        val match = Regex("applicationId:\\s*(.+)").find(content)
        if (match != null) {
            val raw = match.groupValues[1].trim()
            val cleaned = raw.removeSurrounding("\"").removeSurrounding("'")
            if (cleaned.isNotEmpty()) {
                return cleaned
            }
        }
    } catch (e: Exception) {
        // Fall through to default
    }
    return null
}

fun readVersionCodeFromConfig(configFile: File): Int? {
    try {
        val content = configFile.readText()
        val match = Regex("versionCode:\\s*(\\d+)").find(content)
        return match?.groupValues?.get(1)?.toIntOrNull()
    } catch (e: Exception) {
        return null
    }
}

fun readVersionNameFromConfig(configFile: File): String? {
    try {
        val content = configFile.readText()
        val match = Regex("versionName:\\s*(.+)").find(content)
        if (match != null) {
            val raw = match.groupValues[1].trim()
            val cleaned = raw.removeSurrounding("\"").removeSurrounding("'")
            if (cleaned.isNotEmpty()) {
                return cleaned
            }
        }
        return null
    } catch (e: Exception) {
        return null
    }
}

val appsDir = file("apps")
if (appsDir.isDirectory) {
    for (child in appsDir.listFiles().orEmpty().sortedBy { it.name }) {
        if (!child.isDirectory) continue
        val configFile = file("${child.absolutePath}/config.yaml")
        if (!configFile.isFile) continue
        val slug = child.name
        val genDir = file("generated/$slug")
        val appId = readApplicationIdFromConfig(configFile) ?: "app.webview.$slug"
        val versionCode = readVersionCodeFromConfig(configFile) ?: 1
        val versionName = readVersionNameFromConfig(configFile) ?: "1.0.0"

        include("generated:$slug")
        project(":generated:$slug").projectDir = genDir

        if (!genDir.isDirectory) {
            genDir.mkdirs()
            bootstrapGeneratedBuildFile(genDir, slug, appId, versionCode, versionName)
        }
    }
}

fun bootstrapGeneratedBuildFile(dir: File, slug: String, appId: String, versionCode: Int, versionName: String) {
    val slugName = appId.substringAfterLast(".", slug)
    val proguardPath = file("code/app/proguard-rules.pro").absolutePath
    val generateDependency = """tasks.configureEach {
    if (name !in listOf("cleanBeforeAssemble", "cleanApkName_${slugName}")) {
        dependsOn(":generateWebViewApps")
    }
}
"""

    val content = file("templates/build.gradle.kts.template").readText()
        .replace("{{GENERATE_DEPENDENCY}}", generateDependency)
        .replace("{{APP_ID}}", appId)
        .replace("{{VERSION_CODE}}", versionCode.toString())
        .replace("{{VERSION_NAME}}", versionName)
        .replace("{{SLUG_NAME}}", slugName)
        .replace("{{KEY_ALIAS_FALLBACK}}", "")
        .replace("{{PROGUARD_PATH}}", proguardPath)

    dir.toPath().resolve("build.gradle.kts").toFile().writeText(content)
}
