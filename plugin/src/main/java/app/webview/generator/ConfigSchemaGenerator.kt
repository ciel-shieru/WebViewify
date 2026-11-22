@file:Suppress("SpellCheckingInspection")

package app.webview.generator

import app.webview.generator.config.WebViewAppConfig
import kotlinx.schema.generator.json.JsonSchemaConfig
import kotlinx.schema.generator.json.ReflectionClassJsonSchemaGenerator
import kotlinx.serialization.json.Json
import java.io.File

object ConfigSchemaGenerator {
    @JvmStatic
    fun main(args: Array<String>) {
        val outputPath = args.getOrNull(0)
            ?: throw IllegalStateException("Missing output path argument")

        // Default config respects Kotlin default values — properties with
        // defaults are excluded from the required array
        val config = JsonSchemaConfig.Default
        val generator = ReflectionClassJsonSchemaGenerator(Json { prettyPrint = true }, config)
        val schemaJson = generator.generateSchemaString(WebViewAppConfig::class)
            .replace("\"description\": \"Human-readable version string (semantic versioning, e.g. 1.0.0)\"", "\"description\": \"Human-readable version string (semantic versioning, e.g. 1.0.0)\",\n                    \"pattern\": \"^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$\"")
            .replace("\"nativeProvider\": {", "\"provider\": {\n                    \"type\": \"string\",\n                    \"description\": \"Legacy alias for mode; mode takes precedence when both are provided\"\n                },\n                \"nativeProvider\": {")
            .replace("\"description\": \"Monotonically increasing integer for Android version management\"", "\"description\": \"Monotonically increasing integer for Android version management\",\n                    \"minimum\": 1,\n                    \"maximum\": 2100000000")

        File(outputPath).apply {
            parentFile?.mkdirs()
            writeText(schemaJson.trimEnd() + "\n")
        }
    }
}
