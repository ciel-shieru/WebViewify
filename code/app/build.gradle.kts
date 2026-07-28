plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.webview.runtime"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.webview.runtime"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["size"] = "large"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // F-21 per ADR-0018: ship a `baseline-prof.txt` so the release
            // build is AOT-compiled for the cold-start and WebView first-paint
            // paths. Without this, GrapheneOS devices (JIT disabled for
            // system components) and fresh installs (no profiler-guided
            // compilation yet) see slower cold start. The profile is
            // checked into `code/app/src/main/baseline-prof.txt` and is
            // refreshed by `:baselineprofile:generateBaselineProfile` on
            // a quarterly cadence (per ADR-0018 §2c).
        }
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/DEPENDENCIES",
                "META-INF/*.kotlin_module"
            )
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.material)

    // AndroidX WebKit (WebAuthn / passkeys)
    implementation(libs.androidx.webkit)

    // Credential Manager (passkeys)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.swiperefreshlayout)

    // Jetpack Compose (BOM-managed version alignment)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui.viewbinding)

    // Unit tests
    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.junit5.vintage)
    testImplementation(libs.junit.platform.launcher)
    testImplementation(libs.mockito.core)
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.kotlin.test)


    // Instrumentation tests
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.uiautomator)
    androidTestImplementation(libs.espresso.idling.resource)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    doFirst {
        val agentJar: java.io.File? = classpath.files
            .firstOrNull { it.name.startsWith("byte-buddy-agent-") }
            ?: classpath.files.firstOrNull { it.name.startsWith("byte-buddy-agent") }
        if (agentJar == null) {
            throw GradleException(
                "byte-buddy-agent not found on test classpath. " +
                    "Mockito's InlineByteBuddyMockMaker requires it; restore the " +
                    "org.mockito:mockito-core testImplementation in code/app/build.gradle.kts."
            )
        }
        jvmArgs(
            "-XX:+EnableDynamicAgentLoading",
            "-Djdk.attach.allowAttachSelf=true",
            "-javaagent:${agentJar.absolutePath}",
        )
        logger.lifecycle(
            "testDebugUnitTest pre-attaching byte-buddy-agent: ${agentJar.absolutePath}"
        )
    }
}
