plugins {
    id("com.android.test")
}

android {
    namespace = "app.webview.baselineprofile"
    compileSdk = 37
    targetProjectPath = ":code:app"

    packaging {
        resources {
            excludes += listOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                "META-INF/DEPENDENCIES",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

androidComponents {
    beforeVariants(selector().all()) { variant ->
        // Disable benchmarks in CI fast-path; the macrobenchmark module
        // produces a non-deterministic profile and is therefore gated to
        // a nightly CI job (per ADR-0018 §2c).
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.benchmark.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.junit5.jupiter)
    implementation(libs.junit5.vintage)
    implementation(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
