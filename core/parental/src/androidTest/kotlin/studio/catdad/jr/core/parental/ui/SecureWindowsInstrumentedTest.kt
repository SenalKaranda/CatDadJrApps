package studio.catdad.jr.core.parental.ui

import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FLAG_SECURE on a device (00-shared-platform §6.1): every window of SecureDialog, SecureBottomSheet and SecurePopup has
 * it in the layout parameters the window manager got, and so has the activity's window while one shows. (What the
 * flag then does, a black screenshot, recording or recents thumbnail, is the platform's.)
 */
@RunWith(AndroidJUnit4::class)
class SecureWindowsInstrumentedTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun isSecure(flags: Int) = flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun everyWrapperWindowAndTheActivityHaveFlagSecure() {
        var shown by mutableIntStateOf(0)
        compose.setContent {
            when (shown) {
                1 -> SecureDialog(onDismissRequest = {}) { Text("dialog", Modifier.testTag(INSIDE)) }
                2 -> SecureBottomSheet(onDismissRequest = {}) { Text("sheet", Modifier.testTag(INSIDE)) }
                3 -> SecurePopup(onDismissRequest = {}) { Text("popup", Modifier.testTag(INSIDE)) }
                else -> Text("kid screen")
            }
        }

        for (kind in 1..3) {
            compose.runOnIdle { shown = kind }
            compose.onNodeWithTag(INSIDE).assertExists()
            compose.runOnIdle {
                val decor = compose.activity.window.decorView
                val windows = WindowInspector.getGlobalWindowViews().filter { it !== decor }
                assertTrue("window $kind", windows.isNotEmpty())
                for (view in windows) {
                    val params = view.layoutParams as WindowManager.LayoutParams
                    assertTrue("window $kind has FLAG_SECURE", isSecure(params.flags))
                }
                assertTrue("the activity has FLAG_SECURE", isSecure(compose.activity.window.attributes.flags))
            }
            compose.runOnIdle { shown = 0 }
            compose.onNodeWithTag(INSIDE).assertDoesNotExist()
            compose.runOnIdle { assertFalse(isSecure(compose.activity.window.attributes.flags)) }
        }
    }

    private companion object {
        const val INSIDE = "test:inside"
    }
}
