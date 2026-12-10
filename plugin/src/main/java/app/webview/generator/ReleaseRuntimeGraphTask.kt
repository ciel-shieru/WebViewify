package app.webview.generator

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

/** Runs in the generated project, where the Android runtime configuration is owned. */
abstract class ReleaseRuntimeGraphTask : DefaultTask() {
    @get:OutputFile
    abstract val graphFile: RegularFileProperty

    init { outputs.upToDateWhen { false } }

    @TaskAction
    fun writeGraph() {
        val path = graphFile.get().asFile.toPath()
        ReleaseGraphFile.checkPath(project.rootDir.toPath(), path)
        Files.createDirectories(path.parent)
        ReleaseGraphFile.checkPath(project.rootDir.toPath(), path)
        if (Files.exists(path, NOFOLLOW_LINKS) && !Files.isRegularFile(path, NOFOLLOW_LINKS))
            throw GradleException("Invalid release graph output")
        Files.deleteIfExists(path)
        val runtime = project.configurations.getByName("releaseRuntimeClasspath")
        val artifacts = runtime.incoming.artifactView { it.isLenient = false }.artifacts.artifacts
        if (artifacts.any { it.id.componentIdentifier !is ModuleComponentIdentifier })
            throw GradleException("Release inventory requires external Maven artifacts")
        val graph = ReleaseSbom.graph(runtime.incoming.resolutionResult.rootComponent.get())
        val temp = Files.createTempFile(path.parent, ".runtime-graph-", ".tmp")
        try {
            Files.newOutputStream(temp, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS).use { it.write(graph) }
            Files.move(temp, path, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}

internal object ReleaseGraphFile {
    fun checkPath(root: Path, path: Path) {
        val base = root.toAbsolutePath().normalize()
        val target = path.toAbsolutePath().normalize()
        if (!target.startsWith(base) || target == base) throw GradleException("Release graph path is outside the project")
        var current: Path? = target
        while (current != null && current != base) {
            if (Files.isSymbolicLink(current)) throw GradleException("Symlink in release graph path")
            current = current.parent
        }
    }

    fun read(root: Path, path: Path): ByteArray {
        checkPath(root, path)
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) > 8_388_608)
            throw GradleException("Release graph output missing or invalid")
        return Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { it.readNBytes(8_388_609) }.also {
            if (it.size > 8_388_608) throw GradleException("Release graph output exceeds size limit")
        }
    }
}
