package app.webview.generator

import app.webview.generator.config.WebViewAppConfig
import java.awt.Image
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO

class AppGenerator(
    private val projectRoot: File,
    private val sourcePath: File,
    private val logger: org.gradle.api.logging.Logger
) {

    fun generate(config: WebViewAppConfig, slug: String): File {
        require(Regex("[a-z][a-z0-9_-]*").matches(slug)) { "Invalid app directory name" }
        val generatedRoot = File(projectRoot, "generated")
        require(!Files.isSymbolicLink(generatedRoot.toPath())) { "Generated root must not be a symbolic link" }
        val generatedDir = File(generatedRoot, slug)
        require(!Files.isSymbolicLink(generatedDir.toPath())) { "Generated directory must not be a symbolic link" }

        // Ensure generated directory exists
        if (!generatedDir.exists()) {
            generatedDir.mkdirs()
        }

        Files.walk(generatedDir.toPath()).use { paths ->
            require(paths.noneMatch { Files.isSymbolicLink(it) }) { "Generated output must not contain symbolic links" }
        }
        Branding.validate(projectRoot, slug, config.branding.icon)
        val stage = Files.createTempDirectory(generatedDir.toPath(), ".webviewify-stage-").toFile()
        val target = File(generatedDir, "src").toPath()
        val backup = File(stage, "previous-src").toPath()
        var preserveStage = false
        try {
            generateStringsXml(stage, config)
            generateManifest(stage, config)
            generateAppConfigKt(stage, config)
            copySharedResources(stage, config)
            copyBrandingResources(stage, config, slug)
            copySourceFiles(stage)
            val stagedSource = File(stage, "src").toPath()
            val hadPrevious = Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            if (hadPrevious) Files.move(target, backup)
            try {
                Files.move(stagedSource, target)
            } catch (e: Exception) {
                if (hadPrevious) {
                    try { Files.move(backup, target) } catch (rollback: Exception) {
                        preserveStage = true
                        e.addSuppressed(rollback)
                    }
                }
                throw e
            }
        } finally {
            if (!preserveStage) check(stage.deleteRecursively()) { "Could not remove generation staging directory" }
        }

        return generatedDir
    }

    private fun generateStringsXml(dir: File, config: WebViewAppConfig) {
        val resDir = File(dir, "src/main/res/values")
        resDir.mkdirs()

        val content = """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">${escapeXml(escapeAndroidString(config.app.name))}</string>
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
        // Keep profile installation through AndroidX Startup, but omit the
        // exported shell tooling receiver from production artifacts.
        val releaseDir = File(dir, "src/release").apply { mkdirs() }
        File(releaseDir, "AndroidManifest.xml").writeText("""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
    <application>
        <receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" tools:node="remove" />
    </application>
</manifest>""")
    }

    private fun generateAppConfigKt(dir: File, config: WebViewAppConfig) {
        val javaDir = File(dir, "src/main/java/app/webview/config")
        javaDir.mkdirs()

        val origins = config.site.allowedOrigins.joinToString(", ") { "\"${escapeKotlin(it)}\"" }
        val schemes = if (config.site.allowedSchemes.isEmpty()) "" else config.site.allowedSchemes.joinToString(", ") { "\"${escapeKotlin(it)}\"" }

        // ADR-0026: three-state semantics for subresource filtering
        val subresourceOriginsExpr = when {
            config.site.subresourceOrigins == null -> "val SUBRESOURCE_ORIGINS: List<String>? = null"
            config.site.subresourceOrigins.isEmpty() -> "val SUBRESOURCE_ORIGINS = emptyList<String>()"
            else -> "val SUBRESOURCE_ORIGINS = java.util.Collections.unmodifiableList(listOf(${config.site.subresourceOrigins!!.joinToString(", ") { "\"${escapeKotlin(it)}\"" }}))"
        }
        val subresourceSilenceExpr = when {
            config.site.subresourceBlockSilence == null -> "val SUBRESOURCE_BLOCK_SILENCE: List<String>? = null"
            config.site.subresourceBlockSilence.isEmpty() -> "val SUBRESOURCE_BLOCK_SILENCE = emptyList<String>()"
            else -> "val SUBRESOURCE_BLOCK_SILENCE = java.util.Collections.unmodifiableList(listOf(${config.site.subresourceBlockSilence!!.joinToString(", ") { "\"${escapeKotlin(it)}\"" }}))"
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

        val pushOrigins = if (config.pushNotifications.allowedOrigins.isEmpty()) "" else config.pushNotifications.allowedOrigins.joinToString(", ") { "\"${escapeKotlin(it)}\"" }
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

        val mixedContentModeExpr = "\"${escapeKotlin(config.webView.mixedContentMode)}\""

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
    val ALLOWED_ORIGINS = java.util.Collections.unmodifiableList(listOf($origins))
    val ALLOWED_SCHEMES = java.util.Collections.unmodifiableSet(setOf<String>($schemes))
    $subresourceOriginsExpr
    $subresourceSilenceExpr

    val PERMISSIONS = java.util.Collections.unmodifiableList($permissionsBlock)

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
    val PUSH_NOTIFICATIONS_ALLOWED_ORIGINS = java.util.Collections.unmodifiableList(listOf<String>($pushOrigins))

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
        check(sourceRes.isDirectory) { "Shared resource directory is missing" }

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

    private fun copyBrandingResources(dir: File, config: WebViewAppConfig, slug: String) {
        val iconPath = config.branding.icon
        if (iconPath.isNullOrEmpty()) return

        val iconFile = requireNotNull(Branding.validate(projectRoot, slug, iconPath)) { "Branding icon disappeared during generation" }

        val resDir = File(dir, "src/main/res")
        val drawableDir = File(resDir, "drawable")
        drawableDir.mkdirs()

        val iconName = iconFile.nameWithoutExtension

        val densityMap = mapOf(
            "mdpi" to 48,
            "hdpi" to 72,
            "xhdpi" to 96,
            "xxhdpi" to 144,
            "xxxhdpi" to 192
        )

        val input = ImageIO.createImageInputStream(iconFile) ?: throw IllegalArgumentException("Invalid branding icon")
        val originalImage = input.use { stream ->
            val readers = ImageIO.getImageReaders(stream)
            require(readers.hasNext()) { "Invalid branding icon" }
            val reader = readers.next()
            try {
                reader.input = stream
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                require(width in 1..2048 && height in 1..2048 && width.toLong() * height <= 4_194_304) { "Branding icon dimensions are too large" }
                reader.read(0)
            } finally {
                reader.dispose()
            }
        }
        if (originalImage == null) {
            logger.warn("Branding icon not parseable: $iconPath — fallback branding will be used (Mo-02)")
            return
        }

        densityMap.forEach { (density, size) ->
            val targetMipmap = File(resDir, "mipmap-$density")
            targetMipmap.mkdirs()

            val scaledIcon = File(targetMipmap, "${iconName}.png")
            val scaledWidth = size
            val scaledHeight = size
            
            val scaledImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, java.awt.Image.SCALE_SMOOTH)
            val bufferedImage = java.awt.image.BufferedImage(scaledWidth, scaledHeight, java.awt.image.BufferedImage.TYPE_INT_ARGB)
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
        val factor = minOf(drawableSize.toDouble() / imgWidth, drawableSize.toDouble() / imgHeight)
        val scaledWidth = (imgWidth * factor).toInt().coerceAtLeast(1)
        val scaledHeight = (imgHeight * factor).toInt().coerceAtLeast(1)
        val xOffset = (drawableSize - scaledWidth) / 2
        val yOffset = (drawableSize - scaledHeight) / 2
        
        val scaledDrawableImage = originalImage.getScaledInstance(scaledWidth, scaledHeight, java.awt.Image.SCALE_SMOOTH)
        g2d.drawImage(scaledDrawableImage, xOffset, yOffset, null)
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
        check(sourceJavaDir.isDirectory) { "Shared source directory is missing" }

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

    private fun escapeAndroidString(s: String): String = buildString {
        append('"')
        for (c in s) append(when (c) {
            '\\' -> "\\\\"
            '"' -> "\\\""
            '\n' -> "\\n"
            '\t' -> "\\t"
            '\r' -> "\\r"
            else -> c.toString()
        })
        append('"')
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun escapeKotlin(s: String): String = buildString {
        for (c in s) append(when (c) {
            '\\' -> "\\\\"
            '"' -> "\\\""
            '$' -> "\\$"
            '\n' -> "\\n"
            '\r' -> "\\r"
            '\t' -> "\\t"
            else -> if (c.code < 0x20 || c == '\u2028' || c == '\u2029') "\\u%04x".format(c.code) else c.toString()
        })
    }
}
