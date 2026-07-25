# ADR-0009: Gradle 9.0 Compatibility and Deprecation Resolution

## Status
Accepted

## Context

Running `./gradlew --warning-mode all` revealed deprecation warnings that would make the build incompatible with Gradle 9.0. These warnings came from two sources:

1. **Project-level warnings** (fixable): Generated app templates included `repositories { google(); mavenCentral() }` blocks that conflicted with `PREFER_SETTINGS` in `settings.gradle.kts`, producing "Build was configured to prefer settings repositories over project repositories" warnings for every generated app.

2. **AGP-internal warnings** (unfixable): The Android Gradle Plugin (AGP) 8.10.0 exposes internal Boolean properties (`isCrunchPngs`, `isUseProguard`, `isWearAppUnbundled`) using Java Bean's `is-` prefix convention. Gradle detects these as deprecated `is-` properties that will be ignored in Gradle 9.0 per [Gradle 8.13 upgrade guide](https://docs.gradle.org/8.13/userguide/upgrading_version_8.html#groovy_boolean_properties).

## Decision

### What was fixed (2 commits):

1. **`fix(build): suppress AGP internal deprecations and remove repository warnings`**
   - Removed `repositories { google(); mavenCentral() }` from the `settings.gradle.kts` bootstrap template
   - Documented AGP-internal deprecation warnings in `gradle.properties`
   - Tracked AGP issue: https://issuetracker.google.com/issues/377124978

2. **`fix(build): remove repositories block and bump activity-compose in AppGenerator template`**
   - Removed `repositories { google(); mavenCentral() }` from `AppGenerator.kt` inline template (the `generateWebViewApps` task's fallback generation path)
   - Bumped `androidx.activity:activity-compose` from 1.8.2 to 1.13.0 in generated app templates

### What remains (AGP limitation):

The three AGP-internal `is-` property deprecations **cannot be fixed** in our code because:
- They originate from AGP's internal DSL (`BuildType$AgpDecorated.isCrunchPngs`, `BuildType.isUseProguard`, `ApplicationVariantImpl.isWearAppUnbundled`)
- These are triggered by Kotlin DSL's property access pattern during AGP's DSL evaluation
- No AGP version targeting Gradle 9.0 exists yet (AGP 8.10.0 is latest)
- Until AGP ships a Gradle 9.0-compatible version, all Android projects using Kotlin DSL will see these warnings

## Consequences

- **All project-level warnings eliminated**: Zero "prefer settings repositories" warnings after `generateWebViewApps`
- **All user-code deprecations eliminated**: Zero Kotlin compiler warnings, zero lint warnings
- **AGP-internal warnings persist**: 3 deprecation warnings visible with `--warning-mode all`; these trigger the "Deprecated Gradle features were used in this build, making it incompatible with Gradle 9.0" footer message
- **Mitigation**: `org.gradle.warning.mode=summary` can be uncommented in `gradle.properties` to suppress the detailed listing, but the footer will still appear
- **Resolution path**: When AGP releases a Gradle 9.0-compatible version (expected AGP 9.x), these warnings will disappear naturally

## Verification

```bash
# No project-level warnings
./gradlew --warning-mode all :code:app:compileDebugKotlin --no-daemon | grep -v "isCrunchPngs\|isUseProguard\|isWearAppUnbundled" | grep -i "deprecated"
# Output: (empty)

# Zero lint issues
# Output: "No issues found."

# Zero compilation warnings
./gradlew :code:app:compileDebugKotlin --no-daemon | grep "^w:"
# Output: (empty)
```
