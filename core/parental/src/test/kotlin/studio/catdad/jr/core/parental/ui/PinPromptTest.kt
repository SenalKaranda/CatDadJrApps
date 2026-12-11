package studio.catdad.jr.core.parental.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.ParentAreaEntry
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.OTHER_CODE
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.ParentalUiFixture.Companion.PIN
import studio.catdad.jr.core.parental.testing.RecordingHaptics
import studio.catdad.jr.core.parental.testing.RecordingSounds
import studio.catdad.jr.core.parental.testing.UI_TIMEOUT
import studio.catdad.jr.core.parental.testing.WithKitFeedback
import studio.catdad.jr.core.parental.testing.allNodes
import studio.catdad.jr.core.parental.testing.description
import studio.catdad.jr.core.parental.testing.message
import studio.catdad.jr.core.parental.testing.plural
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.spokenText
import studio.catdad.jr.core.parental.testing.string
import studio.catdad.jr.core.parental.testing.typeOnPad
import studio.catdad.jr.core.parental.testing.waitFor
import studio.catdad.jr.core.parental.testing.waitForGone
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_SLOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_WRITTEN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.COUNTDOWN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.FORGOT_PIN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_DELETE
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.NAV_BACK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY
import studio.catdad.jr.core.parental.ui.ParentalTestTags.RECOVERY_CODE

/**
 * The PIN prompt of `ParentGateHost` (00-shared-platform §6.1, §6.4, §6.6) on a real store: right and wrong PINs, the
 * lockout countdown, what a screen reader hears, "Forgot PIN" from end to end, cancel / back / background, the
 * hardware keyboard and the kit's sounds and haptics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PinPromptTest {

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

    private fun showHost() {
        compose.setContent { WithKitFeedback(sounds, haptics) { ParentGateHost(f.controls, AppBrand.SKETCHPAD) } }
        compose.waitForIdle()
    }

    private fun ask(reason: GateReason): Deferred<Boolean> {
        val answer = f.ask(reason)
        compose.waitForTag(PIN_DOTS)
        return answer
    }

    private fun <T> Deferred<T>.answer(): T {
        compose.waitFor("the gate's answer") { isCompleted }
        return runBlocking { await() }
    }

    private fun enter(pin: String) {
        compose.typeOnPad(pin)
        compose.press(KEY_OK)
    }

    private fun textOf(tag: String): String =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    /** Lets the lockout countdown tick: the test clock moves the countdown's frames while the store works on IO. */
    private fun waitTicking(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + UI_TIMEOUT
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out waiting for $what")
            compose.mainClock.advanceTimeBy(250)
            compose.waitForIdle()
            Thread.sleep(5)
        }
    }

    @Test
    fun theRightPinApprovesThatOneRequestAndTheNextOneAsksAgain() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.Share)
        compose.onNodeWithText(string(R.string.parental_title_share)).assertExists()

        enter(PIN)

        assertTrue(answer.answer())
        compose.waitForGone(PIN_DOTS)
        assertEquals(HapticFeedbackType.Confirm, haptics.performed.last())
        // Nothing was remembered: the next share asks again, from an empty pad.
        val next = ask(GateReason.Share)
        assertEquals(string(R.string.parental_no_digits), compose.description(PIN_DOTS))
        compose.press(NAV_BACK)
        assertFalse(next.answer())
        assertTrue(f.controls.flows.live().isEmpty())
    }

    @Test
    fun aWrongPinSaysHowManyTriesAreLeftWithTheKitsFeedback() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.OpenParentArea)
        compose.onNodeWithText(string(R.string.parental_title_open)).assertExists()
        compose.onNodeWithText(string(R.string.parental_enter_pin)).assertExists()

        enter("1111")

        compose.waitForText(plural(R.plurals.parental_wrong_pin_free_left, 4, 4))
        assertEquals("the pad is cleared", string(R.string.parental_no_digits), compose.description(PIN_DOTS))
        assertFalse(answer.isCompleted)
        // Every key: the kit's tap and a light haptic. The wrong answer: the gentle boop and a reject buzz.
        assertEquals(5, sounds.played.count { it == KidSound.TAP })
        assertEquals(5, haptics.performed.count { it == HapticFeedbackType.ContextClick })
        assertTrue(KidSound.ERROR_BOOP in sounds.played)
        assertTrue(HapticFeedbackType.Reject in haptics.performed)

        enter(PIN)
        assertTrue(answer.answer())
    }

    @Test
    fun fiveWrongPinsLockThePadWithACountdownThatRunsDown() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.DeleteAll)
        for (left in 4 downTo 1) {
            enter("1111")
            compose.waitForText(plural(R.plurals.parental_wrong_pin_free_left, left, left))
        }

        enter("1111")

        compose.waitForText(string(R.string.parental_wrong_pin_wait))
        assertEquals(string(R.string.parental_locked_out, "0:30"), textOf(COUNTDOWN))
        for (c in "0123456789") compose.onNodeWithTag(ParentalTestTags.key(c)).assertIsNotEnabled()
        compose.onNodeWithTag(KEY_OK).assertIsNotEnabled()
        compose.onNodeWithTag(KEY_DELETE).assertIsNotEnabled()
        val taps = sounds.played.size
        compose.onNodeWithTag(ParentalTestTags.key('2')).performClick()
        assertEquals("a locked key does nothing", taps, sounds.played.size)
        assertEquals(string(R.string.parental_no_digits), compose.description(PIN_DOTS))

        f.clock.advance(10_000)
        waitTicking("0:20") { textOf(COUNTDOWN) == string(R.string.parental_locked_out, "0:20") }
        f.clock.advance(20_000)
        waitTicking("the end of the lockout") { compose.allNodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == COUNTDOWN } }

        compose.onNodeWithTag(ParentalTestTags.key('2')).assertIsEnabled()
        assertEquals("the break message goes with the lockout", "", compose.message())
        enter(PIN)
        assertTrue(answer.answer())
    }

    @Test
    fun aRunningLockoutLocksTheRecoveryCodeToo() {
        f.setUpPin()
        repeat(5) { assertFalse(f.pinWorks("1111")) }
        showHost()
        val answer = ask(GateReason.ExternalExit)

        // The prompt opens locked: the lockout is the store's, not the screen's.
        compose.waitForTag(COUNTDOWN)
        compose.onNodeWithTag(ParentalTestTags.key('1')).assertIsNotEnabled()
        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        compose.waitForTag(COUNTDOWN)
        compose.onNodeWithTag(ParentalTestTags.key('A')).assertIsNotEnabled()

        compose.press(NAV_BACK)
        compose.waitForTag(PIN_DOTS)
        compose.press(NAV_BACK)
        assertFalse(answer.answer())
    }

    @Test
    fun aScreenReaderHearsHowManyWereTypedNeverWhich() {
        f.setUpPin()
        showHost()
        ask(GateReason.ExternalExit)

        compose.typeOnPad(PIN)

        assertEquals(plural(R.plurals.parental_digits_entered, 4, 4), compose.description(PIN_DOTS))
        assertEquals(
            LiveRegionMode.Polite,
            compose.onNodeWithTag(PIN_DOTS).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion),
        )
        assertNothingSays(PIN)

        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        compose.typeOnPad("ABCDEF")
        assertEquals(plural(R.plurals.parental_recovery_entered, 6, 6, 12), compose.description(CODE_SLOTS))
        assertNothingSays("ABCD")
        assertNothingSays("CDEF")
    }

    private fun assertNothingSays(secret: String) {
        for (merged in listOf(true, false)) {
            val nodes = if (merged) {
                compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("any") { true })
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
            } else {
                compose.allNodes()
            }
            assertTrue(nodes.isNotEmpty())
            for (node in nodes) {
                assertFalse("node ${node.id} reads out the secret: ${node.spokenText()}", secret in node.spokenText())
                assertFalse("no text field: node ${node.id}", SemanticsActions.SetText in node.config)
            }
        }
    }

    @Test
    fun forgotPinWithTheRecoveryCodeSetsANewPinAndCodeThenAsksAgain() {
        f.setUpPin(PIN, CODE)
        showHost()
        val answer = ask(GateReason.OpenParentArea)

        compose.press(FORGOT_PIN)
        compose.waitForText(string(R.string.parental_recovery_title))
        enter(OTHER_CODE)
        compose.waitForText(string(R.string.parental_wrong_code))
        enter(CODE)
        compose.waitForText(string(R.string.parental_new_title))
        enter("4096")
        compose.waitForText(string(R.string.parental_confirm_title))
        enter("4096")
        compose.waitForTag(RECOVERY_CODE)

        // Read from the prompt's flow: by default a screen reader is not told the code (PadAccessibilityTest).
        val newCode = compose.runOnIdle { f.controls.flows.prompt(f.controls.gate.pending.value!!).newCode.code!!.concatToString() }
        assertEquals(12, newCode.length)
        assertEquals("", textOf(RECOVERY_CODE))
        assertEquals(string(R.string.parental_code_shown), compose.description(RECOVERY_CODE))
        compose.onNodeWithTag(PRIMARY).assertIsNotEnabled()
        compose.press(CODE_WRITTEN)
        compose.onNodeWithTag(PRIMARY).assertIsEnabled()
        compose.press(PRIMARY)

        compose.waitForText(string(R.string.parental_pin_changed_enter))
        assertFalse("the reset alone approves nothing", answer.isCompleted)
        enter("4096")
        assertTrue(answer.answer())
        assertTrue(f.codeWorks(newCode))
        assertFalse(f.codeWorks(CODE))
        assertFalse(f.pinWorks(PIN))
        assertTrue(f.pinWorks("4096"))
    }

    @Test
    fun backStepsOutOfTheRecoveryFlowAndCancelSaysNo() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.ChangePin)
        compose.onNodeWithText(string(R.string.parental_title_change_pin)).assertExists()

        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        compose.typeOnPad("ABC")
        compose.press(NAV_BACK)
        compose.waitForTag(PIN_DOTS)
        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        assertEquals("the code typed before is gone", plural(R.plurals.parental_recovery_entered, 0, 0, 12), compose.description(CODE_SLOTS))
        compose.press(NAV_BACK)
        compose.waitForTag(PIN_DOTS)
        assertFalse(answer.isCompleted)

        compose.press(NAV_BACK)
        assertFalse(answer.answer())
        compose.waitForGone(PIN_DOTS)
        assertTrue(f.controls.flows.live().isEmpty())
    }

    @Test
    fun goingToTheBackgroundSaysNoAndForgetsWhatWasTyped() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.ExternalExit)
        compose.typeOnPad("25")

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        assertFalse(answer.answer())
        compose.waitForGone(PIN_DOTS)
        assertTrue(f.controls.flows.live().isEmpty())
        // A new request starts from nothing.
        val next = ask(GateReason.ExternalExit)
        assertEquals(string(R.string.parental_no_digits), compose.description(PIN_DOTS))
        enter(PIN)
        assertTrue(next.answer())
    }

    @Test
    fun aSecondRequestWhileOneIsShowingIsRefused() {
        f.setUpPin()
        showHost()
        val first = ask(GateReason.Share)

        val second = f.ask(GateReason.ImportPhoto)

        assertFalse(second.answer())
        compose.onNodeWithText(string(R.string.parental_title_share)).assertExists()
        enter(PIN)
        assertTrue(first.answer())
    }

    @Test
    fun noPinSetMeansNoPromptAndNo() {
        showHost()
        assertFalse(f.ask(GateReason.Share).answer())
        compose.onNodeWithTag(PIN_DOTS).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aHardwareKeyboardTypesOnThePad() {
        f.setUpPin()
        showHost()
        val answer = ask(GateReason.OpenParentArea)
        val dots = compose.onNodeWithTag(PIN_DOTS)

        dots.performKeyInput {
            pressKey(Key.Two)
            pressKey(Key.Five)
            pressKey(Key.A) // not a digit: ignored
            pressKey(Key.Eight)
            pressKey(Key.Nine)
        }
        compose.waitForIdle()
        assertEquals(plural(R.plurals.parental_digits_entered, 4, 4), compose.description(PIN_DOTS))
        dots.performKeyInput { pressKey(Key.Backspace) }
        compose.waitForIdle()
        assertEquals(plural(R.plurals.parental_digits_entered, 3, 3), compose.description(PIN_DOTS))
        dots.performKeyInput {
            pressKey(Key.Zero)
            pressKey(Key.Enter)
        }

        assertTrue(answer.answer())
    }

    @Test
    fun theParentButtonOpensASessionAfterTheRightPin() {
        f.setUpPin()
        showHost()
        val entry = f.open()
        compose.waitForTag(PIN_DOTS)

        enter(PIN)

        assertEquals(ParentAreaEntry.Entered, entry.answer())
        assertTrue(f.controls.session.isActive.value)
    }
}
