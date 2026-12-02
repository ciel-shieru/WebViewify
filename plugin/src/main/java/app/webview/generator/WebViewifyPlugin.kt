package app.webview.generator

import app.webview.generator.assetlinks.DigitalAssetLinksGenerator
import app.webview.generator.config.*
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskExecutionException
import java.io.File
import groovy.json.JsonSlurper
import java.util.zip.ZipFile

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
        @Suppress("UNCHECKED_CAST")
        val inventory = project.gradle.extensions.extraProperties.get("webviewify.inventory") as List<Pair<String, WebViewAppConfig>>

        project.tasks.register("validateWebViewAppConfigs", DefaultTask::class.java) { task ->
            task.description = "Validates all apps/*/config.yaml files"
            task.group = "webviewify"

            task.doLast {
                val labeled = inventory
                project.logger.lifecycle("All ${labeled.size} app config(s) validated successfully")
            }
        }

        project.tasks.register("verifyConnectionContainment", DefaultTask::class.java) { task ->
            task.description = "Verifies that no Custom Tabs, deep-link, or external-launch symbols remain in the codebase (ADR-0006)"
            task.group = "webviewify"
            task.dependsOn(":generateWebViewApps")

            task.doLast {
                if (inventory.isEmpty()) throw GradleException("Containment verification requires at least one app config")
                for ((slug, _) in inventory) {
                    val main = File(project.rootDir, "generated/$slug/src/main")
                    if (!File(main, "AndroidManifest.xml").isFile ||
                        !File(main, "java/app/webview/runtime/MainActivity.kt").isFile ||
                        !File(main, "java/app/webview/config/AppConfig.kt").isFile) {
                        throw GradleException("Generated manifest or runtime source missing for configured app")
                    }
                }
                val projectRoot = project.rootProject.rootDir
                val codeAppSrc = File(projectRoot, "code/app/src/main/java")
                val generatedBase = File(projectRoot, "generated")
                var errors = 0

                // Check runtime source for forbidden symbols
                val forbiddenPatterns = listOf(
                    Regex("addJavascriptInterface"),
                    Regex("WebMessagePort"),
                    Regex("postWebMessage"),
                    Regex("addWebMessageListener"),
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
                    dir.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.forEach { file ->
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
                if (!mainActivityKt.isFile) throw GradleException("Runtime MainActivity source missing")
                run {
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
                val labeled = inventory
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
        val buildRoot = File(project.rootDir, "build")
        listOf(buildRoot, assetlinksRoot, assetlinksDir, File(assetlinksDir, "assetlinks.json")).forEach {
            require(!java.nio.file.Files.isSymbolicLink(it.toPath())) { "AssetLinks path must not contain symbolic links" }
        }
        check(assetlinksDir.mkdirs() || assetlinksDir.isDirectory) { "Cannot create AssetLinks directory" }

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

        @Suppress("UNCHECKED_CAST")
        val labeled = (project.gradle.extensions.extraProperties.get("webviewify.inventory") as List<Pair<String, WebViewAppConfig>>).toMap()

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
        val generatedProject = project.project(":generated:$slug")
        val graphTask = if (release) generatedProject.tasks.register("generateReleaseRuntimeGraph", ReleaseRuntimeGraphTask::class.java) { graph ->
            graph.graphFile.set(generatedProject.layout.buildDirectory.file("webviewify/release-runtime-graph.json"))
        } else null

        val cleanOutput = project.tasks.register("prepare$taskName", DefaultTask::class.java) { task ->
            task.doLast {
                val generatedDir = File(project.rootDir, "generated/$slug/build")
                val marker = File(generatedDir, "verified-release/current.json")
                val links = File(generatedDir, "assetlinks/$outputSubdir/assetlinks.json")
                val receipt = File(generatedDir, "assetlinks/$outputSubdir/verified-artifact.json")
                val sbom = File(generatedDir, "assetlinks/$outputSubdir/sbom.cdx.json")
                val targets = if (release) listOf(marker, links, receipt, sbom) else listOf(links, receipt)
                for (target in targets) {
                    var path: File? = target
                    while (path != null && path != project.rootDir) {
                        if (java.nio.file.Files.isSymbolicLink(path.toPath())) throw GradleException("Symlink in managed release output")
                        path = path.parentFile
                    }
                    if (target.exists() && !target.delete()) throw GradleException("Cannot invalidate prior release marker")
                }
            }
        }
        graphTask?.configure { it.mustRunAfter(cleanOutput) }
        project.tasks.register(taskName, DefaultTask::class.java) { task ->
            task.dependsOn(cleanOutput, ":generated:$slug:$dependsOnTask")
            task.description = if (release) {
                "Finalizes assetlinks.json with the real release signing-cert SHA-256 for $slug (F-18, ADR-0019)"
            } else {
                "Finalizes debug assetlinks.json with the debug-keystore SHA-256 for $slug (F-18, ADR-0019)"
            }
            task.group = "webviewify"
            task.dependsOn(":generateWebViewApps")
            if (release) task.dependsOn(":verifyConnectionContainment", graphTask!!)

            task.doLast {
                val generatedDir = File(project.rootProject.rootDir, "generated/$slug")
                val apkDir = if (release) {
                    File(generatedDir, "build/outputs/apk/release")
                } else {
                    File(generatedDir, "build/outputs/apk/debug")
                }
                val outDir = File(generatedDir, "build/assetlinks/$outputSubdir")
                val outputFile = File(outDir, "assetlinks.json")
                outputFile.delete()
                val apk = if (release) selectReleaseApk(apkDir, config) else {
                    val apks = apkDir.listFiles()?.filter { it.extension == "apk" } ?: emptyList()
                    if (apks.size != 1 || apks.single().name.contains("unsigned"))
                        throw GradleException("Expected exactly one signed APK")
                    apks.single()
                }
                // Both tools inspect the same private snapshot. The receipt binds the
                // source artifact staged later to these verified bytes.
                val verifiedApk = if (release) java.nio.file.Files.createTempFile("webviewify-verified-", ".apk").toFile() else apk
                try {
                    if (release) apk.inputStream().use { input ->
                        java.nio.file.Files.newOutputStream(verifiedApk.toPath(), java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING).use { output -> input.copyTo(output) }
                    }
                    if (release && !verifyReleaseArtifact(verifiedApk, config)) {
                        throw GradleException("Release APK failed manifest, identity, or DEX policy")
                    }
                    val fingerprint = readSigningCertSha256(verifiedApk, release)
                        ?: throw GradleException("APK signature verification failed for $slug")
                    if (release) {
                        val expected = System.getenv("EXPECTED_SIGNER_SHA256")
                            ?.replace(":", "")?.lowercase()
                        if (expected == null || !expected.matches(Regex("[0-9a-f]{64}")) ||
                            expected == "0".repeat(64) || fingerprint.replace(":", "") != expected) {
                            throw GradleException("Release signer does not match EXPECTED_SIGNER_SHA256")
                        }
                    }
                    outDir.mkdirs()
                    val content = DigitalAssetLinksGenerator().generate(
                        appId = config.app.applicationId,
                        certFingerprint = fingerprint,
                    )
                    val assetLinksBytes = content.trimIndent().toByteArray(Charsets.UTF_8)
                    outputFile.writeBytes(assetLinksBytes)
                    if (release) {
                        fun digest(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
                            .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        val apkSha256 = digest(verifiedApk.readBytes())
                        val graphPath = graphTask!!.get().graphFile.get().asFile.toPath()
                        val graphBytes = ReleaseGraphFile.read(project.rootDir.toPath(), graphPath)
                        val sbomBytes = ReleaseSbom.bind(graphBytes, apkSha256)
                        File(outDir, "sbom.cdx.json").writeBytes(sbomBytes)
                        val receipt = File(outDir, "verified-artifact.json")
                        receipt.writeText(groovy.json.JsonOutput.toJson(mapOf("apk" to apk.name, "apkSha256" to apkSha256, "assetlinksSha256" to digest(assetLinksBytes), "sbomSha256" to digest(sbomBytes))))
                    }
                } finally {
                    if (release) verifiedApk.delete()
                }
                project.logger.lifecycle("$taskName: verified signer and wrote AssetLinks")
            }
        }
        project.project(":generated:$slug").tasks.configureEach { subTask ->
            if (subTask.name == dependsOnTask) subTask.mustRunAfter(cleanOutput)
            if (subTask.name == if (release) "packageRelease" else "packageDebug") {
                subTask.dependsOn(cleanOutput)
            }
        }
    }

    /**
     * F-18 per ADR-0019: extract the signing-cert SHA-256 fingerprint
     * from the produced APK. Requires the pinned `apksigner verify --print-certs`
     * and a successful verification. It produces a colon-separated SHA-256 string
     * in the `ab:cd:...:12` form that `assetlinks.json` expects.
     *
     * @return the SHA-256 fingerprint, or `null` on verification or parsing failure.
     */
    internal fun selectReleaseApk(dir: File, config: WebViewAppConfig): File {
        try {
            val metadataFile = File(dir, "output-metadata.json")
            if (java.nio.file.Files.isSymbolicLink(dir.toPath()) ||
                java.nio.file.Files.isSymbolicLink(metadataFile.toPath()) || !metadataFile.isFile ||
                metadataFile.length() > 1_048_576) throw IllegalArgumentException()
            @Suppress("UNCHECKED_CAST")
            val metadata = JsonSlurper().parse(metadataFile) as Map<String, Any?>
            val artifact = metadata["artifactType"] as Map<*, *>
            val elements = metadata["elements"] as List<*>
            if (metadata["variantName"] != "release" || metadata["applicationId"] != config.app.applicationId ||
                artifact["type"] != "APK" || elements.size != 1) throw IllegalArgumentException()
            val element = elements.single() as Map<*, *>
            val name = element["outputFile"] as String
            if (element["type"] != "SINGLE" || (element["filters"] as List<*>).isNotEmpty() ||
                (element["attributes"] as List<*>).isNotEmpty() ||
                (element["versionCode"] as Number).toInt() != config.app.versionCode ||
                element["versionName"] != config.app.versionName ||
                !name.matches(Regex("[A-Za-z0-9._-]+\\.apk")) || name.contains("unsigned")) throw IllegalArgumentException()
            val apk = File(dir, name)
            if (!apk.isFile || java.nio.file.Files.isSymbolicLink(apk.toPath()) ||
                apk.canonicalFile.parentFile != dir.canonicalFile ||
                dir.listFiles()?.count { it.isFile && it.extension == "apk" } != 1) throw IllegalArgumentException()
            return apk
        } catch (e: Exception) {
            throw GradleException("Expected one bounded, split-free release APK matching its metadata", e)
        }
    }

    private data class ManifestNode(val name: String, val indent: Int, val attrs: MutableMap<String, String> = mutableMapOf(), val children: MutableList<ManifestNode> = mutableListOf(), val rawAttrs: MutableMap<String, String> = mutableMapOf())

    private fun parseReleaseManifest(xml: String): ManifestNode {
        val root = ManifestNode("root", -1)
        val stack = mutableListOf(root)
        val element = Regex("""^(\s*)E: ([^ ]+).*""")
        val namespace = Regex("""^(\s*)N: .*""")
        // Resource IDs identify framework attributes even when aapt prints an alternate prefix.
        val androidAttributes = mapOf(
            "0x01010003" to "name", "0x01010009" to "protectionLevel", "0x0101000b" to "sharedUserId",
            "0x01010010" to "exported", "0x01010011" to "process", "0x01010280" to "allowBackup",
            "0x010103a9" to "isolatedProcess", "0x010104ec" to "usesCleartextTraffic"
        )
        val attribute = Regex("""^\s*A: [^ (]+\((0x[0-9a-fA-F]{8})\)=(.*)$""")
        for (line in xml.lineSequence()) {
            val e = element.matchEntire(line)
            val namespaceDeclaration = namespace.matchEntire(line)
            if (e != null || namespaceDeclaration != null) {
                val indent = (e ?: namespaceDeclaration!!).groupValues[1].length
                while (stack.last().indent >= indent) stack.removeAt(stack.lastIndex)
                if (e != null) {
                    val node = ManifestNode(e.groupValues[2].substringAfterLast(':'), indent)
                    stack.last().children.add(node); stack.add(node)
                }
            } else {
                val a = attribute.matchEntire(line) ?: continue
                val name = androidAttributes[a.groupValues[1].lowercase()] ?: continue
                val raw = a.groupValues[2]
                val value = Regex("""^"([^"]*)"""").find(raw)?.groupValues?.get(1) ?: raw
                stack.last().attrs[name] = value
                stack.last().rawAttrs[name] = raw
            }
        }
        return root
    }

    internal fun hasSafeReleaseProcessDeclarations(xml: String, applicationId: String): Boolean =
        hasSafeReleaseProcessDeclarations(parseReleaseManifest(xml), applicationId)

    private fun hasSafeReleaseProcessDeclarations(root: ManifestNode, applicationId: String): Boolean {
        val manifest = root.children.singleOrNull { it.name == "manifest" } ?: return false
        val app = manifest.children.singleOrNull { it.name == "application" } ?: return false
        if ("sharedUserId" in manifest.attrs) return false
        val components = app.children.filter { it.name in setOf("activity", "activity-alias", "service", "receiver", "provider") }
        return (listOf(app) + components).all { node ->
            val process = node.rawAttrs["process"]
            val isolated = node.rawAttrs["isolatedProcess"]
            (process == null || process == "\"$applicationId\"" ||
                process == "\"$applicationId\" (Raw: \"$applicationId\")") &&
                (isolated == null || isolated == "(type 0x12)0x0")
        }
    }

    private fun verifyReleaseArtifact(apk: File, config: WebViewAppConfig): Boolean {
        val home = System.getenv("ANDROID_HOME") ?: return false
        val aapt = File(home, "build-tools/37.0.0/" + if (System.getProperty("os.name").lowercase().contains("win")) "aapt.exe" else "aapt")
        if (!aapt.isFile) return false
        fun run(vararg args: String): String? = try {
            val p = ProcessBuilder(listOf(aapt.absolutePath) + args).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            if (p.waitFor() == 0) out else null
        } catch (_: Exception) { null }
        val badging = run("dump", "badging", apk.absolutePath) ?: return false
        val packageLine = badging.lineSequence().firstOrNull { it.startsWith("package: ") } ?: return false
        fun badge(name: String) = Regex("""(?:^| )$name='([^']*)'""").find(packageLine)?.groupValues?.get(1)
        if (badge("name") != config.app.applicationId || badge("versionCode") != config.app.versionCode.toString() ||
            badge("versionName") != config.app.versionName || badging.lineSequence().any { it.startsWith("application-debuggable") }) return false
        val xml = run("dump", "xmltree", apk.absolutePath, "AndroidManifest.xml") ?: return false
        val root = parseReleaseManifest(xml)
        if (!hasSafeReleaseProcessDeclarations(root, config.app.applicationId)) return false
        val manifest = root.children.singleOrNull { it.name == "manifest" } ?: return false
        val app = manifest.children.singleOrNull { it.name == "application" } ?: return false
        if (!app.attrs.getOrDefault("allowBackup", "").endsWith("0x0") ||
            !app.attrs.getOrDefault("usesCleartextTraffic", "").endsWith("0x0")) return false
        val permissionMap = mapOf("internet" to "INTERNET", "network_state" to "ACCESS_NETWORK_STATE", "camera" to "CAMERA", "microphone" to "RECORD_AUDIO", "coarse_location" to "ACCESS_COARSE_LOCATION", "fine_location" to "ACCESS_FINE_LOCATION")
        val allowed = config.permissions.mapNotNull { permissionMap[it]?.let { p -> "android.permission.$p" } }.toMutableSet()
        if (config.nativeUi.offlineScreen) allowed.add("android.permission.ACCESS_NETWORK_STATE")
        if (config.passkeys.enabled) allowed.addAll(listOf("android.permission.USE_BIOMETRIC", "android.permission.USE_FINGERPRINT"))
        val internal = config.app.applicationId + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
        allowed.add(internal)
        val declaredPermissions = manifest.children.filter { it.name.startsWith("uses-permission") }.map { it.attrs["name"] }
        if (declaredPermissions.any { it !in allowed } ||
            config.permissions.any { "android.permission.${permissionMap[it]}" !in declaredPermissions }) return false
        if (manifest.children.filter { it.name == "permission" }.any { it.attrs["name"] != internal || !it.attrs.getOrDefault("protectionLevel", "").endsWith("0x2") }) return false
        val components = app.children.filter { it.name in setOf("activity", "activity-alias", "service", "receiver", "provider") }
        val launcher = components.singleOrNull { it.name == "activity" && it.attrs["name"] == "app.webview.runtime.MainActivity" } ?: return false
        if (!launcher.attrs.getOrDefault("exported", "").endsWith("0xffffffff")) return false
        for (component in components) {
            if (component !== launcher && !component.attrs.getOrDefault("exported", "").endsWith("0x0")) return false
            for (filter in component.children.filter { it.name == "intent-filter" }) {
                if (component !== launcher || filter.children.any { it.name !in setOf("action", "category") } ||
                    filter.children.filter { it.name == "action" }.map { it.attrs["name"] } != listOf("android.intent.action.MAIN") ||
                    filter.children.filter { it.name == "category" }.map { it.attrs["name"] } != listOf("android.intent.category.LAUNCHER")) return false
            }
        }
        if (launcher.children.count { it.name == "intent-filter" } != 1) return false
        val dexdump = File(home, "build-tools/37.0.0/" + if (System.getProperty("os.name").lowercase().contains("win")) "dexdump.exe" else "dexdump")
        if (!dexdump.isFile) return false
        return try {
            ZipFile(apk).use { zip ->
                val dex = zip.entries().asSequence().filter { it.name.matches(Regex("classes[0-9]*\\.dex")) }.toList()
                if (dex.isEmpty()) return false
                var foundAppConfig = false
                for (entry in dex) {
                    if (entry.size !in 1..536_870_912L) return false
                    val temp = java.nio.file.Files.createTempFile("webviewify-dex-", ".dex").toFile()
                    try {
                        zip.getInputStream(entry).use { input ->
                            java.nio.file.Files.newOutputStream(temp.toPath(), java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING).use { input.copyTo(it) }
                        }
                        val p = ProcessBuilder(dexdump.absolutePath, "-d", temp.absolutePath).redirectErrorStream(true).start()
                        var inAppConfig = false
                        var forbiddenCall = false
                        p.inputStream.bufferedReader(Charsets.ISO_8859_1).useLines { lines ->
                            lines.forEach { line ->
                                if (line.startsWith("Class #")) inAppConfig = false
                                if (line.trim() == "Class descriptor  : 'Lapp/webview/config/AppConfig;'") inAppConfig = true
                                if (inAppConfig && line.trim() == "name          : 'PASSKEYS_ENABLED'") foundAppConfig = true
                                if (DexBridgePolicy.isForbiddenInvocation(line)) forbiddenCall = true
                            }
                        }
                        if (p.waitFor() != 0 || forbiddenCall) return false
                    } finally { temp.delete() }
                }
                foundAppConfig
            }
        } catch (_: Exception) { false }
    }

    internal fun readSigningCertSha256(apk: File, release: Boolean = false): String? {
        val androidHome = System.getenv("ANDROID_HOME") ?: return null
        val executable = if (System.getProperty("os.name").lowercase().contains("win")) "apksigner.bat" else "apksigner"
        val apksigner = File(androidHome, "build-tools/37.0.0/$executable")
        if (!apksigner.isFile) return null
        return try {
            val process = ProcessBuilder(apksigner.absolutePath, "verify", "--verbose", "--print-certs", apk.absolutePath)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val rotatedScheme = Regex("(?m)^Verified using v3(?:\\.[0-9]+)? scheme .*: true$").containsMatchIn(output)
            if (process.waitFor() != 0 || (release && (rotatedScheme ||
                    Regex("(?i)certificate DN:.*CN=Android Debug").containsMatchIn(output)))) null
            else parseApksignerOutput(output)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Parse `apksigner verify --print-certs` output. The relevant line
     * is `Signer #1 certificate SHA-256 digest: ab:cd:...:12`.
     */
    internal fun parseApksignerOutput(output: String): String? {
        val signerCount = Regex("""(?m)^Number of signers:[ \t]*(\d+)[ \t]*$""")
            .find(output)?.groupValues?.get(1)
        if (signerCount != "1") return null
        val digestLine = Regex("""(?m)^(?:Signer #(\d+)|V[0-9.]+ Signer(?: #(\d+))?:) certificate SHA-256 digest:[ \t]*([0-9A-Fa-f:]+)[ \t]*$""")
        val matches = digestLine.findAll(output).toList()
        if (matches.isEmpty() || matches.any { match ->
                listOf(match.groupValues[1], match.groupValues[2]).any { it.isNotEmpty() && it != "1" }
            }) return null
        val digests = matches.map { it.groupValues[3].replace(":", "").lowercase() }.distinct()
        if (digests.size != 1 || !digests.single().matches(Regex("[0-9a-f]{64}"))) return null
        return digests.single().chunked(2).joinToString(":")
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
                @Suppress("UNCHECKED_CAST")
                val inventory = project.gradle.extensions.extraProperties.get("webviewify.inventory") as List<Pair<String, WebViewAppConfig>>
                for ((slug, config) in inventory) {
                    val appId = config.app.applicationId
                    val versionName = config.app.versionName
                    val versionCode = config.app.versionCode
                    val slugName = slug

                    val apkName = "$slugName/$appId-$versionName+$versionCode.apk"
                    val aabName = "$slugName/$appId-$versionName+$versionCode.aab"

                    project.logger.lifecycle("Artifact: $apkName")
                    project.logger.lifecycle("Artifact: $aabName")
                    project.logger.lifecycle("AssetLinks: build/assetlinks/$appId/assetlinks.json (placeholder; real fingerprint in generated/$slug/build/assetlinks/release/assetlinks.json after finalize)")
                }
            }
        }

    }
}
