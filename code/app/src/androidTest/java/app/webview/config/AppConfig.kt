// ADR-0016 E2E test fixture (F-09).
// Provides a synthetic AppConfig on the androidTest classpath so the
// runtime ConfigLoader reflection resolves to this object instead of
// throwing and falling back to defaults. The test that uses this
// fixture flips the relevant flags to assert the wire-up behaviour
// end-to-end.
//
// Only the fields the wire-up tests need are present here; the
// ConfigLoader swallows ClassNotFoundException/NoSuchFieldException
// for everything else, so missing fields default to false/empty.
package app.webview.config

object AppConfig {
    const val PASSKEYS_ENABLED: Boolean = true
    val PASSKEYS_RELYING_PARTY_ID: String? = "test.example.com"

    const val PUSH_NOTIFICATIONS_ENABLED: Boolean = false
    const val PUSH_NOTIFICATIONS_MODE: String = "none"
    const val PUSH_NOTIFICATIONS_NATIVE_PROVIDER: String = "none"
    val PUSH_NOTIFICATIONS_REGISTRATION_ENDPOINT: String? = null
    val PUSH_NOTIFICATIONS_ALLOWED_ORIGINS: List<String> = emptyList()

    const val NATIVE_UI_PIP_ENABLED: Boolean = false
    const val NATIVE_UI_CLEAR_DATA_AFFORDANCE: Boolean = true
    const val NATIVE_UI_TOP_BAR: Boolean = false
    const val NATIVE_UI_PULL_TO_REFRESH: Boolean = true
    const val NATIVE_UI_OFFLINE_SCREEN: Boolean = true
    const val NATIVE_UI_SYSTEM_BAR_GRADIENT: Boolean = false
    val NATIVE_UI_DEFAULT_ZOOM_VERTICAL: Int? = null
    val NATIVE_UI_DEFAULT_ZOOM_HORIZONTAL: Int? = null
    val NATIVE_UI_DEFAULT_FULLSCREEN_VERTICAL: Boolean? = null
    val NATIVE_UI_DEFAULT_FULLSCREEN_HORIZONTAL: Boolean? = null

    const val WEBVIEW_JAVASCRIPT_ENABLED: Boolean = true
    const val WEBVIEW_DOM_STORAGE_ENABLED: Boolean = true
    const val WEBVIEW_DATABASE_ENABLED: Boolean = false
    const val WEBVIEW_ENABLE_DOWNLOADS: Boolean = false
    const val WEBVIEW_ALLOW_FILE_ACCESS: Boolean = false
    const val WEBVIEW_ALLOW_CONTENT_ACCESS: Boolean = false
    const val WEBVIEW_MIXED_CONTENT_MODE: String = "never"
    const val WEBVIEW_SAFE_BROWSING: Boolean = true
    const val WEBVIEW_ALLOW_THIRD_PARTY_COOKIES: Boolean = false
    const val WEBVIEW_MEDIA_PLAYBACK_REQUIRES_USER_GESTURE: Boolean = true
    const val WEBVIEW_ZOOM_ENABLED: Boolean = true

    val ALLOWED_ORIGINS: List<String> = listOf("https://example.com")
    val ALLOWED_SCHEMES: Set<String> = setOf("mailto", "tel", "sms")
    val PERMISSIONS: List<String> = listOf("internet")

    // ADR-0026: subresource filtering — default inactive for E2E tests
    val SUBRESOURCE_ORIGINS: List<String>? = null
    val SUBRESOURCE_BLOCK_SILENCE: List<String> = emptyList()

    const val START_URL: String = "https://example.com/"

    const val APP_NAME: String = "WebViewify Test"
    const val APPLICATION_ID: String = "app.webview.test"
    const val VERSION_NAME: String = "1.0.0"
    const val VERSION_CODE: Int = 1
    const val SIGNING_KEY_ALIAS: String = ""
}
