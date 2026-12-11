package studio.catdad.jr.core.parental.ui

import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.window.ExitKeys
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.hasSecureFlag
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.waitFor
import studio.catdad.jr.core.parental.testing.waitForGone
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.windowViews

/**
 * FLAG_SECURE (00-shared-platform §6.1, §9.4) on every window the PIN and parent UI opens: each dialog, sheet and popup
 * window has it on its own (SecureFlagPolicy.SecureOn, not inherited from the activity), and the activity's window has
 * it while any of them shows. Robolectric keeps the windows' layout parameters, so the flags are read where the
 * platform reads them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SecureWindowsTest {

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var f: ParentalUiFixture

    @Before
    fun setUp() {
        f = ParentalUiFixture(folder.root, compose)
    }

    @After
    fun tearDown() {
        f.close()
    }

    private fun activityIsSecure(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    /** Every window but the activity's. */
    private fun otherWindows() = windowViews().filter { it !== compose.activity.window.decorView }

    private enum class Kind { Dialog, Sheet, Popup }

    private var shown by mutableStateOf<Kind?>(null)
    private var tick by mutableIntStateOf(0)
    private var dismissedAt = -1

    private fun showWrappers() {
        compose.setContent {
            Box(Modifier.fillMaxSize()) {
                Text("kid screen")
                // A new lambda on every tick: the wrapper is recomposed and the window's flags applied again.
                val t = tick
                when (shown) {
                    Kind.Dialog -> SecureDialog(onDismissRequest = { dismissedAt = t }) { Text("dialog", Modifier.testTag(INSIDE)) }
                    Kind.Sheet -> SecureBottomSheet(onDismissRequest = { dismissedAt = t }) { Text("sheet", Modifier.testTag(INSIDE)) }
                    Kind.Popup -> SecurePopup(onDismissRequest = { dismissedAt = t }) { Text("popup", Modifier.testTag(INSIDE)) }
                    null -> Unit
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun everyWrapperWindowIsSecureOnItsOwnAndTheActivityWhileItShows() {
        showWrappers()
        assertFalse("kid UI is not secure", activityIsSecure())

        for (kind in Kind.entries) {
            shown = kind
            compose.waitForTag(INSIDE)
            val windows = otherWindows()
            assertTrue("$kind: a window of its own", windows.isNotEmpty())
            windows.forEach { assertTrue("$kind: its window has FLAG_SECURE", it.hasSecureFlag()) }
            assertTrue("$kind: the activity's window has FLAG_SECURE", activityIsSecure())

            // Even when the activity's flag is gone (SecureFlagPolicy.Inherit would follow it), the window keeps its own.
            // Taken out of the attributes and the decor's parameters (what Inherit reads) in place: Window.clearFlags
            // would be undone at once while the hold runs.
            compose.runOnUiThread {
                val window = compose.activity.window
                for (params in listOf(window.attributes, window.decorView.layoutParams as WindowManager.LayoutParams)) {
                    params.flags = params.flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                }
            }
            assertFalse(activityIsSecure())
            assertFalse(compose.activity.window.decorView.hasSecureFlag())
            tick++
            compose.waitForIdle()
            otherWindows().forEach { assertTrue("$kind: FLAG_SECURE of its own, not inherited", it.hasSecureFlag()) }

            shown = null
            compose.waitForGone(INSIDE)
            assertFalse("$kind: the activity's flag is cleared when it leaves", activityIsSecure())
        }
        assertEquals(-1, dismissedAt)
    }

    @Test
    fun everyWrapperGuardsItsOwnWindowAgainstTheExitKeysWhereItIsMade() {
        // docs/build/README.md §3.8: the activity of this test is not guarded and no window changes its focus, so
        // nothing but the wrapper itself can have asked (a prompt that comes back with a new activity is in this place).
        showWrappers()
        assertFalse(ExitKeys.isGuarded(compose.activity.window.decorView))
        for (kind in Kind.entries) {
            shown = kind
            compose.waitForTag(INSIDE)
            val windows = otherWindows()
            assertTrue("$kind: a window of its own", windows.isNotEmpty())
            windows.forEach { assertTrue("$kind: its window is guarded", ExitKeys.isGuarded(it)) }
            shown = null
            compose.waitForGone(INSIDE)
        }
    }

    @Test
    fun aWindowThatWasSecureBeforeStaysSecure() {
        compose.runOnUiThread { compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        showWrappers()

        shown = Kind.Dialog
        compose.waitForTag(INSIDE)
        shown = null
        compose.waitForGone(INSIDE)

        assertTrue(activityIsSecure())
    }

    /**
     * While held, the activity's flag cannot be taken away: clearing it (clearFlags, setAttributes) puts it back before
     * the change reaches the window manager (the decor's parameters never lose it). Released, the window is free again.
     */
    @Test
    fun clearingTheFlagWhileItIsHeldPutsItBackAtOnce() {
        var held by mutableStateOf(true)
        compose.setContent { if (held) SecureActivityWindow() }
        compose.waitForIdle()
        assertTrue(activityIsSecure())

        compose.runOnUiThread {
            val window = compose.activity.window
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            assertTrue("clearFlags is undone", activityIsSecure())
            assertTrue(window.decorView.hasSecureFlag())
            window.attributes = WindowManager.LayoutParams().apply {
                copyFrom(window.attributes)
                flags = flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
            }
            assertTrue("setAttributes is undone", activityIsSecure())
            assertTrue(window.decorView.hasSecureFlag())
        }

        held = false
        compose.waitForIdle()
        assertFalse("released: cleared as before", activityIsSecure())
        compose.runOnUiThread {
            compose.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            compose.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        assertFalse("nothing is left guarding the window", activityIsSecure())
    }

    /**
     * The guard passes every other callback call on to the callback it wraps, the interface's Java default methods too
     * (Kotlin's `by` would leave those at the interface's empty default).
     */
    @Test
    fun theGuardPassesEveryOtherCallOn() {
        val window = compose.activity.window
        val heard = ArrayList<String>()
        val recorder = object : Window.Callback by window.callback {
            override fun onPointerCaptureChanged(hasCapture: Boolean) {
                heard += "pointer capture $hasCapture"
            }

            override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
                heard += "keyboard shortcuts $deviceId"
            }
        }
        compose.runOnUiThread { window.callback = recorder }
        compose.setContent { SecureActivityWindow() }
        compose.waitForIdle()
        compose.runOnUiThread {
            assertNotSame("the guard wraps the callback", recorder, window.callback)
            window.callback.onPointerCaptureChanged(true)
            window.callback.onProvideKeyboardShortcuts(ArrayList(), null, 7)
        }
        assertEquals(listOf("pointer capture true", "keyboard shortcuts 7"), heard)
    }

    /**
     * Parent UI replaced by parent UI in one frame (a flow's screen by the next flow's): the old hold goes before the new
     * one comes, and the activity's window must not reach the window manager without the flag in between. The window
     * watch sees every change ([ParentalUiFixture.assertWindowsSecure]). Without parent UI the flag goes, a message later.
     */
    @Test
    fun parentUiReplacedByParentUiKeepsTheFlagThroughout() {
        var screen by mutableIntStateOf(1)
        compose.setContent {
            when (screen) {
                1 -> Box(Modifier.testTag(ParentalTestTags.SCREEN)) { SecureActivityWindow() }
                2 -> Box(Modifier.testTag(ParentalTestTags.SCREEN)) { SecureActivityWindow() }
                else -> Unit
            }
        }
        compose.waitForIdle()
        assertTrue(activityIsSecure())

        screen = 2
        compose.waitForIdle()
        assertTrue(activityIsSecure())
        f.assertWindowsSecure()

        screen = 0
        compose.waitForIdle()
        assertFalse("no parent UI: cleared", activityIsSecure())
    }

    @Test
    fun nestedHoldsKeepTheFlagUntilTheLastLeaves() {
        var outer by mutableStateOf(true)
        var inner by mutableStateOf(true)
        compose.setContent {
            if (outer) SecureActivityWindow()
            if (inner) SecureActivityWindow()
        }
        compose.waitForIdle()
        assertTrue(activityIsSecure())

        inner = false
        compose.waitForIdle()
        assertTrue(activityIsSecure())

        outer = false
        compose.waitForIdle()
        assertFalse(activityIsSecure())
    }

    @Test
    fun thePinPromptAndTheActivityAreSecureWhileItShows() {
        f.setUpPin()
        compose.setContent { ParentGateHost(f.controls, AppBrand.LAUNCHER) }
        compose.waitForIdle()
        assertFalse(activityIsSecure())

        val answer = f.ask(GateReason.Share)
        compose.waitForTag(ParentalTestTags.PIN_DOTS)

        val windows = otherWindows()
        assertEquals("the prompt is one dialog window", 1, windows.size)
        assertTrue(windows.single().hasSecureFlag())
        assertTrue(activityIsSecure())

        compose.press(ParentalTestTags.NAV_BACK)
        compose.waitFor("the gate's answer") { answer.isCompleted }
        assertFalse(runBlocking { answer.await() })
        compose.waitForGone(ParentalTestTags.PIN_DOTS)
        assertTrue(otherWindows().isEmpty())
        assertFalse(activityIsSecure())
    }

    @Test
    fun theSetupFlowsAndTheParentAreaMakeTheActivitySecure() {
        var which by mutableStateOf(0)
        compose.runOnUiThread { f.startSession(compose.activity) }
        compose.setContent {
            when (which) {
                1 -> FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = {}, onCancel = {})
                2 -> ChangePinFlow(f.controls, AppBrand.SKETCHPAD, onDone = {})
                3 -> NewRecoveryCodeFlow(f.controls, AppBrand.SKETCHPAD, onDone = {})
                4 -> ParentArea(f.controls, onExit = {}) { Text("parent area") }
                else -> Text("kid screen")
            }
        }
        for (screen in 1..4) {
            which = screen
            compose.waitForIdle()
            assertTrue("screen $screen", activityIsSecure())
            which = 0
            compose.waitForIdle()
            assertFalse("screen $screen left", activityIsSecure())
        }
    }

    private companion object {
        const val INSIDE = "test:inside"
    }
}
