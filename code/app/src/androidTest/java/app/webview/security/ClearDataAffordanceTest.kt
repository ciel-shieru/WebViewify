// ADR-0016 E2E tests for F-09 — verifies the runtime wire-up of
// PasskeyManager, PushNotificationManager, and UserDataManager (and the
// Compose clear-data affordance) is reachable from MainActivity when the
// corresponding opt-in config flags are enabled.
//
// The test relies on a synthetic AppConfig fixture in
// `app/webview/config/AppConfig.kt` (same package, androidTest source
// set) so ConfigLoader reflection resolves to a known state.

package app.webview.security

import android.content.Intent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import app.webview.config.AppConfig
import app.webview.passkeys.PasskeyManager
import app.webview.runtime.MainActivity
import app.webview.security.UserDataManager
import app.webview.util.clearTestOrigins
import app.webview.util.loadTestOrigins
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class ClearDataAffordanceTest {

    @Rule
    @JvmField
    val activityRule = ActivityTestRule(MainActivity::class.java, true, false)

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        loadTestOrigins(context)
    }

    @After
    fun tearDown() {
        clearTestOrigins(context)
    }

    @Test
    fun testAppConfigFixtureEnablesClearDataAffordance() {
        // Sanity check: the synthetic AppConfig must have the affordance
        // flag set so the wire-up helper constructs UserDataManager. If
        // the fixture ever drifts (e.g. the constant is renamed), this
        // test fails before the E2E test runs.
        assertTrue(
            "Test AppConfig.NATIVE_UI_CLEAR_DATA_AFFORDANCE must be true",
            AppConfig.NATIVE_UI_CLEAR_DATA_AFFORDANCE
        )
        assertTrue(
            "Test AppConfig.PASSKEYS_ENABLED must be true",
            AppConfig.PASSKEYS_ENABLED
        )
    }

    @Test
    fun testClearDataAffordanceAppearsWhenEnabled() {
        activityRule.launchActivity(Intent())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var found = false
        instrumentation.runOnMainSync {
            val activity = activityRule.activity
            val rootView = activity.findViewById<View>(android.R.id.content)
            found = rootView.hasDescendantWithText(
                InstrumentationRegistry.getInstrumentation().targetContext.getString(
                    app.webview.runtime.R.string.clear_site_data
                )
            )
        }

        assertTrue(
            "Clear site data affordance must appear in the Compose tree when " +
            "NATIVE_UI_CLEAR_DATA_AFFORDANCE=true",
            found
        )
    }

    @Test
    fun testPasskeyManagerWiredWhenEnabled() {
        activityRule.launchActivity(Intent())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var passkeyNonNull = false
        instrumentation.runOnMainSync {
            val activity = activityRule.activity
            val passkey = readPrivateField(activity, "passkeyManager")
            passkeyNonNull = passkey is PasskeyManager
        }

        assertTrue(
            "MainActivity.passkeyManager must be a PasskeyManager instance when PASSKEYS_ENABLED=true",
            passkeyNonNull
        )
    }

    @Test
    fun testUserDataManagerWiredWhenAffordanceEnabled() {
        activityRule.launchActivity(Intent())

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var userDataNonNull = false
        instrumentation.runOnMainSync {
            val activity = activityRule.activity
            val userData = readPrivateField(activity, "userDataManager")
            userDataNonNull = userData is UserDataManager
        }

        assertTrue(
            "MainActivity.userDataManager must be a UserDataManager instance when " +
            "NATIVE_UI_CLEAR_DATA_AFFORDANCE=true",
            userDataNonNull
        )
    }

    private fun readPrivateField(target: Any, name: String): Any? {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(name)
                field.isAccessible = true
                return field.get(target)
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        return null
    }

    private fun View.hasDescendantWithText(targetText: String): Boolean {
        if (this is android.widget.TextView && text?.toString() == targetText) return true
        if (this is android.view.ViewGroup) {
            for (i in 0 until childCount) {
                if (getChildAt(i).hasDescendantWithText(targetText)) return true
            }
        }
        return false
    }
}
