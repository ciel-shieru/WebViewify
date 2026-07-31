package app.webview.generator

import app.webview.generator.assetlinks.DigitalAssetLinksGenerator
import app.webview.generator.config.*
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskExecutionException
import java.io.File

class WebViewifyPlugin : Plugin<Project> {

    companion object {
        /**
         * F-18 per ADR-0019: all-zeros placeholder fingerprint used at
         * `generateWebViewApps` time (before the release APK exists and
         * the real cert fingerprint can be extracted). The
         * `finalizeAssetLinks<Slug>` task rejects the placeholder as a
         * release-build hard-fail; the `validatePasskeysCertAvailable`
         * validator (per ADR-0017) rejects a passkey-enabled release
         * build that would otherwise ship this placeholder.
         */
        const val PLACEHOLDER_FINGERPRINT =
            "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"

        /**
         * Sentinel substring used by `scripts/ci/build-release.sh` to
         * assert that the produced release `assetlinks.json` does not
         * contain the placeholder fingerprint. The full placeholder
         * has 32 zero bytes (64 hex chars + 31 colons = 95 chars); a
         * leading-substring check is sufficient because no real SHA-256
         * fingerprint begins with eight zero bytes.
         */
        const val PLACEHOLDER_SENTINEL = "00:00:00:00"
    }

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

        project.tasks.register("generateConfigSchema", DefaultTask::class.java) { task ->
            task.description = "Generates JSON Schema (Draft 2020-12) for the config.yaml spec"
            task.group = "webviewify"
            task.dependsOn(project.gradle.includedBuild("plugin").task(":generateConfigSchema"))
        }

        project.tasks.register("generateWebViewApps", DefaultTask::class.java) { task ->
            task.description = "Generates Android app modules from apps/*/config.yaml"
            task.group = "webviewify"
            task.dependsOn("generateConfigSchema")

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
            registerFinalizeAssetLinksTasks(project, projectRoot)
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

        val generator = DigitalAssetLinksGenerator()
        val content = generator.generate(
            appId = appId,
            certFingerprint = PLACEHOLDER_FINGERPRINT,
        )

        val outputFile = File(assetlinksDir, "assetlinks.json")
        outputFile.createNewFile()
        outputFile.writeText(content.trimIndent())
        project.logger.warn("Generated placeholder AssetLinks for $appId — will be replaced with the real fingerprint by finalizeAssetLinks<Slug> after assembleRelease (F-18, ADR-0019)")
    }

    /**
     * F-18 per ADR-0019: register per-slug `finalizeAssetLinks<Slug>`
     * and `finalizeAssetLinksDebug<Slug>` tasks on the root project.
     * The release task reads the signing-cert SHA-256 fingerprint
     * from the produced release APK and writes a real-fingerprint
     * `assetlinks.json` to `generated/<slug>/build/assetlinks/release/`.
     * The debug task emits a separate debug-fingerprint
     * `assetlinks.json` to `build/assetlinks/debug/`.
     */
    private fun registerFinalizeAssetLinksTasks(project: Project, projectRoot: File) {
        val generatedSubprojects = project.subprojects.filter {
            it.path.startsWith(":generated:")
        }

        if (generatedSubprojects.isEmpty()) {
            return
        }

        val configFiles = ConfigDiscoverer.discover(projectRoot)
        val labeled = configFiles.mapNotNull { cf ->
            val slug = cf.parentFile?.name ?: return@mapNotNull null
            try {
                val config = ConfigParser.parse(cf)
                Pair(slug, config)
            } catch (e: Exception) {
                null
            }
        }.toMap()

        for ((slug, config) in labeled) {
            registerFinalizeTaskForSlug(project, slug, config, release = true)
            registerFinalizeTaskForSlug(project, slug, config, release = false)
        }

        project.tasks.register("finalizeAllWebViewAppsAssetLinksRelease", DefaultTask::class.java) { task ->
            task.description = "Finalizes assetlinks.json with real release signing-cert fingerprints for all generated WebView apps (F-18)"
            task.group = "webviewify"
            labeled.keys.forEach { slug ->
                task.dependsOn("finalizeAssetLinks${slug.replaceFirstChar { it.uppercase() }}")
            }
        }
    }

    private fun registerFinalizeTaskForSlug(project: Project, slug: String, config: WebViewAppConfig, release: Boolean) {
        val taskName = if (release) {
            "finalizeAssetLinks${slug.replaceFirstChar { it.uppercase() }}"
        } else {
            "finalizeAssetLinksDebug${slug.replaceFirstChar { it.uppercase() }}"
        }
        val dependsOnTask = if (release) "assembleRelease" else "assembleDebug"
        val outputSubdir = if (release) "release" else "debug"

        project.tasks.register(taskName, DefaultTask::class.java) { task ->
            task.description = if (release) {
                "Finalizes assetlinks.json with the real release signing-cert SHA-256 for $slug (F-18, ADR-0019)"
            } else {
                "Finalizes debug assetlinks.json with the debug-keystore SHA-256 for $slug (F-18, ADR-0019)"
            }
            task.group = "webviewify"
            task.dependsOn(":generateWebViewApps")

            task.doLast {
                val generatedDir = File(project.rootProject.rootDir, "generated/$slug")
                val apkDir = if (release) {
                    File(generatedDir, "build/outputs/apk/release")
                } else {
                    File(generatedDir, "build/outputs/apk/debug")
                }
                val apk = apkDir.listFiles()
                    ?.filter { it.extension == "apk" && !it.name.contains("unsigned") }
                    ?.maxByOrNull { it.lastModified() }

                val outDir = File(generatedDir, "build/assetlinks/$outputSubdir")
                outDir.mkdirs()

                val generator = DigitalAssetLinksGenerator()
                val fingerprint: String
                if (apk == null || !apk.exists()) {
                    if (release) {
                        throw GradleException(
                            "Release APK not found at ${apkDir.absolutePath} — " +
                                "ensure :generated:$slug:assembleRelease runs before " +
                                "$taskName. Per ADR-0019, a release build must be " +
                                "signed (a real keystore is required)."
                        )
                    } else {
                        // F-18 per ADR-0019: debug-build path is soft-fail.
                        // The debug assetlinks.json is for dev installs only
                        // and is not security-relevant; emit the placeholder
                        // and log a warning.
                        project.logger.warn(
                            "Debug APK not found at ${apkDir.absolutePath} — " +
                                "emitting placeholder fingerprint for the debug " +
                                "assetlinks.json (dev install only, not security-relevant)."
                        )
                    }
                    fingerprint = PLACEHOLDER_FINGERPRINT
                } else {
                    fingerprint = readSigningCertSha256(apk)
                        ?: if (release) {
                            throw GradleException(
                                "Could not extract signing-cert SHA-256 from $apk. " +
                                    "Ensure apksigner (build-tools/37.0.0/apksigner) or " +
                                    "keytool (Temurin 21) is on PATH. Per ADR-0019, " +
                                    "$taskName hard-fails if the fingerprint is not " +
                                    "extractable."
                            )
                        } else {
                            project.logger.warn(
                                "Could not extract debug-keystore SHA-256 from $apk — " +
                                    "emitting placeholder for the debug assetlinks.json."
                            )
                            PLACEHOLDER_FINGERPRINT
                        }
                }

                if (release && fingerprint == PLACEHOLDER_FINGERPRINT) {
                    throw GradleException(
                        "Computed fingerprint is the placeholder; the keystore is " +
                            "not configured for the release build. Per ADR-0019, " +
                            "$taskName hard-fails if the underlying keystore is " +
                            "missing. Set KEYSTORE_PATH / KEYSTORE_PASSWORD / " +
                            "KEY_ALIAS / KEY_PASSWORD (or place a real keystore at " +
                            "generated/$slug/build/signing.jks)."
                    )
                }

                val content = generator.generate(
                    appId = config.app.applicationId,
                    certFingerprint = fingerprint,
                )
                val outputFile = File(outDir, "assetlinks.json")
                outputFile.writeText(content.trimIndent())
                project.logger.lifecycle(
                    "$taskName: wrote ${outputFile.absolutePath} " +
                        "(fingerprint=${fingerprint.take(23)}…)"
                )
            }
        }
        // Make the task depend on the actual subproject task by referencing
        // its full path. This must be done after the subproject is configured.
        project.gradle.projectsEvaluated {
            val subproject = project.subprojects.find { it.path == ":generated:$slug" }
            subproject?.tasks?.findByName(dependsOnTask)?.let { subTask ->
                project.tasks.findByName(taskName)?.dependsOn(subTask.path)
            }
        }
    }

    /**
     * F-18 per ADR-0019: extract the signing-cert SHA-256 fingerprint
     * from the produced APK. Prefers `apksigner verify --print-certs`
     * (faster, reads the v2/v3 signing block directly); falls back to
     * `keytool -printcert -jarfile` (JDK-shipped, no build-tools
     * dependency). Both produce a colon-separated SHA-256 hex string
     * in the `ab:cd:...:12` form that `assetlinks.json` expects.
     *
     * @return the SHA-256 fingerprint, or `null` if neither tool
     *   produced a parseable result.
     */
    internal fun readSigningCertSha256(apk: File): String? {
        val apksigner = locateApksigner()
        if (apksigner != null) {
            val fingerprint = runTool(listOf(apksigner, "verify", "--print-certs", apk.absolutePath))
            val parsed = parseApksignerOutput(fingerprint)
            if (parsed != null) return parsed
        }
        val keytool = locateKeytool()
        if (keytool != null) {
            val fingerprint = runTool(listOf(keytool, "-printcert", "-jarfile", apk.absolutePath))
            val parsed = parseKeytoolOutput(fingerprint)
            if (parsed != null) return parsed
        }
        return null
    }

    private fun locateApksigner(): String? {
        val androidHome = System.getenv("ANDROID_HOME") ?: return null
        val buildToolsDir = File(androidHome, "build-tools")
        if (!buildToolsDir.isDirectory) return null
        // Prefer the latest installed build-tools version, fall back to
        // scanning the directory for any apksigner binary.
        val latest = buildToolsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.maxByOrNull { it.name }
            ?: return null
        val apksigner = File(latest, if (System.getProperty("os.name").lowercase().contains("win")) "apksigner.bat" else "apksigner")
        return if (apksigner.isFile) apksigner.absolutePath else null
    }

    private fun locateKeytool(): String? {
        val javaHome = System.getProperty("java.home") ?: return null
        val keytool = File(javaHome, if (System.getProperty("os.name").lowercase().contains("win")) "bin/keytool.exe" else "bin/keytool")
        return if (keytool.isFile) keytool.absolutePath else null
    }

    private fun runTool(command: List<String>): String {
        return try {
            val process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor()
            output
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Parse `apksigner verify --print-certs` output. The relevant line
     * is `Signer #1 certificate SHA-256 digest: ab:cd:...:12`.
     */
    internal fun parseApksignerOutput(output: String): String? {
        val regex = Regex("""SHA-256 digest:\s*([0-9A-Fa-f:]{95})""")
        return regex.find(output)?.groupValues?.get(1)?.lowercase()
    }

    /**
     * Parse `keytool -printcert -jarfile` output. The relevant line
     * is `SHA256: ab:cd:...:12` (with a space, not a colon).
     */
    internal fun parseKeytoolOutput(output: String): String? {
        val regex = Regex("""SHA256:\s*([0-9A-Fa-f:]{95})""")
        return regex.find(output)?.groupValues?.get(1)?.lowercase()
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
                    project.logger.lifecycle("AssetLinks: build/assetlinks/$appId/assetlinks.json (placeholder; real fingerprint in generated/$slug/build/assetlinks/release/assetlinks.json after finalize)")
                }
            }
        }

        generatedSubprojects.forEach { subproject ->
            subproject.tasks.findByName("assembleDebug")?.dependsOn("cleanBeforeAssemble")
        }
    }
}
