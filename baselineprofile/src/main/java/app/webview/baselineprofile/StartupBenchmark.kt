package app.webview.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F-21 per ADR-0018 — Macrobenchmark that exercises `MainActivity` cold
 * startup to generate a `baseline-prof.txt` for AOT compilation.
 *
 * Per ADR-0001's "GrapheneOS JIT-disabled default" posture, an app
 * without a baseline profile relies on profiler-guided compilation
 * which may not run on first launch (especially on data-restore paths
 * or after a fresh install). Shipping `baseline-prof.txt` in the
 * release APK ensures the cold-start and WebView first-paint paths
 * are AOT-compiled and don't depend on JIT being available.
 *
 * The benchmark runs on a connected device or emulator with the
 * `androidx.benchmark` Gradle plugin's profile-generation pipeline.
 * The generated profile is copied to `code/app/src/main/baseline-prof.txt`
 * (committed to the repo) so the release build carries it without
 * re-running the benchmark on every CI build.
 *
 * This file is a smoke compile target for the `:baselineprofile`
 * module; the actual benchmark runs in a nightly CI job
 * (per ADR-0018 §2c). The `@Test` methods here are profile-generators
 * per the `androidx.benchmark` convention — they fail if the
 * macrobenchmark framework cannot measure the startup.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startupBaselineProfile() {
        baselineProfileRule.collect(packageName = "app.webview.runtime") {
            pressHome()
            // This block defines the scenario for which profiles are
            // captured. Here we are interested in optimizing for app
            // startup, but you could also navigate and scroll through
            // your most important UI.
            startActivityAndWait()
        }
    }
}
