plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Repositories provided by settings.gradle.kts (PREFER_SETTINGS)

val appId = extra["webviewify.appId"] as String
val appVersionCode = extra["webviewify.versionCode"] as Int
val appVersionName = extra["webviewify.versionName"] as String
val signingAlias = extra["webviewify.signingAlias"] as String?
val slugName = appId.substringAfterLast(".")

tasks.configureEach {
    if (!name.startsWith("clean") && name !in listOf("tasks", "help", "projects", "properties")) {
        dependsOn(":generateWebViewApps")
    }
}
afterEvaluate {
    val cleanApkName = tasks.register("cleanApkName_$slugName") {
        doLast {
            val apkDir = file("build/outputs/apk/release")
            if (apkDir.exists()) {
                apkDir.listFiles()?.filter { it.extension == "apk" && !it.name.contains("unsigned") }?.forEach { apk ->
                    val slugDir = file("build/outputs/apk/$slugName")
                    slugDir.mkdirs()
                    val newName = "$appId-" + apk.name.substringAfterLast("-")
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
        applicationId = appId
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("KEYSTORE_PATH") ?: "build/signing.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS") ?: signingAlias
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                rootProject.file("code/app/proguard-rules.pro")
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
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.material)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)

    // Jetpack Compose BOM for version alignment
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.viewbinding)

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
