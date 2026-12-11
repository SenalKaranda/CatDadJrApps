package studio.catdad.jr.core.designsystem.motion

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.components.CELEBRATION_BURST_MILLIS
import studio.catdad.jr.core.designsystem.components.CelebrationBurst
import studio.catdad.jr.core.designsystem.components.CelebrationBurstState
import studio.catdad.jr.core.designsystem.components.KidTestTags
import studio.catdad.jr.core.designsystem.testing.CompositionProbe
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.HomeScreen
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.KitScreen
import studio.catdad.jr.core.features.FeatureFlags

/**
 * Motion (00-shared-platform §7.5): zero recompositions when idle, animations in the draw phase, calm motion without
 * particles, no motion at animator scale 0, and the celebration pausing in onStop.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h800dp")
class MotionTest {

    @get:Rule
    val compose = createComposeRule()

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    /** With the clock stopped: deliver pending state changes, then let [millis] of frames run. */
    private fun advance(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
    }

    private fun particles() = compose.onAllNodesWithTag(KidTestTags.CELEBRATION_PARTICLES, useUnmergedTree = true)

    private fun calmStar() = compose.onAllNodesWithTag(KidTestTags.CELEBRATION_CALM, useUnmergedTree = true)

    private fun showBurst(flags: FeatureFlags, state: CelebrationBurstState, owner: LifecycleOwner? = null) {
        compose.setContent {
            KidTestContent(flags) {
                val content = @Composable { Box(Modifier.fillMaxSize()) { CelebrationBurst(state) } }
                if (owner != null) CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content) else content()
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    // ---- idle ----

    @Test
    fun `an idle screen does no work - no state write and no recomposition in ten seconds`() {
        var screen by mutableStateOf(0)
        compose.setContent {
            KidTestContent(DsFeatures.fullMotion()) { if (screen == 0) KitScreen() else HomeScreen() }
        }
        for (index in 0..1) {
            screen = index
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            advance(1_000) // anything still settling has settled
            CompositionProbe().use { probe ->
                val before = probe.recompositions
                advance(10_000)
                assertEquals("screen $index: state writes while idle", 0, probe.stateWrites)
                assertEquals("screen $index: recompositions while idle", before, probe.recompositions)
            }
            compose.mainClock.autoAdvance = true
        }
        // The probe is live: a press is seen.
        CompositionProbe().use { probe ->
            val before = probe.recompositions
            compose.onNodeWithContentDescription("Ocean").performClick()
            compose.waitForIdle()
            assertTrue("a press writes state", probe.stateWrites > 0)
            assertTrue("a press recomposes", probe.recompositions > before)
        }
    }

    // ---- draw-phase animation ----

    @Test
    fun `the selection morph animates in the draw phase - frames change state but nothing recomposes`() {
        var selected by mutableStateOf(0)
        compose.setContent { KidTestContent(DsFeatures.fullMotion()) { KitScreen(selectedTool = selected) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        selected = 1
        advance(48) // the recomposition that starts the morph, and its first frames
        CompositionProbe().use { probe ->
            val before = probe.recompositions
            advance(96) // the spring is still running
            assertTrue("the animation is running: its value changes every frame", probe.stateWrites > 0)
            assertEquals("no recomposition while it runs", before, probe.recompositions)
        }
        // It ends, and then the screen is idle again.
        advance(3_000)
        CompositionProbe().use { probe ->
            advance(5_000)
            assertEquals(0, probe.stateWrites)
        }
    }

    @Test
    fun `holding a control down squishes it in the draw phase`() {
        compose.setContent { KidTestContent(DsFeatures.fullMotion()) { KitScreen() } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Stamps").performTouchInput { down(center) }
        // In a scroll container a press shows after the platform's tap timeout (100 ms): one recomposition, then the
        // squish animates.
        advance(144)
        CompositionProbe().use { probe ->
            val before = probe.recompositions
            advance(48)
            assertTrue("the squish is running", probe.stateWrites > 0)
            assertEquals("and does not recompose", before, probe.recompositions)
        }
        compose.onNodeWithContentDescription("Stamps").performTouchInput { up() }
        advance(2_000)
    }

    // ---- CelebrationBurst ----

    @Test
    fun `full motion - the burst draws particles in the draw phase, ends by itself, and leaves the screen idle`() {
        val state = CelebrationBurstState()
        showBurst(DsFeatures.fullMotion(), state)
        particles().assertCountEquals(0)

        state.celebrate()
        advance(64)
        particles().assertCountEquals(1)
        calmStar().assertCountEquals(0)
        CompositionProbe().use { probe ->
            val before = probe.recompositions
            advance(480)
            assertTrue("the burst advances every frame", probe.stateWrites > 10)
            assertEquals("and never recomposes while it flies", before, probe.recompositions)
        }
        particles().assertCountEquals(1)
        advance(CELEBRATION_BURST_MILLIS)
        particles().assertCountEquals(0)
        CompositionProbe().use { probe ->
            advance(5_000)
            assertEquals("idle again", 0, probe.stateWrites)
        }

        // A second celebration runs again.
        state.celebrate()
        advance(64)
        particles().assertCountEquals(1)
        advance(CELEBRATION_BURST_MILLIS + 100)
        particles().assertCountEquals(0)
    }

    @Test
    fun `calm motion - no particles, only a star that fades in and out`() {
        val state = CelebrationBurstState()
        showBurst(DsFeatures.allOn(), state) // every flag on: common.calm_motion too
        state.celebrate()
        advance(64)
        particles().assertCountEquals(0)
        calmStar().assertCountEquals(1)
        advance(300)
        particles().assertCountEquals(0)
        calmStar().assertCountEquals(1)
        advance(1_000)
        calmStar().assertCountEquals(0)
        particles().assertCountEquals(0)
    }

    @Test
    fun `animator scale 0 - the celebration shows nothing and nothing moves`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val state = CelebrationBurstState()
        showBurst(DsFeatures.fullMotion(), state)
        state.celebrate()
        advance(64)
        particles().assertCountEquals(0)
        calmStar().assertCountEquals(0)
        CompositionProbe().use { probe ->
            advance(2_000)
            assertEquals(0, probe.stateWrites)
        }
    }

    @Test
    fun `animator scale 0 - selecting and pressing change at once, without animation frames`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var selected by mutableStateOf(0)
        compose.setContent { KidTestContent(DsFeatures.fullMotion()) { KitScreen(selectedTool = selected) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        selected = 1
        advance(48) // the change itself: snapped
        CompositionProbe().use { probe ->
            advance(2_000)
            assertEquals("nothing animates afterwards", 0, probe.stateWrites)
        }
    }

    @Test
    fun `the burst pauses in onStop and continues where it was`() {
        val state = CelebrationBurstState()
        val owner = Owner()
        showBurst(DsFeatures.fullMotion(), state, owner)
        state.celebrate()
        advance(304)
        particles().assertCountEquals(1)

        owner.registry.currentState = Lifecycle.State.CREATED // onPause, onStop
        advance(32) // the frame that was already asked for
        CompositionProbe().use { probe ->
            advance(10_000)
            assertEquals("stopped: no frame is asked for, nothing changes", 0, probe.stateWrites)
        }
        particles().assertCountEquals(1) // paused, not finished: ten seconds would have ended it three times over

        owner.registry.currentState = Lifecycle.State.RESUMED // onStart, onResume
        advance(304)
        particles().assertCountEquals(1) // about 600 ms of 900 have run
        advance(400)
        particles().assertCountEquals(0)
    }

    // ---- the specs of each level ----

    @Test
    fun `calm motion and no motion never use a spring`() {
        val full = KidMotion.of(MotionLevel.FULL)
        val calm = KidMotion.of(MotionLevel.CALM)
        val none = KidMotion.of(MotionLevel.NONE)
        val spring = "SpringSpec"
        val snap = "SnapSpec"
        val tween = "TweenSpec"
        fun name(spec: Any) = spec::class.java.simpleName
        assertEquals(spring, name(full.spatial<Float>()))
        assertEquals(spring, name(full.spatialDefault<Float>()))
        assertEquals(snap, name(calm.spatial<Float>()))
        assertEquals(snap, name(calm.spatialDefault<Float>()))
        assertEquals("calm: fades only", tween, name(calm.effects<Float>()))
        assertEquals(snap, name(none.spatial<Float>()))
        assertEquals(snap, name(none.spatialDefault<Float>()))
        assertEquals(snap, name(none.effects<Float>()))
        // Material's own components get the same treatment through the theme's motion scheme.
        for (spec in listOf(calm.materialScheme.defaultSpatialSpec<Float>(), calm.materialScheme.fastSpatialSpec(), calm.materialScheme.slowSpatialSpec())) {
            assertEquals(snap, name(spec))
        }
        for (spec in listOf(calm.materialScheme.defaultEffectsSpec<Float>(), calm.materialScheme.fastEffectsSpec(), calm.materialScheme.slowEffectsSpec())) {
            assertEquals(tween, name(spec))
        }
        val still = none.materialScheme
        for (spec in listOf(still.defaultSpatialSpec<Float>(), still.fastSpatialSpec(), still.slowSpatialSpec(), still.defaultEffectsSpec(), still.fastEffectsSpec(), still.slowEffectsSpec())) {
            assertEquals(snap, name(spec))
        }
        assertEquals(spring, name(full.materialScheme.defaultSpatialSpec<Float>()))
        assertTrue(full.particles && !calm.particles && !none.particles)
    }
}
