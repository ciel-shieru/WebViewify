package app.webview.generator

import app.webview.generator.config.WebViewAppConfig

class ManifestGenerator {

    fun generate(config: WebViewAppConfig): String {
        val appId = config.app.applicationId
        val isDebug = false

        val permissions = if (isDebug) {
            """
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.CAMERA" />
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
    <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
    <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />""".trimIndent()
        } else {
            val permList = mapPermissions(config.permissions)
            if (permList.isNotEmpty()) {
                permList.joinToString("\n") { "    <uses-permission android:name=\"$it\" />" }
            } else {
                "    <uses-permission android:name=\"android.permission.INTERNET\" />"
            }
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

        return """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="$appId">

$permissions

    <application
        android:allowBackup="false"
        android:fullBackupContent="false"
        android:usesCleartextTraffic="false"
        android:networkSecurityConfig="@xml/network_security_config"
        android:label="${config.app.name}"
        android:icon="@mipmap/ic_launcher"
        android:theme="@style/Theme.WebViewRuntime"
        android:debuggable="$isDebug">

        <activity
            android:name="app.webview.runtime.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
$appLinksBlock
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
