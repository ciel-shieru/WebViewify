package app.webview.generator

import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ComponentIdentifier
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.DependencyResult
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.json.JSONObject
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ReleaseSbomTest {
    private inline fun <reified T> stub(crossinline get: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { proxy, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "fixture"
                else -> get(method.name)
            }
        } as T

    private inner class Node(group: String?, name: String = "", version: String = "") {
        private val id: ComponentIdentifier = if (group == null) stub<ComponentIdentifier> { null } else
            stub<ModuleComponentIdentifier> { method -> when (method) {
                "getGroup" -> group
                "getModule" -> name
                "getVersion" -> version
                else -> null
            } }
        var dependencies: Set<DependencyResult> = emptySet()
        val value = stub<ResolvedComponentResult> { method -> when (method) {
            "getId" -> id
            "getDependencies" -> dependencies
            else -> null
        } }
    }

    private fun edge(to: Node): ResolvedDependencyResult = stub { method -> when (method) {
        "getSelected" -> to.value
        "isConstraint" -> false
        else -> null
    } }

    @Test
    fun `runtime graph is sorted and contains direct and transitive edges`() {
        val root = Node(null)
        val a = Node("example", "a", "1")
        val b = Node("example", "b", "2")
        val rootA = edge(a)
        val rootB = edge(b)
        a.dependencies = setOf(edge(b))
        root.dependencies = linkedSetOf(rootB, rootA)
        val digest = "1".repeat(64)
        val first = ReleaseSbom.generate(root.value, digest)
        root.dependencies = linkedSetOf(rootA, rootB)
        val second = ReleaseSbom.generate(root.value, digest)
        assertEquals(first.toList(), second.toList())
        val json = JSONObject(first.toString(Charsets.UTF_8))
        assertEquals("CycloneDX", json.getString("bomFormat"))
        assertEquals("1.6", json.getString("specVersion"))
        assertEquals(2, json.getJSONArray("components").length())
        val deps = json.getJSONArray("dependencies")
        val edgeMap = (0 until deps.length()).associate { index ->
            val item = deps.getJSONObject(index)
            item.getString("ref") to item.getJSONArray("dependsOn").toList()
        }
        assertEquals(listOf("maven:example:a:1", "maven:example:b:2"), edgeMap["apk-sha256:$digest"])
        assertEquals(listOf("maven:example:b:2"), edgeMap["maven:example:a:1"])
        assertFalse(first.toString(Charsets.UTF_8).contains("/path/to/"))
    }

    @Test
    fun `tampered graph output is rejected before apk binding`() {
        val root = Node(null)
        val a = Node("example", "a", "1")
        root.dependencies = setOf(edge(a))
        val graph = JSONObject(ReleaseSbom.graph(root.value).toString(Charsets.UTF_8))
        graph.put("unexpected", "fixture")
        assertFailsWith<GradleException> { ReleaseSbom.bind(graph.toString().toByteArray(), "1".repeat(64)) }
        graph.remove("unexpected")
        graph.getJSONArray("dependencies").getJSONObject(0).put("dependsOn", org.json.JSONArray().put("unknown"))
        assertFailsWith<GradleException> { ReleaseSbom.bind(graph.toString().toByteArray(), "1".repeat(64)) }
    }

    @Test
    fun `unresolved runtime dependencies fail closed`() {
        val root = Node(null)
        root.dependencies = setOf(stub<UnresolvedDependencyResult> { null })
        assertFailsWith<GradleException> { ReleaseSbom.generate(root.value, "1".repeat(64)) }
    }
}
