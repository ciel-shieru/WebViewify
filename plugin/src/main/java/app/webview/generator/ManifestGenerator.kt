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
        // F-22 per ADR-0018: always emit ACCESS_NETWORK_STATE. It is a
        // normal (auto-granted, not runtime) permission required by
        // ConnectivityManager.getActiveNetwork() and
        // registerDefaultNetworkCallback(). ACCESS_LOCAL_NETWORK is
        // intentionally NOT emitted (per ADR-0008 §20 behavioural-gate
        // review; no current config talks to LAN devices).
        val mergedPerms = (permList + "android.permission.ACCESS_NETWORK_STATE").distinct()
        val permissions = if (mergedPerms.isNotEmpty()) {
            mergedPerms.joinToString("\n") { "    <uses-permission android:name=\"$it\" />" }
        } else {
            "    <uses-permission android:name=\"android.permission.INTERNET\" />"
        }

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

        val queries = """
    <queries>
        <intent>
            <action android:name="android.intent.action.VIEW" />
            <data android:scheme="mailto" />
        </intent>
        <intent>
            <action android:name="android.intent.action.VIEW" />
            <data android:scheme="tel" />
        </intent>
        <intent>
            <action android:name="android.intent.action.VIEW" />
            <data android:scheme="sms" />
        </intent>
    </queries>"""

        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

$permissions$pipFeature$queries

    <application
        android:hardwareAccelerated="true"
        android:allowBackup="false"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:usesCleartextTraffic="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:label="${escapeXml(config.app.name)}"
        android:icon="@mipmap/${iconName}"
        android:theme="@style/Theme.WebViewRuntime">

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
            "notifications" to "android.permission.POST_NOTIFICATIONS",
            "coarse_location" to "android.permission.ACCESS_COARSE_LOCATION",
            "fine_location" to "android.permission.ACCESS_FINE_LOCATION"
        )

        return permissions.map { perm ->
            when {
                shortcuts.containsKey(perm) -> shortcuts[perm]!!
                perm.startsWith("android.permission.") -> perm
                else -> perm
            }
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
