# WebViewify — Agent Instructions

## Project Type
Kotlin/Gradle Android multi-project: shared WebView runtime template + Gradle plugin that generates one installable APK/AAB per `apps/<slug>/config.yaml`.

## Rules

- **Accuracy over speed** — Always prioritize correctness and thoroughness.
- **Version control** — Git-commit all verified, working changes. All commit messages must follow the Conventional Commits specification. Security-related changes must be clearly labelled as `[SECURITY]` in the commit message.
- **Building code** — Plan changes first, use subagents to analyze the current codebase, use web search/fetch to research, then use subagents to implement.
- **Stuck troubleshooting** — Use web search freely; compare and validate multiple search results before deciding on a solution.
- **Build failures** — Always clean all caches and `generated/` before retrying (`./gradlew clean` + remove `build/` and `generated/` directories).
- **ADR documentation** — Any new feature or security-related change (hardening, fixes, etc.) must be documented as part of an ADR in `docs/adr/`.

## ADR-0001 Objectives & Principles (Always Factor These In)

- **Secure, lightweight, and modern** — The app must prioritize security, minimal codebase + binary size, and modern APIs. Never use outdated or deprecated dependencies, libraries, or Android APIs. Remove any code that isn't necessary to fulfill documented ADR features or security hardening requirements.
- **One app per website** — Each `apps/<slug>/config.yaml` produces one installable Android app. Never build a multi-tenant app that switches sites at runtime.
- **Isolated WebView data** — Each generated app must have its own `applicationId` and app-private WebView data directory. No sharing of cookies, sessions, cache, or WebView profile data across generated apps.
- **Navigation policy** — WebView is not a browser. Only load URLs from configured `allowedOrigins`. Block `http://`, `file://`, `content://`, `data:`, `javascript:`, and unknown schemes by default. Handle `mailto:`, `tel:`, `sms:` only through explicit Android intents after allowlist validation.
- **No JavaScript-native bridges** — Never use `addJavascriptInterface`, `WebMessagePort`, `postWebMessage`, or `WebViewCompat.addWebMessageListener` unless a future ADR explicitly approves it.
- **Passkeys via Credential Manager** — Use AndroidX WebKit passkey support, not custom JavaScript bridges. Requires Digital Asset Links association between app identity and website identity.
- **Web Push over native push** — Prefer standards-based browser Web Push (exposed by WebView) over native FCM/UnifiedPush. Do not polyfill Push API, Notifications API, or service worker events via injected JavaScript.
- **Minimal permissions** — Default manifest includes only `INTERNET`. Camera, microphone, geolocation, notifications, and downloads are opt-in per app config. No analytics, ad SDKs, or tracking SDKs.
- **No third-party SDKs** — Never add tracking, analytics, or advertising dependencies to the template.
- **Deterministic artifacts** — Produce reproducible, CI-friendly APK/AAB outputs per generated app with proper signing and assetlinks.json generation.
- **Safe Browsing** — Enable Safe Browsing when supported by the WebView provider. Handle hits by navigating back to safety.
- **No shared user ID** — Never use `sharedUserId`. Keep each generated app single-process by default.
- **Opt-in features** — Push notifications, passkeys, app links, and native UI components are all opt-in via config, not enabled by default.

## Quick Commands

```bash
# Build a debug APK for one or more apps (e.g. exampleapp, exampleweb)
./gradlew :plugin:jar          # compile the generator plugin
./gradlew validateWebViewAppConfigs   # validate all apps/*/config.yaml
./gradlew generateWebViewApps          # produce generated/<slug>/ modules
./gradlew :generated:<slug>:assembleDebug   # build a specific app

# Unit tests
./gradlew test --no-daemon

# E2E instrumentation tests (requires connected device/emulator)
./gradlew connectedAndroidTest --no-daemon

# Lint
./gradlew lint --no-daemon
```

## Architecture

- **`code/app/`** — Hardened Kotlin Android WebView runtime (Jetpack Compose UI, `MainActivity.kt`). Security layers: `HardenedWebViewClient`, `HardenedWebChromeClient`, `OriginAllowlist`, `SafeBrowsingHelper`, `PasskeyManager`, `PushNotificationManager`.
- **`plugin/`** — Gradle plugin (`WebViewifyPlugin.kt`) that discovers `apps/*/config.yaml`, validates configs, and generates per-app Android modules under `generated/<slug>/`.
- **`apps/<slug>/`** — Config files. Each slug produces one Android app with a unique `applicationId` and isolated WebView data directory.

## Config Schema (`apps/<slug>/config.yaml`)

```yaml
app:
  name: ExampleApp
  applicationId: app.webview.exampleapp
  versionName: 1.0.0
  versionCode: 10000

site:
  startUrl: https://exampleapp.example.com/
  allowedOrigins: [https://exampleapp.example.com]
  allowedSchemes: [mailto, tel]

webView:
  javaScriptEnabled: true
  domStorageEnabled: true
  allowThirdPartyCookies: false
  # ... (see ADR-0001 for full schema)

passkeys:
  enabled: false
  relyingPartyId: null

pushNotifications:
  enabled: false
  mode: none   # none | web-push | native
```

## Known Security Gaps (from ADR-0002)

- **File chooser always denied** — `enableDownloads` config option never wired through.
- **Missing wildcard host validation** — `ConfigValidator.kt` does not reject broad wildcards.
- **Push notification validation incomplete** — no check that `pushNotifications.enabled` requires `notifications` permission.
- **Passkey cert validation missing** — `validatePasskeysEnabled` only checks `relyingPartyId`.
- **Hardcoded placeholder fingerprint** in `DigitalAssetLinksGenerator` (not real signing certs).
- **Permission mapping uses URI schemes** instead of Android permission strings.
- **Dead code**: `setDataDirectorySuffix()` and `disableWebView()` exist but are never called.
- **Logging sensitive data** (URLs, origins) via `Log.d`/`Log.w`.

## Environment

- Java 17 (configured via `.mise.toml`, `ANDROID_HOME` set to `/path/to/user/.android-sdk`)
- `gradle/libs.versions.toml` — version catalog with all dependency versions.

