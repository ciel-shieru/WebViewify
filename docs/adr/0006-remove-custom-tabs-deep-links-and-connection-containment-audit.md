# ADR 0006: Remove Chrome Custom Tabs and Deep-Link Callbacks, and Enforce Connection Containment

Status: Accepted

Date: 2026-07-25

## Context

ADR-0001 defines the navigation policy of the hardened WebView runtime: "The WebView is not a browser. It must not allow arbitrary top-level browsing." It blocks `http://`, `file://`, `content://`, `data:`, `javascript:`, and `intent://` schemes, but it also leaves two intentional escape hatches:

1. **Custom Tabs for off-origin HTTPS** — ADR-0001's *Alternatives Considered → Custom Tabs* states: "Custom Tabs are secure for opening external links and should be used for off-origin navigation... Rejected as the primary container. **Accepted for external URL handling.**"
2. **Verified app links / deep-link callbacks** — ADR-0001's *Android components* states: "If verified app links are enabled, the same activity may be exported with an `autoVerify` intent filter for configured hosts" and "App-link and deep-link handlers must validate the full URL with the same navigation allowlist before loading it."
3. **Untrusted-origin "open in browser"** — ADR-0001's *Navigation Policy* states: "Any remaining untrusted `https://` origins will prompt the user whether it opens in the system browser or is blocked, BEFORE any network connection is made... Users can opt-in, for the current process lifetime ('Remember until I close the app'), to always open-in-browser or block, per untrusted origin."

ADR-0004 § 5 then layered a concrete **Chrome Custom Tabs for WebAuthn Login** implementation on top of escape hatch (1): a `ChromeCustomTabsHelper`, a `WebAuthnLoginHandler`, an `allowedLoginUrls` config list, a `CustomTabsService` binding, and a `BROWSABLE` `ACTION_VIEW` intent-filter in the manifest whose job is to capture the redirect/callback URL at the end of the OAuth/WebAuthn flow and route it back into the generated app.

The current implementation therefore deliberately sends the user **outside the WebView app** to the system browser (or a Custom Tab, which runs in the browser provider's process and profile) in three situations: (a) an off-origin HTTPS navigation that the user opted to "open in browser", (b) a WebAuthn login URL listed in `customTabs.allowedLoginUrls`, and (c) a deep-link callback that re-enters the app with a URL extracted from an external `ACTION_VIEW` intent.

This contradicts the ADR-0001 principle "*One app per website*" combined with "*Isolated WebView data*": once the user leaves the WebView, the session belongs to the browser provider, not to the generated app's private WebView profile, and any URL arriving back in the app via a deep-link callback originates from an untrusted external caller (another app, a notification, or the system) rather than from in-app user navigation. The Custom Tabs "login flow" in particular is a workaround for sites that do not publish the Digital Asset Links `get_login_creds` association that passkeys-within-WebView require; it bypasses ADR-0001's passkey model instead of supporting it.

This ADR plans the removal of those three escape hatches and a follow-up audit that guarantees every outbound connection from a generated app is either loaded inside the WebView against the `startUrl`/`allowedOrigins` allowlist, or blocked. Passkeys-within-WebView (ADR-0001 *Passkeys and WebAuthn*) is explicitly **out of scope for removal** and must continue to work unchanged.

### Inventory of the Current Custom Tabs and Deep-Link Surface

The following table summarises every site that today contributes to external-launch or deep-link-callback behaviour. Phase 1 removes or rewrites each of them.

| Area | File | Lines | Role |
|---|---|---|---|
| Runtime helper | `code/app/src/main/java/app/webview/security/ChromeCustomTabsHelper.kt` | 1–42 | Builds and launches `CustomTabsIntent`; queries `CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION`. |
| Runtime helper | `code/app/src/main/java/app/webview/security/WebAuthnLoginHandler.kt` | 1–60 | Reads `CUSTOM_TABS_ENABLED` / `CUSTOM_TABS_ALLOWED_LOGIN_URLS`; delegates login URLs to Custom Tabs. |
| WebView client | `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` | 108–111, 149–152, 252–260 | `isLoginUrlForCustomTabs()` blocks login URLs from loading in-WebView so Custom Tabs can take over. |
| Chrome client | `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` | 18, 106–138 | Constructor takes `ChromeCustomTabsHelper`; `onCreateWindow()` launches a Custom Tab for login URLs. |
| Activity | `code/app/src/main/java/app/webview/runtime/MainActivity.kt` | 43, 49, 65–66, 76–79, 112–116, 168–187 | Owns `customTabsHelper`/`webAuthnLoginHandler`; `handleIntent()` routes `ACTION_VIEW` deep links (to Custom Tabs for WebAuthn URLs, else into the WebView); `onNewIntent()` re-enters the same path. |
| Untrusted-origin handler | `code/app/src/main/java/app/webview/security/UntrustedOriginHandler.kt` | 54, 84–94 | "Open in browser (remember)" dialog button and `openInBrowser()` launch an `ACTION_VIEW` intent to the system browser. |
| Config schema | `plugin/src/main/java/app/webview/generator/config/WebViewAppConfig.kt` | 50–62, 76, 78 | Defines `AppLinksConfig`, `CustomTabsConfig`, and their fields on `WebViewAppConfig`. |
| Config parser | `plugin/src/main/java/app/webview/generator/config/ConfigParser.kt` | 58, 60, 71, 73, 126–134, 143–151 | Parses `appLinks` and `customTabs` YAML sections. |
| Manifest generator | `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` | 34–46, 48–63, 87–88 | Emits `autoVerify` app-link intent-filter and `BROWSABLE` Custom Tabs `ACTION_VIEW` intent-filter. |
| AppConfig codegen | `plugin/src/main/java/app/webview/generator/AppGenerator.kt` | 277, 290–291, 340–346, 188 | Generates `APPLINKS_*` and `CUSTOM_TABS_*` runtime constants; adds `androidx.browser` to the per-app build file. |
| Asset links generator | `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` | 138–156 | Passes `config.appLinks.hosts`/`config.appLinks.enabled` to `DigitalAssetLinksGenerator`. |
| Asset links generator | `plugin/src/main/java/app/webview/generator/assetlinks/DigitalAssetLinksGenerator.kt` | 9, 14–16, 42, 47–49 | Emits `delegate_permission/common.handle_all_urls` relation when `includeAppLinks` is set. |
| Build files | `settings.gradle.kts` (line 178), `code/app/build.gradle.kts` (lines 76–77), `gradle/libs.versions.toml` (lines 14, 45) | — | Declare the `androidx.browser:browser` dependency. |
| App configs | `apps/exampleapp-h/config.yaml`, `apps/exampleapp-g/config.yaml`, `apps/webapp-e/config.yaml`, `apps/exampleapp/config.yaml`, `apps/exampleweb/config.yaml` | — | Use `customTabs:` and/or `appLinks:` blocks. |
| Tests | `plugin/src/test/java/app/webview/generator/config/ConfigParserTest.kt` (66, 133–134, 190–191, 320–322), `plugin/src/test/java/app/webview/generator/assetlinks/DigitalAssetLinksGeneratorTest.kt` (34–57, 124–129), `code/app/src/androidTest/java/app/webview/security/NavigationSecurityTest.kt` (301–313) | — | Assert the soon-to-be-removed behaviour. |
| Passkey runtime (NOT removed) | `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt` | 1–63 | `WebSettingsCompat.setWebAuthenticationSupport(...)`; reads `PASSKEYS_ENABLED` / `PASSKEYS_RELYING_PARTY_ID`. |

## Goals

1. **Remove all Chrome Custom Tabs code, config, dependencies, and intent-filters** from the runtime, the generator, and every generated app.
2. **Remove all deep-link / app-link callback code, config, and intent-filters** so that the launcher activity no longer accepts `ACTION_VIEW`/`BROWSABLE`/`autoVerify` intents from external callers.
3. **Keep passkeys-within-WebView intact**: `PasskeyManager`, the `passkeys` config section, the `get_login_creds` Digital Asset Links relation, and the `PASSKEYS_ENABLED` / `PASSKEYS_RELYING_PARTY_ID` runtime constants remain unchanged.
4. **Audit every outbound connection path** after removal and prove, by unit + E2E tests and a release manifest check, that each one either loads an allowlisted URL inside the WebView or is blocked.
5. **Formally revise the ADR-0001 navigation policy and ADR-0004 § 5** so the documented security model matches the post-removal code.

## Non-Goals

- **Changing the `mailto:`/`tel:`/`sms:` external-scheme handler.** ADR-0001's *Navigation Policy* permits these as explicit, config-opt-in (via `site.allowedSchemes`), non-web user-action schemes launched through `OriginAllowlist.handleExternalScheme`. They are *not* "connections to a website" and are not auto-redirected to a browser; they stay.
- **Removing `PasskeyManager` or the `passkeys` config.** Passkeys-within-WebView is the supported authentication path and is out of scope.
- **Adding a new authentication mechanism** to replace the Custom Tabs WebAuthn flow. Sites that need WebAuthn must publish the Digital Asset Links `get_login_creds` association per ADR-0001.
- **Removing `WebChromeClient.onCreateWindow`'s deny-by-default window-creation policy.** The audit tightens it; it does not enable multi-window or popups.
- **Revising the Gradle plugin's task-registration, APK-renaming, or signing pipeline.** Those are covered by ADR-0003 / ADR-0005 and are unaffected.

## Decision

The work is split into two phases. **Phase 1 must merge before Phase 2 begins**, because the Phase 2 audit is only meaningful against the post-removal code surface.

### Phase 1 — Remove Custom Tabs and Deep-Link Callback Functionality

#### 1.1 Delete entire runtime files

Delete the following files in full:

- `code/app/src/main/java/app/webview/security/ChromeCustomTabsHelper.kt`
- `code/app/src/main/java/app/webview/security/WebAuthnLoginHandler.kt`

These classes have no consumers outside the Custom Tabs flow; removing them first makes the surgical edits below trivially verifiable by the compiler.

#### 1.2 `MainActivity.kt`

- Remove the imports at lines 43 (`ChromeCustomTabsHelper`) and 49 (`WebAuthnLoginHandler`).
- Remove the fields at lines 65–66 (`webAuthnLoginHandler`, `customTabsHelper`).
- Remove the initialisations at lines 76 (`customTabsHelper = ChromeCustomTabsHelper()`), 79 (`webAuthnLoginHandler = WebAuthnLoginHandler()`).
- Change line 77 to `webChromeClient = HardenedWebChromeClient(originAllowlist, this)` (drop the `customTabsHelper` parameter).
- Collapse `handleIntent(intent)` (lines 168–187) so it only ever loads the configured `startUrl` from `R.string.start_url`. Remove the `Intent.ACTION_VIEW` branch (lines 169–180) entirely, including the `webAuthnLoginHandler.isWebAuthnUrl(...)` → `customTabsHelper.launchCustomTab(...)` call (line 174) and the `originAllowlist.isAllowedForNavigation(urlString)` / `handleExternalScheme` deep-link re-entry paths (lines 175–179).
- Remove `onNewIntent(...)` (lines 112–116). The activity no longer accepts `ACTION_VIEW` intents, so `setIntent(intent)` + `handleIntent(intent)` re-entry is dead code.
- If the `webViewState` save/restore logic no longer needs an `Intent` data parameter, keep `onSaveInstanceState` / `onRestoreInstanceState` as-is; they do not touch external intent URLs.

After this change, the launcher activity has exactly one entry path: `onCreate` → `handleIntent(getIntent())` → `loadUrl(R.string.start_url)`. The activity never reads `intent.data`.

#### 1.3 `HardenedWebViewClient.kt`

- Delete `isLoginUrlForCustomTabs(url)` (lines 252–260).
- Delete both `when` branches that call it: lines 108–111 (in `shouldOverrideUrlLoading(view, request)`) and lines 149–152 (in the deprecated `shouldOverrideUrlLoading(view, url)`).
- Remove the `import app.webview.config.getFromAppConfigList` at line 9 if it becomes unused (it is used only by `isLoginUrlForCustomTabs`).

The resulting `shouldOverrideUrlLoading` decision tree must reduce to: blocked scheme / `intent://` / non-main-frame handling / external scheme / `about:blank` / allowlisted HTTPS (load in-WebView) / untrusted HTTPS (block). Every "untrusted HTTPS" branch must end in `showBlockedMessage(view, url); true` — no external launch.

#### 1.4 `HardenedWebChromeClient.kt`

- Remove the `customTabsHelper` constructor parameter at line 18. The class becomes `class HardenedWebChromeClient(private val originAllowlist: OriginAllowlist, private val context: Context) : WebChromeClient()`.
- Remove `import app.webview.config.getFromAppConfigList` at line 7 if no longer used.
- Rewrite `onCreateWindow(...)` (lines 106–138) to deny by default and load nothing externally. The new body is:

  ```kotlin
  override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
      Log.w(TAG, "Blocked window creation (isDialog=$isDialog, isUserGesture=$isUserGesture)")
      return true
  }
  ```

  Rationale: ADR-0001 disables `setSupportMultipleWindows(false)` and `javaScriptCanOpenWindowsAutomatically = false`; a `window.open()` call that somehow reaches `onCreateWindow` must never spawn a Custom Tab or system browser.

- Remove the `WebView` import that becomes unused (none expected to become unused; `android.webkit.WebView` is still referenced by method signatures).

#### 1.5 `UntrustedOriginHandler.kt`

- Remove the `openInBrowser(url)` method (lines 84–94) and the "Open in browser (remember)" positive dialog button (line 54).
- Either delete the class entirely (recommended — `HardenedWebViewClient` already blocks untrusted origins via `showBlockedMessage`) or reduce `handleUntrustedUrl(...)` to a no-op that always calls `onComplete(null)`.
- Decision: **delete the file** and remove the `untrustedOriginHandler` field, import, and constructor call from `MainActivity.kt` (lines 48, 61, 73, 88). If the audit in Phase 2 wants a future user-visible "blocked" affordance beyond the snackbar, a new non-launching component can be added later; the current one's only effect is to leak the user into the system browser.

#### 1.6 Plugin / generator

- `WebViewAppConfig.kt`: delete `AppLinksConfig` (lines 50–53), delete `CustomTabsConfig` (lines 59–62), and remove the `appLinks` (line 76) and `customTabs` (line 78) fields from `WebViewAppConfig`. Add them to `ConfigValidator`'s "unknown key" rejection list (Phase 1.8) so that a YAML file that still includes either key fails validation with an actionable message.
- `ConfigParser.kt`: delete `parseAppLinksConfig(...)` (lines 126–134) and `parseCustomTabsConfig(...)` (lines 143–151); delete the two `val appLinks = ...` / `val customTabs = ...` calls (lines 58, 60) and the two constructor arguments (lines 71, 73) in `parseConfig(...)`.
- `ManifestGenerator.kt`: delete the `appLinksBlock` builder (lines 34–46) and the `customTabsBlock` builder (lines 48–63); remove their references in the manifest template at lines 87 (`$appLinksBlock`) and 88 (`$appLinksBlock$customTabsBlock`). The resulting `<activity>` block contains exactly one `<intent-filter>` for `MAIN`/`LAUNCHER`. No `android:autoVerify`, no `android.intent.action.VIEW`, no `BROWSABLE` category, no `<data>` element.
- `AppGenerator.kt`:
  - In `generateAppConfigKt(...)`, remove the `appLinksHosts` local (line 277), the `customTabsEnabledVal` / `customTabsAllowedLoginUrlsVal` locals (lines 290–291), and the four `APPLINKS_*` / `CUSTOM_TABS_*` constant lines in the template (lines 340–346).
  - In `generateBuildGradleInline(...)`, remove `implementation(libs.androidx.browser)` at line 188.
- `WebViewifyPlugin.kt`: in `generateAssetLinks(...)` (lines 138–156), stop passing `config.appLinks.hosts` / `config.appLinks.enabled` (lines 149–150). The new call is `generator.generate(appId = appId, certFingerprint = placeholderFingerprint)`.

#### 1.7 Digital Asset Links

- `DigitalAssetLinksGenerator.kt`: remove the `includeAppLinks: Boolean = false` parameter from `generate(...)` (line 9) and `generateWithFingerprints(...)` (line 42), and delete the `if (includeAppLinks) { relations.add("\"delegate_permission/common.handle_all_urls\"") }` blocks (lines 14–16 and 47–49). Only the passkey relation (`delegate_permission/common.get_login_creds`) is emitted thereafter; this is exactly what the passkey-within-WebView path requires and is independent of app-link verification.

#### 1.8 `ConfigValidator.kt`

- In `validate(config: WebViewAppConfig)`, add `validateNoRemovedSections(config)` that rejects any config whose parsed `WebViewAppConfig` still references app-links or Custom Tabs. Because `ConfigParser` no longer parses those keys, the realistic defence is to add a `validateNoUnknownYamlKeys(...)` pass (or extend `ConfigParser.parse(...)` to reject unknown top-level keys) that lists `appLinks` and `customTabs` as now-removed and fails with: `'[<slug>] 'appLinks' has been removed; see ADR-0006. Use 'passkeys.enabled' for in-WebView authentication.` and the analogous message for `customTabs`.

#### 1.9 Build files

- `gradle/libs.versions.toml`: remove `androidx-browser = "1.8.0"` (line 14) and the `androidx-browser = { ... }` library entry (line 45). Remove the `# AndroidX Custom Tabs` comment header.
- `code/app/build.gradle.kts`: remove the `// AndroidX Custom Tabs` comment and `implementation(libs.androidx.browser)` (lines 76–77).
- `settings.gradle.kts`: remove `implementation(libs.androidx.browser)` (line 178) from `bootstrapGeneratedBuildFile(...)`.

#### 1.10 App configs

Edit every `apps/*/config.yaml` that references either section. Each edit is a deletion only; no replacement is offered (per Non-Goals):

- `apps/exampleapp-h/config.yaml` — delete the `customTabs:` block (`enabled: true` with `allowedLoginUrls: [https://auth.example.com]`). The `https://auth.example.com` origin should also be reconsidered: if it is only used as a Custom Tabs login target, it should be removed from `site.allowedOrigins` as well; if it is loaded in-WebView, it stays. The audit (Phase 2) decides.
- `apps/exampleapp-g/config.yaml` — delete `appLinks:` and `customTabs:` blocks.
- `apps/webapp-e/config.yaml` — delete the `appLinks:` block (currently `enabled: false`) and the commented-out `customTabs:` block.
- `apps/exampleapp/config.yaml` — delete the `appLinks:` block.
- `apps/exampleweb/config.yaml` — delete the `appLinks:` block.

#### 1.11 Tests

- `plugin/src/test/java/app/webview/generator/config/ConfigParserTest.kt`: remove the `appLinks`-asserting cases at lines 66, 133–134, 190–191, 320–322. Add new negative cases: `parsing config with 'appLinks' key fails with ADR-0006 message` and `parsing config with 'customTabs' key fails with ADR-0006 message`.
- `plugin/src/test/java/app/webview/generator/assetlinks/DigitalAssetLinksGeneratorTest.kt`: remove `generate with appLinks enabled includes handle_all_urls` (lines 34–43), `generate without appLinks does NOT include handle_all_urls` (lines 49–57), and `generateWithFingerprints with appLinks` (lines 124–129). Replace with `generate emits only get_login_creds relation even when appLinks-style input is absent` and `generateWithFingerprints emits only get_login_creds`.
- `code/app/src/androidTest/java/app/webview/security/NavigationSecurityTest.kt`: delete `testDeepLinkWithAttackerUrlBlocked` (lines 301–313). Add `testActivityIsNotReachableByActionView`: start a third-party `Intent(ACTION_VIEW, Uri.parse("https://<configured-host>/path"))` and assert it does NOT resolve to the generated app's `MainActivity` (because the manifest has no matching `BROWSABLE` filter) and does NOT load the URL in the WebView.

#### 1.12 Code that MUST remain unchanged (passkeys-within-WebView)

The following are explicitly **not** touched by Phase 1 and the audit must not regress them:

- `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt` — `XWebSettingsCompat.setWebAuthenticationSupport(webView.settings, WEB_AUTHENTICATION_SUPPORT_FOR_APP)` and the `PASSKEYS_ENABLED` / `PASSKEYS_RELYING_PARTY_ID` config reads.
- The `passkeys` section in `WebViewAppConfig.kt` / `ConfigParser.kt` / `ConfigValidator.kt` and the corresponding fields in `AppGenerator.kt`'s `AppConfig.kt` template.
- Generation of the `delegate_permission/common.get_login_creds` relation in `DigitalAssetLinksGenerator.kt` (still required for passkey-enabled apps).
- ADR-0001 *Passkeys and WebAuthn*: unchanged.

### Phase 2 — Connection Containment Audit

After Phase 1 is merged and the build is green, perform a second, audit-only change set whose deliverable is a set of unit tests, E2E tests, and a release-pipeline check that together prove every outbound connection is contained.

#### 2.1 Enumerate all outbound-connection entry points

The complete set of code paths that can send an outbound `Intent` or cause the WebView to load a URL is:

1. `HardenedWebViewClient.shouldOverrideUrlLoading(view, request)` — modern overload.
2. `HardenedWebViewClient.shouldOverrideUrlLoading(view, url)` — deprecated overload.
3. `HardenedWebChromeClient.onCreateWindow(view, isDialog, isUserGesture, resultMsg)`.
4. `MainActivity.handleIntent(intent)` — after Phase 1, this only loads `start_url`.
5. `OriginAllowlist.handleExternalScheme(urlString, context)` — for `mailto:`/`tel:`/`sms:`.
6. `PasskeyManager.initialize()` / `setupWebView(webView)` — internal `WebSettingsCompat` calls; never launch an intent. Verified non-launching by inspection and a unit test that asserts no `startActivity` is called on a mock `Context`.
7. Notification / push / PiP open-URL paths — none exist today. Any future addition (e.g. notification tap) must route through a single `loadUrlIfAllowlisted(url)` helper that this audit introduces (Phase 2.4).

After Phase 1, paths 1, 3, and 4 are revised; paths 5 and 6 stay; the Custom Tabs path (formerly paths in `ChromeCustomTabsHelper` / `WebAuthnLoginHandler` / `UntrustedOriginHandler.openInBrowser`) no longer exists.

#### 2.2 Per-path verification criteria

For each entry point, the audit must produce a passing test that proves the allowlist-or-block invariant:

- **Path 1 & 2 — `shouldOverrideUrlLoading`.** Add unit tests (Robolectric or plain JVM with a fake `WebResourceRequest`) covering: (a) `https://<allowed-origin>/path` → returns `false` (load in-WebView); (b) `https://<untrusted-host>/path` → returns `true`, never calls `context.startActivity(...)`, and emits a snackbar; (c) `intent://...#Intent;scheme=https;end` → returns `true`; (d) `http://...`, `file://...`, `content://...`, `data:...`, `javascript:...` → each returns `true` with no external launch. The audit grep (Phase 2.5) additionally asserts that no `startActivity` call site in `HardenedWebViewClient.kt` or `HardenedWebChromeClient.kt` references an `https` `Uri`.
- **Path 3 — `onCreateWindow`.** Add an E2E test that loads an HTML page which calls `window.open('https://attacker.com')` and asserts: the attacker URL is not loaded in any `WebView`, the foreground app does not change, and `PackageManager` resolution of `Intent(ACTION_VIEW, https://attacker.com)` does not point to the generated app.
- **Path 4 — `handleIntent`.** Add a unit test invoking `MainActivity.handleIntent(Intent(ACTION_VIEW, Uri.parse("https://<allowed-host>/anything")))` and asserting the WebView's `url` is still `start_url`; i.e. `intent.data` is ignored. Pair with the Phase 1.11 E2E test `testActivityIsNotReachableByActionView`.
- **Path 5 — `handleExternalScheme`.** Add a unit test that calls `handleExternalScheme("https://<allowed-host>", context)` and asserts it returns `false` and does NOT call `startActivity` (the scheme is not in `allowedSchemes` and an explicit guard `if (scheme == "http" || scheme == "https") return false` is added at the top of the method in `OriginAllowlist.kt` lines 88–107, ahead of the existing `scheme !in allowedSchemes` check). Keep passing for `mailto:`/`tel:`/`sms:` inputs that are configured in `allowedSchemes`.
- **Path 6 — `PasskeyManager`.** Unit test with a mock `Context` proving `PasskeyManager.setupWebView(webView)` never calls `context.startActivity(...)` and only invokes `WebSettingsCompat.setWebAuthenticationSupport`.

#### 2.3 Manifest release check

Add a repository-owned script `scripts/ci/verify-connection-containment.sh` (and a thin `scripts/ci` wrapper for the CI provider) that, after `assembleRelease`:

1. Dumps every generated app's merged `AndroidManifest.xml` (from `build/outputs/.../AndroidManifest.xml` or via `processReleaseManifest` task output).
2. Greps for `android.intent.action.VIEW`, `android.intent.category.BROWSABLE`, and `android:autoVerify="true"` on `MainActivity`.
3. Fails the release if any match is found.

The same script greps the merged manifest for `android.permission.${anything}` beyond the configured `permissions` list and for any `<service>`, `<receiver>`, or `<provider>` with `android:exported="true"` (per ADR-0001 *Android components*).

#### 2.4 Single allowlist entry helper

Introduce a single private helper in `MainActivity` (or a new `app.webview.security.UrlLoader`):

```kotlin
internal fun loadUrlIfAllowlisted(url: String, context: Context, webViewClient: HardenedWebViewClient) {
    if (originAllowlist.isAllowedForNavigation(url)) {
        webViewClient.loadUrl(url)
    } else {
        webViewClient.showSnackbar("Blocked: $url")
    }
}
```

Every future code path that wants to load a URL from a non-navigation source (notification tap, push open-handle, PiP deep-link, etc.) MUST go through this helper. Phase 2 adds the helper and a unit test, even though the only current caller is `handleIntent`'s `start_url` load (which is allowlist-validated by `ConfigValidator.validateStartUrlInAllowedOrigins`).

#### 2.5 Static-analysis guard

Add a Gradle task `verifyConnectionContainment` (registered in `WebViewifyPlugin.kt` alongside `validateWebViewAppConfigs`) that runs a repository-owned scan over `code/app/src/main/java` and the generated `src/main/java` and fails if any of the following symbols appear:

- `androidx.browser.customtabs.`
- `CustomTabsIntent`, `CustomTabsService`, `CustomTabsClient`, `CustomTabsSession`
- `WebAuthnLoginHandler`
- `Intent(ACTION_VIEW` together with `startActivity`
- `Intent.FLAG_ACTIVITY_NEW_TASK` together with a `Uri` whose scheme is `https`

Run `verifyConnectionContainment` in the release CI pipeline after `assembleAllWebViewAppsRelease` and before artifact signing.

#### 2.6 Audit acceptance criteria

Phase 2 is complete only when all of the following hold:

- Every entry point in Phase 2.1 has a passing unit or E2E test proving allowlist-or-block, with no `startActivity` invocation on an `https` URL.
- The merged manifest of every generated app contains only the `MAIN`/`LAUNCHER` intent-filter on `MainActivity`; no `ACTION_VIEW`, `BROWSABLE`, or `autoVerify` filters are present.
- `gradle/libs.versions.toml`, `code/app/build.gradle.kts`, `plugin/.../AppGenerator.kt`, and `settings.gradle.kts` contain zero references to `androidx.browser`.
- `rg "CustomTabs|WebAuthnLogin|openInBrowser|ACTION_VIEW" code/app/src/main/java` returns empty.
- The new `scripts/ci/verify-connection-containment.sh` is green on CI for every generated sample app.
- The E2E coverage matrix (ADR-0001 *Testing Strategy*) gains new IDs:
  - `ADR-0006-CC-01`: off-origin HTTPS navigation shows "Blocked" snackbar, no external browser launch.
  - `ADR-0006-CC-02`: `window.open('https://attacker.com')` does not leave the app.
  - `ADR-0006-CC-03`: `Intent(ACTION_VIEW, ...)` from a third-party app does not resolve to the generated app.
  - `ADR-0006-CC-04`: `mailto:`/`tel:`/`sms:` configured in `allowedSchemes` launch external intents; `https://` does not.
  - `ADR-0006-CC-05`: `PasskeyManager` never calls `startActivity` (passkeys stay in-WebView).

## Formal Revisions to Prior ADRs

This ADR supersedes the following statements in ADR-0001 and ADR-0004. Each superseded clause is reproduced here so the documentation evolves consistently with the code.

### ADR-0001 *Navigation Policy*

**Superseded text:**

> Any remaining untrusted `https://` origins will prompt the user whether it opens in the system browser or is blocked, BEFORE any network connection is made (to avoid leaking traffic). Users can opt-in, for the current process lifetime ("Remember until I close the app"), to always open-in-browser or block, per untrusted origin.

**Revised text:**

> Any remaining untrusted `https://` origin is blocked in-app. No system-browser or Custom Tab launch is offered, even on explicit user opt-in. The user is informed via a non-blocking in-app snackbar; no traffic leaves the app until an allowed origin is loaded.

### ADR-0001 *Android components*

**Superseded text:**

> If verified app links are enabled, the same activity may be exported with an `autoVerify` intent filter for configured hosts.
>
> All services, receivers, and providers are absent or `android:exported="false"`.
>
> App-link and deep-link handlers must validate the full URL with the same navigation allowlist before loading it.
>
> The app must never load URLs from arbitrary external intent extras. `ACTION_VIEW` handling is allowed only for verified app links or explicitly configured schemes, and the final URL must pass the same allowlist before any WebView load.

**Revised text:**

> Only the launcher activity is exported, and it carries only the `MAIN`/`LAUNCHER` intent-filter. No `ACTION_VIEW`, `BROWSABLE`, or `autoVerify` intent-filters are generated for any activity, and the app does not accept deep-link or app-link callbacks. `MainActivity` ignores `intent.data` and always loads the configured `startUrl`. All services, receivers, and providers are absent or `android:exported="false"`.

### ADR-0001 *Config Schema*

**Superseded block:**

```yaml
appLinks:
  enabled: true
  hosts:
    - exampleapp.example.com
```

**Revised:** removed. The `appLinks` and `customTabs` keys are no longer accepted; `ConfigValidator` rejects them with a message pointing at ADR-0006.

### ADR-0001 *Validation rules*

**Superseded rule:**

> App-link hosts must be a subset of configured hosts.

**Revised:** removed.

### ADR-0001 *Threat Model* and *Alternatives Considered → Custom Tabs*

**Superseded text:**

> Custom Tabs are secure for opening external links and should be used for off-origin navigation, but they are not suitable as the main app container because session data is browser-owned and shared with the user's browser profile.
>
> Rejected as the primary container. Accepted for external URL handling.

**Revised text:**

> Custom Tabs share the browser provider's profile and break the per-app WebView data isolation invariant. Off-origin HTTPS navigation is blocked in-app; no Custom Tab launch is offered for any URL. Rejected for both the primary container and external URL handling.

### ADR-0004 § 5 *Chrome Custom Tabs for WebAuthn Login*

**Superseded in full.** The `ChromeCustomTabsHelper`, `WebAuthnLoginHandler`, `allowedLoginUrls` config, `CustomTabsSession`/`CustomTabsClient` bindings, `BROWSABLE` callback intent-filter, and the fallback-to-WebView logic are removed. WebAuthn is supported exclusively via passkeys-within-WebView (`PasskeyManager` + AndroidX WebKit `WebSettingsCompat.setWebAuthenticationSupport`) and the `delegate_permission/common.get_login_creds` Digital Asset Links relation; sites that do not publish the association cannot use WebAuthn from the generated app.

## Consequences

### Positive

- The generated app's WebView profile is the only place first-party state can live. There is no path that escapes the app into the browser provider's profile and back, so the per-app data-isolation invariant (ADR-0001 *WebView Data Isolation*) holds for all navigations, not just allowed ones.
- The launcher activity's exported surface shrinks to `MAIN`/`LAUNCHER`. No external app, notification, or `intent://` URL can inject a URL into the WebView; `MainActivity` always loads `startUrl`.
- `androidx.browser` is dropped from the dependency set, removing ~2 MB from the APK (ADR-0004 § 5 *Negative*) and one third-party SDK from the supply chain.
- The security model is reduced to one rule: *allowed origin → load in-WebView; everything else → block*. This is testable infeasibly and auditable by a single grep.
- Passkeys-within-WebView remains the only WebAuthn path, eliminating the divergence where two different mechanisms (Custom Tabs browser auth vs. in-WebView passkeys) could produce different identities for the same user.

### Negative

- Sites that currently rely on the Custom Tabs WebAuthn workaround (e.g. an `apps/webapp-e/config.yaml` whose `customTabs.allowedLoginUrls` is `https://login.microsoftonline.com`, currently commented out) will not be able to complete WebAuthn unless the website publishes the Digital Asset Links `get_login_creds` association for the generated app's package and signing certificate.
- Deep-link entry from other apps no longer works. A user tapping an `https://exampleapp.example.com/...` link in another app will open the system browser, not the generated ExampleApp. This is an intentional narrowing; the trade-off is documented in ADR-0001 *Non-Goals* ("Building a general-purpose browser").
- The ADR-0001 *Navigation Policy* affordance that let a user explicitly opt to "open in browser" for an untrusted origin is removed. Users who previously relied on it will instead see a "Blocked" snackbar. No data leaves the app, which is the intended security posture.
- Removing `UntrustedOriginHandler` (or emptying it) removes the per-process "remember" affordance. A future ADR may reintroduce a non-launching "Trust this origin for this session" toggle that adds the origin to a runtime copy of `allowedOrigins` *without* launching anything external; that is out of scope here.

## Follow-Up Work

1. **Phase 1 implementation** (deletions and surgical edits above) committed as `refactor(security): remove Chrome Custom Tabs and deep-link callbacks` plus `feat(security): reject removed config keys per ADR-0006`, with `apps/*` config edits in a separate `chore(apps): drop appLinks/customTabs config per ADR-0006` commit.
2. **Phase 2 implementation** (helper, unit + E2E tests, `verifyConnectionContainment` task, `scripts/ci/verify-connection-containment.sh`) committed as `test(security): add connection-containment audit per ADR-0006`.
3. **ADR index**: update this ADR's Status from `Proposed` to `Accepted` once Phase 1 merges, and to `Implemented` once Phase 2 is green on CI for every sample app.
4. **E2E coverage matrix**: add the `ADR-0006-CC-*` IDs to the matrix published by the release pipeline (ADR-0001 *Coverage policy*).
5. **Vulnerability disclosure**: per the project's AGENTS.md security rule, if any of the removed Custom Tabs / deep-link paths is later found to have been shipped in a tagged release with a real identity-leak or URL-injection risk, write a CVSS v3 disclosure under `docs/security/` and, for the `THE_REPO_OWNER` repo owner, publish it automatically as a forge issue and in repo docs. Otherwise, store the disclosure locally for the user to publish manually.

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps (`docs/adr/0001-secure-android-webview-template-apps.md`)
- ADR-0002: Implementation Status and Deviations from ADR-0001 (`docs/adr/0002-implementation-status-and-deviations.md`)
- ADR-0004: Sensor Isolation, Jetpack Compose Migration, Video Playback, Picture-in-Picture, and Chrome Custom Tabs (`docs/adr/0004-sensor-compose-video-pip-custom-tabs.md`)
- Android WebView navigation policy: https://developer.android.com/develop/ui/views/layout/webapps/managing-webview
- Android Verified App Links: https://developer.android.com/training/app-links/verify-applinks
- AndroidX WebKit Web Authentication support: https://developer.android.com/reference/androidx/webkit/WebSettingsCompat#setWebAuthenticationSupport(android.webkit.WebSettings,int)
- Android Credential Manager for WebView: https://developer.android.com/identity/sign-in/credential-manager-webview
- Digital Asset Links: https://developers.google.com/digital-asset-links
- Chrome Custom Tabs (rejected by this ADR): https://developer.chrome.com/docs/android/custom-tabs