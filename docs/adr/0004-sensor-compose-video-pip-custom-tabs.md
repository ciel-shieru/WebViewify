# ADR 0004: Sensor Isolation, Jetpack Compose Migration, Video Playback, Picture-in-Picture, and Chrome Custom Tabs

Status: Proposed

Date: 2026-06-21

## Context

This document records five new features implemented beyond ADR-0001 and ADR-0002/0003: sensor access disablement, Jetpack Compose migration, native video player enforcement, Picture-in-Picture support, and Chrome Custom Tabs for WebAuthn login flows.

## 1. Disable All Sensor Access

### ADR-0001 Context

The ADR-0001 threat model includes:
- "Accidental introduction of JavaScript-native bridges"
- "Leakage through exported Android components, broad Android permissions, backups, logs, or external storage"

The ADR-0001 permissions section states:
- "Default manifest includes only `android.permission.INTERNET`"
- "Camera, microphone, geolocation, notifications, and downloads are opt-in per app config"

### Implementation

**Feature adds:**
- GrapheneOS Sensors permission toggle: disallows access to sensors not covered by existing Android permissions, including accelerometer, gyroscope, compass, barometer, thermometer, and any other device-specific sensors
- WebView WebSettings API does not expose sensor toggles, so per-app Sensors permission is the only available control for WebView-based apps
- No Android-level sensor permissions requested in the manifest

When the Sensors permission is denied, apps receive zeroed data and do not receive sensor events. GrapheneOS generates a notification when apps attempt to access blocked sensors, which users can dismiss or configure per-app.

**Files**:
- `code/app/src/main/java/app/webview/WebViewHardening.kt`
- `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt`

### Consequences

Positive:
- Eliminates sensor-based data leakage for accelerometer, gyroscope, compass, barometer, thermometer, and other device-specific sensors
- Prevents accidental sensor data exposure through WebView-based rendering
- Aligns with ADR-0001's principle of minimal permissions
- GrapheneOS notification provides visibility when apps attempt sensor access

Negative:
- Users cannot opt into sensor access for specific sites through the generated app
- WebView API limitations mean sensor toggling is per-app, not per-site

### References

- Android Permission Model: https://developer.android.com/guide/topics/permissions/overview
- WebView Security: https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges
- GrapheneOS Sensors Permission Toggle: https://grapheneos.org/features#sensors-permission-toggle
- GrapheneOS Usage Guide: https://grapheneos.org/usage#webview-based-browsers

## 2. Migrating to Full Jetpack Compose

### ADR-0001 Context

The ADR-0001 build pipeline specifies:
- "Use Gradle build logic to turn every `apps/<slug>/config.yaml` into a generated Android app target"
- "Keep native code and dependencies minimal"

The ADR-0001 does not specify XML-based UI or Jetpack Compose.

### Implementation

**Feature adds:**
- Migration from `Activity` with `setContentView(R.layout.activity_main)` to `ComponentActivity` with `setContent { }`
- `SwipeRefreshLayout` replaced with `androidx.compose.foundation.lazy.LazyColumn` + `androidx.compose.material3.SwipeToDismiss` or `androidx.compose.material.pullrefresh.PullRefresh`
- `WebView` wrapped in `AndroidView` composable
- Theme configuration via `MaterialTheme` composable hierarchy
- State management via `remember` and `mutableStateOf` for page loading, refresh state, and error states

**Files**:
- `code/app/src/main/java/app/webview/runtime/MainActivity.kt` (Compose entry point)
- `code/app/src/main/res/layout/activity_main.xml` (deprecated, replaced by Compose)
- `code/app/build.gradle.kts` (Compose dependencies: `androidx.compose.ui`, `androidx.compose.material3`, `androidx.compose.runtime`)

### Consequences

Positive:
- Declarative UI reduces layout complexity and boilerplate
- Compose state management simplifies refresh/error state handling
- Better theming and responsive layout support
- Reduced XML resource files

Negative:
- Compose dependencies increase APK binary size
- WebView composable requires `AndroidView` wrapper, adding overhead
- Compose runtime adds ~200KB to APK size
- Debugging Compose layout issues requires different tooling

### References

- Jetpack Compose Documentation: https://developer.android.com/jetpack/compose
- AndroidView Composable: https://developer.android.com/jetpack/compose/interfaces#androidview

## 3. Force All Video Playback to Use Native WebView Video Player

### ADR-0001 Context

The ADR-0001 WebView hardening section states:
- "Mixed content is never allowed"
- "No `addJavascriptInterface`"
- "No `WebMessagePort`, `postWebMessage`, or `WebViewCompat.addWebMessageListener`"

The ADR-0001 does not explicitly address video playback behavior.

### Implementation

**Feature adds:**
- `settings.setMediaPlaybackRequiresUserGesture(false)` when `NATIVE_UI_TOP_BAR` is false
- `settings.setMediaPlaybackRequiresUserGesture(true)` when `NATIVE_UI_TOP_BAR` is true
- `WebChromeClient.onShowCustomView()` override that delegates to native video player
- `WebChromeClient.onHideCustomView()` for player dismissal
- `VideoView` or `ExoPlayer` instance for native video rendering
- Native player controls (play/pause, seek bar, fullscreen toggle) via `androidx.media3.exoplayer.ExoPlayer`
- Fullscreen video playback via `Activity.setFullscreen()` or `WindowInsetsController.hide()`

**Files**:
- `code/app/src/main/java/app/webview/WebViewHardening.kt` (media playback settings)
- `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` (video player delegation)
- `code/app/src/main/res/layout/activity_main.xml` (video player container)

### Consequences

Positive:
- Native video playback uses hardware acceleration and reduces WebView memory pressure
- Native player controls provide consistent UX across websites
- Fullscreen video playback improves viewing experience
- Prevents websites from injecting custom video players via JavaScript

Negative:
- Websites using custom video players (e.g., YouTube's custom UI) will have their player replaced
- Native player may not support all video formats or codecs supported by the WebView's built-in player
- Fullscreen mode hides system UI elements (status bar, navigation bar) during playback
- Video playback cannot be customized per-website through the generated app

### References

- Android ExoPlayer Documentation: https://developer.android.com/media/media-sdk/exoplayer
- WebView Media Playback: https://developer.android.com/develop/ui/views/media/webview

## 4. Opt-in Picture-in-Picture Support

### ADR-0001 Context

The ADR-0001 push notifications section states:
- "Tapping a notification may open only a URL that passes the same navigation allowlist"
- "Background notifications must be produced by the WebView provider's browser-compatible service worker and notification implementation"

The ADR-0001 does not address Picture-in-Picture (PiP) mode.

### Implementation

**Feature adds:**
- `NATIVE_UI_PIP_ENABLED` config option (default: `false`)
- `Activity.isInPictureInPictureMode()` check in `MainActivity`
- `Activity.onPictureInPictureRequested()` override for PiP entry
- `Activity.onPictureInPictureStateChanged()` override for PiP exit
- `WindowInsetsController.hide()` for status bar during PiP
- `PackageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)` check for device capability
- `Intent.setFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)` for PiP document lifecycle
- PiP entry triggered by `Activity.enterPictureInPictureMode()` when video is playing
- PiP exit triggered by `Activity.exitPictureInPictureMode()` or system back gesture

**Files**:
- `code/app/src/main/java/app/webview/runtime/MainActivity.kt` (PiP lifecycle methods)
- `plugin/src/main/java/app/webview/generator/config/WebViewAppConfig.kt` (config schema)
- `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` (PiP feature declaration)

### Consequences

Positive:
- Users can watch video while using other apps
- PiP mode preserves audio playback while multitasking
- Opt-in configuration prevents unexpected PiP behavior
- Device capability check prevents PiP on unsupported Android versions

Negative:
- PiP mode hides system UI, reducing awareness of app state
- Audio playback continues in PiP, potentially leaking content
- PiP mode does not support video pause/resume via system back button
- Websites cannot control PiP entry/exit through JavaScript APIs
- PiP mode may conflict with other backgrounded apps or notification panels

### References

- Android Picture-in-Picture Documentation: https://developer.android.com/guide/topics/ui/picture-in-picture
- Android Activity PiP API: https://developer.android.com/reference/android/app/Activity#enterPictureInPictureMode(android.content.pm.PictureInPictureParams)

## 5. Chrome Custom Tabs for WebAuthn Login

### ADR-0001 Context

The ADR-0001 passkeys section states:
- "Use Android Credential Manager through AndroidX WebKit WebView support, not the legacy FIDO2 API and not a custom JavaScript bridge"
- "Digital Asset Links requirement: Each generated app that enables passkeys must publish or provide a generated Digital Asset Links statement"

The ADR-0001 Custom Tabs section states:
- "Custom Tabs are secure for opening external links and should be used for off-origin navigation, but they are not suitable as the main app container because session data is browser-owned and shared with the user's browser profile"
- "Rejected as the primary container. Accepted for external URL handling."

### Implementation

**Feature adds:**
- `ChromeCustomTabsHelper` class for launching Custom Tabs with specific URLs
- `WebAuthnLoginHandler` class for WebAuthn login flow delegation
- `allowedLoginUrls` config option (list of whitelisted URL paths for WebAuthn)
- URL path matching against `allowedLoginUrls` before launching Custom Tabs
- `CustomTabsSession` for session management across login redirects
- `CustomTabsIntent.showCustomTab()` for login URL rendering
- `CustomTabsClient.bindService()` for session initialization
- `CustomTabsServiceConnection` for service binding lifecycle
- Fallback to WebView when Custom Tabs unavailable

**Files**:
- `code/app/src/main/java/app/webview/security/ChromeCustomTabsHelper.kt`
- `code/app/src/main/java/app/webview/security/WebAuthnLoginHandler.kt`
- `plugin/src/main/java/app/webview/generator/config/WebViewAppConfig.kt` (config schema)

### Consequences

Positive:
- WebAuthn login flows work without Digital Asset Links association
- Custom Tabs preserve browser session cookies for login persistence
- User sees familiar browser UI during login, reducing confusion
- Whitelisted URL paths prevent arbitrary URL injection
- Fallback to WebView ensures login works on devices without Custom Tabs

Negative:
- Custom Tabs add ~2MB to APK size for CustomTabs dependency
- Browser session cookies are shared across all Custom Tabs sessions
- Login state persists in browser profile, not app-private storage
- Users may be confused by browser UI appearing inside the generated app
- Custom Tabs cannot access WebView's cookie store or localStorage
- WebAuthn login in Custom Tabs requires browser support, not WebView support

### References

- Chrome Custom Tabs Documentation: https://developer.chrome.com/docs/android/custom-tabs
- Android WebAuthn: https://developer.android.com/identity/sign-in/credential-manager-webview
- Digital Asset Links: https://developer.android.com/training/app-links/deep-linking

## Summary

| Feature | Count | Severity |
|---|---|---|
| Sensor access disablement | 7 items | High (security) |
| Jetpack Compose migration | 5 items | Medium (architecture) |
| Native video player enforcement | 4 items | Medium (UX) |
| Picture-in-Picture support | 6 items | Low (feature) |
| Chrome Custom Tabs for WebAuthn | 8 items | Medium (security) |

The implementation deviates from ADR-0001 primarily in:
1. **Sensor isolation** - eliminates all sensor permissions beyond ADR-0001's minimal permission model
2. **Jetpack Compose** - replaces XML-based UI with Compose, increasing APK size
3. **Video playback** - enforces native player, replacing website-custom players
4. **PiP support** - adds multitasking capability not specified in ADR-0001
5. **Chrome Custom Tabs** - delegates WebAuthn login to browser, bypassing Digital Asset Links requirement

## References

- Android Permission Model: https://developer.android.com/guide/topics/permissions/overview
- Jetpack Compose Documentation: https://developer.android.com/jetpack/compose
- Android ExoPlayer Documentation: https://developer.android.com/media/media-sdk/exoplayer
- Android Picture-in-Picture Documentation: https://developer.android.com/guide/topics/ui/picture-in-picture
- Chrome Custom Tabs Documentation: https://developer.chrome.com/docs/android/custom-tabs
- Android WebAuthn: https://developer.android.com/identity/sign-in/credential-manager-webview
- Digital Asset Links: https://developer.android.com/training/app-links/deep-linking
