# WebViewify

A security-hardened Gradle plugin and Android WebView runtime template that generates isolated, per-website Android apps from YAML configs. Each generated app is a single-tenant WebView wrapper with hardened navigation policies (origin allowlisting, scheme blocking), no JS-native bridges, minimal permissions, passkey support via Credential Manager, and full Compose UI.

Push notification delivery is not implemented. Configurations enabling web or native push are rejected; notification permission alone does not provide a transport. TLS uses the platform trust store without certificate pinning. WebView site storage uses Android app-private storage; the recovery URL has a separate Keystore-backed encryption layer.

Camera, microphone, and location access require explicit permission configuration and per-request consent. Requests are limited to the configured start URL's HTTPS origin; other navigable origins cannot obtain these capabilities. The legacy WebSQL setting defaults off; enabling it has no effect on current WebView providers.

### Verified release artifacts

Run `scripts/ci/build-release.sh <slug> [slug...]` with `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, and an independently provisioned `EXPECTED_SIGNER_SHA256`. Relative keystore paths are resolved from the repository root. The helper writes `generated/<slug>/build/verified-release/current.json` only after verifying the freshly built APK, its package and version, selected manifest policy, signer, and matching AssetLinks. The marker points to a digest-addressed object; a failed attempt removes the marker while leaving earlier objects for inspection. Raw Gradle APKs and placeholder AssetLinks are not verified releases.

The gate currently rejects APK v3 signing because it does not validate signing-certificate lineage. It checks generated source for prohibited bridge APIs and checks that AppConfig survives in the APK DEX, but it does not prove the absence of every bridge invocation in compiled third-party code. Dependency checksum verification, complete root and deployer dependency locks, protected release governance, and device-level test coverage remain separate release requirements. CI uses synthetic app configurations and temporary signing keys; its results do not validate a deployer's inventory or credentials. Publication is not implemented.

Framework dependency locks cover the configurations resolved when their baselines were generated; missing lock state does not enforce a version lock. Generated apps receive separate copies of the anonymous baselines during settings evaluation. To update them, resolve the supported configurations with `--write-locks` in a disposable synthetic inventory, compare the generated project lockfiles, remove the generated app-specific regeneration comment, and review the resulting anonymous baselines before committing them. The included plugin has its own lockfiles.

CI selects the Ubuntu 24.04 runner family and Android command-line tools revision 12266719; the hosted runner image and downloaded SDK tools are not pinned by digest.
