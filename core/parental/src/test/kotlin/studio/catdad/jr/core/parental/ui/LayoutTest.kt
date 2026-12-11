package studio.catdad.jr.core.parental.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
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
import studio.catdad.jr.core.parental.crypto.RecoveryCodes
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.string
import studio.catdad.jr.core.parental.testing.typeOnPad
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_SLOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.FORGOT_PIN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_DELETE
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY
import studio.catdad.jr.core.parental.ui.ParentalTestTags.RECOVERY_CODE
import studio.catdad.jr.core.parental.ui.ParentalTestTags.SECONDARY
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import studio.catdad.jr.core.testing.isTouchTarget

/**
 * Every screen of the PIN UI on a phone (portrait, landscape), a tablet (portrait, landscape) and with a large font:
 * every touch target is at least 48 dp (00-shared-platform §7.3, parent UI), the PIN pad shows whole, without
 * scrolling, wherever it fits, and the recovery-code slots are never cut off or squeezed.
 *
 * Native graphics, as in the screenshot tests: Robolectric's legacy graphics give text a made-up width, so text would
 * never wrap and the slots would be measured too narrow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutTest {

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

    @Test
    @Config(qualifiers = "w360dp-h640dp-port")
    fun phonePortrait() = walkEveryScreen("phone portrait", padFits = true)

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun phoneLandscape() = walkEveryScreen("phone landscape", padFits = true)

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait() = walkEveryScreen("tablet portrait", padFits = true)

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tabletLandscape() = walkEveryScreen("tablet landscape", padFits = true)

    @Test
    @Config(qualifiers = "w360dp-h640dp-port", fontScale = 2f)
    fun largeFont() = walkEveryScreen("large font", padFits = false)

    private fun walkEveryScreen(where: String, padFits: Boolean) {
        var setUp by mutableStateOf(false)
        compose.setContent {
            if (!setUp) {
                FirstRunPinSetup(f.controls, AppBrand.SKETCHPAD, onComplete = {}, onCancel = {})
            } else {
                ParentGateHost(f.controls, AppBrand.SKETCHPAD)
            }
        }
        compose.waitForText(string(R.string.parental_welcome_title))
        check("$where, welcome")

        setUp = true
        compose.waitForIdle()
        f.setUpPin(ParentalUiFixture.PIN, CODE)
        f.ask(GateReason.NewRecoveryCode)
        compose.waitForTag(PIN_DOTS)
        check("$where, PIN prompt")
        if (padFits) assertPinPadFits("$where, PIN prompt")

        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        check("$where, recovery code")
        assertCodeSlotsFit("$where, recovery code")
        compose.typeOnPad(CODE)
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_set_hint))
        check("$where, new PIN")
        if (padFits) assertPinPadFits("$where, new PIN")

        compose.typeOnPad("1111")
        compose.press(KEY_OK)
        compose.waitForText(string(R.string.parental_trivial_title))
        check("$where, easy PIN")
        compose.press(SECONDARY)
        compose.waitForText(string(R.string.parental_confirm_title))
        check("$where, PIN again")
        compose.typeOnPad("1111")
        compose.press(KEY_OK)
        compose.waitForTag(RECOVERY_CODE)
        check("$where, new code")
        compose.onNodeWithTag(PRIMARY).assertExists()
    }

    /**
     * Every touch target is at least 48 dp, checked where it shows whole: as the screen opens, then with every scroll
     * container scrolled to its end (a target scrolled out of the window has no touch bounds to measure, and
     * Material's buttons are drawn 40 dp high, 48 dp to touch). Every target must show whole in one of the two.
     */
    private fun check(where: String) {
        compose.waitForIdle()
        val all = touchTargets().map { it.id }.toSet()
        val checked = checkShown(where)
        scrollEverything(by = SCROLL_TO_END)
        checked += checkShown("$where, scrolled to the end")
        scrollEverything(by = -SCROLL_TO_END)
        assertEquals("$where: touch targets that never showed whole", all, checked)
    }

    private fun touchTargets(): List<SemanticsNode> =
        compose.onAllNodes(isTouchTarget, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    /** Checks the targets that show whole right now; returns their ids. */
    private fun checkShown(where: String): MutableSet<Int> {
        val shown = touchTargets().filter { node ->
            val bounds = node.boundsInRoot
            bounds.width >= node.size.width - 1f && bounds.height >= node.size.height - 1f
        }.map { it.id }.toSet()
        if (shown.isNotEmpty()) {
            compose.assertTouchTargetsAtLeast(48.dp, exempt = SemanticsMatcher("not shown whole") { it.id !in shown }, where = where)
        }
        return shown.toMutableSet()
    }

    private fun scrollEverything(by: Float) {
        val containers = compose.onAllNodes(hasScrollAction(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        for (container in containers) {
            compose.onNode(SemanticsMatcher("node #${container.id}") { it.id == container.id }, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        }
        compose.waitForIdle()
    }

    /**
     * Every slot of the recovery code shows whole and at full size, inside the slots' own bounds: none runs off the
     * side, and none is squeezed (a row too narrow for its slots shrinks the last ones).
     */
    private fun assertCodeSlotsFit(where: String) {
        val box = compose.onNodeWithTag(CODE_SLOTS).fetchSemanticsNode()
        var root = box
        while (true) root = root.parent ?: break
        val area = box.boundsInRoot
        assertTrue("$where: the slots are cut off ($area in ${root.size})", area.left >= -0.5f && area.right <= root.size.width + 0.5f)
        assertTrue("$where: the slots are not on screen", area.height >= box.size.height - 1f)
        val slots = (0 until RecoveryCodes.LENGTH).map {
            compose.onNodeWithTag(ParentalTestTags.codeSlot(it), useUnmergedTree = true).fetchSemanticsNode()
        }
        val full = slots.first().size
        assertTrue("$where: the slots are too narrow ($full)", full.width >= with(compose.density) { 20.dp.roundToPx() })
        for ((index, slot) in slots.withIndex()) {
            val bounds = slot.boundsInRoot
            val inside = bounds.left >= area.left - 0.5f && bounds.right <= area.right + 0.5f &&
                bounds.top >= area.top - 0.5f && bounds.bottom <= area.bottom + 0.5f
            val whole = bounds.width >= slot.size.width - 1f && bounds.height >= slot.size.height - 1f
            assertTrue("$where: slot $index is cut off ($bounds, slots $area)", inside && whole)
            assertEquals("$where: slot $index is squeezed", full, slot.size)
        }
    }

    /** Every key of the PIN pad is on screen whole, without scrolling. */
    private fun assertPinPadFits(where: String) {
        val tags = "0123456789".map { ParentalTestTags.key(it) } + KEY_DELETE + KEY_OK
        for (tag in tags) {
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            var root = node
            while (true) root = root.parent ?: break
            val bounds = node.boundsInRoot
            val inside = bounds.left >= -0.5f && bounds.top >= -0.5f &&
                bounds.right <= root.size.width + 0.5f && bounds.bottom <= root.size.height + 0.5f
            val whole = bounds.width >= node.size.width - 1f && bounds.height >= node.size.height - 1f
            assertTrue("$where: $tag is cut off ($bounds of ${node.size} in ${root.size})", inside && whole)
        }
    }

    private companion object {
        /** Far beyond any screen here: a scroll this long ends at the container's end. */
        const val SCROLL_TO_END = 100_000f
    }
}
