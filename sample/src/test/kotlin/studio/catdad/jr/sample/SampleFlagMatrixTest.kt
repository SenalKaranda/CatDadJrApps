package studio.catdad.jr.sample

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.testing.FakeFeatureFlags
import studio.catdad.jr.core.testing.FlagMatrixScope
import studio.catdad.jr.core.testing.RobolectricComposeHost
import studio.catdad.jr.core.testing.assertFeatureAbsent
import studio.catdad.jr.core.testing.assertFeatureGated
import studio.catdad.jr.core.testing.assertFeaturePresent
import studio.catdad.jr.core.testing.assertGestureGated
import studio.catdad.jr.core.testing.featureNodes
import studio.catdad.jr.core.testing.flagMatrix
import studio.catdad.jr.core.testing.scrollThrough
import studio.catdad.jr.core.testing.visibleFeatureIds

/**
 * The flag matrix of the proof app (00-shared-platform §5.2 rule 7), and the proof that the helper works on the
 * sample flag: the off case passes, the positive control passes, a deliberately untagged variant fails.
 */
@RunWith(RobolectricTestRunner::class)
class SampleFlagMatrixTest {

    @get:Rule(order = 0)
    val host = RobolectricComposeHost() // app module: no ui-test-manifest in the app's manifest

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val registry = SampleFeatures.registry
    private var stickers = 0
    private var muted = false

    @Composable
    private fun Screen() {
        SampleScreen(stickers = stickers, onAddSticker = { stickers++ }, muted = muted, onMutedChange = { muted = it })
    }

    private val doubleTapCanvas: androidx.compose.ui.test.junit4.ComposeContentTestRule.() -> Unit = {
        onNodeWithTag(SampleTags.CANVAS).performTouchInput { doubleClick() }
    }

    /** The sample's flag matrix. Screen cases scroll the list through, so the matrix also works in a short window. */
    private val cases: FlagMatrixScope.(FeatureKey) -> Unit = { key ->
        when (key) {
            SampleFeatures.Stickers -> {
                screen { Screen() }
                gesture(name = "double-tap the canvas", content = { Screen() }, perform = doubleTapCanvas, probe = { stickers })
            }
            SampleFeatures.StartAgain -> screen { Screen() }
            // The kid mute button; stickers needs sounds, so the matrix also checks that stickers goes with it.
            CommonFeatures.Sounds -> screen { Screen() }
            CommonFeatures.Share -> screen { Screen() }
            CommonFeatures.Labels -> noUi("the sample shows no icon labels")
            CommonFeatures.SpokenLabels -> noUi("the sample has no text-to-speech")
            CommonFeatures.SaveToGallery -> noUi("the sample saves nothing")
            CommonFeatures.ImportPhotos -> noUi("the sample imports nothing")
            CommonFeatures.KidThemePicker -> noUi("the sample has one theme")
            CommonFeatures.Haptics -> noUi("the sample does not vibrate")
            CommonFeatures.CalmMotion -> noUi("the sample has no bouncy motion")
            CommonFeatures.Delete -> noUi("the sample keeps no creations")
        }
    }

    @Test
    fun `every feature of the sample is gated`() = compose.flagMatrix(registry, cases)

    @Test
    @Config(qualifiers = SHORT_WINDOW, fontScale = LARGE_FONT)
    fun `every feature of the sample is gated, also in a short window where the buttons are below the fold`() =
        compose.flagMatrix(registry, cases)

    @Test
    @Config(qualifiers = SHORT_WINDOW, fontScale = LARGE_FONT)
    fun `proof - in the short window the button row is composed only when scrolled to`() {
        compose.setContent { ProvideFeatures(FakeFeatureFlags.allOn(registry)) { Screen() } }
        assertTrue("the canvas is on the first screen", compose.featureNodes(SampleFeatures.Stickers).size == 1)
        assertTrue("the mute button is below the fold", compose.featureNodes(CommonFeatures.Sounds).isEmpty())
        val seen = HashSet<String>()
        compose.scrollThrough { seen += compose.visibleFeatureIds() }
        assertEquals(
            setOf(SampleFeatures.Stickers.id, SampleFeatures.StartAgain.id, CommonFeatures.Share.id, CommonFeatures.Sounds.id),
            seen,
        )
    }

    @Test
    @Config(qualifiers = SHORT_WINDOW, fontScale = LARGE_FONT)
    fun `proof - in the short window, a matrix that did not scroll would miss the mute button`() {
        val error = assertThrows(AssertionError::class.java) {
            compose.assertFeatureGated(registry, CommonFeatures.Sounds, scrollThrough = false) { Screen() }
        }
        val message = error.message.orEmpty()
        assertTrue(message, "positive control failed: \"common.sounds\" is ON, but no node tagged" in message)
    }

    @Test
    fun `proof - stickers off, the off case passes`() {
        val flags = FakeFeatureFlags.allOnExcept(registry, SampleFeatures.Stickers)
        compose.setContent { ProvideFeatures(flags) { Screen() } }
        compose.assertFeatureAbsent(SampleFeatures.Stickers)
        compose.assertFeaturePresent(CommonFeatures.Sounds) // the rest of the screen is there
    }

    @Test
    fun `proof - stickers on, the positive control passes`() {
        compose.setContent { ProvideFeatures(FakeFeatureFlags.allOn(registry)) { Screen() } }
        compose.assertFeaturePresent(SampleFeatures.Stickers)
        assertEquals("the sticker count and the button", 2, compose.featureNodes(SampleFeatures.Stickers).size)
    }

    @Test
    fun `proof - both cases through the helper`() {
        compose.assertFeatureGated(registry, SampleFeatures.Stickers) { Screen() }
    }

    @Test
    fun `proof - a deliberately untagged variant fails`() {
        val error = assertThrows(AssertionError::class.java) {
            compose.assertFeatureGated(registry, SampleFeatures.Stickers) { UntaggedStickersButton() }
        }
        val message = error.message.orEmpty()
        assertTrue(message, "positive control failed: \"sample.stickers\" is ON, but no node tagged" in message)
    }

    @Test
    fun `proof - the stickers gesture does nothing while stickers is off`() {
        compose.assertGestureGated(
            registry = registry,
            key = SampleFeatures.Stickers,
            content = { Screen() },
            perform = doubleTapCanvas,
            probe = { stickers },
        )
        assertEquals("one sticker, from the positive control", 1, stickers)
    }

    /** The stickers button as a careless feature would write it: gated, but without `Modifier.featureTag`. */
    @Composable
    private fun UntaggedStickersButton() {
        FeatureGate(SampleFeatures.Stickers) {
            Button(onClick = { stickers++ }) { Text("Add sticker") }
        }
    }

    private companion object {
        /** A phone in landscape: the canvas fills the height, the button row is below the fold. */
        const val SHORT_WINDOW = "w640dp-h360dp-land"

        /** The largest system font size. */
        const val LARGE_FONT = 2f
    }
}
