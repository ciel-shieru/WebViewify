package app.webview.generator.config

import java.io.File
import java.nio.file.Files

object ConfigDiscoverer {

    fun discover(projectRoot: File): List<File> {
        val appsDir = File(projectRoot, "apps")
        require(!Files.isSymbolicLink(appsDir.toPath())) { "apps must not be a symbolic link" }
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<File>()

        for (child in appsDir.listFiles().orEmpty()) {
            require(!Files.isSymbolicLink(child.toPath())) { "App directories must not be symbolic links" }
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            require(!Files.isSymbolicLink(configFile.toPath())) { "Config files must not be symbolic links" }
            if (configFile.isFile) {
                results.add(configFile)
            }
        }

        return results
    }

    fun discoverConfigFiles(appsDir: File): List<File> {
        require(!Files.isSymbolicLink(appsDir.toPath())) { "apps must not be a symbolic link" }
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<File>()

        for (child in appsDir.listFiles().orEmpty()) {
            require(!Files.isSymbolicLink(child.toPath())) { "App directories must not be symbolic links" }
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            require(!Files.isSymbolicLink(configFile.toPath())) { "Config files must not be symbolic links" }
            if (configFile.isFile) {
                results.add(configFile)
            }
        }

        return results
    }

    fun discoverWithLabels(projectRoot: File): List<Pair<String, File>> {
        val appsDir = File(projectRoot, "apps")
        require(!Files.isSymbolicLink(appsDir.toPath())) { "apps must not be a symbolic link" }
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<Pair<String, File>>()

        for (child in appsDir.listFiles().orEmpty()) {
            require(!Files.isSymbolicLink(child.toPath())) { "App directories must not be symbolic links" }
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            require(!Files.isSymbolicLink(configFile.toPath())) { "Config files must not be symbolic links" }
            if (configFile.isFile) {
                results.add(Pair(child.name, configFile))
            }
        }

        return results
    }
}
