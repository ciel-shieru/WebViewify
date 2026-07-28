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

    dir.toPath().resolve("build.gradle.kts").toFile().writeText("""
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Repositories provided by settings.gradle.kts (PREFER_SETTINGS)

tasks.configureEach {
    if (name !in listOf("cleanBeforeAssemble", "cleanApkName_${slug}")) {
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

    val cleanApkName = tasks.register("cleanApkName_${slug}") {
        doLast {
            val apkDir = file("build/outputs/apk/release")
            if (apkDir.exists()) {
                apkDir.listFiles()?.filter { it.extension == "apk" && !it.name.contains("unsigned") }?.forEach { apk ->
                    val slugDir = file("build/outputs/apk/$slugName")
                    slugDir.mkdirs()
                    val newName = "${appId}-" + apk.name.substringAfterLast("-")
                        .removeSuffix(".apk") + ".apk"
                    val targetPath = slugDir.path + "/" + newName
                    apk.copyTo(file(targetPath), overwrite = true)
                }
            }
        }
    }

    tasks.findByName("assembleRelease")?.finalizedBy(cleanApkName)
}

android {
    namespace = "app.webview.runtime"
    compileSdk = 37
    buildFeatures {
        compose = true
        // F-12 per ADR-0018: enable BuildConfig so MainActivity can
        // reference BuildConfig.DEBUG for the WebView debugging gate.
        buildConfig = true
    }

    defaultConfig {
        applicationId = "$appId"
        minSdk = 26
        targetSdk = 37
        versionCode = $versionCode
        versionName = "$versionName"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("KEYSTORE_PATH") ?: "build/signing.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "${rootDir.absolutePath}/code/app/proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/DEPENDENCIES",
                "META-INF/*.kotlin_module"
            )
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity)

    // Jetpack Compose BOM for version alignment
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.viewbinding)
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.junit5.vintage)
    testImplementation(libs.junit.platform.launcher)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

tasks.withType<Test> {
    useJUnitPlatform()
    jvmArgs(
        "-XX:+EnableDynamicAgentLoading",
        "-Djdk.attach.allowAttachSelf=true",
    )
}
""".trimIndent() + "\n")
}
