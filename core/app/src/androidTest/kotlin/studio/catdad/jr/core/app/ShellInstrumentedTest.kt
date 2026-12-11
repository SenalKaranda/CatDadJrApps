package studio.catdad.jr.core.app

import android.app.Dialog
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.parental.ui.SecureDialog
import studio.catdad.jr.core.parentarea.AboutInfo
import studio.catdad.jr.core.parentarea.ParentAreaConfig
import studio.catdad.jr.core.parentarea.ParentAreaTags

/**
 * An activity that shows a parent dialog from its first composition on, as the shell does when the PIN prompt comes back
 * with a new activity (a rotation while it shows): the dialog is composed in the window's first traversal.
 */
class PromptDeviceActivity : CatDadJrActivity() {
    override fun appSpec(): AppSpec = AppSpec(
        fileName = "ShellTest",
        registry = FeatureRegistry.build { for (key in CommonFeatures.all) common(key) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SecureDialog(onDismissRequest = {}) { Text("prompt", Modifier.testTag(PROMPT)) } }
    }

    companion object {
        const val PROMPT: String = "shell:prompt"
    }
}

/** An app's activity as the shell expects it (the test APK's manifest declares it). */
class ShellDeviceActivity : CatDadJrActivity() {
    override fun appSpec(): AppSpec = AppSpec(
        fileName = "ShellTest",
        registry = FeatureRegistry.build { for (key in CommonFeatures.all) common(key) },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = ParentAreaConfig(brand = AppBrand.SKETCHPAD, about = AboutInfo(appName = "Shell", version = "1.0", tagline = "A test"))
        setShellContent(config) { Text("kid", Modifier.testTag(KID)) }
    }

    companion object {
        const val KID: String = "shell:kid"
    }
}

/**
 * What only a device can say about the shell (00-shared-platform §6.2, §9.4; docs/build/README.md §3.4 "Beyond the
 * text field", §3.8): the first run before any kid UI with the real Keystore, FLAG_SECURE in the layout parameters the
 * window manager got, and the keys that would leave the app (`ExitKeys.KEY_CODES`: Call, Camera, Search, Assist, the
 * voice and media keys), in the activity's window and in a dialog's.
 *
 * Compiled and packaged by `check`; run with `./gradlew :core:app:connectedDebugAndroidTest` on a device where the
 * test app has no PIN yet (a fresh install, as the instrumentation makes it). UNCONFIRMED until then.
 */
@RunWith(AndroidJUnit4::class)
class ShellInstrumentedTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun awaitFirstRun() {
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasTestTag(ParentAreaTags.FIRST_RUN_INTRO)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun theFirstRunComesBeforeAnyKidUiOnSecureWindows() {
        ActivityScenario.launch(ShellDeviceActivity::class.java).use { scenario ->
            awaitFirstRun()
            compose.onNodeWithTag(ShellDeviceActivity.KID).assertDoesNotExist()
            scenario.onActivity { activity ->
                for (view in WindowInspector.getGlobalWindowViews()) {
                    val params = view.layoutParams as WindowManager.LayoutParams
                    assertTrue("every window has FLAG_SECURE", params.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, activity.window.decorView.importantForAutofill)
                assertTrue(ExitKeys.isGuarded(activity.window.decorView))
            }
        }
    }

    @Test
    fun theExitKeysLeaveTheAppWhereItIs() {
        ActivityScenario.launch(ShellDeviceActivity::class.java).use { scenario ->
            awaitFirstRun()
            for (code in ExitKeys.KEY_CODES) instrumentation.sendKeyDownUpSync(code)
            instrumentation.waitForIdleSync()
            SystemClock.sleep(SETTLE)
            assertEquals("no dialer, search or assistant took the screen", Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { assertTrue("the window still has the focus", it.hasWindowFocus()) }
        }
    }

    @Test
    fun aDialogThatTakesTheFocusGetsTheGuardAndTheKeysEndThere() {
        ActivityScenario.launch(ShellDeviceActivity::class.java).use { scenario ->
            awaitFirstRun()
            lateinit var dialog: Dialog
            scenario.onActivity { activity ->
                dialog = Dialog(activity).apply { setContentView(FrameLayout(activity)) }
                dialog.show()
            }
            val deadline = SystemClock.uptimeMillis() + TIMEOUT
            var focused = false
            while (!focused && SystemClock.uptimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                scenario.onActivity { focused = dialog.window?.decorView?.hasWindowFocus() == true }
            }
            assertTrue("the dialog has the focus", focused)
            scenario.onActivity { assertTrue("its window was guarded when it took the focus", ExitKeys.isGuarded(dialog.window!!.decorView)) }
            for (code in ExitKeys.KEY_CODES) instrumentation.sendKeyDownUpSync(code)
            instrumentation.waitForIdleSync()
            SystemClock.sleep(SETTLE)
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity {
                assertTrue("the dialog is still on top", dialog.isShowing && dialog.window?.decorView?.hasWindowFocus() == true)
                dialog.dismiss()
            }
        }
    }

    @Test
    fun aDialogThatComesBackWithANewActivityIsGuardedAndTheKeysEndThere() {
        // Review M1: after the recreate the system gives the focus straight to the dialog; the activity's window never
        // gains or loses it, so the focus chain alone would leave the dialog unguarded.
        ActivityScenario.launch(PromptDeviceActivity::class.java).use { scenario ->
            fun awaitPrompt() = compose.waitUntil(TIMEOUT) {
                compose.onAllNodes(hasTestTag(PromptDeviceActivity.PROMPT)).fetchSemanticsNodes().isNotEmpty()
            }
            awaitPrompt()
            scenario.recreate()
            awaitPrompt()
            var prompt: View? = null
            val deadline = SystemClock.uptimeMillis() + TIMEOUT
            while (prompt == null && SystemClock.uptimeMillis() < deadline) {
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    prompt = WindowInspector.getGlobalWindowViews().firstOrNull { it !== activity.window.decorView && it.hasWindowFocus() }
                }
            }
            assertTrue("the dialog has the focus", prompt != null)
            scenario.onActivity { assertTrue("its window is guarded", ExitKeys.isGuarded(prompt!!)) }
            for (code in ExitKeys.KEY_CODES) instrumentation.sendKeyDownUpSync(code)
            instrumentation.waitForIdleSync()
            SystemClock.sleep(SETTLE)
            assertEquals("no dialer, search or assistant took the screen", Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { assertTrue("the dialog is still on top", prompt!!.isAttachedToWindow && prompt!!.hasWindowFocus()) }
        }
    }

    private companion object {
        const val TIMEOUT = 15_000L
        const val SETTLE = 1_000L
    }
}
