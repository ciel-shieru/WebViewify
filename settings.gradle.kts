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
includeBuild("plugin")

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
    val appId = "app.webview.$slug"
    val slugName = appId.substringAfterLast(".", slug)

    dir.toPath().resolve("build.gradle.kts").toFile().writeText("""
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Repositories provided by settings.gradle.kts (PREFER_SETTINGS)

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
    }

    defaultConfig {
        applicationId = "$appId"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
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
