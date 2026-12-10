package app.webview.generator.config

import kotlinx.schema.Description
import kotlinx.schema.Schema

@Description("Application metadata: name, package ID, and versioning")
@Schema
data class AppConfig(
    @Description("Human-readable application name displayed to end users")
    val name: String,
    @Description("Unique Android package identifier in reverse-DNS format (e.g. com.example.app)")
    val applicationId: String,
    @Description("Human-readable version string (semantic versioning, e.g. 1.0.0)")
    val versionName: String,
    @Description("Monotonically increasing integer for Android version management")
    val versionCode: Int
)

@Description("Target website settings: start page, allowed navigation origins, and scheme controls")
@Schema
data class SiteConfig(
    @Description("HTTPS URL loaded as the initial page when the app launches")
    val startUrl: String,
    @Description("HTTPS origins allowed for navigation; may include one-level wildcard forms (https://*.example.com)")
    val allowedOrigins: List<String>,
    @Description("Extra URI schemes allowed beyond defaults (e.g. mailto, tel, sms)")
    val allowedSchemes: List<String> = emptyList(),
    @Description("Three-state subresource origin filter: absent=null (filter inactive), empty=block all, non-empty=allow listed origins only")
    val subresourceOrigins: List<String>? = null,
    @Description("Origins whose blocked subresource requests should not emit Compose snackbar warnings")
    val subresourceBlockSilence: List<String>? = null
)

@Description("WebView feature flags and security hardening settings")
@Schema
data class WebViewConfig(
    @Description("Enable JavaScript execution in the WebView")
    val javaScriptEnabled: Boolean = true,
    @Description("Enable DOM and local storage APIs")
    val domStorageEnabled: Boolean = true,
    @Description("Enable WebSQL database support")
    val databaseEnabled: Boolean = false,
    @Description("Allow file downloads; requires enableDownloadsJustification when true")
    val enableDownloads: Boolean = false,
    @Description("Permit navigation to file:// URLs")
    val allowFileAccess: Boolean = false,
    @Description("Permit navigation to content:// URLs")
    val allowContentAccess: Boolean = false,
    @Description("Mixed content policy; one of: never (block all), always (allow all), compatibility (allow over HTTPS)")
    val mixedContentMode: String = "never",
    @Description("Enable Safe Browsing via the WebView provider")
    val safeBrowsing: Boolean = false,
    @Description("Allow third-party cookies; requires allowThirdPartyCookiesJustification when true")
    val allowThirdPartyCookies: Boolean = false,
    @Description("Require user gesture for media playback (blocks autoplay)")
    val mediaPlaybackRequiresUserGesture: Boolean = true,
    @Description("Allow user pinch-to-zoom gestures on pages")
    val zoom: Boolean = true,
    @Description("Text justification (minimum 10 characters, no sentinels) required when allowThirdPartyCookies is true")
    val allowThirdPartyCookiesJustification: String? = null,
    @Description("Text justification (minimum 10 characters, no sentinels) required when enableDownloads is true")
    val enableDownloadsJustification: String? = null,
    @Description("Substantive justification required for mixed-content modes other than never")
    val mixedContentJustification: String? = null
)

@Description("Push notification integration settings")
@Schema
data class PushNotificationsConfig(
    @Description("Push delivery is not implemented; enabled must be false")
    val enabled: Boolean = false,
    @Description("Reserved delivery mode; web-push and native transports are not implemented")
    val mode: String = "none",
    @Description("Non-GMS native provider; one of: none, unifiedpush (GMS providers like fcm are rejected)")
    val nativeProvider: String = "none",
    @Description("HTTPS registration endpoint URL for native push (required when mode is native)")
    val registrationEndpoint: String? = null,
    @Description("Origins authorized to send push messages to this app")
    val allowedOrigins: List<String> = emptyList()
)

@Description("Passkey and WebAuthn settings using Android Credential Manager")
@Schema
data class PasskeysConfig(
    @Description("Enable passkey support via the Android Credential Manager API")
    val enabled: Boolean = false,
    @Description("Relying party domain that must match an entry in allowedOrigins (required when enabled)")
    val relyingPartyId: String? = null
)

@Description("Orientation-specific default zoom percentages (1-100)")
@Schema
data class OrientationZoomConfig(
    @Description("Default zoom percentage in portrait orientation (1-100)")
    val vertical: Int? = null,
    @Description("Default zoom percentage in landscape orientation (1-100)")
    val horizontal: Int? = null
)

@Description("Orientation-specific default fullscreen states")
@Schema
data class OrientationFullscreenConfig(
    @Description("Default fullscreen state in portrait orientation")
    val vertical: Boolean? = null,
    @Description("Default fullscreen state in landscape orientation")
    val horizontal: Boolean? = null
)

@Description("Native UI feature toggles and behavior flags")
@Schema
data class NativeUiConfig(
    @Description("Show native Chrome-style address bar at the top of the screen")
    val topBar: Boolean = false,
    @Description("Enable pull-to-refresh gesture on the WebView")
    val pullToRefresh: Boolean = true,
    @Description("Show a custom offline screen when no network is available")
    val offlineScreen: Boolean = true,
    @Description("Enable Picture-in-Picture mode for video playback")
    val pipEnabled: Boolean = false,
    @Description("Show Clear site data option in the overflow menu")
    val clearDataAffordance: Boolean = false,
    @Description("Enable gradient blending on system bars based on webpage background colors")
    val systemBarGradient: Boolean = false,
    @Description("Allow the activity to retain state and run in the background")
    val backgroundActivity: Boolean = true,
    @Description("Restore the last visited URL when the app is relaunched")
    val restoreLastUrlAfterClose: Boolean = true,
    @Description("Per-orientation default zoom configuration (1-100 range)")
    val defaultZoom: OrientationZoomConfig? = null,
    @Description("Per-orientation default fullscreen configuration")
    val defaultFullscreen: OrientationFullscreenConfig? = null
)

@Description("Release signing keystore configuration")
@Schema
data class SigningConfig(
    @Description("Key store alias for the release signing certificate")
    val keyAlias: String? = null
)

@Description("App branding overrides")
@Schema
data class BrandingConfig(
    @Description("Filesystem path to a custom app icon image; auto-scaled for all required densities")
    val icon: String? = null
)

@Description("Root configuration schema for a WebViewify-generated Android WebView application")
@Schema
data class WebViewAppConfig(
    @Description("Application metadata: name, applicationId, versionName, versionCode")
    val app: AppConfig,
    @Description("Website configuration: startUrl, allowedOrigins, allowedSchemes, subresourceOrigins")
    val site: SiteConfig,
    @Description("WebView hardening: JavaScript, storage, security, media, and zoom controls")
    val webView: WebViewConfig = WebViewConfig(),
    @Description("Opt-in Android permissions using supported shorthand names only")
    val permissions: List<String> = emptyList(),
    @Description("Reserved push settings; push delivery is not implemented")
    val pushNotifications: PushNotificationsConfig = PushNotificationsConfig(),
    @Description("Passkey / WebAuthn via Android Credential Manager")
    val passkeys: PasskeysConfig = PasskeysConfig(),
    @Description("Native UI features: top bar, pull-to-refresh, PiP, system bar gradient, etc.")
    val nativeUi: NativeUiConfig = NativeUiConfig(),
    @Description("Release signing keystore configuration")
    val signing: SigningConfig = SigningConfig(),
    @Description("App branding overrides such as a custom icon")
    val branding: BrandingConfig = BrandingConfig()
)
