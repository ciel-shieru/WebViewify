package app.webview.generator

import app.webview.generator.config.WebViewAppConfig

class ManifestGenerator {

    fun generate(config: WebViewAppConfig): String {
        val appId = config.app.applicationId
        val iconName = if (config.branding.icon != null) {
            config.branding.icon.split("/").last().substringBefore(".")
        } else {
            "ic_launcher"
        }

        val permList = mapPermissions(config.permissions)
        // ADR-0028: no assumed permissions. Auto-derive ACCESS_NETWORK_STATE
        // when offlineScreen is enabled — ConnectivityManager can't function
        // without it, and it's a normal (auto-granted) permission with no
        // security risk.
        val derivedPerms = if (config.nativeUi.offlineScreen) {
            listOf("android.permission.ACCESS_NETWORK_STATE")
        } else {
            emptyList()
        }
        val mergedPerms = (permList + derivedPerms).distinct()
        val permissions = if (mergedPerms.isNotEmpty()) {
            mergedPerms.joinToString("\n") { "    <uses-permission android:name=\"${escapeXml(it)}\" />" }
        } else {
            ""
        }

        // Credentials brings biometric permissions transitively. Keep them only
        // for apps that opted into passkeys; AndroidX's signature-scoped receiver
        // permission remains because it protects internal dynamic receivers.
        val biometricRemoval = if (!config.passkeys.enabled) """
    <uses-permission android:name="android.permission.USE_BIOMETRIC" tools:node="remove" />
    <uses-permission android:name="android.permission.USE_FINGERPRINT" tools:node="remove" />""" else ""

        val pipFeature = if (config.nativeUi.pipEnabled) {
            "\n    <uses-feature android:name=\"android.software.picture_in_picture\" android:required=\"false\" />"
        } else {
            ""
        }

        val pipActivityAttribute = if (config.nativeUi.pipEnabled) {
            "\n            android:supportsPictureInPicture=\"true\"" +
            "\n            android:resizeableActivity=\"true\""
        } else {
            ""
        }

        val queries = config.site.allowedSchemes.mapNotNull { scheme ->
            val action = when (scheme.lowercase()) {
                "tel" -> "DIAL"
                "mailto", "sms" -> "SENDTO"
                else -> return@mapNotNull null
            }
            val queryScheme = if (scheme.equals("sms", ignoreCase = true)) "smsto" else scheme
            """        <intent>
            <action android:name="android.intent.action.$action" />
            <data android:scheme="$queryScheme" />
        </intent>"""
        }.joinToString("\n").let { if (it.isEmpty()) "" else "\n    <queries>\n$it\n    </queries>" }


        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

$permissions$biometricRemoval$pipFeature$queries

    <application
        android:hardwareAccelerated="true"
        android:allowBackup="false"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:usesCleartextTraffic="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:label="@string/app_name"
        android:icon="@mipmap/${escapeXml(iconName)}"
        android:theme="@style/Theme.WebViewRuntime">

        <meta-data android:name="android.webkit.WebView.EnableSafeBrowsing" android:value="${config.webView.safeBrowsing}" />
        <meta-data android:name="android.webkit.WebView.MetricsOptOut" android:value="true" />

        <activity
            android:name="app.webview.runtime.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"
            android:windowSoftInputMode="adjustResize"
            android:alwaysRetainTaskState="true"$pipActivityAttribute>
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

    </application>

</manifest>"""
    }

    private fun mapPermissions(permissions: List<String>): List<String> {
        val shortcuts = mapOf(
            "internet" to "android.permission.INTERNET",
            "network_state" to "android.permission.ACCESS_NETWORK_STATE",
            "microphone" to "android.permission.RECORD_AUDIO",
            "camera" to "android.permission.CAMERA",
            "coarse_location" to "android.permission.ACCESS_COARSE_LOCATION",
            "fine_location" to "android.permission.ACCESS_FINE_LOCATION"
        )

        return permissions.map { perm ->
            requireNotNull(shortcuts[perm]) { "Unknown permission shorthand: $perm" }
        }.distinct()
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
