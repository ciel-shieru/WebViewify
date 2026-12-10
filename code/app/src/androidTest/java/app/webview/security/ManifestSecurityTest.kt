// ADR-0028-MAN-01: No permissions in base manifest
// ADR-0001-MAN-02: usesCleartextTraffic is false
// ADR-0001-MAN-03: allowBackup is false
// ADR-0001-MAN-04: debuggable is false in release
// ADR-0001-MAN-05: Only MainActivity is exported
// ADR-0001-MAN-06: No services, receivers, or providers exported

package app.webview.security

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class ManifestSecurityTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val packageManager = context.packageManager
    private val packageName = context.packageName

    private val packageInfo
        get() = packageManager.getPackageInfo(
            packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
                PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
                PackageManager.GET_PROVIDERS
        )

    private val applicationInfo
        get() = requireNotNull(packageInfo.applicationInfo)

    @Test
    fun testNoPermissionsInBaseManifest() {
        val requestedPermissions = packageInfo.requestedPermissions?.toList() ?: emptyList()

        assertTrue("Base manifest must declare no permissions. " +
                "ADR-0028: all permissions must be YAML-driven. Found: $requestedPermissions",
            requestedPermissions.isEmpty())

        val dangerousPermissions = setOf(
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_PHONE_STATE"
        )

        val actualDangerous = requestedPermissions intersect dangerousPermissions
        assertTrue("Base manifest must have no dangerous permissions. Found: $actualDangerous",
            actualDangerous.isEmpty())
    }

    @Test
    fun testCleartextTrafficFalse() {
        val flags = applicationInfo.flags
        val usesCleartext = (flags and android.content.pm.ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC) != 0
        assertFalse("usesCleartextTraffic must be false", usesCleartext)
    }

    @Test
    fun testAllowBackupFalse() {
        val flags = applicationInfo.flags
        val allowBackup = (flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
        assertFalse("allowBackup must be false", allowBackup)
    }

    @Test
    fun testNoSharedUserId() {
        val sharedUid = packageInfo.sharedUserId
        assertTrue("App must not declare sharedUserId (should be null or empty)",
            sharedUid == null || sharedUid.isEmpty())
    }

    @Test
    fun testOnlyMainActivityExported() {
        val activities = packageInfo.activities ?: emptyArray()

        val exportedActivities = activities.filter { it.exported }

        val exportedNames = exportedActivities.map { it.name }

        assertTrue("Only MainActivity should be exported. Found: $exportedNames",
            exportedNames.all { it.contains("MainActivity") })
    }

    @Test
    fun testNoExportedServices() {
        val services = packageInfo.services ?: emptyArray()

        val exportedServices = services.filter { it.exported }

        assertTrue("No services should be exported. Found: ${exportedServices.map { it.name }}",
            exportedServices.isEmpty())
    }

    @Test
    fun testNoExportedReceivers() {
        val receivers = packageInfo.receivers ?: emptyArray()

        val exportedReceivers = receivers.filter { it.exported }

        assertTrue("No receivers should be exported. Found: ${exportedReceivers.map { it.name }}",
            exportedReceivers.isEmpty())
    }

    @Test
    fun testNoExportedProviders() {
        val providers = packageInfo.providers ?: emptyArray()

        val exportedProviders = providers.filter { it.exported }

        assertTrue("No providers should be exported. Found: ${exportedProviders.map { it.name }}",
            exportedProviders.isEmpty())
    }

    @Test
    fun testNetworkSecurityConfigDeclared() {
        val netConfigResId = context.resources.getIdentifier(
            "network_security_config",
            "xml",
            context.packageName
        )

        assertTrue("Network security config XML resource must exist",
            netConfigResId != 0)
    }

    @Test
    fun testMainActivityHasLauncherIntentFilter() {
        val activities = packageInfo.activities ?: emptyArray()

        val mainActivity = activities.find { it.name.contains("MainActivity") }
        assertNotNull("MainActivity must be declared in manifest", mainActivity)

        val exported = requireNotNull(mainActivity).exported
        assertTrue("MainActivity must be exported (it's the launcher)", exported)
    }

    @Test
    fun testApplicationLabelSet() {
        val appLabel = context.getString(
            context.resources.getIdentifier("app_name", "string", context.packageName)
        )
        assertNotNull("App name label must be set", appLabel)
        assertTrue("App name must not be empty", appLabel.isNotEmpty())
    }
}
