import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

buildscript {
    configurations.classpath { resolutionStrategy.activateDependencyLocking() }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

val kotlinVersion = "2.4.21"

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
    sourceSets.getByName("main").kotlin.srcDir("../code/app/src/main/java/app/webview/origin")
    // -Xannotation-default-target=param-property is default in Kotlin 2.4+
}

val schemaOutput = File(rootDir.parentFile, "config-schema.json")

tasks.register("generateConfigSchema", JavaExec::class.java) {
    dependsOn(JavaPlugin.CLASSES_TASK_NAME)
    outputs.file(schemaOutput)

    mainClass.set("app.webview.generator.ConfigSchemaGenerator")
    classpath = sourceSets.main.get().output + configurations.runtimeClasspath.get()
    args(schemaOutput.absolutePath)

    description = "Generates JSON Schema (Draft 2020-12) for the config.yaml spec"
    group = "webviewify"
}

gradlePlugin {
    plugins {
        create("webviewifySettings") {
            id = "webviewify.settings"
            implementationClass = "app.webview.generator.WebViewifySettingsPlugin"
        }
        create("webviewify") {
            id = "webviewify"
            implementationClass = "app.webview.generator.WebViewifyPlugin"
        }
    }
}

val kotlinxSchemaVersion = "0.5.0"

dependencies {
    api("org.yaml:snakeyaml:2.4")
    implementation(gradleApi())
    implementation(libs.guava)
    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")

    // kotlinx-schema: annotation definitions (runtime-retention, read by reflection generator)
    // Isolated to this includeBuild — never reaches generated Android apps or APKs
    implementation("org.jetbrains.kotlinx:kotlinx-schema-annotations:$kotlinxSchemaVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-schema-generator-json:$kotlinxSchemaVersion")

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
}

tasks.withType<Test> {
    useJUnitPlatform()
}

dependencyLocking { lockAllConfigurations() }
