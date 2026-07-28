# ADR 0001: Secure Lightweight Android WebView Template Apps

Status: Proposed

Date: 2026-06-15

## Context

We need a reusable Android template that can package a configured website as a native Android app while keeping the app lightweight and secure. Each configured website should produce its own installable APK or AAB, with a unique Android application ID and independent persistent WebView state.

Persistent site data includes cookies, session cookies, local storage, IndexedDB, Cache API data, service worker state, HTTP cache, and related WebView-managed state. This data must be stored under the generated app's private app data directory and must not be shared with other generated WebView apps.

The template must support Android-native passkeys for WebAuthn where the website and Android WebView provider support it.

The intended repository abstraction is:

```text
repo/
  .mise.toml
  .github/
    workflows/
  .ci/
  code/
    app/
  apps/
    exampleapp/
      config.yaml
    exampleweb/
      config.yaml
```

Example `config.yaml`:

```yaml
# apps/exampleapp/config.yaml
app:
  name: ExampleApp
  applicationId: app.webview.exampleweb
  versionName: 1.0.1
  versionCode: 10001

site:
  startUrl: https://exampleapp.example.com/
  allowedOrigins:
    - https://exampleapp.example.com
    - https://cdn.exampleapp.example.com

webView:
  javaScriptEnabled: true
  domStorageEnabled: true
  databaseEnabled: true
  enableDownloads: false
  allowFileAccess: false
  allowContentAccess: false
  mixedContentMode: never
  safeBrowsing: true
  allowThirdPartyCookies: false

passkeys:
  enabled: true
  relyingPartyId: exampleapp.example.com
```

Running the build should produce one native Android app output per `apps/<slug>/config.yaml`, for example a ExampleApp from `apps/exampleapp/config.yaml` and a ExampleWeb app from `apps/exampleweb/config.yaml`.

## Goals

- Generate a separately installable Android app per configured website.
- Use Android's app sandbox as the primary isolation boundary between generated apps.
- Keep native code and dependencies minimal.
- Persist WebView site data inside app-private storage.
- Prevent WebView state from being shared across generated apps.
- Restrict top-level navigation to the configured website and explicitly allowed support origins.
- Support Android-native passkeys through Credential Manager and AndroidX WebKit where available.
- Support standards-based Web Push where the installed Android WebView provider exposes the required Push API, Notifications API, Service Worker, and background delivery behavior.
- Produce deterministic, CI-friendly APK or AAB artifacts for every configured app.

## Non-Goals

- Building a general-purpose browser.
- Sharing logins, cookies, cache, or WebView profile data across generated apps.
- Bypassing website terms, bot protections, content restrictions, DRM restrictions, or passkey domain ownership requirements.
- Providing passkeys for a third-party website that does not publish the required Digital Asset Links association for the generated app.
- Reimplementing WebAuthn in an ad-hoc JavaScript bridge.
- Implementing a custom browser push service inside the template.
- Emulating the browser Push API, Notifications API, or service worker background event model with an ad-hoc JavaScript bridge.
- Forking Chromium or shipping a custom browser engine.

## Threat Model

In scope:

- Other Android apps attempting to read or influence a generated WebView app's data.
- One generated WebView app attempting to share state with another generated WebView app.
- Off-origin navigations, redirects, deep links, `intent://` URLs, `file://` URLs, `content://` URLs, cleartext HTTP, and malicious URL schemes.
- Malicious third-party frames embedded by the configured site.
- Accidental introduction of JavaScript-native bridges.
- Leakage through exported Android components, broad Android permissions, backups, logs, or external storage.
- WebView renderer crashes and safe recovery.

Out of scope:

- A rooted or physically compromised device.
- A compromised Android OS, WebView provider, or Linux kernel.
- A malicious or compromised configured first-party website. The template can constrain the native container, but it cannot make untrusted first-party web content trustworthy.
- Cross-site tracking performed by third-party web resources loaded by the configured website, beyond disabling third-party cookies and constraining top-level navigation.

## Decision

Build a single hardened Kotlin Android WebView runtime and a config-driven generator that creates a distinct Android app module or flavor per configured website.

Build each configured site as its own Android application package generated from a shared template, rather than building one multi-tenant app that switches sites at runtime.

Each generated app must have:

- A unique `applicationId`.
- A unique app label and icon resources.
- Its own generated immutable runtime configuration.
- Its own signing configuration.
- Its own release artifact.
- Its own Android package sandbox and app-private WebView data directory.

The template will rely on the following platform boundaries:

- Android assigns each application package a unique Linux UID and isolates app data and execution at the OS level.
- WebView data is stored under the embedding application's private data and cache directories.
- Different generated apps are different Android packages, so their WebView data stores are separate by default.
- Within a single generated app, WebView web-origin separation is provided by Chromium/WebView's web platform origin model, not by separate Android app sandboxes.

Therefore, one generated app represents one browser profile for one configured website. Unrelated websites must be configured as separate generated apps.

## WebView Data Isolation

The generator must enforce a unique `applicationId` for every app config.

Runtime behavior:

- Do not use `sharedUserId`.
- Do not store WebView data in external storage.
- Do not copy cookies, WebStorage, or cache between generated apps.
- Do not use a shared native account store for website sessions.
- Do not clear WebView data on normal startup or shutdown.
- Provide an explicit user action to clear this app's website data.
- Disable Android Auto Backup by default with `android:allowBackup="false"` and data extraction rules unless a specific app config deliberately opts into backup after a security review.
- Treat uninstall, app data clear, or `applicationId` change as data-destructive operations.

Process model:

- Keep each generated app single-process by default.
- Do not declare `android:process` on activities, services, receivers, or providers unless required.
- If a future component in another process can instantiate WebView, call `WebView.setDataDirectorySuffix()` before any `android.webkit` use in that process.
- In non-WebView processes, call `WebView.disableWebView()` at process startup to prevent accidental WebView initialization and data-directory conflicts.
- The `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` call is the single explicit WebView-debugging gate: a debug build emits `setWebContentsDebuggingEnabled(true)`, a release build emits `setWebContentsDebuggingEnabled(false)`. The release posture is verifiable in CI via `WebViewDebuggingTest` (per [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md)). The two companion helpers `WebViewHardening.applyDataDirectorySuffix(suffix)` and `WebViewHardening.disableWebViewForNonWebViewProcess()` are documented as future-safety for a non-WebView process and are **not** invoked from the current single-process app's `Application.onCreate` (per ADR-0001's "no `sharedUserId`" invariant; calling them from a single-process app's `Application.onCreate` would be a no-op at best and would invite a future misuse that breaks the WebView).

A single app should use one WebView profile unless there is a strong reason to create multiple isolated browsing profiles. If multiple browsing profiles are ever needed inside the same app, they must be explicit and per-purpose, not global.

## Navigation Policy

The WebView is not a browser. It must not allow arbitrary top-level browsing.

Default policy:

- Only load `https://` URLs for configured `allowedOrigins`.
- Allow `about:blank` only as an internal blank page.
- Block top-level `http://`, `file://`, `content://`, `data:`, `javascript:`, and unknown schemes.
- Handle `mailto:`, `tel:`, `sms:`, and similar user-action schemes only through explicit Android intents and only after scheme allowlist validation and configuration via `allowedSchemes`.
- Reject `intent://` URLs by default. If enabled by config, parse and resolve them defensively, do not forward arbitrary fallback URLs into the WebView, and require a user gesture.
- Apply the same allowlist to initial loads, redirects, `shouldOverrideUrlLoading`, deep links, and app-link intents.
- Any remaining untrusted `https://` origin is blocked in-app. No system-browser or Custom Tab launch is offered, even on explicit user opt-in. The user is informed via a non-blocking in-app snackbar; no traffic leaves the app until an allowed origin is loaded. (Revised by ADR-0006)

Allowed support origins:

- Some sites require separate login, payment, media, or CDN origins.
- A config may add support origins only when they are required for that website.
- Support origins share the same app-specific WebView profile, so they must not be unrelated websites.
- Third-party cookies remain disabled by default.

## Cookie And Session Partitioning

The default isolation boundary remains one generated Android application package per configured website. Cookie partitioning can reduce third-party tracking inside that app, but it is not a replacement for Android package isolation.

Required policy:

- Keep `CookieManager.setAcceptThirdPartyCookies(webView, false)` as the default for every WebView instance.
- Keep `CookieManager.setAcceptCookie(true)` so first-party sessions for the configured site persist.
- Do not use `file://` cookies. File scheme cookies are insecure because all `file://` URLs share one cookie namespace.
- Do not rewrite `Set-Cookie` headers or inject cookie-management JavaScript.
- Do not manually copy cookies between profiles, apps, or origins.

Partitioned cookies:

- WebView supports cookies with the `Partitioned` attribute. These cookies are scoped to the top-level partition of the URL used to set or read them.
- The server controls whether a cookie is partitioned; the wrapper should not attempt to force partitioning by modifying traffic.
- If a site requires third-party cookies, prefer a site-owned fix using CHIPS/partitioned cookies over enabling unrestricted third-party cookies in the wrapper.
- If `allowThirdPartyCookies: true` is ever configured, the generator must require an explicit justification, restrict the exception to that generated app, and add E2E tests proving the exception does not affect other generated apps.

Storage partitioning limits:

- WebView does not expose a general template-controlled switch to partition all storage APIs by top-level site.
- Local storage, IndexedDB, Cache API, and service worker storage follow WebView's current origin/profile behavior.
- For stronger separation between unrelated sites, generate separate Android apps instead of relying on in-app partitioning.

## WebView Hardening

The base runtime must use a dedicated `HardenedWebViewClient` and `HardenedWebChromeClient`.

Required settings:

```kotlin
settings.javaScriptEnabled = config.webView.javaScriptEnabled ?: true
settings.domStorageEnabled = config.webView.domStorageEnabled ?: true
settings.databaseEnabled = config.webView.databaseEnabled ?: true
settings.cacheMode = WebSettings.LOAD_DEFAULT
settings.mixedContentMode = WebSettingsMCM(config.webView.mixedContentMode) ?: WebSettings.MIXED_CONTENT_NEVER_ALLOW
settings.allowFileAccess = config.webView.allowFileAccess ?: false
settings.allowContentAccess = config.webView.allowContentAccess ?: false
settings.allowFileAccessFromFileURLs = false
settings.allowUniversalAccessFromFileURLs = false
settings.javaScriptCanOpenWindowsAutomatically = false
settings.setSupportMultipleWindows(false)
```

Default policy:

- JavaScript is enabled by default because most modern websites require it, but it is configurable.
- DOM storage is enabled because persistent local storage and IndexedDB are explicit requirements.
- File and content access are disabled.
- Mixed content is never allowed.
- Third-party cookies are disabled with `CookieManager.setAcceptThirdPartyCookies(webView, false)`.
- First-party cookies are allowed and persisted through WebView's normal cookie store.
- WebView debugging is enabled only for debug builds and disabled in release builds.
- No `addJavascriptInterface`.
- No `WebMessagePort`, `postWebMessage`, or `WebViewCompat.addWebMessageListener` unless a future ADR approves a specific origin-checked native bridge.
- No analytics, ad SDKs, or tracking SDKs in the native wrapper.
- No custom per-app user-agent token unless a website explicitly requires it, because a unique wrapper user agent increases fingerprintability.
- WebView Safe Browsing is enabled when supported.
- Safe Browsing hits are handled by navigating back to safety instead of continuing.
- Renderer termination is handled by destroying the dead WebView instance and creating a new one.

Web permission enforcement:

- Android runtime permission grants are necessary but not sufficient. The app must separately enforce web-origin permission policy for every WebView permission request.
- `WebChromeClient.onPermissionRequest` must deny by default and may grant only when the requesting origin is HTTPS, is in `allowedOrigins`, is the current trusted top-level origin unless explicitly configured otherwise, and requests only resources enabled in the app config.
- `WebChromeClient.onGeolocationPermissionsShowPrompt` must use the same origin allowlist and deny by default.
- `WebChromeClient.onShowFileChooser` must be denied unless uploads are enabled for the current trusted top-level origin.
- Permission prompts must display the requesting origin and native resource type.
- Permission prompts must be shown only while the activity is foregrounded and visible.
- Permission grants must not be persisted unless a config explicitly enables persistence for a specific origin and resource.
- Permission requests from iframes, popups, untrusted support origins, or pages opened from unverified external intents must be denied unless explicitly configured and covered by E2E tests.

Permissions:

- Default manifest includes only `android.permission.INTERNET`.
- Camera, microphone, geolocation, notifications, and downloads are opt-in per app config, under a YAML top-level list `permissions` which accept either Android permission IDs or shorthand permission names like `microphone` and `camera` which internally map to commonly used Android permission IDs.
- No file picker unless a configured app explicitly needs uploads, in which case the Android native multi-profile file picker, which does not grant the app or website actual filesystem access, must be used.
- Runtime permission prompts must be origin-scoped and deny by default.
- Permission grants must not be persisted for origins outside `allowedOrigins`.

Network security:

- Set `android:usesCleartextTraffic="false"`.
- Use a Network Security Config that denies cleartext traffic by default.
- Do not implement custom `TrustManager` or `HostnameVerifier`.
- Do not silently proceed on TLS or SSL errors.
- Certificate pinning is not enabled by default because this template targets arbitrary websites and pinning would create operational breakage. A site-owned app can add pinning through a separate ADR.

Android components:

- Only the launcher activity is exported by default.
- The launcher carries only a `MAIN`/`LAUNCHER` intent-filter. No `ACTION_VIEW`, `BROWSABLE`, or `autoVerify` intent-filters are generated for any activity, and the app does not accept deep-link or app-link callbacks. (Revised by ADR-0006)
- All services, receivers, and providers are absent or `android:exported="false"`.
- `android:debuggable` must be false in release artifacts.

## Passkeys and WebAuthn

Use Android Credential Manager through AndroidX WebKit WebView support, not the legacy FIDO2 API and not a custom JavaScript bridge.

Flow:

1. The website exposes standard WebAuthn registration and sign-in endpoints.
2. The Android app enables WebAuthn support in WebView.
3. WebView hands credential operations to the Android credential flow.
4. Credential Manager presents the native passkey UI.
5. The credential provider stores the private key; the website receives the public-key response as usual.

Implementation requirements:

- Depend on AndroidX WebKit with Web Authentication support. The Android documentation states WebView Credential Manager support is native in AndroidX WebKit 1.12.0 and later.
- Use current vetted dependency versions from the version catalog. As of the consulted Android documentation, examples use:
  - `androidx.webkit:webkit:1.14.0`
  - `androidx.credentials:credentials:1.6.0-beta02`
  - `androidx.credentials:credentials-play-services-auth:1.6.0-beta02`
- At runtime, check `WebViewFeature.WEB_AUTHENTICATION`.
- If supported, call `WebSettingsCompat.setWebAuthenticationSupport(webView.settings, WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP)`.
- If unsupported, log a non-sensitive diagnostic and let the website fall back to its normal authentication UX.
- Do not inject JavaScript to monkeypatch `navigator.credentials`.
- Do not proxy WebAuthn requests through a native bridge.

Digital Asset Links requirement:

- Passkeys require association between the app identity and the website identity.
- Each generated app that enables passkeys must publish or provide a generated Digital Asset Links statement for the website owner to host at `https://<rp-domain>/.well-known/assetlinks.json`.
- For third-party websites that the project does not own, native passkeys are best-effort and usually unavailable unless that site owner publishes the association for the generated app's package name and signing certificate.

Generated `assetlinks.json` snippet:

```json
[
  {
    "relation": [
      "delegate_permission/common.get_login_creds"
    ],
    "target": {
      "namespace": "android_app",
      "package_name": "app.webview.exampleapp",
      "sha256_cert_fingerprints": [
        "AA:BB:CC:..."
      ]
    }
  }
]
```

Known limitation:

- AndroidX WebKit passkey support does not support `mediation: "conditional"` requests as of the consulted Android documentation. Websites should provide explicit passkey create and sign-in actions for the WebView app path.

## Push Notifications

Web Push is a standards-based browser feature, not just a transport protocol. For a third-party website such as Outlook Web, the website expects the user agent to expose the Push API and Notifications API, create a `PushSubscription`, maintain a subscription endpoint and keys, wake the registered service worker in the background, deliver the encrypted `push` event, and display the notification with the site's existing service-worker code.

Native FCM or UnifiedPush tokens are not a compatible replacement for that flow. A third-party website that only supports browser Web Push cannot use an arbitrary wrapper app's native FCM or UnifiedPush token unless the website backend is changed to register and target that native token. Therefore, native push is useful for site-owned integrations, but it does not make Outlook Web-style browser push work.

Decision:

- Treat standards-based Web Push as the preferred compatibility path for third-party websites.
- Enable Web Push only when runtime feature detection proves that the installed Android WebView provider exposes the required browser APIs and background delivery behavior.
- If standards-based Web Push is unavailable, report that capability as unsupported for that generated app and offer a configured fallback, such as opening the site in the user's browser, Custom Tabs, or a Trusted Web Activity/PWA path where appropriate.
- Treat FCM and UnifiedPush only as optional native push fallbacks for websites or backends that explicitly support registering app-native push tokens.
- Do not emulate `PushManager`, `ServiceWorkerRegistration.pushManager`, service worker `push` events, or notification APIs through injected JavaScript.
- Do not add a JavaScript bridge that exposes native push tokens to arbitrary web content.

Why the template cannot polyfill Web Push:

- A Web Push subscription is created by the user agent's push service and includes an endpoint plus cryptographic material expected by the website's existing Web Push backend.
- Background delivery requires the user agent to wake the correct service worker even when the app UI is not running.
- Android WebView is an embeddable web runtime and may lack features of a full browser; the Android WebView API documentation explicitly notes that WebView lacks some features of fully-developed browsers.
- Chromium's WebView Push API tracking has historically identified the missing wake-up entry point for service workers as the reason Push and Notifications APIs were not initially supported in WebView.
- A native FCM or UnifiedPush message can wake the Android app, but it cannot be transformed into a standards-compliant encrypted Web Push event for an arbitrary third-party site's service worker without browser-engine support.

Standards-based Web Push mode:

- `pushNotifications.mode: web-push` means "use the browser Web Push APIs exposed by WebView", not "use native FCM or UnifiedPush".
- On startup, run an in-page capability probe for the configured origin:
  - `window.isSecureContext`
  - `navigator.serviceWorker`
  - `window.Notification`
  - `ServiceWorkerRegistration.prototype.showNotification`
  - `ServiceWorkerRegistration.prototype.pushManager`
  - `PushManager.prototype.subscribe`
- Request `POST_NOTIFICATIONS` only as the Android-level permission needed for WebView-rendered web notifications on Android versions that require it.
- Let the website call `Notification.requestPermission()` and `pushManager.subscribe()` through its normal JavaScript.
- The wrapper must mediate permission prompts using the same origin policy described in `Web permission enforcement`.
- The wrapper must not inspect, rewrite, proxy, persist, or export Web Push subscription endpoints or keys.
- E2E tests must prove that a controlled standards-based Web Push test site can subscribe, receive a background push event, show a notification, and open only allowlisted URLs when a notification is tapped.
- If the runtime probe fails, the app must not claim Web Push support for that site.

Native push providers:

- Use Firebase Cloud Messaging when the generated app targets the Google Play ecosystem and the website/backend supports app-native token registration.
- Support UnifiedPush as an optional provider for non-Google Android distributions when the generated app and backend both support app-native token registration.
- A generated app may include both providers behind one template abstraction, but provider code must be absent from apps that do not enable push.
- Push provider credentials, sender IDs, and service configuration files are per generated app and must not be shared across unrelated generated apps.

Runtime behavior:

- Push is disabled by default.
- `POST_NOTIFICATIONS` is opt-in and requested only after the configured first-party origin asks the user for notifications and the wrapper has confirmed that the request is allowed for that origin.
- In Web Push mode, background notifications must be produced by the WebView provider's browser-compatible service worker and notification implementation.
- In native push mode, the native app may show background notifications received through FCM or UnifiedPush while the WebView is closed or backgrounded.
- Tapping a notification may open only a URL that passes the same navigation allowlist.
- Notification payloads must not contain session cookies, bearer tokens, passkeys, or other secrets.
- Native push token registration must be origin-scoped, authenticated by the website session, and revocable by clearing site data or disabling notifications.

Config example:

```yaml
pushNotifications:
  enabled: false
  mode: web-push # none | web-push | native
  nativeProvider: none # none | fcm | unifiedpush | fcm-and-unifiedpush
  registrationEndpoint: https://exampleapp.example.com/api/webview/push-token
  allowedOrigins:
    - https://exampleapp.example.com
```

## Build Pipeline

Use Gradle build logic to turn every `apps/<slug>/config.yaml` into a generated Android app target.

Preferred structure:

```text
repo/
  .mise.toml
  .github/
    workflows/
      build.yaml
      e2e-test.yaml
      lint.yaml
  .ci/
    build.sh
    e2e-test.sh
    lint.sh
  build.gradle.kts
  settings.gradle.kts
  gradle/libs.versions.toml
  code/
    app/
      build.gradle.kts
      src/main/AndroidManifest.xml
      src/main/java/.../MainActivity.kt
  apps/
    exampleapp/
      config.yaml
      branding/
        icon.png
        splash.png
    exampleweb/
      config.yaml
      branding/
        icon.png
        splash.png
  scripts/
    ci/
      validate.sh
      lint.sh
      test-unit.sh
      test-e2e.sh
      build-release.sh
      publish-release.sh
```

CI portability rules:

- CI provider files must be thin wrappers around repository-owned scripts and Gradle tasks.
- GitHub Actions may call `scripts/ci/*.sh`, but must not contain the canonical build, test, signing, or release logic.
- Release automation must support non-GitHub runners by reading environment variables and explicit CLI inputs rather than GitHub-specific context whenever practical.
- Artifact manifests, checksums, SBOM generation, signing, and release upload steps must be runnable locally and from any CI platform with the required secrets.
- GitHub Releases are the current publishing target, but the artifact layout and release scripts must not assume GitHub permanently.

Generator responsibilities:

- Discover `apps/*/config.yaml`.
- Validate every config before project configuration completes.
- Enforce unique `applicationId`, display name, output name, and signing alias.
- Reject non-HTTPS `startUrl`.
- Reject `startUrl` outside `allowedOrigins`.
- Reject broad wildcard hosts by default, but allow if the wildcard is for all subdomains of an already allowed origin, up to 1 level.
- Generate Android resources for app name, icons, theme, and network security config.
- Generate Kotlin or XML resources containing immutable runtime config.
- Generate manifest placeholders for `applicationId`, labels, exported components, app-link hosts, and cleartext policy.
- Generate per-app Gradle modules or product flavors.
- Generate per-app Digital Asset Links snippets under `build/assetlinks/<applicationId>/assetlinks.json`.
- Generate a machine-readable manifest of produced artifacts.

Suggested commands:

```bash
./gradlew validateWebViewAppConfigs
./gradlew generateWebViewApps
./gradlew assembleAllWebViewAppsRelease
./gradlew bundleAllWebViewAppsRelease
./gradlew printWebViewAppArtifacts
```

Per-app commands should also exist:

```bash
./gradlew :generated:exampleapp:assembleRelease
./gradlew :generated:exampleweb:bundleRelease
```

Artifact naming:

```text
exampleapp/app.webview.exampleapp-1.0.0+100.aab
exampleapp/app.webview.exampleapp-1.0.0+100.apk
exampleapp/assetlinks.json
exampleweb/app.webview.exampleweb-1.0.0+100.aab
exampleweb/app.webview.exampleweb-1.0.0+100.apk
exampleweb/assetlinks.json
```

Signing:

- Use a separate upload signing key per generated app by default.
- Store signing material only in CI secrets or a secure local keystore path ignored by Git.
- Never commit keystores, passwords, or Play API credentials.
- The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify. The release-pipeline `finalizeAssetLinks<Slug>` Gradle task (per [ADR-0019](0019-real-signing-fingerprint-assetlinks-finalization.md)) reads the SHA-256 from the produced release APK via `apksigner verify --print-certs` (with a `keytool -printcert -jarfile` fallback) and writes a real-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/release/`. The task hard-fails on the placeholder fingerprint or a missing keystore. The placeholder (`00:00:00:00:...`) is retained as a generation-time sentinel so the gap is detectable at every audit point; the CI script `scripts/ci/build-release.sh` runs the task and asserts the produced file does not contain the `00:00:00:00` substring.
- Debug builds use debug signing and must generate debug-only asset links separately if passkeys are tested against debug packages. The `finalizeAssetLinksDebug<Slug>` task (per ADR-0019) writes a debug-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/debug/`. The debug task is a soft-fail — it emits the placeholder fingerprint if the debug keystore is missing (a legitimate state on some CI runners) and logs a warning, because the debug `assetlinks.json` is for dev installs only and is not security-relevant.

CI pipeline:

1. Validate config schema and uniqueness.
2. Run unit tests for URL policy, origin matching, config parsing, and manifest generation.
3. Generate all app modules or flavors.
4. Run Android Lint and static checks with zero release-blocking warnings.
5. Run dependency vulnerability and license checks.
6. Assemble debug artifacts for instrumentation tests.
7. Run E2E instrumentation tests for 100% of template-owned security requirements and every generated sample app.
8. Fail the build if any required E2E test, lint check, static check, or coverage gate is skipped, quarantined, or marked flaky without an explicit blocking issue.
9. Build release APKs or AABs.
10. Sign artifacts.
11. **Run `finalizeAssetLinks<Slug>` per generated app** (per ADR-0019) and assert the produced `assetlinks.json` does not contain the placeholder sentinel. The assertion is a `grep` for the `00:00:00:00` substring in `scripts/ci/build-release.sh`.
12. Emit SBOM, artifact manifest, checksums, and `assetlinks.json` snippets.
13. Upload artifacts to release storage through repository-owned release scripts.

Coverage policy:

- 100% E2E coverage means every security invariant, navigation rule, permission rule, data-isolation rule, generated-app config path, and supported release artifact path defined by this ADR has at least one automated E2E test.
- The release pipeline must publish an E2E coverage matrix mapping ADR requirements to test IDs.
- New ADR requirements are not accepted until their E2E and lint coverage entries are added.
- Arbitrary third-party website behavior is outside the coverage claim; the template-owned wrapper behavior around that content is in scope.

## Config Schema

Minimum schema:

```yaml
# apps/exampleapp/config.yaml
app:
  name: ExampleApp
  applicationId: app.webview.exampleweb
  versionName: 1.0.1
  versionCode: 10001

site:
  startUrl: https://exampleapp.example.com/
  allowedOrigins:
    - https://exampleapp.example.com
    - https://cdn.exampleapp.example.com
  allowedSchemes: []

webView:
  javaScriptEnabled: true
  domStorageEnabled: true
  databaseEnabled: true
  enableDownloads: false
  allowFileAccess: false
  allowContentAccess: false
  mixedContentMode: never
  safeBrowsing: true
  allowThirdPartyCookies: false
  mediaPlaybackRequiresUserGesture: true

permissions:
  - internet
  # - microphone
  # - camera
  # - notifications
  # - MY.CUSTOM.ANDROID.PERMISSION

pushNotifications:
  enabled: false
  provider: none
  registrationEndpoint: null
  allowedOrigins: []

passkeys:
  enabled: true
  relyingPartyId: exampleapp.example.com

nativeUi:
  topBar: false
  pullToRefresh: true
  offlineScreen: true
  # clearDataAffordance: false  # opt-in (ADR-0016); when true, surface a
                                 # Compose "Clear site data" affordance that
                                 # calls UserDataManager.clearAllWebViewData

signing:
  keyAlias: exampleapp-upload
```

Validation rules:

- `applicationId` must be a valid Android package name and globally unique across configs.
- `startUrl` must be absolute HTTPS.
- Every `allowedOrigins` entry must be an HTTPS origin without path, query, or fragment.
- `relyingPartyId` must domain-match the passkey relying party and correspond to a configured origin.
- Passkeys cannot be enabled unless signing certificate fingerprints are available for asset-link generation.
- Dangerous permissions must be disabled unless explicitly enabled.
- `pushNotifications.enabled` requires `notifications` permission, a supported provider, a registration endpoint, and E2E tests for registration, revocation, notification tap URL validation, and cross-app token isolation.
- The keys `appLinks` and `customTabs` are no longer accepted; configs that include them fail validation with an actionable message pointing at ADR-0006. (Revised by ADR-0006)

## Testing Strategy

Unit tests:

- URL allowlist normalization and matching.
- Scheme rejection.
- Redirect handling.
- Intent URL parsing.
- Web permission request policy.
- Cookie partitioning and third-party cookie policy.
- Push notification config validation and provider selection.
- Config schema validation.
- Generation of manifest placeholders and resources.
- Generation of asset links.

Instrumentation tests:

- Install two generated sample apps with different `applicationId` values.
- In app A, write a test cookie, localStorage value, IndexedDB record, and Cache API entry.
- Restart app A and verify data persists.
- Open app B and verify app A's data is absent.
- Attempt to navigate app A to app B's origin and verify external handling or blocking.
- Attempt `http://`, `file://`, `content://`, `data:`, and `intent://` navigation and verify blocking.
- Verify third-party cookies are rejected by default.
- Verify Safe Browsing hit handling with a controlled test URL where supported.
- Verify WebView renderer crash recovery.
- Verify passkey create and get flows against a controlled test domain with valid Digital Asset Links.
- Verify malicious external apps cannot launch the generated app with an attacker-controlled URL that reaches WebView or receives web permission grants.
- Verify camera, microphone, geolocation, notification, and file chooser requests are denied for untrusted origins, iframes, and unverified external launches.
- Verify optional push notifications, when enabled, register and revoke provider tokens per generated app and validate notification tap URLs before loading.
- Verify every ADR security requirement has a mapped E2E test ID in the published coverage matrix.

Release checks:

- Inspect final manifests for unexpected exported components.
- Inspect final manifests for unexpected permissions.
- Verify `usesCleartextTraffic=false`.
- Verify release `debuggable=false`.
- Verify no JavaScript interfaces are registered.
- Verify no analytics, ad, or tracking SDKs are present.
- Verify Android Lint, static analysis, dependency checks, unit tests, and E2E tests all passed in the same release pipeline invocation.
- Verify the E2E coverage matrix claims 100% coverage of template-owned ADR requirements.

## Alternatives Considered

### Trusted Web Activity

Trusted Web Activity is lighter and delegates rendering to the user's browser, but it does not meet the requirement for app-specific WebView storage isolation. Browser cookies and site data belong to the browser profile, not a generated app-specific WebView profile.

Rejected.

### Custom Tabs

Custom Tabs share the browser provider's profile and break the per-app WebView data isolation invariant. Off-origin HTTPS navigation is blocked in-app; no Custom Tab launch is offered for any URL. (Revised by ADR-0006)

Rejected for both the primary container and external URL handling.

### One Native App With Multiple Site Profiles

A single package could theoretically use WebView data directory suffixes or custom profile management, but Android's app sandbox would still be shared because there is only one application UID. It also fails the requirement to produce one native app output per configured website.

Rejected.

### Native JavaScript Bridge For Passkeys

A bridge would add a high-risk native attack surface, especially because JavaScript interfaces and message channels are difficult to origin-check correctly across frames. AndroidX WebKit and Credential Manager provide native WebView support for passkeys without exposing arbitrary native methods to web content.

Rejected.

### Full Native App Per Website

A full native implementation can be more secure and polished for a specific service, but it is not a reusable lightweight template for arbitrary websites.

Rejected for this project.

### GeckoView Or Bundled Browser Engine

Bundling an engine can provide more profile control, but it substantially increases binary size, update responsibility, security patch burden, and maintenance cost.

Rejected.

## Consequences

Positive:

- Generated apps are isolated by Android package sandboxing and unique app-private data directories.
- Site data persists naturally through WebView's storage mechanisms.
- The wrapper remains small and maintainable.
- The security model is simple: one generated app, one website profile, one Android package.
- Passkeys use Android's native Credential Manager path when the platform and website support it.
- External links do not silently pollute the configured website's WebView profile.

Negative:

- Passkeys require Digital Asset Links. This limits support for arbitrary third-party websites.
- WebView is not a full browser and may not support every site behavior.
- Some websites block or degrade embedded WebView experiences.
- A configured website can still load third-party resources that track within that app's WebView profile.
- Multiple allowed origins inside one generated app share the same app-specific WebView profile.
- Every generated app needs its own release management, signing, versioning, and possibly Play listing.

## Follow-Up Work

- Implement the Gradle generator and schema validation.
- Implement the hardened WebView runtime.
- Add two sample configs and tests that prove persistence and cross-app isolation.
- Add passkey integration behind runtime feature checks.
- Add generated Digital Asset Links output.
- Add CI release workflow and artifact manifest generation.
- Keep CI provider configuration as thin wrappers around platform-agnostic repository scripts.
- Decide whether any app config can opt into backup and define a review process for that exception.

## References

- Android Application Sandbox: https://source.android.com/docs/security/app-sandbox
- Android security checklist: https://developer.android.com/privacy-and-security/security-tips
- Android WebView API, including `setDataDirectorySuffix`: https://developer.android.com/reference/android/webkit/WebView#setDataDirectorySuffix(java.lang.String)
- Android WebView management and Safe Browsing guidance: https://developer.android.com/develop/ui/views/layout/webapps/managing-webview
- Android WebView native bridge risk guidance: https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges
- Android WebView unsafe file inclusion guidance: https://developer.android.com/privacy-and-security/risks/webview-unsafe-file-inclusion
- Android Credential Manager overview: https://developer.android.com/identity/credential-manager
- Android Credential Manager WebView integration: https://developer.android.com/identity/sign-in/credential-manager-webview
- Google passkeys overview: https://developers.google.com/identity/passkeys
- Android App Links verification: https://developer.android.com/training/app-links/verify-applinks
- Android CookieManager API, including partitioned cookie behavior and third-party cookie controls: https://developer.android.com/reference/android/webkit/CookieManager
- Android WebView permission enforcement study DOI metadata: https://doi.org/10.1145/3708821.3710821
- Firebase Cloud Messaging for Android: https://firebase.google.com/docs/cloud-messaging/android/client
- UnifiedPush project: https://unifiedpush.org/
