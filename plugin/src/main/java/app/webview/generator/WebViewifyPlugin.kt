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
                        generateAssetLinks(config, slug, assetlinksRoot)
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
            it.projectDir.name.startsWith("generated_")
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

        generatedSubprojects.forEach { subproject ->
            val assembleDebugTask = subproject.tasks.findByName("assembleDebug")
            if (assembleDebugTask != null) {
                assembleDebugTask.dependsOn("cleanAllGeneratedApps")
            }
        }
    }

    private fun generateAssetLinks(config: WebViewAppConfig, slug: String, assetlinksRoot: File) {
        val appId = config.app.applicationId
        val assetlinksDir = File(assetlinksRoot, appId)
        assetlinksDir.mkdirs()

        val placeholderFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"

        val generator = DigitalAssetLinksGenerator()
        val content = generator.generate(
            appId = appId,
            certFingerprint = placeholderFingerprint,
            hosts = config.appLinks.hosts,
            includeAppLinks = config.appLinks.enabled
        )

        val outputFile = File(assetlinksDir, "assetlinks.json")
        outputFile.createNewFile()
        outputFile.writeText(content.trimIndent())
    }

    private fun registerAggregatedTasks(project: Project) {
        val generatedSubprojects = project.subprojects.filter {
            it.projectDir.name.startsWith("generated_")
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

        project.afterEvaluate {
            generatedSubprojects.forEach { subproject ->
                val assembleDebugTask = subproject.tasks.findByName("assembleDebug")
                val cleanBeforeAssembleTask = subproject.tasks.findByName("cleanBeforeAssemble")
                if (assembleDebugTask != null && cleanBeforeAssembleTask != null) {
                    assembleDebugTask.dependsOn(cleanBeforeAssembleTask)
                }
            }
        }
    }
}
