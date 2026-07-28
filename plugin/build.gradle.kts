import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.10")
    }
}

val kotlinVersion = "2.4.10"

plugins {
    id("java-library")
    id("java-gradle-plugin")
    id("maven-publish")
}

repositories {
    mavenCentral()
}

apply(plugin = "org.jetbrains.kotlin.jvm")

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

extensions.configure<KotlinJvmProjectExtension> {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

gradlePlugin {
    plugins {
        create("webviewify") {
            id = "webviewify"
            implementationClass = "app.webview.generator.WebViewifyPlugin"
        }
    }
}

dependencies {
    api("org.yaml:snakeyaml:2.4")
    implementation(gradleApi())
    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")

    testImplementation("org.junit.jupiter:junit-jupiter:5.13.0")
    testImplementation("org.junit.platform:junit-platform-launcher:1.13.0")
    testImplementation("org.mockito:mockito-core:5.17.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test:$kotlinVersion")
    testImplementation("org.json:json:20240303")
}

publishing {
    publications {
        withType<MavenPublication>().configureEach {
            if (name == "pluginMaven") {
                artifactId = "webviewify-generator-plugin"
            }
        }
    }
    repositories {
        mavenLocal()
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
