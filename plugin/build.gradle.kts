import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

buildscript {
    val kotlinVersion = libs.versions.kotlin.get()
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:$kotlinVersion")
    }
}

plugins {
    id("java-library")
    id("java-gradle-plugin")
    id("maven-publish")
}

apply(plugin = "org.jetbrains.kotlin.jvm")

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

extensions.configure<KotlinJvmProjectExtension> {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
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
    api(libs.snakeyaml)
    implementation(gradleApi())
    implementation("org.jetbrains.kotlin:kotlin-stdlib")

    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.kotlin.test)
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

