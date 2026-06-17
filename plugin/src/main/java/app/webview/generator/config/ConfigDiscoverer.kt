package app.webview.generator.config

import java.io.File

object ConfigDiscoverer {

    fun discover(projectRoot: File): List<File> {
        val appsDir = File(projectRoot, "apps")
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<File>()

        for (child in appsDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            if (configFile.isFile) {
                results.add(configFile)
            }
        }

        return results
    }

    fun discoverConfigFiles(appsDir: File): List<File> {
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<File>()

        for (child in appsDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            if (configFile.isFile) {
                results.add(configFile)
            }
        }

        return results
    }

    fun discoverWithLabels(projectRoot: File): List<Pair<String, File>> {
        val appsDir = File(projectRoot, "apps")
        if (!appsDir.isDirectory) return emptyList()

        val results = mutableListOf<Pair<String, File>>()

        for (child in appsDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue

            val configFile = File(child, "config.yaml")
            if (configFile.isFile) {
                results.add(Pair(child.name, configFile))
            }
        }

        return results
    }
}
