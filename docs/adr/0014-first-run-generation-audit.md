# ADR-0014: First-Run Generation Audit — Bootstrap Template, Filter Predicates, and Source Hygiene

## Status

Proposed

<!-- Follow-up to ADR-0005 (stub build.gradle.kts), ADR-0010 (AGP-9 migration), and ADR-0011 (security audit findings). -->

## Date

2026-07-26

## Context

ADR-0005 established that `settings.gradle.kts` bootstraps a stub `build.gradle.kts` for
each generated module at settings-evaluation time, ensuring the first Gradle lifecycle
has a parseable build file before `:generateWebViewApps` overwrites it during execution.
ADR-0005's §"Negative" explicitly tracked the dual-template-sync risk:

> *If a new dependency is added to generated apps, it must be added to both*
> `bootstrapGeneratedBuildFile()` in `settings.gradle.kts` and
> `generateBuildGradleInline()` in `AppGenerator.kt`*

A comprehensive audit of the first-generation-run code paths — spanning
`settings.gradle.kts`, `AppGenerator.kt`, `WebViewifyPlugin.kt`,
`ManifestGenerator.kt`, and the runtime source tree (`code/app/`) — revealed
**3 Critical**, **8 Major**, and **7 Moderate** issues that either break first-run
builds, silently produce incorrect output, or introduce maintenance hazards.

This ADR documents every finding, the evidence behind it, and a concrete
resolution plan.

---

## Findings

### CRITICAL

#### C-01: `startsWith("generated_")` predicate is always false — aggregated tasks wire zero subprojects

**Severity:** CRITICAL
**Files:** `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt:194`, `:244`

```kotlin
// WebViewifyPlugin.kt:192-195
private fun registerCleanBeforeAssemble(project: Project) {
    val generatedSubprojects = project.subprojects.filter {
        it.projectDir.name.startsWith("generated_")  // ← ALWAYS FALSE
    }
...

// WebViewifyPlugin.kt:242-245
private fun registerAggregatedTasks(project: Project) {
    val generatedSubprojects = project.subprojects.filter {
        it.projectDir.name.startsWith("generated_")  // ← ALWAYS FALSE
    }
```

For subproject `:generated:exampleapp-i`, `projectDir` resolves to
`generated/exampleapp-i/`, so `projectDir.name` is `"exampleapp-i"`, which does **not**
start with `"generated_"`. The predicate was likely intended as
`it.path.startsWith(":generated:")`.

**Impact:** `cleanAllGeneratedApps`, `assembleAllWebViewAppsRelease`,
`bundleAllWebViewAppsRelease` and `printWebViewAppArtifacts` register but find
**zero** subprojects. Every aggregated build/release task silently produces
nothing. **This affects all runs, not just first run.**

**Proposed fix:**
```kotlin
val generatedSubprojects = project.subprojects.filter {
    it.path.startsWith(":generated:")
}
```

---

#### C-02: Bootstrap stub hardcodes `versionCode = 1`, `versionName = "1.0.0"`

**Severity:** CRITICAL
**File:** `settings.gradle.kts:123-124`

```kotlin
// Inside bootstrapGeneratedBuildFile(), written as a Kotlin string literal
defaultConfig {
    applicationId = "$appId"         // ← Correctly interpolated from config
    minSdk = 26
    targetSdk = 37
    versionCode = 1                   // ← HARDCODED
    versionName = "1.0.0"            // ← HARDCODED
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
}
```

The `appId` is correctly read from `config.yaml` via `readApplicationIdFromConfig()`
(line 49 of `settings.gradle.kts`), but `versionCode` and `versionName` are not
extracted. The bootstrap writes `1` / `"1.0.0"` while every actual config has
`versionCode: 100` (exampleapp-i, exampleapp-c, exampleapp-d, …) or `versionCode: 10000`
(exampleweb, exampleapp).

Gradle evaluates the bootstrap during **configuration phase**. The
`:generateWebViewApps` task runs during **execution phase** and overwrites the
file with correct values — but Gradle never re-evaluates `build.gradle.kts` in
the same build session. Any task that reads `versionCode` or `versionName` during
configuration (output naming, test parametrization, artifact metadata) gets the
wrong values.

**Impact:** First-run build produces outputs with incorrect version metadata.

**Proposed fix:** Extend `readApplicationIdFromConfig` to
`readAppMetadataFromConfig` that extracts `versionCode` and `versionName` via
Regex, and interpolate them into the bootstrap template.

---

#### C-03: Bootstrap and inline `build.gradle.kts` have divergent dependency lists

**Severity:** CRITICAL
**Files:** `settings.gradle.kts:181-198` vs `plugin/src/main/java/app/webview/generator/AppGenerator.kt:173-177`

The bootstrap (stub) is **missing** `implementation(libs.androidx.activity)`:

**Bootstrap** (settings.gradle.kts, full dependency block):
```kotlin
dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.lifecycle.runtime.kts)
    // Compose BOM + ui/material3/runtime/foundation/viewbinding
    implementation(libs.androidx.activity.compose)    // ← Compose variant only
    // ← MISSING: libs.androidx.activity
    // Test deps
}
```

**Inline** (AppGenerator.kt:176):
```kotlin
implementation(libs.androidx.activity)          // ← PRESENT
implementation(libs.androidx.activity.compose)
```

The base `androidx.activity:activity` library provides `ComponentActivity`,
`ViewModelProvider`, and other types that `MainActivity.kt` imports. The Compose
variant (`activity-compose`) does **not** transitively bring in the base library
in all AGP configurations.

**Impact:** First-run Gradle configuration (which reads the bootstrap) may lack
`ComponentActivity` and its transitive peers, causing compile failures on the
first build. Second build reads the inline version and succeeds.

**Proposed fix:** Add `implementation(libs.androidx.activity)` to the bootstrap
dependency block in `settings.gradle.kts`. This directly closes ADR-0005's
tracked dual-template-sync risk.

---

### MAJOR

#### M-01: `copySourceFiles` propagates `.bak` and non-`.kt` files into every generated module

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:452-459`

```kotlin
private fun copyDirectoryRecursive(src: File, dst: File) {
    src.listFiles()?.forEach { f ->
        if (f.isDirectory) {
            copyDirectoryRecursive(f, File(dst, f.name))
        } else {
            f.copyTo(File(dst, f.name), overwrite = true)  // ← No extension filter
        }
    }
}
```

The function copies **every file** regardless of extension. Currently,
`code/app/src/main/java/app/webview/config/WebViewConfig.kt.bak` exists in the
source tree. On every generation run, this stale file is copied to all ten
generated modules.

Any editor temp files (`.swp`, `.swo`, `#*#`), IDE files (`.iml`, `.idea/`),
or backup files created in `code/app/src/main/java/` would be propagated to
every generated module.

**Impact:** Bloats every generated module. Potentially confusing to IDEs and
linter tools.

**Proposed fix:**
1. Delete `code/app/src/main/java/app/webview/config/WebViewConfig.kt.bak`
2. Add `.kt` extension guard to `copyDirectoryRecursive` when called from
   `copySourceFiles`: only pass files whose extension is `kt`.

---

#### M-02: `template-build.gradle.kts` resource is dead code — always falls back to inline

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:50-64`

```kotlin
private fun generateBuildGradle(dir: File, config: WebViewAppConfig, slug: String) {
    ...
    javaClass.getResourceAsStream("/template-build.gradle.kts")?.use { stream ->
        val template = stream.bufferedReader().readText()
        ...
        buildFile.writeText(content)
    } ?: generateBuildGradleInline(dir, config, slug, slugName, appId)
    //   ^-- THIS BRANCH ALWAYS TAKEN — no resource exists
}
```

No file `plugin/src/main/resources/template-build.gradle.kts` exists. The
`getResourceAsStream` always returns `null`, so the inline branch is the only
code path that executes. The template branch is dead code.

**Impact:** Dead code adds maintenance burden. If someone later creates the
resource file, it creates a **second** template that can silently diverge from
the inline version — exactly the dual-template-sync problem C-03 exemplifies.

**Proposed fix:** Remove the `getResourceAsStream` block entirely. The inline
generation is the single source of truth.

---

#### M-03: `cleanBeforeAssemble` registered in both bootstrap AND inline

**Severity:** MAJOR
**Files:** `settings.gradle.kts:78-92` AND `plugin/src/main/java/app/webview/generator/AppGenerator.kt:86-96`

Both the bootstrap and the inline template register `cleanBeforeAssemble` with
identical logic and `afterEvaluate { assembleDebug?.dependsOn(...) }` wiring.

On first run, Gradle reads the bootstrap version. When `:generateWebViewApps`
runs, it overwrites the file — but Gradle does **not** re-parse
`build.gradle.kts` in the same build. The next build reads the inline version.
This creates a "stale configuration window" of exactly one build cycle where
the two registrations produce subtly different dependency edges.

**Impact:** One-build-cycle window where stale wiring from the bootstrap may
interact with new wiring from the inline version.

**Proposed fix:** Remove `cleanBeforeAssemble` from the bootstrap stub. The
inline version is authoritative. The bootstrap should be a minimal
"Gradle-can-parse-this" shim, not a fully-wired build file.

---

#### M-04: `copySharedResources` copies default `ic_launcher` icons to all apps

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:333-356`

The function copies **every** subdirectory from `code/app/src/main/res/` to
each generated module's `src/main/res/`, including:

- `mipmap-anydpi/ic_launcher.xml`
- `mipmap-hdpi/ic_launcher.png`, `mipmap-xhdpi/ic_launcher.png`, etc.

Meanwhile, `copyBrandingResources` generates per-app icon files
(`mipmap-*/icon.png`, `mipmap-anydpi-v26/icon.xml`). The manifest references
`@mipmap/icon` when a custom icon is configured, making the shared
`ic_launcher` files **dead weight**.

All ten current apps have `branding.icon` configured. The default icons are
never used. On each generation of 10 apps, ~11 redundant icon files are copied.

**Impact:** Bloats generated modules with unused resources.

**Proposed fix:** Skip `mipmap-*` and `mipmap-anydpi` directories in
`copySharedResources` when the app config has `branding.icon` set. Alternatively,
split shared resources into `required` (values, xml) and `optional` (mipmaps).

---

#### M-05: No file extension filtering in `copyDirectoryRecursive` for resources

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:452-459`

(See M-01. Same function, same lack of filtering, but applies to resources.)

Any non-resource file added to `code/app/src/main/res/` (e.g., a `README.md`,
a test harness script, or an editor file) is copied to every generated module.

**Proposed fix:** Add an allowlist of valid Android resource extensions
(`.xml`, `.png`, `.webp`, `.9.png`) to the resource-copy path.

---

#### M-06: `copySourceFiles` silently skips top-level non-directory entries

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:444-446`

```kotlin
sourceJavaDir.listFiles()?.forEach { sourceDir ->
    if (!sourceDir.isDirectory) return@forEach  // ← Skips files at top level
    val targetDir = File(targetJavaDir, sourceDir.name)
```

If a `.kt` file were placed directly in `code/app/src/main/java/` (outside any
package), it would be silently dropped. While the current structure has all
files under `app/`, this is a latent fragility.

**Proposed fix:** Handle top-level files: copy them if `.kt`, skip otherwise.

---

#### M-07: `verifyConnectionContainment` silently passes if `generated/` is empty or missing

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt:78-83`

```kotlin
val generatedBase = File(projectRoot, "generated")
...
if (generatedBase.isDirectory) {
    generatedBase.listFiles()?.filter { it.isDirectory }?.forEach { genDir ->
        ...
```

On a clean checkout where `generated/` does not yet exist, the guard on line
78 causes the task to skip all generated-module checks. The task passes with a
log like `Connection containment verification passed (1 source dirs, 3 build
files checked)` — only checking `code/app/`, not the generated modules.

While this is partially intentional (you can't verify what hasn't been
generated), it is misleading to report "passed" when the check was only partial.

**Proposed fix:** When `generated/` is absent or empty, emit a
`logger.warn("generated/ not found — skipping generated-module checks")`
instead of the unqualified "passed" message.

---

#### M-08: Placeholder AssetLinks generated with no warning

**Severity:** MAJOR
**File:** `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt:229`

```kotlin
val placeholderFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"
```

AssetLinks always emit this zero-filled placeholder fingerprint. No
`logger.warn()` or similar mechanism alerts the developer that the file is a
placeholder needing replacement for release builds.

**Proposed fix:** Add `logger.warn("Generated placeholder AssetLinks for $appId — replace fingerprint for release builds")` in `generateAssetLinks()`.

---

### MODERATE

#### Mo-01: `copySharedResources` silently returns if `sourceRes` is missing

**Severity:** MODERATE
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:336`

```kotlin
val sourceRes = File(sourcePath, "res")
if (!sourceRes.isDirectory) return  // ← Silent exit
```

No log, no error. If `code/app/src/main/res/` doesn't exist, the generator
silently skips ALL shared resources. The generated module would lack color
resources, themes, XML configs, and default icons — a silent correctness failure.

**Proposed fix:** Replace `return` with `logger.error("Shared resource directory not found: $sourceRes; module will lack required resources")`.

---

#### Mo-02: `copyBrandingResources` silently returns on missing/unparseable icon

**Severity:** MODERATE
**File:** `plugin/src/main/java/app/webview/generator/AppGenerator.kt:360-368`

```kotlin
if (iconPath.isNullOrEmpty()) return
...
if (!iconFile.isFile) return
...
if (originalImage == null) return
```

Three silent return paths. If the icon is missing or unparseable, no log
message indicates a fallback was used. The manifest (generated by
`ManifestGenerator`) references the icon file's name as `@mipmap/${iconName}`.
If branding copy was skipped, the manifest points to a non-existent resource.

**Proposed fix:** Each `return` path should emit `logger.warn(...)` with
context.

---

#### Mo-03: Bootstrap's `tasks.configureEach { dependsOn(":generateWebViewApps") }` is overly broad

**Severity:** MODERATE
**Files:** `settings.gradle.kts:72-76` AND `AppGenerator.kt:80-84`

```kotlin
tasks.configureEach {
    if (name !in listOf("generateWebViewApps", "pluginJar")) {
        dependsOn(":generateWebViewApps")
    }
}
```

This means `:generated:exampleapp-i:lint`, `:generated:exampleapp-i:test`,
`:generated:exampleapp-i:help` — **all** tasks — depend on `:generateWebViewApps`.
After the first generation, regeneration is idempotent, but adding this
dependency to *every* task adds unnecessary overhead to innocuous operations
like `:help`.

**Proposed fix:** Restrict to `tasks.withType<AbstractArchiveTask>()` — only
artifacts that consume the generated source tree need the dependency.

---

#### Mo-04: AndroidManifest uses invalid `android:fullBackupContent` attribute

**Severity:** MODERATE
**File:** `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt:58`

```xml
android:fullBackupContent="@xml/data_extraction_rules"
android:dataExtractionRules="@xml/data_extraction_rules"
```

AGENTS.md notes: *"android:fullBackupContent="false" is invalid at AGP 9"*.
The generated manifest includes `android:fullBackupContent` which AGP 9 rejects.
The correct attribute is `android:dataExtractionRules` alone. Both attributes
in the manifest are redundant; the former is invalid.

**Proposed fix:** Remove `android:fullBackupContent="@xml/data_extraction_rules"` from the manifest template. Retain only `android:dataExtractionRules`.

---

#### Mo-05: Bootstrap writes file during config phase; inline overwrites during execution phase

**Severity:** MODERATE
**Files:** `settings.gradle.kts` (bootstrap) + `AppGenerator.kt` (inline)

The dual-write pattern creates a stale configuration window of exactly one
build cycle. The bootstrap is parsed at config time. The inline version
overwrites at execution time. Gradle never re-parses in the same build.

This is partially unavoidable (Gradle's evaluation model requires a
`build.gradle.kts` to exist at settings-evaluation time for dynamically
included subprojects). However, the bootstrap should be *minimally correct*
enough that the stale window produces no observable difference.

**Proposed fix (mitigation):** Ensure bootstrap and inline are byte-for-byte
identical for all values that affect compilation. The dual-template-sync rule
(ADR-0005) already exists; add automated regression tests that compare the two
outputs.

---

## Decision Matrix

| ID  | Severity | First-run only? | All runs? | Fix effort | Priority |
|-----|----------|:---------------:|:---------:|:----------:|:--------:|
| C-01 | Critical | No | **Yes** | Trivial (2 lines) | **P0** |
| C-02 | Critical | **Yes** | No | Low (Regex + interpolation) | **P0** |
| C-03 | Critical | **Yes** | No | Trivial (1 line) | **P0** |
| M-01 | Major | **Yes** | Yes | Low (delete .bak + filter) | P1 |
| M-02 | Major | No | Yes | Trivial (delete dead code) | P1 |
| M-03 | Major | **Yes** | Yes | Low (delete from bootstrap) | P1 |
| M-04 | Major | **Yes** | Yes | Low (skip mipmaps) | P2 |
| M-05 | Major | **Yes** | Yes | Low (extension filter) | P1 |
| M-06 | Major | **Yes** | Yes | Low (handle files) | P2 |
| M-07 | Major | **Yes** | No | Trivial (add warn) | P2 |
| M-08 | Major | **Yes** | Yes | Trivial (add warn) | P2 |
| Mo-01 | Moderate | **Yes** | Yes | Trivial (add log) | P2 |
| Mo-02 | Moderate | **Yes** | Yes | Trivial (add log) | P2 |
| Mo-03 | Moderate | **Yes** | Yes | Low (narrow filter) | P2 |
| Mo-04 | Moderate | **Yes** | Yes | Trivial (delete attribute) | P1 |
| Mo-05 | Moderate | **Yes** | No | Medium (test harness) | P2 |

## Implementation Plan

### Phase 1 — P0: Critical correctness fixes (one commit each)

**Commit 1:** `fix(generation): fix subproject filter predicate in aggregated tasks`
  - `WebViewifyPlugin.kt:194` — Change `it.projectDir.name.startsWith("generated_")` to `it.path.startsWith(":generated:")`
  - `WebViewifyPlugin.kt:244` — Same fix
  - Add assertions in `AggregatedTaskTest.kt` that verify the predicate matches known slugs

**Commit 2:** `fix(generation): read versionCode/versionName from config in bootstrap stub`
  - `settings.gradle.kts` — Add `readAppMetadataFromConfig` helper; interpolate `versionCode` and `versionName` into bootstrap template
  - Verify each config's `versionCode` renders correctly

**Commit 3:** `fix(generation): add libs.androidx.activity to bootstrap dependency list`
  - `settings.gradle.kts` — Add `implementation(libs.androidx.activity)` to bootstrap dependency block
  - Closes ADR-0005's dual-template-sync tracking item

### Phase 2 — P1: Major fixes

**Commit 4:** `chore(generation): delete stale WebViewConfig.kt.bak and add extension filter`
  - Delete `code/app/src/main/java/app/webview/config/WebViewConfig.kt.bak`
  - `AppGenerator.kt` — Guard `copyDirectoryRecursive` with `.kt` extension check in `copySourceFiles` context

**Commit 5:** `refactor(generation): remove dead template-build.gradle.kts resource path`
  - `AppGenerator.kt:50-64` — Remove `getResourceAsStream` block; keep only `generateBuildGradleInline`

**Commit 6:** `refactor(generation): remove duplicate cleanBeforeAssemble from bootstrap`
  - `settings.gradle.kts` — Delete lines 78-92; the inline version is authoritative

**Commit 7:** `fix(generation): remove invalid fullBackupContent from generated manifest`
  - `ManifestGenerator.kt:58` — Remove `android:fullBackupContent="@xml/data_extraction_rules"`

### Phase 3 — P2: Hardening

**Commit 8:** `fix(generation): add guard logging for missing resources and branding`
  - `AppGenerator.kt` — All three silent `return` paths in `copySharedResources`, `copyBrandingResources` emit `logger.warn(...)`
  - Closes Mo-01, Mo-02, M-08

**Commit 9:** `fix(generation): narrow tasks.configureEach dependency to archive tasks`
  - `settings.gradle.kts`, `AppGenerator.kt` — Replace blanket `tasks.configureEach` with `tasks.withType<AbstractArchiveTask>()`
  - Closes Mo-03

**Commit 10:** `fix(generation): warn in verifyConnectionContainment when generated/ is absent`
  - `WebViewifyPlugin.kt:78` — Add `logger.warn` for empty/missing `generated/`
  - Closes M-07

## Consequences

### Positive

- **First-run builds produce correct output.** The combination of C-02 and C-03
  closes the primary first-run correctness gap: bootstrap → inline mismatch on
  version metadata and dependency set. First-run `assembleDebug` succeeds without
  a manual `generateWebViewApps` step.

- **Aggregated tasks actually work.** C-01 restores `assembleAll...`,
  `bundleAll...`, and `cleanAll...` to functional tasks that discover their
  targets.

- **Source tree hygiene.** M-01/M-05 prevent the source tree from infecting
  generated modules with stale or non-source files. The `.bak` file is removed,
  and the copy function is hardened against future pollution.

- **Dead code removed.** M-03 eliminates the dual-template sync maintenance
  burden documented in ADR-0005. The inline generator is the sole source of
  truth for `build.gradle.kts` content.

- **Operator awareness.** Mo-01/Mo-02/M-08 add logging at the point of
  failure, so developers see *why* resources are missing rather than encountering
  silent AAPT2/AGP errors deep in the build.

### Negative

- **Bootstrap no longer provides `cleanBeforeAssemble` on first-run.** After
  M-03's fix, the first-run Gradle config sees no `cleanBeforeAssemble` task in
  the bootstrap. The task is registered by the inline version during
  `:generateWebViewApps` execution. This is benign because the bootstrap stub
  has no `assembleDebug` task to wire against (it's a Gradle stub, not a full
  Android project until `generateWebViewApps` runs).

- **`it.path.startsWith(":generated:")` is more specific than the broken
  predicate.** If the project structure changes (e.g., a different parent
  directory), the filter would need updating. This is preferable to the current
  always-false state but is worth noting in future refactoring.

## Test Strategy

### Unit tests for predicate fix (C-01)
Add assertions to a new `AggregatedTaskTest.kt`:
- Given subproject paths `:generated:exampleapp-i`, ` :generated:exampleweb`,
  `:code:app`, `:plugin`, verify the predicate correctly selects only the
  `:generated:*` projects.

### Property tests for bootstrap parity (C-02, C-03, Mo-05)
A new Gradle-integration-style test (`BootstrapParityTest.kt`):
- For each `apps/<slug>/config.yaml`, read `versionCode`, `versionName` and
  `applicationId`.
- Call `bootstrapGeneratedBuildFile(...)` and parse the resulting
  `build.gradle.kts`.
- Assert that the parsed `versionCode`, `versionName`, `applicationId`, and
  dependency list match the inline template's output for the same config.

### Integration test for first-run build (C-02, C-03)
A smoke test that runs on CI:
```bash
rm -rf generated/
./gradlew :generated:exampleapp-i:assembleDebug --no-daemon
```
Verify that the build succeeds without a prior `generateWebViewApps` step,
and that the APK's version code/version name match the config.

## References

- **ADR-0001** — Secure Android WebView Template Apps (security constraints)
- **ADR-0005** — Stub build.gradle.kts for Generated Modules (bootstrap
  mechanism; dual-template-sync risk)
- **ADR-0006** — Remove Custom Tabs / Deep Links (connection containment)
- **ADR-0010** — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21
  (AGP-9 manifest attribute changes)
- **Android AGP 9 release notes** — `android:fullBackupContent` deprecation
- **AGENTS.md** — Dual-template sync warning, `android:fullBackupContent`
  invalidity, `onRenderProcessGone` handling
