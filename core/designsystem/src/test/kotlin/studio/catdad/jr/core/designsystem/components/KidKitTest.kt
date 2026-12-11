package studio.catdad.jr.core.designsystem.components

import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.size.KidTouchTargets
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.testing.ConfirmScreen
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.HomeScreen
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.KitSamples
import studio.catdad.jr.core.designsystem.testing.KitScreen
import studio.catdad.jr.core.designsystem.testing.RecordingHaptics
import studio.catdad.jr.core.designsystem.testing.RecordingSounds
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.designsystem.theme.KidTypography
import studio.catdad.jr.core.designsystem.window.ExitKeys
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import studio.catdad.jr.core.testing.featureNodes
import studio.catdad.jr.core.testing.scrollThrough

/**
 * The kid component kit (00-shared-platform §7.4): roles and content descriptions, state that is never colour
 * alone, minimum touch targets at every UI size, and the sound and haptic of every press.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h800dp")
class KidKitTest {

    @get:Rule
    val compose = createComposeRule()

    private val sounds = RecordingSounds()
    private val haptics = RecordingHaptics()

    private fun hasRole(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun hasState(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    /** The check badges inside the control described as [description]. */
    private fun checksIn(description: String) = compose.onAllNodes(
        hasTestTag(KidTestTags.SELECTED_CHECK) and hasAnyAncestor(hasContentDescription(description)),
        useUnmergedTree = true,
    )

    private fun show(
        flags: FeatureFlags = DsFeatures.fullMotion(),
        look: LookSettings = LookSettings.Default,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { KidTestContent(flags, look, sounds = sounds, haptics = haptics, content = content) }
    }

    // ---- touch targets ----

    @Test
    fun `every kid control is at least 56 dp at every UI size, and the parent button is 48 dp`() {
        var size by mutableStateOf(UiSize.LARGE)
        var screen by mutableStateOf(0)
        val undo = KidUndoState().apply { show("Deleted", onUndo = {}) }
        show {
            CompositionLocalProvider(LocalUiSize provides size) {
                when (screen) {
                    0 -> KitScreen(undo = undo)
                    1 -> ConfirmScreen()
                    else -> HomeScreen()
                }
            }
        }
        val parentButton = hasTestTag(KidTestTags.PARENT_BUTTON)
        for (uiSize in UiSize.entries) {
            for (index in 0..2) {
                size = uiSize
                screen = index
                compose.waitForIdle()
                var checked = 0
                compose.scrollThrough {
                    checked += compose.assertTouchTargetsAtLeast(KidTouchTargets.KidMinimum, exempt = parentButton, where = "$uiSize / screen $index")
                }
                assertTrue("$uiSize / screen $index checked $checked targets", checked >= 2)
            }
        }
        screen = 0
        compose.waitForIdle()
        val bounds = compose.onNodeWithTag(KidTestTags.PARENT_BUTTON).getUnclippedBoundsInRoot()
        assertEquals(KidTouchTargets.ParentMinimum, bounds.right - bounds.left)
        assertEquals(KidTouchTargets.ParentMinimum, bounds.bottom - bounds.top)
    }

    @Test
    fun `primary and secondary controls follow the UI size`() {
        show(look = LookSettings(uiSize = UiSize.STANDARD)) { KitScreen() }
        val undo = compose.onNodeWithTag(KidTestTags.UNDO).getUnclippedBoundsInRoot()
        assertEquals("undo / redo are primary controls", UiSize.STANDARD.primary, undo.right - undo.left)
        val swatch = compose.onNodeWithContentDescription("Red").getUnclippedBoundsInRoot()
        assertEquals("swatches are secondary controls", UiSize.STANDARD.secondary, swatch.right - swatch.left)
    }

    // ---- KidToolButton ----

    @Test
    fun `a tool is a described radio button, and selected is never colour alone`() {
        var selected by mutableStateOf(0)
        show { KitScreen(selectedTool = selected, onTool = { selected = it }) }

        compose.onNodeWithContentDescription("Paint")
            .assert(hasRole(Role.RadioButton)).assertHasClickAction().assertIsSelected().assert(hasState("Selected"))
        compose.onNodeWithContentDescription("Stamps").assertIsNotSelected().assert(hasState("Not selected"))
        // The check badge exists only inside the selected tool.
        checksIn("Paint").assertCountEquals(1)
        checksIn("Stamps").assertCountEquals(0)

        compose.onNodeWithContentDescription("Stamps").performClick()
        assertEquals(1, selected)
        compose.onNodeWithContentDescription("Stamps").assertIsSelected()
        checksIn("Stamps").assertCountEquals(1)
        checksIn("Paint").assertCountEquals(0)
        assertEquals(listOf(KidSound.TOOL_SELECT), sounds.played)
        assertEquals(listOf(HapticFeedbackType.SegmentTick), haptics.performed)
    }

    @Test
    fun `tool labels are shown while common_labels is on`() {
        show { KitScreen() }
        // The word is drawn, but silent for screen readers: the button already says it.
        val labels = compose.featureNodes(CommonFeatures.Labels)
        assertEquals(KitSamples.tools.size, labels.size)
        for (label in labels) assertTrue(label.size.width > 0 && label.size.height > 0)
        compose.onNodeWithText("Paint", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Paint").assertExists()
    }

    @Test
    fun `without common_labels a tool has no visible word but keeps its description`() {
        show(flags = DsFeatures.allOnExcept(CommonFeatures.Labels)) { KitScreen() }
        compose.onNodeWithContentDescription("Paint").assertExists()
        assertTrue(compose.featureNodes(CommonFeatures.Labels).isEmpty())
    }

    // ---- KidColorSwatch ----

    @Test
    fun `a swatch is a named radio button with a check when selected`() {
        var selected by mutableStateOf(1)
        show { KitScreen(selectedColor = selected, onColor = { selected = it }) }
        compose.onNodeWithContentDescription("Orange").assert(hasRole(Role.RadioButton)).assertIsSelected().assert(hasState("Selected"))
        compose.onNodeWithContentDescription("Blue").assertIsNotSelected()
        checksIn("Orange").assertCountEquals(1)
        compose.onNodeWithContentDescription("Blue").performClick()
        assertEquals(4, selected)
        assertEquals(listOf(KidSound.TOOL_SELECT), sounds.played)
        checksIn("Blue").assertCountEquals(1)
        checksIn("Orange").assertCountEquals(0)
    }

    @Test
    fun `neighbouring swatches get different patterns`() {
        assertEquals(SwatchPattern.SOLID, SwatchPattern.forIndex(0))
        for (i in 0 until 30) assertTrue(SwatchPattern.forIndex(i) != SwatchPattern.forIndex(i + 1))
        assertEquals(SwatchPattern.entries.toSet(), (0 until 10).map(SwatchPattern::forIndex).toSet())
        assertEquals(SwatchPattern.forIndex(3), SwatchPattern.forIndex(13))
        assertEquals(SwatchPattern.PLUSES, SwatchPattern.forIndex(-1))
    }

    // ---- long-press spoken name ----

    @Test
    fun `long-press speaks the name of a tool and of a colour`() {
        val spoken = ArrayList<String>()
        show { KitScreen(onSpeak = { spoken += it }) }
        compose.onNodeWithContentDescription("Stamps").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Green").performTouchInput { longClick() }
        assertEquals(listOf("Stamps", "Green"), spoken)
        assertTrue("a long-press is not a click", sounds.played.isEmpty())
    }

    @Test
    fun `muted - the long-press does not speak`() {
        val spoken = ArrayList<String>()
        sounds.speechAllowed = false
        show { KitScreen(onSpeak = { spoken += it }) }
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Green").performTouchInput { longClick() }
        assertEquals(emptyList<String>(), spoken)
    }

    @Test
    fun `without common_spoken_labels there is no long-press at all`() {
        val spoken = ArrayList<String>()
        show(flags = DsFeatures.allOnExcept(CommonFeatures.SpokenLabels)) { KitScreen(onSpeak = { spoken += it }) }
        compose.onNodeWithContentDescription("Stamps").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        compose.onNodeWithContentDescription("Green").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        assertEquals(emptyList<String>(), spoken)
    }

    // ---- KidIconButton, UndoRedoPair ----

    @Test
    fun `undo and redo are described buttons that play the whoosh, and a button with nothing to do is disabled`() {
        var undone = 0
        var redone = 0
        show { KitScreen(canUndo = true, canRedo = false, onUndo = { undone++ }, onRedo = { redone++ }) }
        compose.onNodeWithContentDescription("Undo").assert(hasRole(Role.Button)).assertIsEnabled().performClick()
        compose.onNodeWithContentDescription("Redo").assert(hasRole(Role.Button)).assertIsNotEnabled().performClick()
        assertEquals(1, undone)
        assertEquals(0, redone)
        assertEquals(listOf(KidSound.UNDO_WHOOSH), sounds.played)
        assertEquals(listOf(HapticFeedbackType.ContextClick), haptics.performed)
        // Disabled, not removed: the pair never jumps.
        compose.onNodeWithTag(KidTestTags.REDO).assertExists()
    }

    @Test
    fun `an icon button says what it is and plays a tap`() {
        var clicks = 0
        show { KidIconButton(KidIcons.Add, contentDescription = "New page", onClick = { clicks++ }) }
        compose.onNodeWithContentDescription("New page").assert(hasRole(Role.Button)).performClick()
        assertEquals(1, clicks)
        assertEquals(listOf(KidSound.TAP), sounds.played)
    }

    // ---- MuteButton ----

    @Test
    fun `the mute button is a switch that says Sound on or off, and unmuting plays a tap`() {
        var muted by mutableStateOf(false)
        show { KitScreen(muted = muted, onMuted = { muted = it }) }
        val button = compose.onNodeWithContentDescription("Sound")
        button.assert(hasRole(Role.Switch)).assert(hasState("On"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        button.performClick()
        assertTrue(muted)
        button.assert(hasState("Off")).assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        assertEquals("muting makes no sound", emptyList<KidSound>(), sounds.played)
        assertEquals(listOf(HapticFeedbackType.ToggleOff), haptics.performed)
        button.performClick()
        compose.waitForIdle()
        assertFalse(muted)
        assertEquals("sound is back: a tap says so", listOf(KidSound.TAP), sounds.played)
        assertEquals(listOf(HapticFeedbackType.ToggleOff, HapticFeedbackType.ToggleOn), haptics.performed)
    }

    @Test
    fun `common_sounds off removes the mute button`() {
        show(flags = DsFeatures.allOnExcept(CommonFeatures.Sounds)) { KitScreen() }
        compose.onNodeWithContentDescription("Sound").assertDoesNotExist()
        assertTrue(compose.featureNodes(CommonFeatures.Sounds).isEmpty())
        compose.onNodeWithContentDescription("Undo").assertExists()
    }

    // ---- haptics ----

    @Test
    fun `common_haptics off - no control vibrates`() {
        show(flags = DsFeatures.allOnExcept(CommonFeatures.Haptics)) { KitScreen() }
        compose.onNodeWithContentDescription("Stamps").performClick()
        compose.onNodeWithContentDescription("Blue").performClick()
        compose.onNodeWithContentDescription("Undo").performClick()
        compose.onNodeWithContentDescription("Sound").performClick()
        assertEquals(emptyList<HapticFeedbackType>(), haptics.performed)
        assertEquals("the sounds still play", 3, sounds.played.size)
    }

    // ---- KidDialog, KidConfirm ----

    @Test
    fun `a kid dialog guards its own window against the exit keys`() {
        // No guarded activity and no focus change here: the dialog asks for the guard itself (README §3.8).
        show { KidDialog(onDismissRequest = {}, title = "Save your drawing?", primary = KidDialogChoice(KidIcons.Check, "Save") {}) }
        compose.onNodeWithText("Save your drawing?").assertExists()
        val windows = WindowInspector.getGlobalWindowViews()
        assertTrue("the dialog's window and the activity's: $windows", windows.size >= 2)
        // The dialog's window, and from it (a guarded window guards the ones beside it) the activity's.
        windows.forEach { assertTrue("guarded: $it", ExitKeys.isGuarded(it)) }
    }

    @Test
    fun `a kid dialog has a heading and at most two choices, each an icon with a word`() {
        var result = ""
        show {
            KidDialog(
                onDismissRequest = { result = "dismissed" },
                title = "Save your drawing?",
                primary = KidDialogChoice(KidIcons.Check, "Save", sound = KidSound.SAVE_CHIME) { result = "save" },
                secondary = KidDialogChoice(KidIcons.Close, "Not now") { result = "not now" },
            )
        }
        compose.onNodeWithText("Save your drawing?").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithTag(KidTestTags.dialogChoice(0)).assert(hasRole(Role.Button)).assertHasClickAction()
        compose.onNodeWithTag(KidTestTags.dialogChoice(1)).assert(hasRole(Role.Button)).assertHasClickAction()
        compose.onAllNodes(hasRole(Role.Button)).assertCountEquals(2)
        compose.onNodeWithText("Save").assertExists()
        compose.onNodeWithText("Not now").assertExists()
        compose.onNodeWithTag(KidTestTags.dialogChoice(0)).performClick()
        assertEquals("save", result)
        assertEquals(listOf(KidSound.SAVE_CHIME), sounds.played)
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.performed)
    }

    @Test
    fun `KidConfirm asks with a big yes and a big no`() {
        val answers = ArrayList<String>()
        show { KidConfirm(question = "Delete this drawing?", onConfirm = { answers += "yes" }, onDismiss = { answers += "no" }) }
        compose.onNodeWithText("Delete this drawing?").assertExists()
        compose.onNodeWithText("Yes").assertExists()
        compose.onNodeWithText("No").assertExists()
        // The yes is the filled choice at the end, the no the outlined one at the start.
        val yes = compose.onNodeWithTag(KidTestTags.dialogChoice(0)).getUnclippedBoundsInRoot()
        val no = compose.onNodeWithTag(KidTestTags.dialogChoice(1)).getUnclippedBoundsInRoot()
        assertTrue(no.left < yes.left)
        compose.onNodeWithTag(KidTestTags.dialogChoice(1)).performClick()
        compose.onNodeWithTag(KidTestTags.dialogChoice(0)).performClick()
        assertEquals(listOf("no", "yes"), answers)
    }

    // ---- the five-second undo ----

    private class Deletion {
        var undone = 0
        var expired = 0
    }

    @Test
    fun `after a confirmed delete the child has five seconds to undo, then the delete is final`() {
        val state = KidUndoState()
        val deletion = Deletion()
        show { Box(Modifier.fillMaxSize()) { KidUndoSnackbar(state) } }
        compose.onNodeWithTag(KidTestTags.UNDO_SNACKBAR).assertDoesNotExist()

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { state.show("Deleted", onUndo = { deletion.undone++ }, onExpired = { deletion.expired++ }) }
        compose.waitForIdle() // delivers the state change; the clock stays where it is
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag(KidTestTags.UNDO_SNACKBAR).assertExists()
        compose.onNodeWithText("Deleted").assertExists()
        compose.onNodeWithTag(KidTestTags.UNDO_SNACKBAR_ACTION).assert(hasRole(Role.Button)).assertHasClickAction()
        compose.onNodeWithText("Undo", useUnmergedTree = true).assertExists()

        compose.mainClock.advanceTimeBy(4_700)
        assertTrue("still there after 4.8 s", state.isShowing)
        assertEquals(0, deletion.expired)
        compose.mainClock.advanceTimeBy(400)
        assertFalse("gone after 5 s", state.isShowing)
        assertEquals(1, deletion.expired)
        assertEquals(0, deletion.undone)
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag(KidTestTags.UNDO_SNACKBAR).assertDoesNotExist()
        assertEquals(5_000L, KidUndoState.TIMEOUT_MILLIS)
    }

    @Test
    fun `tapping undo within five seconds puts the thing back and nothing expires`() {
        val state = KidUndoState()
        val deletion = Deletion()
        show { Box(Modifier.fillMaxSize()) { KidUndoSnackbar(state) } }
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { state.show("Deleted", onUndo = { deletion.undone++ }, onExpired = { deletion.expired++ }) }
        compose.waitForIdle() // delivers the state change; the clock stays where it is
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithTag(KidTestTags.UNDO_SNACKBAR_ACTION).performClick()
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(1, deletion.undone)
        assertEquals(0, deletion.expired)
        assertFalse(state.isShowing)
        assertEquals(listOf(KidSound.UNDO_WHOOSH), sounds.played)
    }

    @Test
    fun `a second delete makes the first one final, and so does leaving the screen`() {
        val state = KidUndoState()
        val first = Deletion()
        val second = Deletion()
        var visible by mutableStateOf(true)
        show { if (visible) KidUndoSnackbar(state) }
        compose.runOnUiThread {
            state.show("Deleted", onUndo = { first.undone++ }, onExpired = { first.expired++ })
            state.show("Deleted", onUndo = { second.undone++ }, onExpired = { second.expired++ })
        }
        assertEquals(1, first.expired)
        assertEquals(0, second.expired)
        visible = false
        compose.waitForIdle()
        assertEquals("exactly once each", 1, first.expired)
        assertEquals(1, second.expired)
        assertEquals(0, first.undone + second.undone)
    }

    // ---- ParentButton ----

    @Test
    fun `the parent button opens only after a two-second hold`() {
        var opened = 0
        show { KitScreen(onParent = { opened++ }) }
        val button = compose.onNodeWithTag(KidTestTags.PARENT_BUTTON)
        button.assert(hasRole(Role.Button)).assert(hasContentDescription("Grown-ups")).assert(hasState("Press and hold to open"))

        button.performClick() // a tap does nothing
        assertEquals(0, opened)

        compose.mainClock.autoAdvance = false
        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_000)
        button.performTouchInput { up() } // let go after one second
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals("released early: nothing", 0, opened)

        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(1_900)
        assertEquals("not yet", 0, opened)
        compose.mainClock.advanceTimeBy(200)
        assertEquals("two seconds: open", 1, opened)
        compose.mainClock.advanceTimeBy(2_500)
        button.performTouchInput { up() }
        assertEquals("one hold opens once", 1, opened)
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.performed)
        assertTrue("the parent button makes no sound", sounds.played.isEmpty())
        assertEquals(2_000L, PARENT_BUTTON_HOLD_MILLIS)
    }

    @Test
    fun `accessibility services can open the parent button directly`() {
        var opened = 0
        show { ParentButton(onOpen = { opened++ }) }
        val node = compose.onNodeWithTag(KidTestTags.PARENT_BUTTON)
        assertEquals("Open the grown-ups area", node.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label)
        node.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opened)
    }

    // ---- GalleryGrid ----

    @Test
    fun `the gallery puts the new card first and describes every card`() {
        val opened = ArrayList<String>()
        var created = 0
        show { HomeScreen(onOpen = { opened += it }, onNew = { created++ }) }
        val newCard = compose.onNodeWithTag(KidTestTags.GALLERY_NEW)
        newCard.assert(hasContentDescription("New drawing")).assert(hasRole(Role.Button))
        val first = newCard.fetchSemanticsNode().positionInRoot
        val items = compose.onAllNodesWithTag(KidTestTags.GALLERY_ITEM).fetchSemanticsNodes()
        assertTrue(items.isNotEmpty())
        for (item in items) {
            val position = item.positionInRoot
            assertTrue("the new card comes before every item", position.y > first.y || position.x > first.x)
            assertNotNull(item.config.getOrNull(SemanticsProperties.ContentDescription))
        }
        newCard.performClick()
        compose.onNodeWithContentDescription("Drawing 1").assert(hasRole(Role.Button)).performClick()
        assertEquals(1, created)
        assertEquals(listOf("Drawing 1"), opened)
        assertEquals(listOf(KidSound.POP, KidSound.TAP), sounds.played)
    }

    @Test
    fun `an empty gallery still offers the new card`() {
        show { HomeScreen(drawings = emptyList()) }
        compose.onNodeWithTag(KidTestTags.GALLERY_NEW).assertExists()
        compose.onAllNodesWithTag(KidTestTags.GALLERY_ITEM).assertCountEquals(0)
    }

    // ---- kid theme picker ----

    @Test
    fun `the theme picker shows six described cards without text, and the pick is never colour alone`() {
        var theme by mutableStateOf(KidTheme.SIGNATURE)
        show { HomeScreen(theme = theme, drawings = emptyList(), onTheme = { theme = it }) }
        val names = listOf("Signature", "Ocean", "Jungle", "Candy", "Sunset", "Night Sky")
        for (name in names) compose.onNodeWithContentDescription(name).assert(hasRole(Role.RadioButton)).assertHasClickAction()
        compose.onNodeWithContentDescription("Signature").assertIsSelected().assert(hasState("Selected"))
        compose.onNodeWithContentDescription("Ocean").assertIsNotSelected()
        // No text anywhere in the picker.
        val picker = hasTestTag(CommonFeatures.KidThemePicker.testTag)
        compose.onAllNodes(hasAnyAncestor(picker) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodes(hasTestTag(KidTestTags.SELECTED_CHECK) and hasAnyAncestor(picker), useUnmergedTree = true).assertCountEquals(1)

        compose.onNodeWithTag(KidTestTags.themeCard(KidTheme.OCEAN)).performClick()
        assertEquals(KidTheme.OCEAN, theme)
        compose.onNodeWithContentDescription("Ocean").assertIsSelected()
        checksIn("Ocean").assertCountEquals(1)
        assertEquals(listOf(KidSound.TOOL_SELECT), sounds.played)
        assertEquals("kid:theme:night_sky", KidTestTags.themeCard(KidTheme.NIGHT_SKY))
    }

    @Test
    fun `common_kid_theme_picker off removes the picker`() {
        show(flags = DsFeatures.allOnExcept(CommonFeatures.KidThemePicker)) { HomeScreen() }
        compose.onNodeWithContentDescription("Ocean").assertDoesNotExist()
        assertTrue(compose.featureNodes(CommonFeatures.KidThemePicker).isEmpty())
        compose.onNodeWithTag(KidTestTags.GALLERY_NEW).assertExists()
    }

    // ---- kid text ----

    @Test
    fun `kid text in the theme is never below 20 sp`() {
        var smallest = Float.MAX_VALUE
        show {
            smallest = KidTypography.allStyles(MaterialTheme.typography).values.minOf { it.fontSize.value }
        }
        compose.waitForIdle()
        assertTrue("smallest kid style is $smallest sp", smallest >= 20f)
    }
}
