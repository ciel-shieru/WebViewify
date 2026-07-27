package app.webview.generator

import app.webview.generator.assetlinks.DigitalAssetLinksGenerator
import app.webview.generator.config.*
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskExecutionException
import java.io.File

class WebViewifyPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        if (project != project.rootProject) {
            return
        }

        val projectRoot = project.rootProject.rootDir
        val codeSourcePath = File(projectRoot, "code/app/src/main")

        project.tasks.register("validateWebViewAppConfigs", DefaultTask::class.java) { task ->
            task.description = "Validates all apps/*/config.yaml files"
            task.group = "webviewify"

            task.doLast {
                val configFiles = ConfigDiscoverer.discover(projectRoot)
                if (configFiles.isEmpty()) {
                    project.logger.lifecycle("No app configs found in apps/")
                    return@doLast
                }

                val labeled = mutableListOf<Pair<String, WebViewAppConfig>>()
                for (cf in configFiles) {
                    val slug = cf.parentFile?.name ?: "unknown"
                    try {
                        val config = ConfigParser.parse(cf)
                        labeled.add(Pair(slug, config))
                    } catch (e: Exception) {
                        throw RuntimeException("Failed to parse $slug config: ${e.message}")
                    }
                }

                val errors = ConfigValidator.validate(labeled)
                if (errors.isNotEmpty()) {
                    project.logger.lifecycle("Config validation failed:")
                    for (err in errors) {
                        project.logger.error("  - $err")
                    }
                    throw RuntimeException("Config validation failed with ${errors.size} error(s)")
                }

                project.logger.lifecycle("All ${labeled.size} app config(s) validated successfully")
            }
        }

        project.tasks.register("verifyConnectionContainment", DefaultTask::class.java) { task ->
            task.description = "Verifies that no Custom Tabs, deep-link, or external-launch symbols remain in the codebase (ADR-0006)"
            task.group = "webviewify"

            task.doLast {
                val projectRoot = project.rootProject.rootDir
                val codeAppSrc = File(projectRoot, "code/app/src/main/java")
                val generatedBase = File(projectRoot, "generated")
                var errors = 0

                // Check runtime source for forbidden symbols
                val forbiddenPatterns = listOf(
                    Regex("CustomTabsIntent"),
                    Regex("CustomTabsService"),
                    Regex("CustomTabsClient"),
                    Regex("CustomTabsSession"),
                    Regex("WebAuthnLoginHandler"),
                    Regex("openInBrowser"),
                    Regex("androidx\\.browser\\.customtabs\\.")
                )

                val sourceDirs = mutableListOf(codeAppSrc)
                if (generatedBase.isDirectory) {
                    val genEntries = generatedBase.listFiles()?.filter { it.isDirectory }
                    if (genEntries.isNullOrEmpty()) {
                        project.logger.warn("generated/ directory exists but contains no modules — only checking code/app/ source (M-07)")
                    } else {
                        genEntries.forEach { genDir ->
                            val javaSrc = File(genDir, "src/main/java")
                            if (javaSrc.isDirectory) sourceDirs.add(javaSrc)
                        }
                    }
                } else {
                    project.logger.warn("generated/ directory not found — only checking code/app/ source (M-07)")
                }

                for (dir in sourceDirs) {
                    dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                        val content = file.readText()
                        for (pattern in forbiddenPatterns) {
                            if (pattern.containsMatchIn(content)) {
                                project.logger.error("Forbidden symbol found: ${file.relativeTo(projectRoot)}")
                                errors++
                            }
                        }
                    }
                }

                // Check generated manifests for ACTION_VIEW / BROWSABLE / autoVerify on MainActivity.
                // The check targets <intent-filter> blocks, not <queries> blocks (which legitimately
                // use android.intent.action.VIEW for mailto:/tel:/sms: package visibility).
                val manifestPatterns = listOf(
                    // ACTION_VIEW must appear in <intent-filter>, not inside <queries>
                    // We check for the intent-filter pattern by looking for ACTION_VIEW followed
                    // by BROWSABLE or autoVerify (which are the dangerous patterns from deep-links).
                    // Standalone ACTION_VIEW inside <queries> is safe.
                    Regex("""<intent-filter[\s\S]*?android\.intent\.action\.VIEW"""),
                    Regex("BROWSABLE"),
                    Regex("autoVerify=\"true\"")
                )
                if (generatedBase.isDirectory) {
                    generatedBase.listFiles()?.filter { it.isDirectory }?.forEach { genDir ->
                        val manifest = File(genDir, "src/main/AndroidManifest.xml")
                        if (manifest.isFile) {
                            val content = manifest.readText()
                            for (pattern in manifestPatterns) {
                                if (pattern.containsMatchIn(content)) {
                                    project.logger.error("Forbidden manifest pattern in ${genDir.name}/AndroidManifest.xml: $pattern")
                                    errors++
                                }
                            }
                        }
                    }
                }

                // Check build files for androidx.browser references
                val buildFilePaths = mutableListOf(
                    File(projectRoot, "gradle/libs.versions.toml"),
                    File(projectRoot, "code/app/build.gradle.kts"),
                    File(projectRoot, "settings.gradle.kts")
                )
                if (generatedBase.isDirectory) {
                    generatedBase.listFiles()?.filter { it.isDirectory }?.forEach { genDir ->
                        val bf = File(genDir, "build.gradle.kts")
                        if (bf.isFile) buildFilePaths.add(bf)
                    }
                }

                for (bf in buildFilePaths) {
                    if (bf.isFile && bf.readText().contains("androidx.browser")) {
                        project.logger.error("androidx.browser reference found: ${bf.relativeTo(projectRoot)}")
                        errors++
                    }
                }

                // F-33: verify MainActivity attaches both hardened clients to the WebView.
                val mainActivityKt = File(codeAppSrc, "app/webview/runtime/MainActivity.kt")
                if (mainActivityKt.isFile) {
                    val ktContent = mainActivityKt.readText()
                    val hasWebViewClientWiring = Regex("""webView(?:\.webViewClient)\s*=\s*webViewClient""").containsMatchIn(ktContent)
                    val hasWebChromeClientWiring = Regex("""webView(?:\.webChromeClient)\s*=\s*webChromeClient""").containsMatchIn(ktContent)
                    if (!hasWebViewClientWiring) {
                        project.logger.error("MainActivity is missing 'webView.webViewClient = webViewClient' — navigation policy will be bypassed (F-33)")
                        errors++
                    }
                    if (!hasWebChromeClientWiring) {
                        project.logger.error("MainActivity is missing 'webView.webChromeClient = webChromeClient' — permission and window policy will be bypassed (F-33)")
                        errors++
                    }
                }

                if (errors > 0) {
                    throw RuntimeException("Connection containment verification failed with $errors error(s). See ADR-0006.")
                }

                project.logger.lifecycle("Connection containment verification passed (${sourceDirs.size} source dirs, ${buildFilePaths.size} build files, MainActivity wiring verified)")
            }
        }

        project.tasks.register("generateWebViewApps", DefaultTask::class.java) { task ->
            task.description = "Generates Android app modules from apps/*/config.yaml"
            task.group = "webviewify"

            task.doLast {
                val configFiles = ConfigDiscoverer.discover(projectRoot)
                if (configFiles.isEmpty()) {
                    project.logger.lifecycle("No app configs found in apps/")
                    return@doLast
                }

                val labeled = mutableListOf<Pair<String, WebViewAppConfig>>()
                for (cf in configFiles) {
                    val slug = cf.parentFile?.name ?: "unknown"
                    try {
                        val config = ConfigParser.parse(cf)
                        labeled.add(Pair(slug, config))
                    } catch (e: Exception) {
                        throw RuntimeException("Failed to parse $slug config: ${e.message}")
                    }
                }

                val errors = ConfigValidator.validate(labeled)
                if (errors.isNotEmpty()) {
                    throw RuntimeException("Config validation failed with ${errors.size} error(s)\n${errors.joinToString("\n")}")
                }

                val generator = AppGenerator(projectRoot, codeSourcePath, project.logger)
                val assetlinksRoot = File(projectRoot, "build/assetlinks")

                for ((slug, config) in labeled) {
                    try {
                        val genDir = generator.generate(config, slug)
                        generateAssetLinks(config, slug, assetlinksRoot, project)
                        project.logger.lifecycle("Generated module: $slug -> $genDir")
                    } catch (e: Exception) {
                        throw RuntimeException("Failed to generate $slug: ${e.message}")
                    }
                }

                project.logger.lifecycle("Successfully generated ${labeled.size} app module(s)")
            }
        }

        project.gradle.projectsEvaluated {
            registerAggregatedTasks(project)
            registerCleanBeforeAssemble(project)
        }
    }

    private fun registerCleanBeforeAssemble(project: Project) {
        val generatedSubprojects = project.subprojects.filter {
            it.path.startsWith(":generated:")
        }

        if (generatedSubprojects.isEmpty()) {
            return
        }

        project.tasks.register("cleanAllGeneratedApps", DefaultTask::class.java) { task ->
            task.description = "Cleans all generated WebView app build outputs"
            task.group = "webviewify"

            task.doLast {
                generatedSubprojects.forEach { subproject ->
                    val buildDir = File(subproject.projectDir, "build")
                    if (buildDir.exists()) {
                        buildDir.deleteRecursively()
                        project.logger.lifecycle("Cleaned build output for ${subproject.path}")
                    }
                }
            }
        }
    }

    private fun generateAssetLinks(config: WebViewAppConfig, slug: String, assetlinksRoot: File, project: Project) {
        val appId = config.app.applicationId
        val assetlinksDir = File(assetlinksRoot, appId)
        assetlinksDir.mkdirs()

        val placeholderFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"

        val generator = DigitalAssetLinksGenerator()
        val content = generator.generate(
            appId = appId,
            certFingerprint = placeholderFingerprint
        )

        val outputFile = File(assetlinksDir, "assetlinks.json")
        outputFile.createNewFile()
        outputFile.writeText(content.trimIndent())
        project.logger.warn("Generated placeholder AssetLinks for $appId — replace fingerprint for release builds (M-08)")
    }

    private fun registerAggregatedTasks(project: Project) {
        val generatedSubprojects = project.subprojects.filter {
            it.path.startsWith(":generated:")
        }

        if (generatedSubprojects.isEmpty()) {
            return
        }

        project.tasks.register("assembleAllWebViewAppsRelease", DefaultTask::class.java) { task ->
            task.description = "Assembles release APKs for all generated WebView apps"
            task.group = "webviewify"

            generatedSubprojects.forEach { subproject ->
                task.dependsOn("${subproject.path}:assembleRelease")
            }
        }

        project.tasks.register("bundleAllWebViewAppsRelease", DefaultTask::class.java) { task ->
            task.description = "Bundles release AABs for all generated WebView apps"
            task.group = "webviewify"

            generatedSubprojects.forEach { subproject ->
                task.dependsOn("${subproject.path}:bundleRelease")
            }
        }

        project.tasks.register("printWebViewAppArtifacts", DefaultTask::class.java) { task ->
            task.description = "Lists all produced artifacts for generated WebView apps"
            task.group = "webviewify"
            task.dependsOn("assembleAllWebViewAppsRelease")
            task.dependsOn("bundleAllWebViewAppsRelease")

            task.doLast {
                val configFiles = ConfigDiscoverer.discover(project.rootProject.rootDir)
                for (cf in configFiles) {
                    val slug = cf.parentFile?.name ?: "unknown"
                    val config = try {
                        ConfigParser.parse(cf)
                    } catch (e: Exception) {
                        continue
                    }

                    val appId = config.app.applicationId
                    val versionName = config.app.versionName
                    val versionCode = config.app.versionCode
                    val slugName = appId.split(".").last()

                    val apkName = "$slugName/$appId-$versionName+$versionCode.apk"
                    val aabName = "$slugName/$appId-$versionName+$versionCode.aab"

                    project.logger.lifecycle("Artifact: $apkName")
                    project.logger.lifecycle("Artifact: $aabName")
                    project.logger.lifecycle("AssetLinks: build/assetlinks/$appId/assetlinks.json")
                }
            }
        }

        generatedSubprojects.forEach { subproject ->
            subproject.tasks.findByName("assembleDebug")?.dependsOn("cleanBeforeAssemble")
        }
    }
}
