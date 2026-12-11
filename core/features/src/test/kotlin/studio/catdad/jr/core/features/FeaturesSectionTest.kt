package studio.catdad.jr.core.features

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The parent-panel Features section (00-shared-platform §6.7 item 2; §5.2 rule 5 dependency notes). */
@RunWith(RobolectricTestRunner::class)
class FeaturesSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val registry = TestFeatures.common

    private fun text(id: Int): String = context.getString(id)

    /** As the parent-area scaffold hosts it: in a scrolling container. */
    private fun host(content: @Composable () -> Unit) {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { content() }
            }
        }
    }

    private fun show(settings: FeatureSettings, onChange: (FeatureKey, Boolean) -> Unit = { _, _ -> }) {
        host { FeaturesSection(registry = registry, snapshot = settings.resolve(registry), onCheckedChange = onChange) }
    }

    private fun row(key: FeatureKey) = compose.onNodeWithTag(FeaturesSectionTags.row(key))

    private fun tap(key: FeatureKey) {
        row(key).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `shows the current preset`() {
        show(FeatureSettings.of(registry, AgePreset.LITTLE))
        compose.onNodeWithTag(FeaturesSectionTags.PRESET).assertTextEquals("Age preset: Little (4–5)")
    }

    @Test
    fun `lists every registered feature under its group, groups in registry order`() {
        show(FeatureSettings.of(registry, AgePreset.GROWING))
        var lastBottom = Float.NEGATIVE_INFINITY
        for (group in registry.groups) {
            val header = compose.onNodeWithTag(FeaturesSectionTags.group(group))
            header.assertTextEquals(text(group.title)).assert(isHeading())
            val top = header.getUnclippedBoundsInRoot().top.value
            assertTrue("${group.id} comes after the previous group", top > lastBottom)
            lastBottom = top
            for (key in registry.keysIn(group)) {
                val rowTop = row(key).getUnclippedBoundsInRoot().top.value
                assertTrue("${key.id} is below its group header", rowTop > lastBottom)
                lastBottom = rowTop
            }
        }
        compose.onAllNodes(isToggleable()).assertCountEquals(CommonFeatures.all.size)
    }

    @Test
    fun `each row is one merged node with the switch role, its state and all of its text`() {
        show(FeatureSettings.of(registry, AgePreset.LITTLE)) // labels off, sounds on
        for (key in CommonFeatures.all) {
            compose.onAllNodesWithTag(FeaturesSectionTags.row(key)).assertCountEquals(1)
            row(key)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assertTextContains(text(key.title))
                .assertTextContains(text(key.description))
        }
        row(CommonFeatures.Labels).assertIsOff()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))
        row(CommonFeatures.Sounds).assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))
    }

    @Test
    fun `dependency notes say what a change will also do`() {
        // LITTLE: sounds on, spoken names on.
        show(FeatureSettings.of(registry, AgePreset.LITTLE).withFeature(registry, CommonFeatures.Sounds, true))
        row(CommonFeatures.SpokenLabels).assertTextContains("Needs Sounds.")
        row(CommonFeatures.Sounds).assertTextContains("Turning this off also turns off Spoken names.")
        row(CommonFeatures.Labels).assert(!hasText("Needs", substring = true))
    }

    @Test
    fun `while a requirement is off, the note says turning on will turn it on`() {
        show(FeatureSettings.of(registry, AgePreset.LITTLE).withFeature(registry, CommonFeatures.Sounds, false))
        row(CommonFeatures.SpokenLabels)
            .assertIsOff() // its own value is on, but sounds is off: effectively off
            .assertTextContains("Needs Sounds.")
            .assertTextContains("Turning this on also turns on Sounds.")
        row(CommonFeatures.Sounds).assert(!hasText("Turning this off", substring = true))
    }

    @Test
    fun `no turns-off note when nothing that needs the feature is on`() {
        show(FeatureSettings.of(registry, AgePreset.BIG_KID)) // spoken names off
        row(CommonFeatures.Sounds).assert(!hasText("Turning this off", substring = true))
        row(CommonFeatures.SpokenLabels).assert(!hasText("Turning this on", substring = true))
    }

    @Test
    fun `tapping a row reports the new value`() {
        val changes = ArrayList<Pair<String, Boolean>>()
        show(FeatureSettings.of(registry, AgePreset.LITTLE)) { key, enabled -> changes += key.id to enabled }
        tap(CommonFeatures.Labels)
        tap(CommonFeatures.Sounds)
        assertEquals(listOf("common.labels" to true, "common.sounds" to false), changes)
    }

    @Test
    fun `bound to FeatureFlags, a tap persists through set and the preset becomes Custom`() {
        val flags = InMemoryFlags(registry, FeatureSettings.of(registry, AgePreset.GROWING))
        host { FeaturesSection(flags) }
        compose.onNodeWithTag(FeaturesSectionTags.PRESET).assertTextEquals("Age preset: Growing (6–7)")
        row(CommonFeatures.Sounds).assertIsOn()
        tap(CommonFeatures.Sounds)
        row(CommonFeatures.Sounds).assertIsOff()
        row(CommonFeatures.SpokenLabels).assertIsOff().assertTextContains("Turning this on also turns on Sounds.")
        compose.onNodeWithTag(FeaturesSectionTags.PRESET).assertTextEquals("Age preset: Custom")
        assertEquals(AgePreset.CUSTOM, flags.settings.preset)
        // The kid-facing snapshot has not moved: that happens when the parent leaves the parent area.
        assertTrue(flags.applied.value[CommonFeatures.Sounds])

        tap(CommonFeatures.SpokenLabels)
        row(CommonFeatures.SpokenLabels).assertIsOn()
        row(CommonFeatures.Sounds).assertIsOn()
    }

    @Test
    fun `a tap reaches FeatureFlags within the click, before the parent can leave`() {
        val flags = InMemoryFlags(registry, FeatureSettings.of(registry, AgePreset.LITTLE))
        host { FeaturesSection(flags) }
        row(CommonFeatures.Labels).performScrollTo()
        compose.waitForIdle()
        row(CommonFeatures.Labels).performClick()
        // set() starts inside the click's own touch dispatch, not in a coroutine dispatched later: whatever the
        // scaffold does next (applyPendingChanges() when the parent leaves) is queued behind the edit (review M2).
        assertEquals(listOf("common.labels" to true), flags.setCalls)
        assertEquals(listOf(true), flags.setCallsInsideTouchDispatch)
    }

    @Test
    fun `a group filter hides whole groups and an illustration slot is shown per row`() {
        host {
            FeaturesSection(
                registry = registry,
                snapshot = FeatureSettings.of(registry, AgePreset.GROWING).resolve(registry),
                onCheckedChange = { _, _ -> },
                groupFilter = { it != CommonFeatureGroups.LookAndSound },
                illustration = { key -> Box(Modifier.testTag("illustration:${key.id}")) },
            )
        }
        compose.onAllNodesWithTag(FeaturesSectionTags.group(CommonFeatureGroups.LookAndSound)).assertCountEquals(0)
        compose.onAllNodesWithTag(FeaturesSectionTags.row(CommonFeatures.Sounds)).assertCountEquals(0)
        compose.onAllNodes(isToggleable()).assertCountEquals(6)
        compose.onAllNodesWithTag("illustration:common.labels", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-port", fontScale = 2f)
    fun `small phone in portrait with large text - every row can be reached and toggled`() =
        everyRowCanBeToggled(widthDp = 320, orientation = Configuration.ORIENTATION_PORTRAIT, fontScale = 2f)

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `tablet in landscape - every row can be reached and toggled`() =
        everyRowCanBeToggled(widthDp = 1280, orientation = Configuration.ORIENTATION_LANDSCAPE, fontScale = 1f)

    /** Checks the device configuration took effect, then scrolls to each row, checks it is on screen and taps it. */
    private fun everyRowCanBeToggled(widthDp: Int, orientation: Int, fontScale: Float) {
        val configuration = context.resources.configuration
        assertEquals(widthDp, configuration.screenWidthDp)
        assertEquals(orientation, configuration.orientation)
        assertEquals(fontScale, configuration.fontScale, 0f)
        val changes = ArrayList<String>()
        show(FeatureSettings.of(registry, AgePreset.GROWING)) { key, _ -> changes += key.id }
        for (key in CommonFeatures.all) {
            row(key).performScrollTo().assertIsDisplayed().assertTextContains(text(key.title))
            tap(key)
        }
        assertEquals(CommonFeatures.all.map { it.id }, changes)
    }

    @Test
    fun `the reset notice is shown above the preset until it is dismissed`() {
        val dismissed = ArrayList<Unit>()
        host {
            FeaturesSection(
                registry = registry,
                snapshot = FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true).resolve(registry),
                onCheckedChange = { _, _ -> },
                onDismissResetNotice = { dismissed += Unit },
            )
        }
        val notice = compose.onNodeWithTag(FeaturesSectionTags.RESET_NOTICE)
        notice.assertIsDisplayed().assert(
            hasAnyDescendant(
                hasText("The saved feature settings could not be read, so they were reset to Little (4–5). Please check them below."),
            ),
        )
        assertTrue(
            "the notice comes first",
            notice.getUnclippedBoundsInRoot().bottom.value <=
                compose.onNodeWithTag(FeaturesSectionTags.PRESET).getUnclippedBoundsInRoot().top.value,
        )
        compose.onNodeWithTag(FeaturesSectionTags.RESET_NOTICE_DISMISS).assertTextEquals("Dismiss").performClick()
        assertEquals(1, dismissed.size)
    }

    @Test
    fun `no reset notice without a reset`() {
        show(FeatureSettings.of(registry, AgePreset.GROWING))
        compose.onAllNodesWithTag(FeaturesSectionTags.RESET_NOTICE).assertCountEquals(0)
    }

    @Test
    fun `bound to FeatureFlags, dismissing the notice persists through dismissResetNotice`() {
        val flags = InMemoryFlags(registry, FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true))
        host { FeaturesSection(flags) }
        compose.onNodeWithTag(FeaturesSectionTags.RESET_NOTICE_DISMISS).performClick()
        compose.waitForIdle()
        assertEquals(false, flags.settings.resetNotice)
        compose.onAllNodesWithTag(FeaturesSectionTags.RESET_NOTICE).assertCountEquals(0)
        compose.onNodeWithTag(FeaturesSectionTags.PRESET).assertTextEquals("Age preset: Little (4–5)")
    }

    @Test
    fun `nothing is shown before the flags are loaded`() {
        host {
            FeaturesSection(
                registry = registry,
                snapshot = FeatureSettings.Default.resolve(registry, isLoaded = false),
                onCheckedChange = { _, _ -> },
            )
        }
        compose.onAllNodesWithTag(FeaturesSectionTags.PRESET).assertCountEquals(0)
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
    }
}
