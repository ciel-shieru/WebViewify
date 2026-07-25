import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.1.21")
    }
}

val kotlinVersion = "2.1.21"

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
    api("org.yaml:snakeyaml:2.4")
    implementation(gradleApi())
    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")

    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testImplementation("org.mockito:mockito-core:5.18.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test:$kotlinVersion")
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
