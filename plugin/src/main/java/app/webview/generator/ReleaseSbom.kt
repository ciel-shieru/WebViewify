package app.webview.generator

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult

/** Anonymous resolved runtime graph and its CycloneDX 1.6 binding to a verified APK. */
internal object ReleaseSbom {
    private const val ROOT = "runtime-root"
    private val coordinate = Regex("[A-Za-z0-9_.+\\-]+")
    private fun ref(group: String, name: String, version: String): String {
        if (listOf(group, name, version).any { !coordinate.matches(it) })
            throw GradleException("Unsupported external dependency coordinate in release inventory")
        return "maven:$group:$name:$version"
    }

    fun graph(root: ResolvedComponentResult): ByteArray {
        val components = sortedMapOf<String, ModuleComponentIdentifier>()
        val edges = sortedMapOf<String, MutableSet<String>>()
        val visited = mutableSetOf<org.gradle.api.artifacts.component.ComponentIdentifier>()
        fun visit(component: ResolvedComponentResult, from: String) {
            val targets = edges.getOrPut(from) { sortedSetOf() }
            if (!visited.add(component.id)) return
            for (dependency in component.dependencies) {
                if (dependency is UnresolvedDependencyResult) throw GradleException("Unresolved release runtime dependency")
                if (dependency !is ResolvedDependencyResult) throw GradleException("Unsupported release runtime dependency")
                if (dependency.isConstraint) continue
                val selected = dependency.selected
                val id = selected.id as? ModuleComponentIdentifier
                    ?: throw GradleException("Release inventory requires external Maven dependencies")
                val target = ref(id.group, id.module, id.version)
                components[target] = id
                targets.add(target)
                visit(selected, target)
            }
        }
        visit(root, ROOT)
        val data = mapOf(
            "components" to components.map { (_, id) -> mapOf("group" to id.group, "name" to id.module, "version" to id.version) },
            "dependencies" to edges.map { (key, targets) -> mapOf("ref" to key, "dependsOn" to targets.toList()) },
        )
        return (JsonOutput.toJson(data) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun bind(graphBytes: ByteArray, apkSha256: String): ByteArray {
        require(apkSha256.matches(Regex("[0-9a-f]{64}")))
        try {
            val data = JsonSlurper().parseText(graphBytes.toString(Charsets.UTF_8)) as Map<*, *>
            require(data.keys == setOf("components", "dependencies"))
            val rawComponents = data["components"] as List<*>
            val components = rawComponents.map { raw ->
                val item = raw as Map<*, *>
                require(item.keys == setOf("group", "name", "version"))
                val group = item["group"] as String
                val name = item["name"] as String
                val version = item["version"] as String
                val reference = ref(group, name, version)
                reference to linkedMapOf("type" to "library", "group" to group, "name" to name, "version" to version, "bom-ref" to reference)
            }
            val refs = components.map { it.first }
            require(refs == refs.distinct().sorted())
            val valid = refs.toSet() + ROOT
            val rawEdges = data["dependencies"] as List<*>
            val edges = rawEdges.map { raw ->
                val item = raw as Map<*, *>
                require(item.keys == setOf("ref", "dependsOn"))
                val source = item["ref"] as String
                val targets = (item["dependsOn"] as List<*>).map { it as String }
                require(source in valid && targets == targets.distinct().sorted() && targets.all { it in refs })
                source to targets
            }
            require(edges.map { it.first } == valid.sorted())
            val reachable = mutableSetOf(ROOT)
            val edgeMap = edges.toMap()
            val pending = ArrayDeque<String>()
            pending.add(ROOT)
            while (pending.isNotEmpty()) for (target in edgeMap.getValue(pending.removeFirst())) {
                if (reachable.add(target)) pending.add(target)
            }
            require(reachable == valid)
            val rootRef = "apk-sha256:$apkSha256"
            val bom = linkedMapOf<String, Any>(
                "bomFormat" to "CycloneDX", "specVersion" to "1.6", "version" to 1,
                "metadata" to mapOf("component" to linkedMapOf(
                    "type" to "application", "name" to "verified-apk", "bom-ref" to rootRef,
                    "hashes" to listOf(mapOf("alg" to "SHA-256", "content" to apkSha256)),
                )),
                "components" to components.map { it.second },
                "dependencies" to edges.sortedBy { if (it.first == ROOT) rootRef else it.first }
                    .map { (source, targets) -> mapOf("ref" to if (source == ROOT) rootRef else source, "dependsOn" to targets) },
            )
            return (JsonOutput.toJson(bom) + "\n").toByteArray(Charsets.UTF_8)
        } catch (e: Exception) {
            throw GradleException("Invalid generated release runtime graph", e)
        }
    }

    fun generate(root: ResolvedComponentResult, apkSha256: String): ByteArray = bind(graph(root), apkSha256)
}
