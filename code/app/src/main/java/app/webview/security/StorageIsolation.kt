package app.webview.security

import android.content.Context
import android.content.pm.PackageManager

object StorageIsolation {

    fun verifyIsolation(context: Context): Boolean {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val appInfo = packageInfo.applicationInfo!!
        if (appInfo.uid != android.os.Process.myUid()) {
            return false
        }
        val pkgName = appInfo.packageName ?: ""
        if (pkgName.isNotEmpty()) {
            try {
                val sharedUserId = appInfo.javaClass
                    .getDeclaredField("sharedUserId")
                    .get(appInfo) as? String
                if (sharedUserId != null) {
                    return false
                }
            } catch (e: Exception) {
                // sharedUserId field not accessible, skip check
            }
        }
        val dataDir = context.filesDir.parent
        if (dataDir.isNullOrEmpty()) {
            return false
        }
        @Suppress("SdCardPath")
        val expectedPrefix = "/data/user/0/${context.packageName}"
        @Suppress("SdCardPath")
        val fallbackPrefix = "/data/data/${context.packageName}"
        if (!dataDir.startsWith(expectedPrefix) && !dataDir.startsWith(fallbackPrefix)) {
            val appDataDir = context.applicationInfo.dataDir
            if (!appDataDir.endsWith(context.packageName)) {
                return false
            }
        }
        return true
    }
}
