package studio.catdad.jr.core.parental.ui

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
import org.robolectric.annotation.GraphicsMode
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.FixedRandom
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.ParentalUiFixture.Companion.PIN
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.string
import studio.catdad.jr.core.parental.testing.typeOnPad
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_SLOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.COUNTDOWN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.FORGOT_PIN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY
import studio.catdad.jr.core.parental.ui.ParentalTestTags.RECOVERY_CODE
import java.io.File

/**
 * Screenshot tests of the PIN screens (Roborazzi on Robolectric's native graphics, JVM, offline), as
 * `:core:designsystem` does them (docs/build/README.md §3.4): phone portrait and landscape, tablet, dark, 200 % font.
 * The whole screen is captured, the prompt's dialog window included; the recovery code comes from fixed test
 * randomness. Reference images: `src/test/screenshots/`. Every unit-test run **verifies** them;
 * `-Pcatdad.screenshots=record` writes them, `=compare` writes diff images to `build/outputs/roborazzi/`, `=off` skips.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var f: ParentalUiFixture
    private val mode: String = System.getProperty("catdad.screenshots") ?: "off"

    @Before
    fun setUp() {
        f = ParentalUiFixture(folder.root, compose, FixedRandom())
    }

    @After
    fun tearDown() {
        f.close()
    }

    /** Captures the whole screen, every window (the prompt's dialog included), as `<name>.png`. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun shoot(name: String) {
        check(name in EXPECTED) { "$name is not in the expected list" }
        compose.waitForIdle()
        val file = File(DIRECTORY, "$name.png")
        if (mode == "verify" || mode == "compare") {
            assertTrue("no reference image $file: record it with -Pcatdad.screenshots=record and commit it", file.isFile)
        }
        captureScreenRoboImage(file, OPTIONS)
    }

    /**
     * Types [text] on a hardware keyboard, into the screen that shows [tag]. What a shot shows typed is typed this
     * way: a tapped key keeps a frozen ripple under Robolectric, which the shot would capture.
     */
    private fun typeKeys(tag: String, text: String) {
        compose.onNodeWithTag(tag).performKeyInput {
            for (c in text) {
                pressKey(
                    if (c in '0'..'9') Key(KeyEvent.KEYCODE_0 + (c - '0')) else Key(KeyEvent.KEYCODE_A + (c - 'A')),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun showHost() {
        compose.setContent { ParentGateHost(f.controls, AppBrand.SKETCHPAD) }
        compose.waitForIdle()
    }

    private fun prompt(reason: GateReason = GateReason.OpenParentArea) {
        f.ask(reason)
        compose.waitForTag(PIN_DOTS)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-mdpi")
    fun phone() {
        var pinSet by mutableStateOf(false)
        compose.setContent {
            if (!pinSet) {
                FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = {}, onCancel = {})
            } else {
                ParentGateHost(f.controls, AppBrand.SKETCHPAD)
            }
        }
        compose.waitForText(string(R.string.parental_welcome_title))
        shoot("welcome_phone")
        compose.press(PRIMARY)
        compose.typeOnPad("1234")
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_trivial_title))
        shoot("easy_pin_phone")

        pinSet = true
        compose.waitForIdle()
        f.setUpPin(PIN, CODE)
        prompt()
        typeKeys(PIN_DOTS, "258")
        shoot("prompt_phone")

        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        typeKeys(CODE_SLOTS, "ABCD")
        shoot("recovery_entry_phone")
        compose.typeOnPad(CODE.drop(4))
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_set_hint))
        compose.typeOnPad("4096")
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_confirm_title))
        compose.typeOnPad("4096")
        compose.press(KEY_OK)
        compose.waitForTag(RECOVERY_CODE)
        shoot("new_code_phone")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-mdpi")
    fun phoneLockedOut() {
        f.setUpPin()
        repeat(5) { assertFalse(f.pinWorks("1111")) }
        showHost()
        prompt(GateReason.Share)
        compose.waitForTag(COUNTDOWN)
        shoot("prompt_lockout_phone")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land-mdpi")
    fun phoneLandscape() {
        f.setUpPin()
        showHost()
        prompt(GateReason.ExternalExit)
        typeKeys(PIN_DOTS, "25")
        shoot("prompt_landscape")
        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        typeKeys(CODE_SLOTS, "ABCD")
        shoot("recovery_entry_landscape")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tablet() {
        f.setUpPin()
        showHost()
        prompt(GateReason.DeleteAll)
        typeKeys(PIN_DOTS, "25")
        shoot("prompt_tablet")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-night-mdpi")
    fun phoneDark() {
        f.setUpPin()
        showHost()
        prompt()
        typeKeys(PIN_DOTS, "25")
        shoot("prompt_dark_phone")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-mdpi", fontScale = 2f)
    fun phoneLargeFont() {
        f.setUpPin()
        showHost()
        prompt()
        typeKeys(PIN_DOTS, "25")
        shoot("prompt_fontscale200_phone")
        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        typeKeys(CODE_SLOTS, "ABCDE")
        shoot("recovery_entry_fontscale200_phone")
        compose.typeOnPad(CODE.drop(5))
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_set_hint))
        compose.typeOnPad("4096")
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_confirm_title))
        compose.typeOnPad("4096")
        compose.press(KEY_OK)
        compose.waitForTag(RECOVERY_CODE)
        shoot("new_code_fontscale200_phone")
    }

    @Test
    fun theCommittedReferenceImagesAreExactlyTheExpectedOnes() {
        // While recording, the other tests may not have written theirs yet.
        if (mode == "record") return
        val committed = DIRECTORY.list().orEmpty().filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }.toSortedSet()
        assertEquals(
            "src/test/screenshots/ must hold exactly the expected images (record missing ones with -Pcatdad.screenshots=record, delete stale ones)",
            EXPECTED.toSortedSet(),
            committed,
        )
    }

    private companion object {
        val DIRECTORY = File("src/test/screenshots")

        /** As in :core:designsystem: at most 0.1 % of an image's pixels may differ. */
        val OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(outputDirectoryPath = "build/outputs/roborazzi", changeThreshold = 0.001f),
        )

        val EXPECTED: Set<String> = setOf(
            "welcome_phone",
            "easy_pin_phone",
            "prompt_phone",
            "recovery_entry_phone",
            "new_code_phone",
            "prompt_lockout_phone",
            "prompt_landscape",
            "recovery_entry_landscape",
            "prompt_tablet",
            "prompt_dark_phone",
            "prompt_fontscale200_phone",
            "recovery_entry_fontscale200_phone",
            "new_code_fontscale200_phone",
        )
    }
}
