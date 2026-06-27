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
        copySharedResources(generatedDir)
        logger.lifecycle("  -> shared resources copied")
        copyBrandingResources(generatedDir, config)
        logger.lifecycle("  -> branding resources copied")
        copySourceFiles(generatedDir)
        logger.lifecycle("  -> source files copied")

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
    id("org.jetbrains.kotlin.plugin.compose")
}

repositories {
    google()
    mavenCentral()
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
    buildFeatures {
        compose = true
    }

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
                srcDir("src/main/java")
            }
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // Jetpack Compose BOM for version alignment
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui-viewbinding")
    implementation("androidx.activity:activity-compose:1.8.2")

    testImplementation("org.junit.jupiter:junit-jupiter:5.10.0")
    testImplementation("org.junit.vintage:junit-vintage-engine:5.10.0")
    androidTestImplementation("androidx.test.runner:androidx-test-runner:1.5.0")
    androidTestImplementation("androidx.test.rules:androidx-test-rules:1.5.0")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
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
        if (!iconFile.isFile) return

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
        if (originalImage == null) return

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

        sourceJavaDir.listFiles()?.forEach { sourceDir ->
            if (!sourceDir.isDirectory) return
            val targetDir = File(targetJavaDir, sourceDir.name)
            targetDir.mkdirs()
            copyDirectoryRecursive(sourceDir, targetDir)
        }
    }

    private fun copyDirectoryRecursive(src: File, dst: File) {
        src.listFiles()?.forEach { f ->
            if (f.isDirectory) {
                copyDirectoryRecursive(f, File(dst, f.name))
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
