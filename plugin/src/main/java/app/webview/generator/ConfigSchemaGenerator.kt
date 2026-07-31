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

        File(outputPath).apply {
            parentFile?.mkdirs()
            writeText(schemaJson.trimEnd() + "\n")
        }
    }
}
