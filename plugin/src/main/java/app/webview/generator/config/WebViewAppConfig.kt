package app.webview.generator.config

data class AppConfig(
    val name: String,
    val applicationId: String,
    val versionName: String,
    val versionCode: Int
)

data class SiteConfig(
    val startUrl: String,
    val allowedOrigins: List<String>,
    val allowedSchemes: List<String> = emptyList()
)

data class WebViewConfig(
    val javaScriptEnabled: Boolean = true,
    val domStorageEnabled: Boolean = true,
    val databaseEnabled: Boolean = true,
    val enableDownloads: Boolean = false,
    val allowFileAccess: Boolean = false,
    val allowContentAccess: Boolean = false,
    val mixedContentMode: String = "never",
    val safeBrowsing: Boolean = true,
    val allowThirdPartyCookies: Boolean = false,
    val mediaPlaybackRequiresUserGesture: Boolean = true,
    val zoom: Boolean = true
)

data class PushNotificationsConfig(
    val enabled: Boolean = false,
    val mode: String = "none",
    val nativeProvider: String = "none",
    val registrationEndpoint: String? = null,
    val allowedOrigins: List<String> = emptyList()
)

data class PasskeysConfig(
    val enabled: Boolean = false,
    val relyingPartyId: String? = null
)

data class NativeUiConfig(
    val topBar: Boolean = false,
    val pullToRefresh: Boolean = true,
    val offlineScreen: Boolean = true,
    val pipEnabled: Boolean = false
)

data class AppLinksConfig(
    val enabled: Boolean = false,
    val hosts: List<String> = emptyList()
)

data class SigningConfig(
    val keyAlias: String? = null
)

data class CustomTabsConfig(
    val enabled: Boolean = false,
    val allowedLoginUrls: List<String> = emptyList()
)

data class BrandingConfig(
    val icon: String? = null
)

data class WebViewAppConfig(
    val app: AppConfig,
    val site: SiteConfig,
    val webView: WebViewConfig = WebViewConfig(),
    val permissions: List<String> = listOf("internet"),
    val pushNotifications: PushNotificationsConfig = PushNotificationsConfig(),
    val passkeys: PasskeysConfig = PasskeysConfig(),
    val nativeUi: NativeUiConfig = NativeUiConfig(),
    val appLinks: AppLinksConfig = AppLinksConfig(),
    val signing: SigningConfig = SigningConfig(),
    val customTabs: CustomTabsConfig = CustomTabsConfig(),
    val branding: BrandingConfig = BrandingConfig()
)
