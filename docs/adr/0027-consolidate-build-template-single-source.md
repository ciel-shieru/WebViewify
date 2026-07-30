# ADR-0027: Consolidate build.gradle.kts template to single source of truth

## Status

Proposed

## Date

2026-07-31

## Context

WebViewify maintains two independent templates that produce the `build.gradle.kts` file for each generated Android module under `generated/<slug>/`. The two templates serve different phases of Gradle's lifecycle:

1. **Bootstrap template** (`settings.gradle.kts`:`bootstrapGeneratedBuildFile()`, lines 90-250) — runs at settings-evaluation time. Gradle requires a parseable `build.gradle.kts` to exist before it can evaluate a subproject declared via `include("generated:$slug")`. The bootstrap creates this stub from an inline string literal embedded inside `settings.gradle.kts`.

2. **Inline template** (`plugin/.../generator/AppGenerator.kt`:`generateBuildGradleInline()`, lines 49-204) — runs during execution phase via the `:generateWebViewApps` task. This template replaces the bootstrap stub with the authoritative, config-aware build file after reading each app's `config.yaml`.

ADR-0005 identified the dual-template-sync risk as a known negative consequence:

> *If a new dependency is added to generated apps, it must be added to both `bootstrapGeneratedBuildFile()` in `settings.gradle.kts` and `generateBuildGradleInline()` in `AppGenerator.kt`.*

ADR-0005 proposed a future mitigation — *"consolidate the template into a single source of truth (e.g., a template file that both the stub and generator use)"* — but no implementation followed.

ADR-0014 ("First-Run Generation Audit") documented drift between the two templates and proposed fixes (Status: Proposed). Some of its findings have been corrected since the audit was written (e.g., the missing `libs.androidx.activity` dependency and hardcoded version metadata), but the structural hazard remains: two independently-maintained text blocks that must stay in sync.

### Current drift (verified against live code)

| Feature | Bootstrap (`settings.gradle.kts`) | Inline (`AppGenerator.kt`) | Impact |
|---|---|---|---|
| `tasks.configureEach { dependsOn(":generateWebViewApps") }` | Present (line 101), excludes `["cleanBeforeAssemble", "cleanApkName_${slug}"]` | **Absent** | Bootstrap wires extra dependencies that the inline version does not produce. First-run tasks carry stale wiring. |
| `keyAlias` in signing config | `System.getenv("KEY_ALIAS")` only | `System.getenv("KEY_ALIAS") ?: "${config.signing.keyAlias}"` | Inline provides config-driven fallback; bootstrap does not. |
| Proguard rules path | `"${rootDir.absolutePath}/code/app/proguard-rules.pro"` (rootDir = subproject dir, evaluated at configure time) | `"$proguardRules"` bound to `projectRoot.resolve("code/app/proguard-rules.pro").absolutePath` (fixed path, evaluated at generation time) | Functionally equivalent (both resolve to an absolute path to the repo's proguard file), but divergent representation increases maintenance cost. |
| Dependency ordering | `androidx.activity` listed with other AndroidX libs (line 224), after `lifecycle.runtime.ktx` | `androidx.activity` listed after `appcompat` (line 174), before `lifecycle.runtime.ktx` | No functional impact (Gradle is order-agnostic), but prevents byte-for-byte comparison. |

This drift is not currently causing build failures because Gradle never re-evaluates the bootstrap after the inline template overwrites it within the same build. But it makes code review error-prone: a developer adding a new dependency, build feature, or signing parameter to one template cannot mechanically verify they updated the other — there is no automated parity check, no shared artifact to reference, and no compiler-time guard.

### Constraints

- Gradle's evaluation model requires a `build.gradle.kts` to exist at settings-evaluation time for any dynamically included subproject. The bootstrap **cannot be eliminated**.
- `settings.gradle.kts` executes in a different classpath context from the plugin's compiled code. It cannot call plugin methods or access plugin resources.
- The template must be readable from both the settings evaluation context (pure Groovy/Kotlin DSL in `settings.gradle.kts`) and the plugin's compiled Kotlin code.

## Decision Drivers

- **Maintainability** — reduce the blast radius when modifying generated build files: a single edit should update both bootstrap and inline output.
- **Correctness** — eliminate the possibility of drift between bootstrap and generated output.
- **Verifiability** — enable automated testing that bootstrap output and inline output are identical for a given config.
- **No behavioral change** — the consolidation must not alter what gets built, how dependency resolution works, or any Gradle task wiring.

## Considered Options

| Option | Description |
|---|---|
| **A** | External template file (chosen) |
| **B** | Plugin-provided helper method + shared resource |
| **C** | Canonical inline in plugin, bootstrap generated at build time |
| **D** | Code-generation from code (DSL builder function) |

## Decision

We will consolidate the two templates into a single external template file that both the bootstrap and the inline generator read and interpolate.

## Rationale

### Why Option A (external template file)

Both `settings.gradle.kts` (settings-evaluation context) and `AppGenerator.kt` (plugin execution context) can read a file from the filesystem. The template lives at `templates/build.gradle.kts.template` at the repository root, accessible via a relative path from the settings file and a resolved path from `projectRoot` in the plugin.

Placeholder values are injected using `String.replace()` calls, which require no additional dependencies, no parsing engine, and work identically in both contexts:

- **Bootstrap**: `file("templates/build.gradle.kts.template").readText().replace("{{APP_ID}}", appId, ...)`
- **Plugin**: `projectRoot.resolve("templates/build.gradle.kts.template").readText().replace("{{APP_ID}}", appId, ...)`

The interpolation logic in both places is trivial (a handful of `replace()` calls) and mechanically verifiable — a parity test can run both interpolations against the same template and the same config, then compare output byte-for-byte.

### Why Option B (shared resource) was rejected

A `template-build.gradle.kts` file under `plugin/src/main/resources/` would be accessible only to compiled plugin code, not to `settings.gradle.kts`. The settings-evaluation context has no way to load JAR resources from an `includeBuild` plugin classpath. This option still leaves the bootstrap as an independent text block in `settings.gradle.kts`, perpetuating the dual-template problem.

ADR-0014 (M-02) already identified the `getResourceAsStream("/template-build.gradle.kts")` branch in `AppGenerator.kt` as dead code — no such resource file exists — and recommended removing it.

### Why Option C (bootstrap generated at build time) was rejected

Removing the bootstrap string entirely from `settings.gradle.kts` and having `:generateWebViewApps` create the stub before subproject inclusion would require running generation during settings evaluation. This violates Gradle's lifecycle: settings must evaluate before any task (including generation) runs. The circular dependency would break the build or require hacky workarounds like pre-emptively generating all stubs before Gradle starts.

### Why Option D (DSL builder function) was rejected

A Kotlin function that builds the build.gradle.kts content programmatically (e.g., using a string-builder with conditional blocks) provides no verifiable relationship between bootstrap and inline output — both would still be separate implementations producing text. It trades readability for no correctness gain and adds a dependency on the shared Kotlin module for settings evaluation.

## Consequences

### Positive

- **Single edit point** — modifying the generated build file (dependencies, build features, signing config, packaging rules) requires editing only the template file. Both bootstrap and inline inherit the change automatically.
- **Automated parity testing** — a `BootstrapParityTest` can run both interpolation paths against the same template and config, asserting byte-for-byte identity. Divergence becomes a test failure, not a latent build bug.
- **Easier code review** — the template is visually a build.gradle.kts file with readable placeholders, not a Kotlin string literal hidden inside a function.
- **Eliminates ADR-0005's tracked risk** — the dual-template-sync problem is structurally resolved rather than managed by convention.

### Negative

- **New file in the repository** — `templates/build.gradle.kts.template` is a new tracked artifact that contributors must know about. However, it is the authoritative source for generated build files, making it *more* discoverable than an inline template buried in plugin code.
- **Placeholder maintenance** — adding a new interpolated value requires updating both the template placeholder and both interpolation call sites. This is acceptable because the interpolation code at both call sites is mechanically identical (same `replace()` calls), and parity tests catch omissions.
- **Slight increase in settings evaluation cost** — the bootstrap reads a template file from disk instead of using an inline string. The cost is negligible (one file read, several string operations).

### Neutral or operational

- The bootstrap and inline templates will continue to have **one intentional difference**: the `keyAlias` fallback. The inline version uses `System.getenv("KEY_ALIAS") ?: config.signing.keyAlias` while the bootstrap lacks a config-driven fallback because the bootstrap runs before `config.yaml` is parsed in the plugin context. This will be handled by a `{{KEY_ALIAS_FALLBACK}}` placeholder: empty for bootstrap, `${config.signing.keyAlias}` for inline.
- The `tasks.configureEach { dependsOn(":generateWebViewApps") }` block exists only in the bootstrap because it is settings-level wiring that cannot appear inside a subproject's own `build.gradle.kts` (the subproject cannot depend on the root project's generation task from within its build file without creating a circular dependency). This will be handled by a `{{TASKS_DEPENDENCY_BLOCK}}` / `{{/TASKS_DEPENDENCY_BLOCK}}` conditional block that the bootstrap keeps and the inline version strips, or more simply, by wrapping it in a `{{GENERATE_DEPENDENCY}}` placeholder that is empty for inline.

## References

- **ADR-0005** — Stub `build.gradle.kts` for Generated Modules (dual-template-sync risk, mitigation proposal)
- **ADR-0014** — First-Run Generation Audit (documents template drift, C-03, Mo-05)
- **AGENTS.md** — Dual-template sync warning for generated modules
- `settings.gradle.kts:90-250` — Current bootstrap template
- `plugin/src/main/java/app/webview/generator/AppGenerator.kt:49-204` — Current inline template