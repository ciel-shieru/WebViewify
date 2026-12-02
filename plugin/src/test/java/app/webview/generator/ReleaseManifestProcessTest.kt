package app.webview.generator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReleaseManifestProcessTest {
    private val plugin = WebViewifyPlugin()
    private val packageName = "app.example.sample"

    private fun manifest(manifestAttrs: String = "", appAttrs: String = "", component: String = "") = """
        E: manifest (line=1)
          $manifestAttrs
          E: application (line=2)
            $appAttrs
            ${component.replace("\n", "\n            ")}
    """.trimIndent()

    @Test
    fun permitsDefaultProcessAndExplicitEquivalentValues() {
        assertTrue(plugin.hasSafeReleaseProcessDeclarations(manifest(), packageName))
        assertTrue(plugin.hasSafeReleaseProcessDeclarations(manifest(
            appAttrs = "A: android:process(0x01010011)=\"$packageName\" (Raw: \"$packageName\")",
            component = "E: service (line=3)\n  A: android:isolatedProcess(0x010103a9)=(type 0x12)0x0"
        ), packageName))
    }

    @Test
    fun rejectsSharedUidAndSeparateOrUnknownProcesses() {
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(manifestAttrs = "A: android:sharedUserId(0x0101000b)=\"shared\""), packageName))
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(appAttrs = "A: android:process(0x01010011)=\":remote\""), packageName))
        for (tag in listOf("activity", "activity-alias", "service", "receiver", "provider")) {
            assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(component = "E: $tag (line=3)\n  A: android:process(0x01010011)=\":remote\""), packageName), tag)
        }
        for (value in listOf("(type 0x12)0xffffffff", "@0x7f010001")) {
            assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(component = "E: service (line=3)\n  A: android:isolatedProcess(0x010103a9)=$value"), packageName))
        }
    }
    @Test
    fun identifiesFrameworkAttributesByIdAndChecksEncodedTypes() {
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(manifestAttrs = "A: platform:sharedUserId(0x0101000b)=\"shared\""), packageName))
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(appAttrs = "A: platform:process(0x01010011)=@0x7f010001"), packageName))
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(component = "E: service (line=3)\n  A: platform:isolatedProcess(0x010103a9)=\"(type 0x12)0x0\""), packageName))
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(manifest(component = "E: service (line=3)\n  A: platform:isolatedProcess(0x010103a9)=@0x7f010001"), packageName))
        assertTrue(plugin.hasSafeReleaseProcessDeclarations(manifest(appAttrs = "A: platform:process(0x01010011)=\"$packageName\""), packageName))
    }

    @Test
    fun recognizesQualifiedElementsAndNamespaceDeclaringSiblings() {
        val qualified = """
            N: android=http://schemas.android.com/apk/res/android
              E: manifest (line=1)
                E: application (line=2)
                  N: prefix=urn:example
                    E: prefix:service (line=3)
                      A: android:process(0x01010011)=":remote"
        """.trimIndent()
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(qualified, packageName))
        val sibling = """
            N: android=http://schemas.android.com/apk/res/android
              E: manifest (line=1)
                E: application (line=2)
                  E: activity (line=3)
                  N: prefix=urn:example
                    E: prefix:service (line=4)
                      A: android:isolatedProcess(0x010103a9)=(type 0x12)0xffffffff
        """.trimIndent()
        assertFalse(plugin.hasSafeReleaseProcessDeclarations(sibling, packageName))
    }

}
