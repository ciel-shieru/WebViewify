package app.webview.generator

import app.webview.generator.config.WebViewAppConfig
import java.io.File

class AppGenerator(
    private val projectRoot: File,
    private val sourcePath: File
) {

    fun generate(config: WebViewAppConfig, slug: String): File {
        val generatedDir = File(projectRoot, "generated/$slug")
        val appId = config.app.applicationId

        generateBuildGradle(generatedDir, config, slug)
        generateStringsXml(generatedDir, config)
        generateManifest(generatedDir, config)
        generateAppConfigKt(generatedDir, config)
        copySharedResources(generatedDir)

        return generatedDir
    }

    private fun generateBuildGradle(dir: File, config: WebViewAppConfig, slug: String) {
        val buildFile = File(dir, "build.gradle.kts")
        buildFile.parentFile?.mkdirs()

        val appId = config.app.applicationId
        val slugName = appId.substringAfterLast(".", slug)

        javaClass.getResourceAsStream("/template-build.gradle.kts")?.use { stream ->
            val template = stream.bufferedReader().readText()
            val content = template
                .replace("\${SLUG}", slug)
                .replace("\${SLUG_NAME}", slugName)
                .replace("\${APP_ID}", appId)
                .replace("\${VERSION_CODE}", config.app.versionCode.toString())
                .replace("\${VERSION_NAME}", config.app.versionName)
                .replace("\${SIGNING_KEY_ALIAS}", config.signing.keyAlias ?: "")
                .replace("\${JAVA_SRC_DIR}", projectRoot.resolve("code/app/src/main/java").absolutePath)
                .replace("\${PROGUARD_RULES}", projectRoot.resolve("code/app/proguard-rules.pro").absolutePath)
                .replace("\${BUILD_DIR}", "build")

            buildFile.writeText(content)
        } ?: generateBuildGradleInline(dir, config, slug, slugName, appId)
    }

    private fun generateBuildGradleInline(dir: File, config: WebViewAppConfig, slug: String, slugName: String, appId: String) {
        val buildFile = File(dir, "build.gradle.kts")

        val javaSrcDir = projectRoot.resolve("code/app/src/main/java").absolutePath
        val proguardRules = projectRoot.resolve("code/app/proguard-rules.pro").absolutePath

        val content = """plugins {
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
        applicationId = "$appId"
        minSdk = 26
        targetSdk = 35
        versionCode = ${config.app.versionCode}
        versionName = "${config.app.versionName}"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            storeFile = file(System.getenv("KEYSTORE_PATH") ?: "build/signing.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS") ?: "${config.signing.keyAlias}"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "$proguardRules"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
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

    sourceSets {
        getByName("main") {
            java {
                srcDir("$javaSrcDir")
            }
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
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.androidx.swiperefreshlayout)

    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.junit5.vintage)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

tasks.withType<Test> {
    useJUnitPlatform()
}

afterEvaluate {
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
"""

        buildFile.writeText(content)
    }

    private fun generateStringsXml(dir: File, config: WebViewAppConfig) {
        val resDir = File(dir, "src/main/res/values")
        resDir.mkdirs()

        val content = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">${escapeXml(config.app.name)}</string>
    <string name="start_url">${escapeXml(config.site.startUrl)}</string>
</resources>"""

        File(resDir, "strings.xml").writeText(content)
    }

    private fun generateManifest(dir: File, config: WebViewAppConfig) {
        val manifestDir = File(dir, "src/main")
        manifestDir.mkdirs()

        val generator = ManifestGenerator()
        val content = generator.generate(config)

        File(manifestDir, "AndroidManifest.xml").writeText(content)
    }

    private fun generateAppConfigKt(dir: File, config: WebViewAppConfig) {
        val javaDir = File(dir, "src/main/java/app/webview/config")
        javaDir.mkdirs()

        val origins = config.site.allowedOrigins.joinToString(", ") { "\"$it\"" }
        val schemes = if (config.site.allowedSchemes.isEmpty()) "" else config.site.allowedSchemes.joinToString(", ") { "\"$it\"" }

        val permissionsBlock = if (config.permissions.isEmpty()) {
            "emptyList<String>()"
        } else {
            config.permissions.joinToString(",\n        ") { "\"${escapeKotlin(it)}\"" }.let { items ->
                """listOf(
        $items
    )"""
            }
        }

        val appLinksHosts = if (config.appLinks.hosts.isEmpty()) "" else config.appLinks.hosts.joinToString(", ") { "\"$it\"" }
        val pushOrigins = if (config.pushNotifications.allowedOrigins.isEmpty()) "" else config.pushNotifications.allowedOrigins.joinToString(", ") { "\"$it\"" }
        val pushEndpointVal = if (config.pushNotifications.registrationEndpoint != null) {
            "\"${escapeKotlin(config.pushNotifications.registrationEndpoint)}\""
        } else {
            "null"
        }
        val relyingPartyVal = if (config.passkeys.relyingPartyId != null) {
            "const val PASSKEYS_RELYING_PARTY_ID = \"${escapeKotlin(config.passkeys.relyingPartyId)}\""
        } else {
            "val PASSKEYS_RELYING_PARTY_ID: String? = null"
        }

        val customTabsEnabledVal = config.customTabs.enabled
        val customTabsAllowedLoginUrlsVal = if (config.customTabs.allowedLoginUrls.isEmpty()) "" else config.customTabs.allowedLoginUrls.joinToString(", ") { "\"$it\"" }

        val mixedContentModeExpr = when (config.webView.mixedContentMode) {
            "never" -> "android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW"
            "always" -> "android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW"
            "compatibility" -> "android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE"
            else -> "android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW"
        }

        val content = """package app.webview.config

object AppConfig {
    const val APP_NAME = "${escapeKotlin(config.app.name)}"
    const val APPLICATION_ID = "${escapeKotlin(config.app.applicationId)}"
    const val VERSION_NAME = "${escapeKotlin(config.app.versionName)}"
    const val VERSION_CODE = ${config.app.versionCode}

    const val START_URL = "${escapeKotlin(config.site.startUrl)}"
    val ALLOWED_ORIGINS = listOf($origins)
    val ALLOWED_SCHEMES = setOf<String>($schemes)

    val PERMISSIONS = $permissionsBlock

    val WEBVIEW_JAVASCRIPT_ENABLED = ${config.webView.javaScriptEnabled}
    val WEBVIEW_DOM_STORAGE_ENABLED = ${config.webView.domStorageEnabled}
    val WEBVIEW_DATABASE_ENABLED = ${config.webView.databaseEnabled}
    val WEBVIEW_ENABLE_DOWNLOADS = ${config.webView.enableDownloads}
    val WEBVIEW_ALLOW_FILE_ACCESS = ${config.webView.allowFileAccess}
    val WEBVIEW_ALLOW_CONTENT_ACCESS = ${config.webView.allowContentAccess}
    val WEBVIEW_MIXED_CONTENT_MODE = $mixedContentModeExpr
    val WEBVIEW_SAFE_BROWSING = ${config.webView.safeBrowsing}
    val WEBVIEW_ALLOW_THIRD_PARTY_COOKIES = ${config.webView.allowThirdPartyCookies}
    val WEBVIEW_MEDIA_PLAYBACK_REQUIRES_USER_GESTURE = ${config.webView.mediaPlaybackRequiresUserGesture}
    val WEBVIEW_ZOOM_ENABLED = ${config.webView.zoom}

    val PUSH_NOTIFICATIONS_ENABLED = ${config.pushNotifications.enabled}
    val PUSH_NOTIFICATIONS_MODE = "${escapeKotlin(config.pushNotifications.mode)}"
    val PUSH_NOTIFICATIONS_NATIVE_PROVIDER = "${escapeKotlin(config.pushNotifications.nativeProvider)}"
    val PUSH_NOTIFICATIONS_REGISTRATION_ENDPOINT: String? = $pushEndpointVal
    val PUSH_NOTIFICATIONS_ALLOWED_ORIGINS = listOf<String>($pushOrigins)

    val PASSKEYS_ENABLED = ${config.passkeys.enabled}
    $relyingPartyVal

    val NATIVE_UI_TOP_BAR = ${config.nativeUi.topBar}
    val NATIVE_UI_PULL_TO_REFRESH = ${config.nativeUi.pullToRefresh}
    val NATIVE_UI_OFFLINE_SCREEN = ${config.nativeUi.offlineScreen}
    val NATIVE_UI_PIP_ENABLED = ${config.nativeUi.pipEnabled}

    val APPLINKS_ENABLED = ${config.appLinks.enabled}
    val APPLINKS_HOSTS = listOf<String>($appLinksHosts)

    const val SIGNING_KEY_ALIAS = "${escapeKotlin(config.signing.keyAlias ?: "")}"

    val CUSTOM_TABS_ENABLED = $customTabsEnabledVal
    val CUSTOM_TABS_ALLOWED_LOGIN_URLS = listOf<String>($customTabsAllowedLoginUrlsVal)
}"""

        File(javaDir, "AppConfig.kt").writeText(content)
    }

    private fun copySharedResources(dir: File) {
        val sourceRes = File(sourcePath, "res")
        val targetRes = File(dir, "src/main/res")
        if (!sourceRes.isDirectory) return

        sourceRes.listFiles()?.forEach { sourceDir ->
            if (!sourceDir.isDirectory) return@forEach

            val targetDir = File(targetRes, sourceDir.name)
            targetDir.mkdirs()

            sourceDir.listFiles()?.forEach { sourceFile ->
                if (sourceDir.name == "values" && sourceFile.name == "strings.xml") return@forEach

                if (sourceFile.isDirectory) {
                    val childTarget = File(targetDir, sourceFile.name)
                    childTarget.mkdirs()
                    copyDirectory(sourceFile, childTarget)
                } else {
                    sourceFile.copyTo(File(targetDir, sourceFile.name), overwrite = true)
                }
            }
        }
    }

    private fun copyDirectory(src: File, dst: File) {
        src.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                copyDirectory(f, File(dst, f.name))
            } else {
                f.copyTo(File(dst, f.name), overwrite = true)
            }
        }
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun escapeKotlin(s: String): String {
        return s.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\$", "\\$")
    }
}
