package app.webview.security

import android.content.Context
import android.content.pm.PackageManager

object StorageIsolation {

    fun verifyIsolation(context: Context): Boolean {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_APPLICATION_INFO)
        val appInfo = packageInfo.applicationInfo
        if (appInfo.uid != android.os.Process.myUid()) {
            return false
        }
        if (!appInfo.packageName.isNullOrEmpty() && appInfo.sharedUserId != null) {
            return false
        }
        val dataDir = context.filesDir.parent
        if (dataDir.isNullOrEmpty()) {
            return false
        }
        val expectedPrefix = "/data/user/0/${context.packageName}"
        if (!dataDir.startsWith(expectedPrefix) && !dataDir.startsWith("/data/data/${context.packageName}")) {
            return false
        }
        return true
    }
}
