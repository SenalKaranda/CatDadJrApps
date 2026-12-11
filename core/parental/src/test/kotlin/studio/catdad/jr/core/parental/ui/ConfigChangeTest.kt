package studio.catdad.jr.core.parental.ui

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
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
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.testing.ParentalTestActivity
import studio.catdad.jr.core.parental.testing.ParentalTestActivityHost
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
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.ui.ParentalTestTags.FORGOT_PIN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY

/**
 * A rotation (or any configuration change) keeps the step and what was typed; the activity really stopping resets
 * the flow. The state is never written to saved state: it lives in ParentalControls for the process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ConfigChangeTest {

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val host = ParentalTestActivityHost()

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<ParentalTestActivity>()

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
        compose.runOnUiThread { ParentalTestActivity.content.value = { WithKitFeedback(sounds, haptics, content) } }
        compose.waitForIdle()
    }

    private fun recreate() {
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun activityIsSecure(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun aRotationKeepsThePromptAndTheDigitsTyped() {
        f.setUpPin()
        show { ParentGateHost(f.controls, AppBrand.PIXELPAD) }
        val answer = f.ask(GateReason.OpenParentArea)
        compose.waitForTag(PIN_DOTS)
        compose.typeOnPad("25")

        recreate()

        compose.waitForTag(PIN_DOTS)
        assertEquals(plural(R.plurals.parental_digits_entered, 2, 2), compose.description(PIN_DOTS))
        assertFalse(answer.isCompleted)
        assertTrue("the new activity's window is secure too", activityIsSecure())
        compose.typeOnPad("80")
        compose.press(KEY_OK)
        compose.waitFor("the gate's answer") { answer.isCompleted }
        assertTrue(runBlocking { answer.await() })
    }

    @Test
    fun aRotationKeepsTheRecoveryStep() {
        f.setUpPin()
        show { ParentGateHost(f.controls, AppBrand.PIXELPAD) }
        val answer = f.ask(GateReason.OpenParentArea)
        compose.waitForTag(PIN_DOTS)
        compose.press(FORGOT_PIN)
        compose.waitForText(string(R.string.parental_recovery_title))
        compose.typeOnPad("ABC")

        recreate()

        compose.waitForText(string(R.string.parental_recovery_title))
        assertEquals(plural(R.plurals.parental_recovery_entered, 3, 3, 12), compose.description(ParentalTestTags.CODE_SLOTS))
        assertFalse(answer.isCompleted)
    }

    @Test
    fun theFirstRunKeepsItsStepAcrossARotationAndStartsOverAfterTheBackground() {
        var completed = 0
        var cancelled = 0
        show { FirstRunPinSetup(f.controls, AppBrand.NOTEPAD, onComplete = { completed++ }, onCancel = { cancelled++ }) }
        compose.waitForText(string(R.string.parental_welcome_title))
        compose.press(PRIMARY)
        compose.waitForText(string(R.string.parental_set_title))
        compose.typeOnPad("48")

        recreate()

        compose.waitForText(string(R.string.parental_set_title))
        assertEquals(plural(R.plurals.parental_digits_entered, 2, 2), compose.description(PIN_DOTS))

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitForText(string(R.string.parental_welcome_title))
        assertEquals(0, completed)
        assertEquals(0, cancelled)
    }
}
