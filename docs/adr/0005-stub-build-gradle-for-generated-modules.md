# ADR-0005: Stub build.gradle.kts for generated app modules

## Status
Accepted

## Context
The WebViewify Gradle plugin discovers `apps/*/config.yaml` files and generates per-app Android modules under `generated/<slug>/`. The `settings.gradle.kts` dynamically includes these subprojects during settings evaluation. When a new app is added or the `generated/` directory is cleaned, the `generated/<slug>/` directory does not exist at settings evaluation time.

The original implementation created a minimal stub `build.gradle.kts` in the bootstrap phase that only included basic dependencies (core-ktx, appcompat, material, webkit, credentials). The full generated `build.gradle.kts` — created by the `generateWebViewApps` task during the execution phase — includes additional dependencies like Compose BOM, browser library, swiperefreshlayout, and activity-compose.

When `assembleDebug` was run for the first time on a newly bootstrapped app module, the Android plugin would configure compile tasks based on the stub's minimal dependency set. The `generateWebViewApps` task then replaced the stub with the full build file during execution, but by that point the task graph was already resolved. Compilation failed because dependencies like `androidx.activity:activity-compose` (which provides `setContent`) were not in the stub's dependency set.

On the second build, the generated files from the first run still existed on disk, so compilation succeeded.

## Decision
The stub `build.gradle.kts` created during settings evaluation now includes all dependencies and configuration that the full generated file would have:

1. **Compose compiler plugin** (`org.jetbrains.kotlin.plugin.compose`) — enables Compose annotation processing
2. **Repository declarations** — google() and mavenCentral()
3. **All runtime dependencies** — browser, swiperefreshlayout, Compose BOM + all Compose libs, activity-compose
4. **Test dependencies** — JUnit 5, AndroidX test runner/rules/junit-ext
5. **Build features** — `compose = true`
6. **Signing config** — for release builds
7. **ProGuard rules** — referencing the shared proguard-rules.pro
8. **Packaging rules** — resource exclusions for META-INF files
9. **Source sets** — explicit `srcDir("src/main/java")`
10. **Lint configuration** — abort on error, check release builds
11. **APK naming task** — `cleanApkName_<slug>` for release builds

The inline template in `AppGenerator.generateBuildGradleInline()` was also updated to use version catalog references (`libs.xxx`) instead of hardcoded versions, ensuring consistency between the stub and the generated file.

## Consequences

### Positive
- First `assembleDebug` build now succeeds even when `generated/<slug>/` does not exist
- No need to run `generateWebViewApps` manually before building
- Stub and generated file use the same dependency versions (via catalog references)
- Both stub and generated files have identical build configuration structure

### Negative
- The stub file is larger and more complex than the original minimal stub
- Slight increase in settings evaluation time due to more configuration
- If a new dependency is added to generated apps, it must be added to both:
  - `bootstrapGeneratedBuildFile()` in `settings.gradle.kts`
  - `generateBuildGradleInline()` in `AppGenerator.kt`

### Mitigation
The inline template in `AppGenerator.kt` should be kept in sync with the stub. A future improvement could consolidate the template into a single source of truth (e.g., a template file that both the stub and generator use).
