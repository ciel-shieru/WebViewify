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
include(":plugin")

val appsDir = file("apps")
if (appsDir.isDirectory) {
    for (child in appsDir.listFiles().orEmpty().sortedBy { it.name }) {
        if (!child.isDirectory) continue
        val configFile = file("${child.absolutePath}/config.yaml")
        if (!configFile.isFile) continue
        val slug = child.name
        val genDir = file("generated/$slug")

        include("generated:$slug")
        project(":generated:$slug").projectDir = genDir

        if (!genDir.isDirectory) {
            genDir.mkdirs()
            bootstrapGeneratedBuildFile(genDir, slug)
        }
    }
}

fun bootstrapGeneratedBuildFile(dir: File, slug: String) {
    dir.toPath().resolve("build.gradle.kts").toFile().writeText("""
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

tasks.configureEach {
    if (name !in listOf("generateWebViewApps", "pluginJar")) {
        dependsOn(":generateWebViewApps")
    }
}

tasks.register("cleanBeforeAssemble") {
    description = "Cleans build outputs before assemble"
    group = "build"
    doLast {
        val buildDir = file("build")
        if (buildDir.exists()) {
            buildDir.deleteRecursively()
            logger.lifecycle("Cleaned build output")
        }
    }
}

afterEvaluate {
    tasks.findByName("assembleDebug")?.dependsOn("cleanBeforeAssemble")
}

android {
    namespace = "app.webview.runtime"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.webview.$slug"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isDebuggable = false
        }
        getByName("debug") {
            isDebuggable = true
            applicationIdSuffix = ".debug"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
}
""".trimIndent() + "\n")
}
