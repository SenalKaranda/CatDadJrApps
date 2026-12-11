package studio.catdad.jr.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import studio.catdad.jr.core.designsystem.components.CelebrationBurst
import studio.catdad.jr.core.designsystem.components.CelebrationBurstState
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.components.KidTestTags
import studio.catdad.jr.core.designsystem.components.KidTextField
import studio.catdad.jr.core.designsystem.components.KidThemePicker
import studio.catdad.jr.core.designsystem.components.KidToolButton
import studio.catdad.jr.core.designsystem.components.MuteButton
import studio.catdad.jr.core.designsystem.settings.InMemoryLookStore
import studio.catdad.jr.core.designsystem.sound.ClipPool
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.KidSounds
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.KitScreen
import studio.catdad.jr.core.designsystem.testing.RecordingHaptics
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.testing.flagMatrix

/**
 * The flag matrix (00-shared-platform §5.2 rule 7) for the common flags this module implements: with a flag off its
 * UI is not composed and its gestures do nothing; with every flag on, the UI is there and the gestures work.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // the text field's selection magnifier needs a real surface
@Config(qualifiers = "w480dp-h800dp")
class DesignSystemFlagMatrixTest {

    @get:Rule
    val compose = createComposeRule()

    private class CountingPool : ClipPool {
        var played = 0

        override fun play(sound: KidSound) {
            played++
        }

        override fun release() = Unit
    }

    /** The calm-motion case stops the clock; every other case starts it again. */
    private val startClock: ComposeContentTestRule.() -> Unit = { mainClock.autoAdvance = true }

    /** Opens the text menu of the [textField]: a long-press on its first word. */
    private val openTextMenu: ComposeContentTestRule.() -> Unit = {
        startClock()
        onNodeWithTag(KidTestTags.TEXT_FIELD).performTouchInput { longClick(Offset(34.dp.toPx(), centerY)) }
        waitForIdle()
        onAllNodes(hasTestTag(KidTestTags.TEXT_MENU), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun flagMatrix() {
        var spoken = 0
        val haptics = RecordingHaptics()
        val pool = CountingPool()
        var burst: CelebrationBurstState? = null

        compose.flagMatrix(DsFeatures.registry) { key ->
            when (key) {
                // common.sounds: the mute button, and every sound effect.
                CommonFeatures.Sounds -> {
                    screen("mute button", arrange = startClock) { flags ->
                        KidTestContent(flags) { MuteButton(muted = false, onMutedChange = {}) }
                    }
                    gesture(
                        name = "a tap plays a sound",
                        content = { flags ->
                            val sounds = remember(flags) { KidSounds(flags, InMemoryLookStore()) { pool } }
                            KidTestContent(flags, sounds = sounds) { KitScreen() }
                        },
                        arrange = startClock,
                        perform = { onNodeWithContentDescription("Stamps").performClick() },
                        probe = { pool.played },
                    )
                }
                // common.kid_theme_picker: the picker.
                CommonFeatures.KidThemePicker -> screen("picker", arrange = startClock) { flags ->
                    KidTestContent(flags) { KidThemePicker(AppBrand.SKETCHPAD, selected = KidTheme.SIGNATURE, onSelect = {}) }
                }
                // common.labels: the words under tools and under the text menu's icons.
                CommonFeatures.Labels -> {
                    screen("tool labels", arrange = startClock) { flags ->
                        KidTestContent(flags) { KitScreen() }
                    }
                    screen("text menu labels", arrange = openTextMenu) { flags ->
                        KidTestContent(flags) { TextField() }
                    }
                }
                // common.spoken_labels: the long-press that speaks a name, on a tool and on a text-menu item.
                CommonFeatures.SpokenLabels -> {
                    gesture(
                        name = "long-press speaks",
                        content = { flags ->
                            KidTestContent(flags) {
                                KidToolButton(KidIcons.Star, label = "Stamps", selected = false, onClick = {}, onSpeakLabel = { spoken++ })
                            }
                        },
                        arrange = startClock,
                        perform = { onNodeWithContentDescription("Stamps").performTouchInput { longClick() } },
                        probe = { spoken },
                    )
                    gesture(
                        name = "long-press on a text-menu item speaks",
                        content = { flags -> KidTestContent(flags) { TextField(onSpeakLabel = { spoken++ }) } },
                        arrange = openTextMenu,
                        perform = { onNode(hasTestTag(KidTestTags.TEXT_MENU_COPY), useUnmergedTree = true).performTouchInput { longClick() } },
                        probe = { spoken },
                    )
                }
                // common.haptics: every vibration.
                CommonFeatures.Haptics -> gesture(
                    name = "a tap vibrates",
                    content = { flags -> KidTestContent(flags, haptics = haptics) { KitScreen() } },
                    arrange = startClock,
                    perform = { onNodeWithContentDescription("Stamps").performClick() },
                    probe = { haptics.performed.size },
                )
                // common.calm_motion: the calm celebration exists only with the flag on. (That it has no particles:
                // the test below.)
                CommonFeatures.CalmMotion -> screen(
                    name = "calm celebration",
                    arrange = {
                        mainClock.autoAdvance = true
                        waitForIdle()
                        // Stop the clock in the middle of the celebration, so the matrix looks while it shows.
                        mainClock.autoAdvance = false
                        runOnUiThread { burst!!.celebrate() }
                        waitForIdle()
                        mainClock.advanceTimeBy(200)
                    },
                ) { flags ->
                    KidTestContent(flags) {
                        val state = remember { CelebrationBurstState() }.also { burst = it }
                        Box(Modifier.fillMaxSize()) { CelebrationBurst(state) }
                    }
                }
                else -> error("no flag-matrix case for ${key.id}")
            }
        }
    }

    @Composable
    private fun TextField(onSpeakLabel: ((String) -> Unit)? = null) {
        KidTextField(
            rememberTextFieldState("Hello kids"),
            label = "Name",
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            onSpeakLabel = onSpeakLabel,
        )
    }

    @Test
    fun `the matrix covers the flags this module reads`() {
        assertEquals(
            setOf(
                CommonFeatures.Sounds, CommonFeatures.KidThemePicker, CommonFeatures.CalmMotion,
                CommonFeatures.Labels, CommonFeatures.SpokenLabels, CommonFeatures.Haptics,
            ),
            DsFeatures.registry.keys.toSet(),
        )
    }

    @Test
    fun `common_calm_motion on - no particles`() {
        val state = CelebrationBurstState()
        compose.setContent { KidTestContent(DsFeatures.allOn()) { Box(Modifier.fillMaxSize()) { CelebrationBurst(state) } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        state.celebrate()
        compose.waitForIdle()
        for (step in 0 until 20) {
            compose.mainClock.advanceTimeBy(64)
            compose.onAllNodesWithTag(KidTestTags.CELEBRATION_PARTICLES, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test
    fun `common_calm_motion off - particles, and no calm celebration`() {
        val state = CelebrationBurstState()
        compose.setContent { KidTestContent(DsFeatures.fullMotion()) { Box(Modifier.fillMaxSize()) { CelebrationBurst(state) } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        state.celebrate()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(200)
        compose.onAllNodesWithTag(KidTestTags.CELEBRATION_PARTICLES, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithTag(KidTestTags.CELEBRATION_CALM, useUnmergedTree = true).assertCountEquals(0)
    }
}
