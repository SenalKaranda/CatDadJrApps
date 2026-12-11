package studio.catdad.jr.sample

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlagsStore
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.testing.RobolectricComposeHost
import studio.catdad.jr.core.testing.featureNodes
import java.io.File

/**
 * The live-update rule (00-shared-platform §5.2 rule 6) on the kid screen and the real store: a parent edit is
 * on disk at once, but the kid-facing screen changes only when the parent area calls applyPendingChanges(), and then
 * without a restart (the screen's own state survives).
 */
@RunWith(RobolectricTestRunner::class)
class SampleLiveUpdateTest {

    @get:Rule(order = 0)
    val host = RobolectricComposeHost() // app module: no ui-test-manifest in the app's manifest

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob())

    @After
    fun closeStore() {
        scope.cancel()
    }

    private fun shown(key: FeatureKey): Boolean = compose.featureNodes(key).isNotEmpty()

    /** The kid screen with its own state, as the kid home keeps it while the parent area is not on top. */
    @Composable
    private fun Home() {
        var stickers by rememberSaveable { mutableIntStateOf(0) }
        var muted by rememberSaveable { mutableStateOf(false) }
        SampleScreen(stickers = stickers, onAddSticker = { stickers++ }, muted = muted, onMutedChange = { muted = it })
    }

    @Test
    fun `the stickers button disappears and appears on applyPendingChanges, not before`() {
        val context = RuntimeEnvironment.getApplication()
        val store = FeatureFlagsStore.create(context, SampleFeatures.registry, scope, Dispatchers.IO)
        compose.setContent { ProvideFeatures(store) { Home() } }

        // No file yet: the fail-safe LITTLE values, where stickers is on.
        compose.waitUntil(5_000) { shown(SampleFeatures.Stickers) }
        compose.onNodeWithText("Add sticker").performClick()
        compose.onNodeWithText("Add sticker").performClick()
        compose.onNodeWithText("2 stickers").assertExists()

        // The parent turns stickers off: persisted at once, the kid screen does not move yet.
        runBlocking { store.set(SampleFeatures.Stickers, false) }
        val file = File(context.filesDir, "datastore/features.pb")
        assertTrue(file.readText().contains("\"sample.stickers\":false"))
        compose.waitForIdle()
        assertTrue(shown(SampleFeatures.Stickers))

        // The parent leaves the parent area.
        runBlocking { store.applyPendingChanges() }
        compose.waitUntil(5_000) { !shown(SampleFeatures.Stickers) }
        assertTrue(shown(CommonFeatures.Sounds))

        // Back on: again only after applyPendingChanges, and the screen's state was never reset.
        runBlocking { store.set(SampleFeatures.Stickers, true) }
        compose.waitForIdle()
        assertFalse(shown(SampleFeatures.Stickers))
        runBlocking { store.applyPendingChanges() }
        compose.waitUntil(5_000) { shown(SampleFeatures.Stickers) }
        compose.onNodeWithText("2 stickers").assertExists()

        // The cascade: sounds off takes the mute button and stickers with it, at the same moment.
        runBlocking { store.set(CommonFeatures.Sounds, false) }
        compose.waitForIdle()
        assertTrue(shown(SampleFeatures.Stickers) && shown(CommonFeatures.Sounds))
        runBlocking { store.applyPendingChanges() }
        compose.waitUntil(5_000) { !shown(SampleFeatures.Stickers) && !shown(CommonFeatures.Sounds) }
    }
}
