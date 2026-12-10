package app.webview.generator

import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BrandingTest {
    @TempDir lateinit var root: java.io.File

    @Test fun `valid icon and missing optional icon`() {
        val app = root.resolve("apps/example").apply { mkdirs() }
        ImageIO.write(BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB), "png", app.resolve("icon.png"))
        assertEquals(app.resolve("icon.png").canonicalFile, Branding.validate(root, "example", "apps/example/icon.png")?.canonicalFile)
        assertNull(Branding.validate(root, "example", "apps/example/missing.png"))
    }

    @Test fun `rejects icons from another app and symlinked files`() {
        val app = root.resolve("apps/example").apply { mkdirs() }
        val other = root.resolve("apps/other").apply { mkdirs() }
        ImageIO.write(BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB), "png", other.resolve("icon.png"))
        assertFailsWith<IllegalArgumentException> { Branding.validate(root, "example", "apps/other/icon.png") }
        Files.createSymbolicLink(app.resolve("link.png").toPath(), other.resolve("icon.png").toPath())
        assertFailsWith<IllegalArgumentException> { Branding.validate(root, "example", "apps/example/link.png") }
    }
    @Test fun `rejects mismatched and damaged image data`() {
        val app = root.resolve("apps/example").apply { mkdirs() }
        val image = BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB)
        ImageIO.write(image, "jpeg", app.resolve("valid.jpg"))
        assertEquals(app.resolve("valid.jpg").canonicalFile, Branding.validate(root, "example", "apps/example/valid.jpg")?.canonicalFile)
        ImageIO.write(image, "png", app.resolve("wrong.jpg"))
        assertFailsWith<IllegalArgumentException> { Branding.validate(root, "example", "apps/example/wrong.jpg") }
        val bytes = app.resolve("valid.jpg").readBytes()
        app.resolve("damaged.jpg").writeBytes(bytes.copyOf(bytes.size / 2))
        assertFailsWith<Exception> { Branding.validate(root, "example", "apps/example/damaged.jpg") }
    }
}
