# WebViewify

A security-hardened Gradle plugin and Android WebView runtime template that generates isolated, per-website Android apps from YAML configs. Each generated app is a single-tenant WebView wrapper with hardened navigation policies (origin allowlisting, scheme blocking), no JS-native bridges, minimal permissions, passkey support via Credential Manager, and full Compose UI.
