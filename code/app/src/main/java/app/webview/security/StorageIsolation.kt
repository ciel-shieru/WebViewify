package app.webview.security

import android.content.Context
import android.os.Process
import java.io.File

/** Checks this package's reported UID and private files directory; this is not cross-app proof. */
object StorageIsolation {
    @Suppress("DEPRECATION")
    fun verifyIsolation(context: Context): Boolean {
        return try {
        val packageName = context.packageName
        val info = context.packageManager.getPackageInfo(packageName, 0)
        val app = info.applicationInfo ?: return false
        val contextApp = context.applicationInfo
        val dataDir = app.dataDir ?: return false
        val contextDataDir = contextApp.dataDir ?: return false
        val files = context.filesDir ?: return false
        info.packageName == packageName && app.packageName == packageName &&
            contextApp.packageName == packageName && info.sharedUserId == null &&
            app.uid == Process.myUid() && contextApp.uid == app.uid &&
            File(dataDir).canonicalFile.name == packageName &&
            File(dataDir).canonicalFile == File(contextDataDir).canonicalFile &&
            files.canonicalFile.parentFile == File(dataDir).canonicalFile
        } catch (_: Exception) {
            false
        }
    }
}
