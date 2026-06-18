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

tasks.named("generateWebViewApps").configure {
    dependsOn(":plugin:jar")
}
