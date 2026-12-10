package app.webview.generator

import app.webview.generator.config.ConfigDiscoverer
import app.webview.generator.config.ConfigParser
import app.webview.generator.config.ConfigValidator
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.initialization.Settings
import java.io.File
import java.nio.file.Files

/** Validates the complete inventory before including projects or touching output. */
class WebViewifySettingsPlugin : Plugin<Settings> {
    override fun apply(settings: Settings) {
        val root = settings.settingsDir
        val configs = ConfigDiscoverer.discoverWithLabels(root).sortedBy { it.first }.map { (slug, file) ->
            require(Regex("[a-z][a-z0-9_-]*").matches(slug)) { "Invalid app directory name: $slug" }
            val parsed = ConfigParser.parse(file)
            val icon = Branding.validate(root, slug, parsed.branding.icon)
            slug to if (icon == null) parsed.copy(branding = parsed.branding.copy(icon = null)) else parsed
        }
        val errors = ConfigValidator.validate(configs)
        if (errors.isNotEmpty()) throw GradleException("Config validation failed:\n${errors.joinToString("\n")}")

        settings.gradle.extensions.extraProperties.set("webviewify.inventory", configs)

        val generated = File(root, "generated")
        require(!Files.isSymbolicLink(generated.toPath())) { "generated must not be a symbolic link" }
        require(!generated.exists() || generated.isDirectory) { "generated must be a directory" }
        val buildDir = File(root, "build")
        val assetlinks = File(buildDir, "assetlinks")
        val outputPaths = mutableListOf(buildDir, assetlinks)
        configs.forEach { (_, config) ->
            val dir = File(assetlinks, config.app.applicationId)
            outputPaths.add(dir)
            outputPaths.add(File(dir, "assetlinks.json"))
        }
        outputPaths.forEach { require(!Files.isSymbolicLink(it.toPath())) { "AssetLinks path must not contain symbolic links" } }
        for ((slug, _) in configs) {
            val dir = File(generated, slug)
            require(!Files.isSymbolicLink(dir.toPath())) { "Generated project must not be a symbolic link: $slug" }
            if (dir.exists()) {
                Files.walk(dir.toPath()).use { paths ->
                    require(paths.noneMatch { Files.isSymbolicLink(it) }) { "Symbolic links in generated output are not allowed: $slug" }
                }
            }
        }
        for ((slug, config) in configs) {
            val dir = File(generated, slug)
            check(dir.mkdirs() || dir.isDirectory) { "Cannot create generated project: $slug" }
            // Each project needs its own lockfiles. Stage and atomically replace
            // them from the checked-in anonymous framework baselines.
            listOf(
                "gradle/generated-build-baseline.lockfile" to "gradle.lockfile",
                "gradle/generated-buildscript-baseline.lockfile" to "buildscript-gradle.lockfile",
            ).forEach { (source, destination) ->
                val target = File(dir, destination).toPath()
                require(!Files.isSymbolicLink(target)) { "Generated lockfile must not be a symbolic link" }
                val staged = Files.createTempFile(dir.toPath(), ".webviewify-lock-", ".tmp")
                try {
                    Files.copy(File(root, source).toPath(), staged, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } finally {
                    Files.deleteIfExists(staged)
                }
            }
            settings.include(":generated:$slug")
            settings.project(":generated:$slug").apply {
                projectDir = dir
                buildFileName = "../../templates/generated-app.gradle.kts"
            }
            settings.gradle.beforeProject { project ->
                if (project.path == ":generated:$slug") {
                    project.extensions.extraProperties.apply {
                        set("webviewify.appId", config.app.applicationId)
                        set("webviewify.versionCode", config.app.versionCode)
                        set("webviewify.versionName", config.app.versionName)
                        set("webviewify.signingAlias", config.signing.keyAlias)
                    }
                }
            }
        }
    }
}
