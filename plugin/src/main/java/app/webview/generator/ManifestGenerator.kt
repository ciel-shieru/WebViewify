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
        val permissions = if (permList.isNotEmpty()) {
            permList.joinToString("\n") { "    <uses-permission android:name=\"$it\" />" }
        } else {
            "    <uses-permission android:name=\"android.permission.INTERNET\" />"
        }

        val pipFeature = if (config.nativeUi.pipEnabled) {
            "\n    <uses-feature android:name=\"android.software.picture_in_picture\" android:notRequired=\"true\" />"
        } else {
            ""
        }

        val pipActivityAttribute = if (config.nativeUi.pipEnabled) {
            "\n            android:pictureInPictureMode=\"true\""
        } else {
            ""
        }

        val appLinksBlock = if (config.appLinks.enabled && config.appLinks.hosts.isNotEmpty()) {
            config.appLinks.hosts.joinToString("\n") { host ->
                """
            <intent-filter android:autoVerify="true">
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data android:scheme="https" android:host="$host" />
            </intent-filter>"""
            }
        } else {
            ""
        }

        val customTabsBlock = if (config.customTabs.enabled && config.customTabs.allowedLoginUrls.isNotEmpty()) {
            config.customTabs.allowedLoginUrls.joinToString("\n") { url ->
                val uri = java.net.URI(url)
                val host = uri.host ?: ""
                val path = uri.path ?: ""
                """
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data android:scheme="${uri.scheme}" android:host="$host"${if (path.isNotEmpty()) " android:pathPrefix=\"$path\"" else ""} />
            </intent-filter>"""
            }
        } else {
            ""
        }

        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

$permissions$pipFeature

    <application
        android:allowBackup="false"
        android:fullBackupContent="false"
        android:usesCleartextTraffic="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:label="${config.app.name}"
        android:icon="@mipmap/${iconName}"
        android:theme="@style/Theme.WebViewRuntime">

        <activity
            android:name="app.webview.runtime.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"$pipActivityAttribute>
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
$appLinksBlock
$appLinksBlock$customTabsBlock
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
}
