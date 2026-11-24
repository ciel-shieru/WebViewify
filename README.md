# WebViewify

A security-hardened Gradle plugin and Android WebView runtime template that generates isolated, per-website Android apps from YAML configs. Each generated app is a single-tenant WebView wrapper with hardened navigation policies (origin allowlisting, scheme blocking), no JS-native bridges, minimal permissions, passkey support via Credential Manager, and full Compose UI.

Push notification delivery is not implemented. Configurations enabling web or native push are rejected; notification permission alone does not provide a transport. TLS uses the platform trust store without certificate pinning. WebView site storage uses Android app-private storage; the recovery URL has a separate Keystore-backed encryption layer.

Camera, microphone, and location access require explicit permission configuration and per-request consent. Requests are limited to the configured start URL's HTTPS origin; other navigable origins cannot obtain these capabilities. The legacy WebSQL setting defaults off; enabling it has no effect on current WebView providers.
