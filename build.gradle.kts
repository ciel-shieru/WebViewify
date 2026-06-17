plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.k.serialization) apply false
}

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath(files("plugin/build/libs/plugin.jar"))
        classpath("org.yaml:snakeyaml:2.4")
    }
}

apply(plugin = "webviewify")

tasks.register("webviewifySetup") {
    description = "Initializes WebViewify: compiles plugin JAR"
    group = "webviewify"
    dependsOn(":plugin:jar")

    doLast {
        println("WebViewify plugin compiled.")
        println("Next: ./gradlew generateWebViewApps")
    }
}
