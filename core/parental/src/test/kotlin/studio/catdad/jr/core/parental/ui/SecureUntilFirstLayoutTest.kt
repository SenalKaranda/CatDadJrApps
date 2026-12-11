package studio.catdad.jr.core.parental.ui

import android.os.Looper
import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import java.time.Duration

/**
 * [secureUntilFirstLayout] (docs/build/README.md §3.8): the hold a new activity window gets in `onCreate`. Its release
 * after the first traversal is a counted release like every other, never a plain `clearFlags`: a window that was
 * secure before stays secure, and so does a window whose first composition shows parent UI (WP-C08 fix pass 3: a
 * release that cleared the flag unconditionally passed every other test).
 */
@RunWith(RobolectricTestRunner::class)
class SecureUntilFirstLayoutTest {

    private fun Window.isSecure(): Boolean = attributes.flags and FLAG_SECURE != 0

    /** Everything that was posted, and the frames a recomposition needs. */
    private fun settle() = repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }

    /** `onCreate` with the hold, then the window on screen and everything that was posted. */
    private fun launch(inOnCreate: (ComponentActivity) -> Unit): ComponentActivity {
        val controller: ActivityController<ComponentActivity> = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = controller.get()
        inOnCreate(activity)
        assertTrue("secure before the window reaches the window manager", activity.window.isSecure())
        controller.start().resume().visible()
        settle()
        return activity
    }

    @Test
    fun aWindowWithoutParentUiLosesTheFlagAfterItsFirstTraversal() {
        // The control for the two below: the release does run.
        val activity = launch {
            secureUntilFirstLayout(it.window)
            it.setContent { Text("kid") }
        }
        assertFalse(activity.window.isSecure())
    }

    @Test
    fun aWindowThatWasSecureBeforeIsStillSecureAfterTheRelease() {
        val activity = launch {
            it.window.addFlags(FLAG_SECURE)
            secureUntilFirstLayout(it.window)
            it.setContent { Text("kid") }
        }
        assertTrue(activity.window.isSecure())
    }

    @Test
    fun aWindowUnderAParentHoldStaysSecureAfterTheRelease() {
        val seen = ArrayList<Boolean>()
        val activity = launch { created ->
            secureUntilFirstLayout(created.window)
            created.setContent {
                SecureActivityWindow()
                Text("parent")
            }
            // Every attribute change from here on, as the decor view hears of it.
            created.window.decorView.viewTreeObserver.addOnPreDrawListener {
                seen += created.window.isSecure()
                true
            }
        }
        assertTrue(activity.window.isSecure())
        assertTrue("never without the flag at a draw: $seen", seen.all { it })
        // And the parent hold is the one that counts now: when it goes, the flag goes.
        activity.setContent { Text("kid") }
        settle()
        assertFalse(activity.window.isSecure())
    }
}
