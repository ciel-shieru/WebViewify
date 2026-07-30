package app.webview.generator

import app.webview.generator.config.WebViewAppConfig
import java.awt.Image
import java.io.File
import java.io.FileOutputStream
import javax.imageio.ImageIO

class AppGenerator(
    private val projectRoot: File,
    private val sourcePath: File,
    private val logger: org.gradle.api.logging.Logger
) {

    fun generate(config: WebViewAppConfig, slug: String): File {
        val generatedDir = File(projectRoot, "generated/$slug")
        val appId = config.app.applicationId

        // Ensure generated directory exists
        if (!generatedDir.exists()) {
            generatedDir.mkdirs()
        }

        logger.lifecycle("Generating $slug: $generatedDir")
        generateBuildGradle(generatedDir, config, slug)
        logger.lifecycle("  -> build.gradle.kts generated")
        generateStringsXml(generatedDir, config)
        logger.lifecycle("  -> strings.xml generated")
        generateManifest(generatedDir, config)
        logger.lifecycle("  -> AndroidManifest.xml generated")
        generateAppConfigKt(generatedDir, config)
        logger.lifecycle("  -> AppConfig.kt generated")
        copySharedResources(generatedDir, config)
        logger.lifecycle("  -> shared resources copied")
        copyBrandingResources(generatedDir, config)
        logger.lifecycle("  -> branding resources copied")
        copySourceFiles(generatedDir)
        logger.lifecycle("  -> source files copied")

        return generatedDir
    }

    private fun generateBuildGradle(dir: File, config: WebViewAppConfig, slug: String) {
        val appId = config.app.applicationId
        val slugName = appId.substringAfterLast(".", slug)
        generateBuildGradleInline(dir, config, slug, slugName, appId)
    }

    private fun generateBuildGradleInline(dir: File, config: WebViewAppConfig, slug: String, slugName: String, appId: String) {
        val buildFile = File(dir, "build.gradle.kts")

        val javaSrcDir = projectRoot.resolve("code/app/src/main/java").absolutePath
        val proguardRules = projectRoot.resolve("code/app/proguard-rules.pro").absolutePath

        val content = """plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Repositories provided by settings.gradle.kts (PREFER_SETTINGS)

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

    val cleanApkName = tasks.register("cleanApkName_${slugName}") {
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
    implementation(libs.androidx.swiperefreshlayout)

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
    <string name="clear_site_data">Clear site data</string>
    <string name="clear_site_data_confirm_title">Clear site data?</string>
    <string name="clear_site_data_confirm_message">This will sign you out and clear cookies, local storage, and cached files for this app. This cannot be undone.</string>
    <string name="clear_site_data_confirm_action">Clear</string>
    <string name="clear_site_data_confirm_cancel">Cancel</string>
    <string name="clear_site_data_success">Site data cleared</string>
    <string name="offline_title">No network connection</string>
    <string name="offline_message">You appear to be offline. Check your network and try again.</string>
    <string name="offline_retry">Retry</string>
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

        // ADR-0026: three-state semantics for subresource filtering
        val subresourceOriginsExpr = when {
            config.site.subresourceOrigins == null -> "val SUBRESOURCE_ORIGINS: List<String>? = null"
            config.site.subresourceOrigins.isEmpty() -> "val SUBRESOURCE_ORIGINS = emptyList<String>()"
            else -> "val SUBRESOURCE_ORIGINS = listOf(${config.site.subresourceOrigins!!.joinToString(", ") { "\"${escapeKotlin(it)}\"" }})"
        }
        val subresourceSilenceExpr = when {
            config.site.subresourceBlockSilence == null -> "val SUBRESOURCE_BLOCK_SILENCE: List<String>? = null"
            config.site.subresourceBlockSilence.isEmpty() -> "val SUBRESOURCE_BLOCK_SILENCE = emptyList<String>()"
            else -> "val SUBRESOURCE_BLOCK_SILENCE = listOf(${config.site.subresourceBlockSilence!!.joinToString(", ") { "\"${escapeKotlin(it)}\"" }})"
        }

        val permissionsBlock = if (config.permissions.isEmpty()) {
            "emptyList<String>()"
        } else {
            config.permissions.joinToString(",\n        ") { "\"${escapeKotlin(it)}\"" }.let { items ->
                """listOf(
        $items
    )"""
            }
        }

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

        val mixedContentModeExpr = when (config.webView.mixedContentMode) {
            "never" -> "android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW"
            "always" -> "android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW"
            "compatibility" -> "android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE"
            else -> "android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW"
        }

        // F-11 / F-10 per ADR-0017: emit justification fields for audit-trail
        // visibility in release builds (logged once at onWebViewReady, then
        // never — per F-13's log-PII-free posture).
        val allowThirdPartyJustExpr = config.webView.allowThirdPartyCookiesJustification
            ?.let { "\"${escapeKotlin(it)}\"" } ?: "null"
        val enableDownloadsJustExpr = config.webView.enableDownloadsJustification
            ?.let { "\"${escapeKotlin(it)}\"" } ?: "null"

        // ADR-0025: per-orientation default zoom and immersive fullscreen
        val zoomVertical = config.nativeUi.defaultZoom?.vertical?.toString() ?: "null"
        val zoomHorizontal = config.nativeUi.defaultZoom?.horizontal?.toString() ?: "null"
        val fullscreenVertical = config.nativeUi.defaultFullscreen?.vertical?.toString() ?: "null"
        val fullscreenHorizontal = config.nativeUi.defaultFullscreen?.horizontal?.toString() ?: "null"

        val content = """package app.webview.config

object AppConfig {
    const val APP_NAME = "${escapeKotlin(config.app.name)}"
    const val APPLICATION_ID = "${escapeKotlin(config.app.applicationId)}"
    const val VERSION_NAME = "${escapeKotlin(config.app.versionName)}"
    const val VERSION_CODE = ${config.app.versionCode}

    const val START_URL = "${escapeKotlin(config.site.startUrl)}"
    val ALLOWED_ORIGINS = listOf($origins)
    val ALLOWED_SCHEMES = setOf<String>($schemes)
    $subresourceOriginsExpr
    $subresourceSilenceExpr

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
    val WEBVIEW_ALLOW_THIRD_PARTY_COOKIES_JUSTIFICATION: String? = $allowThirdPartyJustExpr
    val WEBVIEW_ENABLE_DOWNLOADS_JUSTIFICATION: String? = $enableDownloadsJustExpr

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
    val NATIVE_UI_CLEAR_DATA_AFFORDANCE = ${config.nativeUi.clearDataAffordance}
    val NATIVE_UI_SYSTEM_BAR_GRADIENT = ${config.nativeUi.systemBarGradient}
    val NATIVE_UI_BACKGROUND_ACTIVITY = ${config.nativeUi.backgroundActivity}
    val NATIVE_UI_RESTORE_LAST_URL_AFTER_CLOSE = ${config.nativeUi.restoreLastUrlAfterClose}
    val NATIVE_UI_DEFAULT_ZOOM_VERTICAL: Int? = $zoomVertical
    val NATIVE_UI_DEFAULT_ZOOM_HORIZONTAL: Int? = $zoomHorizontal
    val NATIVE_UI_DEFAULT_FULLSCREEN_VERTICAL: Boolean? = $fullscreenVertical
    val NATIVE_UI_DEFAULT_FULLSCREEN_HORIZONTAL: Boolean? = $fullscreenHorizontal

    const val SIGNING_KEY_ALIAS = "${escapeKotlin(config.signing.keyAlias ?: "")}"
}"""

        File(javaDir, "AppConfig.kt").writeText(content)
    }

    private fun copySharedResources(dir: File, config: WebViewAppConfig) {
        val sourceRes = File(sourcePath, "res")
        val targetRes = File(dir, "src/main/res")
        if (!sourceRes.isDirectory) {
            logger.error("Shared resource directory missing: $sourceRes — module will lack required resources (Mo-01)")
            return
        }

        val hasCustomIcon = config.branding.icon != null

        sourceRes.listFiles()?.forEach { sourceDir ->
            if (!sourceDir.isDirectory) return@forEach

            if (hasCustomIcon && (sourceDir.name.startsWith("mipmap-") || sourceDir.name == "mipmap-anydpi")) {
                logger.lifecycle("  -> skipping ${sourceDir.name} (custom branding icon in use)")
                return@forEach
            }

            val targetDir = File(targetRes, sourceDir.name)
            targetDir.mkdirs()

            sourceDir.listFiles()?.forEach { sourceFile ->
                if (sourceDir.name == "values" && sourceFile.name == "strings.xml") return@forEach

                if (sourceFile.isDirectory) {
                    val childTarget = File(targetDir, sourceFile.name)
                    childTarget.mkdirs()
                    copyDirectoryRecursive(sourceFile, childTarget)
                } else {
                    sourceFile.copyTo(File(targetDir, sourceFile.name), overwrite = true)
                }
            }
        }
    }

    private fun copyBrandingResources(dir: File, config: WebViewAppConfig) {
        val iconPath = config.branding.icon
        if (iconPath.isNullOrEmpty()) return

        val iconFile = File(iconPath)
        if (!iconFile.isFile) {
            logger.warn("Configured branding icon not found: $iconPath — fallback branding will be used (Mo-02)")
            return
        }

        val resDir = File(dir, "src/main/res")
        val mipmapBase = File(resDir, "mipmap")
        val drawableDir = File(resDir, "drawable")
        drawableDir.mkdirs()

        val iconName = iconFile.nameWithoutExtension
        val iconExtension = iconFile.name.substringAfterLast(".")

        val densityMap = mapOf(
            "mdpi" to 1,
            "hdpi" to 1.5,
            "xhdpi" to 2,
            "xxhdpi" to 3,
            "xxxhdpi" to 4
        )

        val originalImage = ImageIO.read(iconFile)
        if (originalImage == null) {
            logger.warn("Branding icon not parseable: $iconPath — fallback branding will be used (Mo-02)")
            return
        }

        densityMap.forEach { (density, scale) ->
            val targetMipmap = File(mipmapBase, density)
            targetMipmap.mkdirs()

            val scaledIcon = File(targetMipmap, "${iconName}.${iconExtension}")
            val scaledWidth = (originalImage.width * scale.toInt()).toInt()
            val scaledHeight = (originalImage.height * scale.toInt()).toInt()
            
            val scaledImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, java.awt.Image.SCALE_SMOOTH)
            val bufferedImage = java.awt.image.BufferedImage(scaledWidth, scaledHeight, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g2 = bufferedImage.createGraphics()
            g2.drawImage(scaledImage, 0, 0, null)
            g2.dispose()
            
            FileOutputStream(scaledIcon).use { out ->
                ImageIO.write(bufferedImage, "png", out)
            }
        }

        val drawableIcon = File(drawableDir, "${iconName}.png")
        val drawableSize = 1024
        val drawableBufferedImage = java.awt.image.BufferedImage(drawableSize, drawableSize, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g2d = drawableBufferedImage.createGraphics()
        g2d.clearRect(0, 0, drawableSize, drawableSize)
        
        val imgWidth = originalImage.getWidth(null)
        val imgHeight = originalImage.getHeight(null)
        val scaledWidth = drawableSize
        val scaledHeight = (drawableSize * imgHeight / imgWidth).toInt()
        val yOffset = (drawableSize - scaledHeight) / 2
        
        val scaledDrawableImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, java.awt.Image.SCALE_SMOOTH)
        g2d.drawImage(scaledDrawableImage, 0, yOffset, null)
        g2d.dispose()
        FileOutputStream(drawableIcon).use { out ->
            ImageIO.write(drawableBufferedImage, "png", out)
        }

        val adaptiveIconXml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@android:color/white" />
    <foreground android:drawable="@drawable/${iconName}" />
</adaptive-icon>"""

        val roundIconXml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@android:color/white" />
    <foreground android:drawable="@drawable/${iconName}" />
</adaptive-icon>"""

        File(resDir, "mipmap-anydpi-v26").mkdirs()
        File(resDir, "mipmap-anydpi-v26").resolve("${iconName}_round.xml").writeText(roundIconXml)
        File(resDir, "mipmap-anydpi-v26").resolve("${iconName}.xml").writeText(adaptiveIconXml)
    }

    private fun copySourceFiles(dir: File) {
        val sourceJavaDir = projectRoot.resolve("code/app/src/main/java")
        val targetJavaDir = File(dir, "src/main/java")
        if (!sourceJavaDir.isDirectory) return

        sourceJavaDir.listFiles()?.forEach { sourceEntry ->
            if (sourceEntry.isDirectory) {
                val targetDir = File(targetJavaDir, sourceEntry.name)
                targetDir.mkdirs()
                copyDirectoryRecursive(sourceEntry, targetDir, extensionFilter = { it.extension == "kt" })
            } else if (sourceEntry.name.endsWith(".kt")) {
                sourceEntry.copyTo(File(targetJavaDir, sourceEntry.name), overwrite = true)
                logger.lifecycle("  -> copied top-level ${sourceEntry.name}")
            }
        }
    }

    private fun copyDirectoryRecursive(src: File, dst: File, extensionFilter: ((File) -> Boolean)? = null) {
        src.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                copyDirectoryRecursive(f, File(dst, f.name), extensionFilter)
            } else if (extensionFilter == null || extensionFilter(f)) {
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
