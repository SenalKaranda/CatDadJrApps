package studio.catdad.jr.core.parental.ui

import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.ParentalUiFixture.Companion.PIN
import studio.catdad.jr.core.parental.testing.RecordingHaptics
import studio.catdad.jr.core.parental.testing.RecordingSounds
import studio.catdad.jr.core.parental.testing.WithKitFeedback
import studio.catdad.jr.core.parental.testing.description
import studio.catdad.jr.core.parental.testing.plural
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.string
import studio.catdad.jr.core.parental.testing.typeOnPad
import studio.catdad.jr.core.parental.testing.waitFor
import studio.catdad.jr.core.parental.testing.waitForGone
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_WRITTEN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.NAV_BACK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY
import studio.catdad.jr.core.parental.ui.ParentalTestTags.RECOVERY_CODE
import studio.catdad.jr.core.parental.ui.ParentalTestTags.SECONDARY
import java.time.Duration

/**
 * The first-run setup (00-shared-platform §6.2 steps 1–3), "Change PIN", "New recovery code" and the parent area's
 * frame (§6.5) on a real store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SetupFlowsTest {

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var f: ParentalUiFixture
    private val sounds = RecordingSounds()
    private val haptics = RecordingHaptics()

    @Before
    fun setUp() {
        f = ParentalUiFixture(folder.root, compose)
    }

    @After
    fun tearDown() {
        f.close()
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { WithKitFeedback(sounds, haptics, content) }
        compose.waitForIdle()
    }

    private fun enter(pin: String) {
        compose.typeOnPad(pin)
        compose.press(KEY_OK)
    }

    /**
     * The recovery code on screen, read from its flow: with "Read PIN keys aloud" off (the default) the code is in no
     * semantics tree, so a test cannot read it there either (PadAccessibilityTest).
     */
    private fun shownCode(display: (FlowStates) -> CodeDisplay): String =
        compose.runOnIdle { display(f.controls.flows).code!!.concatToString() }

    private fun activityIsSecure(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    // First run.

    @Test
    fun theFirstRunSavesThePinAndTheCodeTogetherAtDone() {
        var completed = 0
        var cancelled = 0
        show { FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = { completed++ }, onCancel = { cancelled++ }) }
        compose.waitForText(string(R.string.parental_welcome_title))
        compose.waitForText(string(R.string.parental_welcome_previous))
        assertTrue(activityIsSecure())

        compose.press(PRIMARY)
        compose.waitForText(string(R.string.parental_set_hint))
        // An easy PIN gets a warning, never a refusal.
        enter("1234")
        compose.waitForText(string(R.string.parental_trivial_title))
        compose.press(PRIMARY) // Choose another
        compose.waitForText(string(R.string.parental_set_title))
        assertEquals(string(R.string.parental_no_digits), compose.description(PIN_DOTS))
        enter("2000")
        compose.waitForText(string(R.string.parental_trivial_title))
        compose.press(SECONDARY) // Use it anyway
        compose.waitForText(string(R.string.parental_confirm_title))
        compose.press(NAV_BACK) // Back to choosing: the easy PIN is dropped
        compose.waitForText(string(R.string.parental_set_title))
        // A second PIN that does not match starts the choice again.
        enter("482915")
        compose.waitForText(string(R.string.parental_confirm_title))
        enter("482916")
        compose.waitForText(string(R.string.parental_mismatch))
        enter("482915")
        compose.waitForText(string(R.string.parental_confirm_title))
        enter("482915")
        compose.waitForTag(RECOVERY_CODE)
        val code = shownCode { it.firstRun().code }
        assertEquals(12, code.length)
        assertEquals("nothing is saved before Done", PinStatus.Unset, f.status())
        compose.onNodeWithTag(PRIMARY).assertIsNotEnabled()

        compose.press(CODE_WRITTEN)
        compose.onNodeWithTag(PRIMARY).assertIsEnabled()
        compose.press(PRIMARY)

        compose.waitFor("onComplete") { completed == 1 }
        compose.waitForIdle()
        assertEquals("once", 1, completed)
        assertEquals(0, cancelled)
        assertEquals(PinStatus.Set, f.status())
        assertTrue("a parent session runs for steps 4–5", f.controls.session.isActive.value)
        assertTrue(f.pinWorks("482915"))
        assertTrue(f.codeWorks(code))
    }

    @Test
    fun notNowCancelsWithoutSavingAnything() {
        var completed = 0
        var cancelled = 0
        show { FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = { completed++ }, onCancel = { cancelled++ }) }
        compose.waitForText(string(R.string.parental_welcome_title))

        compose.press(SECONDARY)

        assertEquals(1, cancelled)
        assertEquals(0, completed)
        assertEquals(PinStatus.Unset, f.status())
        assertFalse(f.controls.session.isActive.value)
    }

    @Test
    fun theFirstRunHasNothingToDoWhenAPinIsSet() {
        f.setUpPin()
        var completed = 0
        var cancelled = 0
        show { FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = { completed++ }, onCancel = { cancelled++ }) }

        compose.waitFor("onCancel") { cancelled == 1 }
        compose.waitForIdle()
        assertEquals(1, cancelled)
        assertEquals(0, completed)
        assertTrue(f.pinWorks(PIN))
    }

    // Change PIN.

    @Test
    fun changePinAsksTheCurrentPinAndKeepsTheRecoveryCode() {
        f.setUpPin(PIN, CODE)
        compose.runOnUiThread { f.startSession(compose.activity) }
        var result: Boolean? = null
        show { ChangePinFlow(f.controls, AppBrand.LAUNCHER, onDone = { result = it }) }
        compose.waitForText(string(R.string.parental_title_change_pin))
        assertTrue(activityIsSecure())

        enter("1111")
        compose.waitForText(plural(R.plurals.parental_wrong_pin_free_left, 4, 4))
        enter(PIN)
        compose.waitForText(string(R.string.parental_new_title))
        enter("736201")
        compose.waitForText(string(R.string.parental_confirm_title))
        enter("736201")
        compose.waitForText(string(R.string.parental_pin_changed))
        compose.press(PRIMARY)

        assertEquals(true, result)
        assertTrue(f.pinWorks("736201"))
        assertTrue(f.codeWorks(CODE))
        assertFalse(f.pinWorks(PIN))
    }

    @Test
    fun cancellingChangePinChangesNothing() {
        f.setUpPin()
        compose.runOnUiThread { f.startSession(compose.activity) }
        var result: Boolean? = null
        show { ChangePinFlow(f.controls, AppBrand.LAUNCHER, onDone = { result = it }) }
        compose.waitForText(string(R.string.parental_title_change_pin))
        enter(PIN)
        compose.waitForText(string(R.string.parental_new_title))
        compose.typeOnPad("9")

        compose.press(NAV_BACK) // back to the current PIN: the grant is dropped
        compose.waitForText(string(R.string.parental_title_change_pin))
        compose.press(NAV_BACK) // Cancel

        assertEquals(false, result)
        assertTrue(f.pinWorks(PIN))
    }

    // New recovery code.

    @Test
    fun aNewRecoveryCodeReplacesTheOldOneAtDone() {
        f.setUpPin(PIN, CODE)
        compose.runOnUiThread { f.startSession(compose.activity) }
        var result: Boolean? = null
        show { NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = { result = it }) }
        compose.waitForText(string(R.string.parental_title_new_code))
        enter(PIN)
        compose.waitForTag(RECOVERY_CODE)
        val newCode = shownCode { it.newCode().code }
        compose.waitForText(string(R.string.parental_code_new_text))

        compose.press(CODE_WRITTEN)
        compose.press(PRIMARY)
        compose.waitForText(string(R.string.parental_code_replaced))
        compose.press(PRIMARY)

        assertEquals(true, result)
        assertTrue(f.codeWorks(newCode))
        assertFalse(f.codeWorks(CODE))
        assertTrue(f.pinWorks(PIN))
    }

    @Test
    fun leavingTheNewCodeBeforeDoneKeepsTheOldCode() {
        f.setUpPin(PIN, CODE)
        compose.runOnUiThread { f.startSession(compose.activity) }
        var result: Boolean? = null
        show { NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = { result = it }) }
        compose.waitForText(string(R.string.parental_title_new_code))
        enter(PIN)
        compose.waitForTag(RECOVERY_CODE)

        compose.press(NAV_BACK)
        compose.waitForText(string(R.string.parental_title_new_code))
        compose.press(NAV_BACK)

        assertEquals(false, result)
        assertTrue(f.codeWorks(CODE))
    }

    // Only inside a parent session (WP-C02 review L1).

    @Test
    fun theSecurityFlowsShowNothingWithoutASession() {
        f.setUpPin(PIN, CODE)
        var changed: Boolean? = null
        var replaced: Boolean? = null
        show {
            Box {
                ChangePinFlow(f.controls, AppBrand.LAUNCHER, onDone = { changed = it })
                NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = { replaced = it })
            }
        }

        compose.onNodeWithTag(ParentalTestTags.SCREEN).assertDoesNotExist()
        assertEquals(false, changed)
        assertEquals(false, replaced)
        assertFalse(activityIsSecure())
    }

    @Test
    fun aSecurityFlowClosesWhenTheSessionEnds() {
        f.setUpPin(PIN, CODE)
        compose.runOnUiThread { f.startSession(compose.activity) }
        var result: Boolean? = null
        show { NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = { result = it }) }
        compose.waitForText(string(R.string.parental_title_new_code))
        assertEquals(null, result)

        compose.runOnUiThread { f.controls.session.end(SessionEndReason.Inactivity) }

        compose.waitForGone(ParentalTestTags.SCREEN)
        assertEquals(false, result)
        assertFalse(activityIsSecure())
        assertTrue(f.codeWorks(CODE))
    }

    // The parent area's frame.

    private var exits = 0

    private fun showParentArea() {
        show {
            ParentArea(f.controls, onExit = { exits++ }) {
                Box(Modifier.fillMaxSize()) {
                    Button(onClick = {}, modifier = Modifier.testTag(AREA)) { Text("Settings") }
                }
            }
        }
    }

    @Test
    fun theParentAreaShowsNothingWithoutASession() {
        showParentArea()

        compose.onNodeWithTag(AREA).assertDoesNotExist()
        assertEquals(1, exits)
        assertFalse(activityIsSecure())
    }

    @Test
    fun theParentAreaClosesWhenTheSessionEnds() {
        compose.runOnUiThread { f.startSession(compose.activity) }
        showParentArea()
        compose.onNodeWithTag(AREA).assertExists()
        assertTrue(activityIsSecure())
        assertEquals(0, exits)

        compose.runOnUiThread { f.controls.session.end(SessionEndReason.Done) }

        compose.waitForGone(AREA)
        assertEquals(1, exits)
        assertFalse(activityIsSecure())
        assertEquals(listOf(SessionEndReason.Done), f.ended)
    }

    @Test
    fun leavingTheAppEndsTheParentSession() {
        compose.runOnUiThread { f.startSession(compose.activity) }
        showParentArea()

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitForGone(AREA)
        assertEquals(listOf(SessionEndReason.Background), f.ended)
        assertEquals(1, exits)
    }

    @Test
    fun touchesInTheParentAreaKeepTheSessionAlive() {
        compose.runOnUiThread { f.startSession(compose.activity) }
        showParentArea()

        f.clock.advance(90_000)
        compose.onNodeWithTag(AREA).performClick()
        f.clock.advance(90_000)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        compose.waitForIdle()
        compose.onNodeWithTag(AREA).assertExists()
        assertTrue(f.ended.isEmpty())

        f.clock.advance(31_000)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))

        compose.waitForGone(AREA)
        assertEquals(listOf(SessionEndReason.Inactivity), f.ended)
    }

    private companion object {
        const val AREA = "test:parent_area"
    }
}
