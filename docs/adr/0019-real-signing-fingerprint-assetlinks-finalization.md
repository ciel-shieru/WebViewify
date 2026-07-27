# ADR-0019: Real Signing-Fingerprint `assetlinks.json` Finalization (F-18)

## Status

Accepted

## Date

2026-07-28

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
records finding **F-18** (MEDIUM):

> **F-18** — `assetlinks.json` ships with all-zeros placeholder
> fingerprint. `WebViewifyPlugin.kt:229` hardcodes
> `placeholderFingerprint = "00:00:..."` and passes it to
> `DigitalAssetLinksGenerator`. ADR-0002 flagged this; it remains.
> The published `assetlinks.json` is therefore useless until
> manually edited.

The audit's §"Recommended Remediation Order" places this fix at
**step 7** — *"dependency refresh + assetlinks fingerprint"* —
adjacent to F-15 and F-16 (the dependency-refresh pair, both closed
by ADR-0010). With F-15/F-16 closed, F-18 is the sole remaining
Step-7 finding, and it gets its own ADR because — unlike F-15/F-16
which were toolchain-bump side-effects — F-18 is a release-pipeline
and signing-ceremony change, not a build-tool change.

### Current state

`plugin/src/main/java/app/webview/plugin/WebViewifyPlugin.kt` line
229:

```kotlin
val placeholderFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"
val assetLinks = DigitalAssetLinksGenerator(
    config.app.applicationId,
    placeholderFingerprint,
).generate()
```

The generator emits:

```json
[{
  "relation": ["delegate_permission/common.handle_all_urls"],
  "target": {
    "namespace": "android_app",
    "package_name": "app.webview.<slug>",
    "sha256_cert_fingerprints": ["00:00:..."]
  }
}]
```

into `generated/<slug>/build/assetlinks/assetlinks.json`.

### Why this matters

ADR-0001's contract is:

> *"The generated `assetlinks.json` must use the release signing
> certificate fingerprint that the website will verify."*

The `assetlinks.json` is the host-side half of the Android App Links
contract: the website publishes it at
`https://<site>/.well-known/assetlinks.json`, and Android verifies
the installed app's signing-cert SHA-256 against the
`sha256_cert_fingerprints` array on install. An all-zeros placeholder
never matches a real signing cert, so the file is inert. Any future
feature that relies on the asset-links verification — passkey
relying-party association (ADR-0011/ADR-0016), App Links deep
linking (out of scope per ADR-0006, but the `assetlinks.json` file
itself remains a documented ADR-0001 output) — is broken until the
real fingerprint is supplied.

### Mitigating context

- ADR-0006 explicitly removed the `autoVerify` / `BROWSABLE` /
  `ACTION_VIEW` intent filters from `MainActivity`, so the
  `assetlinks.json` is not used by Android's App-Links verifier at
  install time today. The "inert placeholder" is therefore *not a
  security vulnerability* in the current code — it's a
  deliverable-quality gap: ADR-0001 promises a real fingerprint
  in the release artifact, and the project ships the placeholder.
- The passkey relying-party association (ADR-0011 fixed the latent
  `return` bug; ADR-0016 wires the manager; ADR-0017's
  `validatePasskeysCertAvailable` rule blocks a passkey-enabled
  release build without a keystore) makes the `assetlinks.json`
  real-fingerprint a *functional* prerequisite the moment
  `passkeys.enabled: true` ships in any config.
- None of the 10 current configs enables passkeys, so F-18 is
  latent today — same mitigation as F-09. But it is on the critical
  path for the F-09 wire-up (ADR-0016) and the F-19 validator
  (ADR-0017), which are both preconditions for any shipping
  passkey-enabled app.

### Prior ADRs that this builds on

- **ADR-0001** documents the `assetlinks.json` real-fingerprint
  contract and the *"The generated `assetlinks.json` must use the
  release signing certificate fingerprint that the website will
  verify"* invariant.
- **ADR-0002** first flagged the placeholder and recorded it as a
  release-pipeline TODO; ADR-0019 closes that TODO with a build-time
  finalization task.
- **ADR-0003** documents the build-pipeline / signing pipeline;
  ADR-0019 adds a `finalizeAssetLinks` task to that pipeline.
- **ADR-0017** adds `validatePasskeysCertAvailable`, which fails a
  passkey-enabled release build if no real keystore is available.
  ADR-0019 is the runtime half that makes that validator
  meaningful: together the two ADRs guarantee a passkey-enabled
  release cannot ship with the placeholder.

## Decision

Add a `finalizeAssetLinks` Gradle task — registered by the
`WebViewifyPlugin` per generated `<slug>` module — that depends on
`assembleRelease` and regenerates `assetlinks.json` with the
**real** signing-cert SHA-256 fingerprint read from the configured
keystore. For debug builds, emit a debug-fingerprint
`assetlinks.json` to a separate path so dev installs verify
against the debug keystore.

### 1. `finalizeAssetLinks` task

Register a new Gradle task on each generated module,
`finalizeAssetLinks<Slug>` (capitalized to follow Gradle's task-name
convention), with:

```kotlin
tasks.register("finalizeAssetLinks<Slug>") {
    dependsOn("assembleRelease")
    doLast {
        val apk = layout.buildDirectory.file(
            "outputs/apk/release/<slug>-release.apk"
        ).get().asFile
        require(apk.exists()) { "Release APK not found at ${apk.absolutePath}" }

        val fingerprint = readSigningCertSha256(apk)
        require(fingerprint != PLACEHOLDER_FINGERPRINT) {
            "Computed fingerprint is the placeholder; keystore is not configured."
        }

        val assetLinksJson = DigitalAssetLinksGenerator(
            config.app.applicationId,
            fingerprint,
        ).generate()
        val outDir = layout.buildDirectory.dir("assetlinks/release").get()
        outDir.asFile.mkdirs()
        File(outDir.asFile, "assetlinks.json").writeText(assetLinksJson)
    }
}
```

The task types are deliberately minimal — `doLast` over a custom
`DefaultTask` class — because the plugin already emits tasks in
this style and the added indirection of a custom task class is not
warranted for a single output JSON.

### 2. Reading the signing-cert SHA-256 from the produced APK

Two equivalent paths; the task picks whichever is cheaper on the
host:

- **`apksigner verify --print-certs <apk>`** — parses the APK's
  v2/v3 signing block and prints the signer cert SHA-256. This
  is the *post-APK-package* read, so it reflects what Android
  actually verifies. Requires `ANDROID_HOME/build-tools/37.0.0/apksigner`
  (pinned per ADR-0008's build-tools pin).
- **`keytool -printcert -jarfile <apk>`** — JDK-shipped
  (`JAVA_HOME/bin/keytool`, Temurin 21 per ADR-0010's toolchain
  pin). Slower than `apksigner` but does not require the build-tools
  path; useful for environments where the build-tools are not on
  `PATH`.

The task prefers `apksigner` (faster and reflects the v2/v3
signing block) and falls back to `keytool` if `apksigner` is
unavailable. Both produce a colon-separated SHA-256 hex string
in the `ab:cd:...:12` form that `assetlinks.json` expects.

The fingerprint parsing is a regex extract keyed on the known
output format of `apksigner verify --print-certs`:

```
Signer #1 certificate DN: ...
SHA-256 digest: ab:cd:...:12
```

The regex is unit-tested against fixture output (see Test Strategy).

### 3. Debug-build path — separate-fingerprint `assetlinks.json`

For `assembleDebug`, the debug keystore is the inherent signing
identity. Add a parallel task `finalizeAssetLinksDebug<Slug>` that
depends on `assembleDebug` and writes the debug-fingerprint
`assetlinks.json` to `build/assetlinks/debug/assetlinks.json`. The
debug path is for dev installs only — the file is *not* published
to the website (only the release path is). The debug task fails
soft: if the debug fingerprint matches the placeholder (e.g., the
debug keystore is missing — possible in some CI configurations
that ship custom keystores only for release), it logs a warning
and emits the placeholder, because the debug `assetlinks.json` is
not security-relevant.

### 4. `PLACEHOLDER_FINGERPRINT` guard

Define `PLACEHOLDER_FINGERPRINT` as a plugin-level constant (move
the hardcoded `"00:00:..."` from the inline use at line 229 into
a named `companion object` val) so both the generator's placeholder
fallback (used at generation time, before `assembleRelease` runs)
and the `finalizeAssetLinks` task's guard can reference it. The
task's `require(fingerprint != PLACEHOLDER_FINGERPRINT)` makes a
release build hard-fail if the underlying keystore is missing or
produces the placeholder — this is the runtime half of
ADR-0017's `validatePasskeysCertAvailable` validation rule, which
is the *validation-time* half.

### 5. Per-config `assetlinks.json` location + CI integration

The release `assetlinks.json` is emitted to
`generated/<slug>/build/assetlinks/release/assetlinks.json`. This
is the file the release ceremony uploads to
`https://<site>/.well-known/assetlinks.json` as the last step of
generating a new release per `scripts/ci/build-release.sh`. Update
`scripts/ci/build-release.sh` to:

1. Run `./gradlew :generated:<slug>:assembleRelease` (existing).
2. Run `./gradlew :generated:<slug>:finalizeAssetLinks<Slug>` (new).
3. Assert the produced `assetlinks.json` does not contain
   `00:00:00:00` (a sentinel substring — see Test Strategy).
4. Print the path to the release `assetlinks.json` for the
   operator to upload.

### 6. ADR-0001 / ADR-0003 doc refresh

- ADR-0001's *"assetlinks.json"* contract block gets a paragraph
  pointing at `finalizeAssetLinks<Slug>` as the production path
  and noting that the placeholder is retained only as a generation-time
  sentinel.
- ADR-0003's build-pipeline flow diagram gets a `finalizeAssetLinks`
  step downstream of `assembleRelease`.

## Test Strategy

### Unit tests — `plugin/src/test/` (JVM)

- **`AssetLinksFinalizationTest.kt`** (new): Constructs a stub
  `WebViewifyPlugin` task graph with a fixture keystore-shaped file
  in `plugin/src/test/resources/`. Cases:

  - **`realFingerprint` case**: feed a real SHA-256 fingerprint
    (fixture), run `finalizeAssetLinks`, assert the produced
    `assetlinks.json`'s `sha256_cert_fingerprints[0]` equals the
    fixture fingerprint (not `00:00:...`).
  - **`placeholderRejectedOnRelease` case**: feed a missing
    keystore + a produced APK with a placeholder signature, assert
    `finalizeAssetLinks` throws with the
    *"Computed fingerprint is the placeholder"* message.
  - **`debugTaskAllowsPlaceholder` case**: feed a missing debug
    keystore, run `finalizeAssetLinksDebug<Slug>`, assert the task
    emits the placeholder `assetlinks.json` under
    `build/assetlinks/debug/` and logs the warning (regression
    guard for the debug-soft-fail decision).
  - **`fingerprintParseRegex` case**: feed fixture `apksigner`
    output strings, assert the regex extracts the correct SHA-256.
  - **`keytoolFallback` case**: feed fixture `keytool` output
    strings (no `apksigner` available), assert the same
    fingerprint extraction succeeds.

- **`DigitalAssetLinksGeneratorTest.kt`** (extend): assert the
  generator's JSON output for a real fingerprint is non-equal to
  its output for `PLACEHOLDER_FINGERPRINT`, and that the JSON
  validates against the asset-links JSON schema (a
  `org.json.JSONObject` parse in the test plus a structural
  assertion on `relation`, `target.namespace`, `target.package_name`,
  `target.sha256_cert_fingerprints`).

### Integration test — `scripts/ci/build-release.sh` extension

- Extend `scripts/ci/build-release.sh` with the
  `finalizeAssetLinks<Slug>` invocation + the `assertNotContains`
  sentinel check. The integration test is a CI-only smoke job that
  runs on a release-tagged build and verifies:

  - `generated/<slug>/build/assetlinks/release/assetlinks.json`
    exists.
  - The file does **not** contain the sentinel `00:00:00:00`
    substring.
  - The file is valid JSON.
  - The `sha256_cert_fingerprints[0]` field matches the keystore's
    cert SHA-256 (re-extracted via `keytool` from the same
    keystore for cross-validation).

### Instrumentation test — `code/app/src/androidTest/`

This finding does *not* add an instrumentation test directly. The
release-pipeline integration test above is the primary guard.
However, the existing `ManifestSecurityTest` (per ADR-0010) is
extended in the ADR-0017 commit to assert the merged production
manifest references `@xml/data_extraction_rules` and does not carry
`android:fullBackupContent="false"` — both ADR-0010 closures —
and the release `assetlinks.json` content is *not* asserted at the
androidTest layer (it is a build artifact, not a runtime one).

## Consequences

### Positive

- **F-18 closed.** The release `assetlinks.json` carries the real
  signing-cert SHA-256, matching ADR-0001's contract. The
  placeholder survives only as a debug-build soft-fail and as a
  release-build assertion guard.
- **Paired with ADR-0017's `validatePasskeysCertAvailable`.** A
  passkey-enabled release build now *both* validates at config
  time (keystore present) *and* finalizes at build time (real
  fingerprint in `assetlinks.json`). The two together make the
  placeholder impossible to ship in a passkey-enabled release.
- **CI ceremony is enforced.** `scripts/ci/build-release.sh` runs
  `finalizeAssetLinks<Slug>` and asserts the sentinel is absent,
  so an operator cannot accidentally upload the placeholder to the
  website.
- **No behaviour change for shipping apps.** `assetlinks.json` is
  not used by the App-Links verifier today (ADR-0006 removed the
  `/BROWSABLE` intent filters), so the real fingerprint
  finalization is a deliverable-quality fix, not a runtime
  behaviour fix. The fix activates correctly only when
  `passkeys.enabled: true` (ADR-0016) is shipped, which is the
  current planned future use.

### Negative

- **`assembleRelease` now hard-requires a keystore.** This is
  already the release-build contract per ADR-0003 (a release build
  is signed), but ADR-0019 makes the contract *enforced*:
  `finalizeAssetLinks<Slug>` throws if the keystore is missing. CI
  jobs that previously produced an unsigned release APK + the
  placeholder `assetlinks.json` (a wrong-but-not-failing
  posture) now fail loudly if the keystore is not configured. The
  release-build documentation in `scripts/ci/build-release.sh` is
  updated to make this an explicit checklist item.
- **`apksigner` / `keytool` dependency.** The task requires either
  the build-tools `apksigner` (pinned per ADR-0008) or the JDK's
  `keytool` (pinned per ADR-0010's Temurin 21). Both are already
  pinned in the toolchain; the task's fallback path robustifies
  against single-environment absence.
- **Per-slug task name instance.** `finalizeAssetLinks<Slug>` (one
  per generated module) adds task-name surface; the audit's
  `verifyConnectionContainment` task check is **not** extended to
  assert the task exists (the audit's static-analysis guard scope
  is MainActivity-level, not release-pipeline-level). A future
  `verifyReleasePipeline` Gradle task could assert
  `finalizeAssetLinks*` is registered for every `generated/<slug>`;
  out of scope for ADR-0019.
- **Debug-only soft-fail.** The debug task emitting the placeholder
  is a deliberate UX affordance for dev installs. A future
  change that flips the debug path to hard-fail would require a
  separate ADR (the debug keystore's absence on some CI runners is
  legitimate).

## Follow-Up Work

The following are explicitly out of scope of ADR-0019 but are
tracked here so ADR-0019 readers can find the downstream work:

- **ADR-0017** — `validatePasskeysCertAvailable` is the
  validation-time half of this fix; the two together guarantee a
  passkey-enabled release cannot ship with the placeholder. They
  ship together or in sequence (ADR-0017 first; ADR-0019 is the
  runtime enabler).
- **ADR-0016** — Passkey/Push/UserData runtime wiring. The
  real-fingerprint `assetlinks.json` is the host-side half of the
  relying-party association that ADR-0016's passkey wire-up depends
  on for a real-world passkey flow (the framework `CredentialManager`
  relies on the asset-links association for relying-party origin
  binding, per ADR-0001).
- **`verifyReleasePipeline` future task.** A Gradle task that
  asserts (a) `finalizeAssetLinks<Slug>` is registered for every
  `generated/<slug>`, (b) the release `assetlinks.json` exists and
  does not contain the sentinel, and (c)
  `validatePasskeysCertAvailable` (F-19) was exercised for every
  passkey-enabled config in the current build. This becomes a
  Step-8-style release-gate hardening once F-21's baseline-profile
  release gate (ADR-0018) is also in place. Out of scope here.
- **Asset-links JSON schema validation.** The unit tests parse
  the JSON with `org.json.JSONObject` and assert structural
  fields; a strict schema-validation (against the
  `digitalassetlinks.schema.json` published by Google) is a
  defence-in-depth that a future ADR could add. Out of scope.

## Implementation Plan

Each step is an atomic Conventional Commit. Per the session
instruction, ADR-0019 is committed **without** the code changes;
the code changes ship in a subsequent PR (which may bundle
ADR-0017's validator passkey-cert rule as its paired change). The
plan below records the commits that the follow-up PR will produce.

1. **This ADR** — `docs(adr): add ADR-0019 — real signing-fingerprint assetlinks.json finalization (F-18)`.
   Status: `Accepted`. Committed now.
2. *(Deferred to follow-up PR.)*
3. **Plugin task registration** — `feat(plugin): add finalizeAssetLinks<Slug> task per ADR-0019 (F-18)`.
   Touches `plugin/src/main/java/app/webview/plugin/WebViewifyPlugin.kt`
   (move `PLACEHOLDER_FINGERPRINT` to companion object; register
   `finalizeAssetLinks<Slug>` and `finalizeAssetLinksDebug<Slug>`
   tasks; add `apksigner` / `keytool` fingerprint-extraction
   helpers).
4. **CI script** — `ci: extend build-release.sh with finalizeAssetLinks + sentinel assertion per ADR-0019 (F-18)`.
   Touches `scripts/ci/build-release.sh`.
5. **Unit tests** — `test(plugin): add AssetLinksFinalizationTest + extend DigitalAssetLinksGeneratorTest per ADR-0019`.
   Adds `plugin/src/test/java/app/webview/plugin/AssetLinksFinalizationTest.kt`
   and extends
   `plugin/src/test/java/app/webview/generator/DigitalAssetLinksGeneratorTest.kt`.
6. **ADR-0001 / ADR-0003 doc refresh** — `docs(adr): record finalizeAssetLinks release-pipeline step in ADR-0001/ADR-0003 per ADR-0019`.
7. **Audit-trail paperwork** — `docs(security): record ADR-0019 acceptance in the security audit's status matrix`.
   Updates `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
   flips F-18 from `[ ]` to `[x]` in the Developer Checklist's
   Medium section, appends a "Fix (2026-07-28, ADR-0019)" block
   under F-18's resolution, updates Appendix A's §12 row from
   PARTIAL to PASS, and updates the Status Summary table (MEDIUM
   open — one fewer; exact count depends on whether ADR-0016/
   0017/0018 ship in the same release cycle; ADR-0019 alone closes
   F-18, leaving F-09, F-10, F-11, F-17, F-19, F-21, F-22 still
   open if ADR-0019 ships first, or zero MEDIUM open if all four
   ADRs ship together).

The plugin task commits are verified by
`./gradlew :plugin:test --no-daemon` + a smoke
`./gradlew :generated:<slug>:finalizeAssetLinks<Slug> --dry-run`
(no actual release build in CI unit-test gate; the actual release
build runs in the release-tagged CI job only). A final full-gate
`./gradlew clean lint :code:app:test :plugin:test --no-daemon`
closes the bundle.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (*"The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify"*)
- ADR-0002 — Implementation Status and Deviations (first flagged the placeholder)
- ADR-0003 — Build Pipeline, Config Schema, Layout (signing pipeline + `scripts/ci/build-release.sh`; gets the `finalizeAssetLinks` step)
- ADR-0006 — Remove Custom Tabs, Deep Links, and Connection-Containment Audit (removed the `/BROWSABLE`/`autoVerify` intent filters, making `assetlinks.json` *not* used by App-Links verifier today — so F-18 is a deliverable-quality gap, not a security vulnerability in the current code)
- ADR-0008 — Adopt Android 17 (API 37) as the Baseline Target (build-tools 37.0.0 pin; `apksigner` is in `build-tools/37.0.0/`)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (Temurin 21 pin; `keytool` fallback is from this JDK)
- ADR-0011 — Resolve Open HIGH Audit Findings F-03/F-06/F-08 (fixed the passkey opt-in `return` bug that made passkeys safe to wire; downstream of ADR-0019 for a real-world flow)
- ADR-0016 — Passkey/Push/UserData Runtime Wiring (F-09) — `assetlinks.json`'s real fingerprint is the host-side half of the relying-party association ADR-0016's passkey wire-up depends on
- ADR-0017 — Honor Config Flags End-to-End and Complete ConfigValidator (F-19's `validatePasskeysCertAvailable` is the validation-time half paired with ADR-0019's runtime half)
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-18, Appendix A §12 status matrix row, Developer Checklist, §"Recommended Remediation Order" step 7)
- Android `assetlinks.json` spec — <https://developers.google.com/digital-asset-links/v1/getting-started>
- Android `apksigner verify --print-certs` — <https://developer.android.com/tools/apksigner>
- JDK `keytool -printcert` — <https://docs.oracle.com/en/java/javase/21/docs/specs/man/keytool.html>
- AGENTS.md rules: *"Always pin all software versions, including adding digests/hashes"*, *"Always use subagents to build code, but avoid parallelism with subagents"*, *"Security should always be the first consideration"*, *"Conventional Commits"*, *"`[SECURITY]` prefix for security-related changes"*.