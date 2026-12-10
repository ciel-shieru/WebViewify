plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.k.serialization) apply false
    id("webviewify")
}

tasks.register("testWebViewifyPlugin") {
    dependsOn(gradle.includedBuild("plugin").task(":test"))
}

tasks.register("inspectWebViewifyPluginBuild") {
    dependsOn(gradle.includedBuild("plugin").task(":buildEnvironment"))
}
