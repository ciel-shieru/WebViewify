package app.webview.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Process
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Suppress("DEPRECATION")
class StorageIsolationTest {
    private val context = mock<Context>()
    private val packages = mock<PackageManager>()
    private val app = ApplicationInfo().apply {
        packageName = "app.webview.test"
        uid = 12345
        dataDir = "/path/to/app.webview.test"
    }
    private val contextApp = ApplicationInfo().apply {
        packageName = "app.webview.test"
        uid = 12345
        dataDir = "/path/to/app.webview.test"
    }
    private val info = PackageInfo().apply { packageName = "app.webview.test"; applicationInfo = app }

    init {
        whenever(context.packageName).thenReturn("app.webview.test")
        whenever(context.packageManager).thenReturn(packages)
        whenever(context.applicationInfo).thenReturn(contextApp)
        whenever(context.filesDir).thenReturn(File("/path/to/app.webview.test/files"))
        whenever(packages.getPackageInfo("app.webview.test", 0)).thenReturn(info)
    }

    @Test fun `matches current package and canonical data directory`() {
        Mockito.mockStatic(Process::class.java).use { process ->
            process.`when`<Int> { Process.myUid() }.thenReturn(12345)
            assertTrue(StorageIsolation.verifyIsolation(context))
            whenever(context.filesDir).thenReturn(File("/path/to/app.webview.test-other/files"))
            assertFalse(StorageIsolation.verifyIsolation(context))
        }
    }

    @Test fun `rejects conflicting context application info`() {
        Mockito.mockStatic(Process::class.java).use { process ->
            process.`when`<Int> { Process.myUid() }.thenReturn(12345)
            contextApp.uid = 54321
            assertFalse(StorageIsolation.verifyIsolation(context))
            contextApp.uid = 12345
            contextApp.dataDir = "/path/to/app.webview.other"
            assertFalse(StorageIsolation.verifyIsolation(context))
        }
    }

    @Test fun `rejects shared uid and package lookup failure`() {
        Mockito.mockStatic(Process::class.java).use { process ->
            process.`when`<Int> { Process.myUid() }.thenReturn(12345)
            info.sharedUserId = "shared"
            assertFalse(StorageIsolation.verifyIsolation(context))
            whenever(packages.getPackageInfo("app.webview.test", 0)).thenThrow(RuntimeException())
            assertFalse(StorageIsolation.verifyIsolation(context))
        }
    }
}
