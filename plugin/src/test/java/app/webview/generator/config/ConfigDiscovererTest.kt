package app.webview.generator.config

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@DisplayName("ConfigDiscoverer")
class ConfigDiscovererTest {

    private lateinit var tempRoot: File

    @BeforeEach
    fun setUp() {
        tempRoot = File(java.nio.file.Files.createTempDirectory("webviewify_test").toString())
    }

    @AfterEach
    fun tearDown() {
        recursiveDelete(tempRoot)
    }

    private fun recursiveDelete(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { recursiveDelete(it) }
        }
        file.delete()
    }

    private fun createConfig(appName: String, content: String = "app:\n  name: $appName\n  applicationId: app.webview.$appName\n  versionName: 1.0\n  versionCode: 1\nsite:\n  startUrl: https://$appName.example/\n  allowedOrigins:\n    - https://$appName.example\n"): File {
        val appDir = File(tempRoot, "apps/$appName")
        appDir.mkdirs()
        File(appDir, "config.yaml").writeText(content)
        return appDir
    }

    private fun createAppsDir(): File {
        return File(tempRoot, "apps").also { it.mkdirs() }
    }

    @Test
    fun `discover from projectRoot finds configs`() {
        createConfig("exampleapp")
        createConfig("exampleweb")

        val configs = ConfigDiscoverer.discover(tempRoot)
        assertEquals(2, configs.size)
        val basenames = configs.map { it.name.lowercase() }.toSet()
        assertEquals(setOf("config.yaml"), basenames)
    }

    @Test
    fun `discover from appsDir finds configs`() {
        createConfig("exampleapp")
        val appsDir = File(tempRoot, "apps")

        val configs = ConfigDiscoverer.discoverConfigFiles(appsDir)
        assertEquals(1, configs.size)
    }

    @Test
    fun `empty apps directory returns 0 configs`() {
        val appsDir = createAppsDir()
        val configs = ConfigDiscoverer.discoverConfigFiles(appsDir)
        assertEquals(0, configs.size)
    }

    @Test
    fun `missing apps directory returns 0 configs`() {
        val configs = ConfigDiscoverer.discover(tempRoot)
        assertEquals(0, configs.size)
    }

    @Test
    fun `non-directory path returns 0 configs`() {
        val notADir = File(tempRoot, "not-a-dir")
        notADir.writeText("hello")
        val configs = ConfigDiscoverer.discover(notADir)
        assertEquals(0, configs.size)
    }

    @Test
    fun `discoverWithLabels returns app name as label`() {
        createConfig("exampleapp")
        createConfig("exampleweb")

        val labelled = ConfigDiscoverer.discoverWithLabels(tempRoot)
        assertEquals(2, labelled.size)
        val labelsSet = labelled.map { it.first }.toSet()
        assertTrue(labelsSet.contains("exampleapp"))
        assertTrue(labelsSet.contains("exampleweb"))

        labelled.forEach { (label, file) ->
            assertTrue(file.name == "config.yaml", "File should be config.yaml")
            assertTrue(file.parentFile?.name == label, "Parent dir should match label")
        }
    }

    @Test
    fun `directories without config file are skipped`() {
        val appsDir = createAppsDir()
        val exampleappDir = createConfig("exampleapp")
        val noConfigDir = File(appsDir, "noconfig")
        noConfigDir.mkdirs()

        val configs = ConfigDiscoverer.discover(tempRoot)
        assertEquals(1, configs.size)
    }

    @Test
    fun `files in apps directory are ignored`() {
        val appsDir = createAppsDir()
        File(appsDir, "config.yaml").writeText("not an app config")
        createConfig("exampleapp")

        val configs = ConfigDiscoverer.discover(tempRoot)
        assertEquals(1, configs.size)
        assertTrue(configs.any { it.parentFile?.name == "exampleapp" })
    }

    @Test
    fun `discoverWithLabels returns empty for missing apps`() {
        val labelled = ConfigDiscoverer.discoverWithLabels(tempRoot)
        assertEquals(0, labelled.size)
    }
}
