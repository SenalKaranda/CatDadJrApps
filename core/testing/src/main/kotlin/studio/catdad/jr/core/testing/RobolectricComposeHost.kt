package studio.catdad.jr.core.testing

import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

/**
 * Lets `createComposeRule()` run in the Robolectric tests of an **app** module.
 *
 * The compose rule shows its content in `androidx.activity.ComponentActivity`, which `ui-test-manifest` declares.
 * Library modules get that declaration through their unit-test manifest (`catdad.robolectric` adds
 * `ui-test-manifest` to the unit tests only). An app module's unit tests run on the app's own merged manifest
 * instead, and adding `ui-test-manifest` there (`debugImplementation`) would put an exported test activity into the
 * debug APK. This rule registers the activity with Robolectric's package manager for the test alone. Order it
 * before the compose rule:
 *
 * ```
 * @get:Rule(order = 0) val host = RobolectricComposeHost()
 * @get:Rule(order = 1) val compose = createComposeRule()
 * ```
 *
 * Robolectric tests only. `:core:testing` does not bring Robolectric along (compileOnly): `catdad.robolectric` puts
 * it on the unit-test classpath, and it never reaches an instrumented test.
 */
class RobolectricComposeHost : ExternalResource() {
    override fun before() {
        val application = RuntimeEnvironment.getApplication()
        val host = ActivityInfo().apply {
            name = ComponentActivity::class.java.name
            packageName = application.packageName
        }
        Shadows.shadowOf(application.packageManager).addOrUpdateActivity(host)
    }
}
