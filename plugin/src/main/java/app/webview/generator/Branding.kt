package app.webview.generator

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import javax.imageio.ImageIO

/** Validate branding before any config-derived output is written. */
object Branding {
    fun validate(root: File, slug: String, icon: String?): File? {
        if (icon == null) return null
        val appDir = File(root, "apps/$slug").toPath().toAbsolutePath().normalize()
        val raw = File(icon)
        val path = (if (raw.isAbsolute) raw.toPath() else File(root, icon).toPath()).toAbsolutePath().normalize()
        require(path.startsWith(appDir) && path != appDir) { "Branding icon must be within its app directory" }
        var current = root.toPath().toAbsolutePath().normalize()
        for (part in current.relativize(path)) {
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current)) { "Branding path must not contain symbolic links" }
        }
        require(Regex("[a-z][a-z0-9_]*\\.(png|jpg|jpeg)").matches(path.fileName.toString())) { "Invalid branding icon filename" }
        if (!Files.exists(path, NOFOLLOW_LINKS)) return null
        require(Files.isRegularFile(path, NOFOLLOW_LINKS)) { "Branding icon must be a regular file" }
        require(Files.size(path) <= 10_000_000) { "Branding icon is too large" }
        ImageIO.createImageInputStream(path.toFile()).use { input ->
            requireNotNull(input) { "Invalid branding icon" }
            val readers = ImageIO.getImageReaders(input)
            require(readers.hasNext()) { "Invalid branding icon" }
            val reader = readers.next()
            try {
                reader.input = input
                val extension = path.fileName.toString().substringAfterLast('.')
                val expected = if (extension == "png") "png" else "jpeg"
                require(reader.formatName.equals(expected, ignoreCase = true)) { "Branding image format does not match its extension" }
                require(reader.getNumImages(true) == 1) { "Branding image must contain exactly one frame" }
                reader.addIIOReadWarningListener { _, _ -> throw IllegalArgumentException("Branding image is damaged") }
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                require(width in 1..2048 && height in 1..2048 && width.toLong() * height <= 4_194_304) { "Branding icon dimensions are too large" }
                requireNotNull(reader.read(0)) { "Branding image could not be decoded" }
            } finally { reader.dispose() }
        }
        return path.toFile()
    }
}
