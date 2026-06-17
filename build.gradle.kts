plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.k.serialization) apply false
}

tasks.register("webviewifySetup") {
    description = "Initializes WebViewify: compiles plugin, publishes to mavenLocal"
    group = "webviewify"
    dependsOn(":plugin:jar")
    dependsOn(":plugin:publishToMavenLocal")

    doLast {
        println("WebViewify plugin compiled and published to mavenLocal.")
        println("Next: ./gradlew generateWebViewApps")
    }
}
