# WebView privacy and network behavior

Safe Browsing is disabled by default. Setting `webView.safeBrowsing: true` opts in to the installed WebView provider's Safe Browsing service; consult the provider's privacy information before enabling it. When supported, the app waits for initialization before loading. A reported initialization failure prevents navigation. If the provider does not support the feature, the app continues without Safe Browsing.

The manifest opts out of WebView usage metrics. This does not disable crash reporting or other provider behavior; reporting depends on the installed provider and device settings. See [Android's WebView privacy documentation](https://developer.android.com/develop/ui/views/layout/webapps/webview-privacy).

The network security configuration denies cleartext traffic and explicitly configures localhost, avoiding Android 17's implicit permissive localhost configuration where the platform honors this setting. The WebView also checks navigation and observable request callbacks. When subresource filtering is configured, a process-wide service-worker callback applies the same origin filter to fetches visible to the provider. These checks are not a socket firewall: WebView callback coverage, redirects, service workers, WebSockets, and provider behavior impose limits. Do not treat `subresourceOrigins` as complete network isolation. Omitting it leaves HTTPS subresource filtering inactive; an empty list blocks observable HTTPS subresources; a non-empty list restricts observable HTTPS subresources to the configured origins.

Process-death recovery stores the last allowed URL encrypted under an app-scoped Android Keystore key. Legacy plaintext recovery values are deleted. If the key or ciphertext cannot be used, the app falls back to its configured start URL. During rotation, a bounded history is retained in memory only after validating each current and original URL; it is revalidated before restoration. URL-bearing WebView history is not saved in Android instance-state bundles.

External mail, telephone and SMS actions require a main-frame user gesture and explicit confirmation. Recipient input is restricted, and all query and fragment fields, including SMS message content, are discarded. A system chooser opens after confirmation.

Configured HTTPS hosts must use ASCII DNS spelling. Encode internationalized names as ASCII A-labels before configuration; Unicode host input is rejected. Hostnames are limited to 253 characters and labels to 63, and trailing dots are not accepted.
