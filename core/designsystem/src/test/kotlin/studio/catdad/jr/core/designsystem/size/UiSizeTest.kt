package studio.catdad.jr.core.designsystem.size

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.features.AgePreset

/** The UI-size system (00-shared-platform §7.3). */
@RunWith(RobolectricTestRunner::class)
class UiSizeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the tokens are the spec's table`() {
        assertEquals(listOf(96.dp, 72.dp, 16.dp), UiSize.LARGE.run { listOf(primary, secondary, spacing) })
        assertEquals(listOf(80.dp, 64.dp, 12.dp), UiSize.MEDIUM.run { listOf(primary, secondary, spacing) })
        assertEquals(listOf(64.dp, 56.dp, 12.dp), UiSize.STANDARD.run { listOf(primary, secondary, spacing) })
    }

    @Test
    fun `no size goes below the kid minimum of 56 dp, and the parent minimum is 48 dp`() {
        assertEquals(56.dp, KidTouchTargets.KidMinimum)
        assertEquals(48.dp, KidTouchTargets.ParentMinimum)
        for (size in UiSize.entries) {
            assertTrue("$size primary", size.primary >= KidTouchTargets.KidMinimum)
            assertTrue("$size secondary", size.secondary >= KidTouchTargets.KidMinimum)
            assertTrue("$size: primary controls are the bigger ones", size.primary > size.secondary)
        }
    }

    @Test
    fun `each age preset has its default, and the parent's choice wins`() {
        assertEquals(UiSize.LARGE, UiSize.defaultFor(AgePreset.LITTLE))
        assertEquals(UiSize.MEDIUM, UiSize.defaultFor(AgePreset.GROWING))
        assertEquals(UiSize.STANDARD, UiSize.defaultFor(AgePreset.BIG_KID))
        assertEquals("Custom carries no age: the biggest targets", UiSize.LARGE, UiSize.defaultFor(AgePreset.CUSTOM))

        assertEquals(UiSize.MEDIUM, LookSettings.Default.uiSize(AgePreset.GROWING))
        assertEquals(UiSize.STANDARD, LookSettings(uiSize = UiSize.STANDARD).uiSize(AgePreset.LITTLE))
    }

    @Test
    fun `storage ids are stable and round-trip`() {
        assertEquals(listOf("large", "medium", "standard"), UiSize.entries.map { it.storageId })
        for (size in UiSize.entries) assertEquals(size, UiSize.fromStorageId(size.storageId))
        assertEquals(null, UiSize.fromStorageId("huge"))
        assertEquals(null, UiSize.fromStorageId(null))
    }

    @Test
    fun `the left-handed layout mirrors the tool rail, whatever the reading direction`() {
        assertTrue(Handedness.RIGHT.railOnLeft)
        assertTrue(!Handedness.LEFT.railOnLeft)
        assertEquals(Handedness.LEFT, LookSettings(leftHanded = true).handedness)
        assertEquals(Handedness.RIGHT, LookSettings.Default.handedness)

        var handedness = Handedness.RIGHT
        var direction = LayoutDirection.Ltr
        val state = androidx.compose.runtime.mutableStateOf(0)
        compose.setContent {
            state.value // re-read when the test changes the inputs
            CompositionLocalProvider(LocalHandedness provides handedness, LocalLayoutDirection provides direction) {
                HandedRow(rail = { Box(Modifier.size(80.dp).testTag("rail")) }) {
                    Box(Modifier.size(200.dp).testTag("canvas"))
                }
            }
        }
        fun railLeft() = compose.onNodeWithTag("rail").getUnclippedBoundsInRoot().left
        fun canvasLeft() = compose.onNodeWithTag("canvas").getUnclippedBoundsInRoot().left

        for (dir in LayoutDirection.entries) {
            direction = dir
            handedness = Handedness.RIGHT
            state.value++
            compose.waitForIdle()
            assertTrue("$dir, right-handed: the rail is on the physical left", railLeft() < canvasLeft())
            handedness = Handedness.LEFT
            state.value++
            compose.waitForIdle()
            assertTrue("$dir, left-handed: the rail is on the physical right", railLeft() > canvasLeft())
        }
    }
}
