package studio.catdad.jr.core.speech

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.designsystem.components.KidIconButton
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.components.KidToolButton
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrTheme
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.testing.FakeFeatureFlags

/**
 * The Compose wiring (docs/build/README.md §3.7): [ProvideSpeech] puts the app's engine in [LocalSpeech], and
 * [rememberLabelSpeaker] connects the kit's long-press hooks to [SpeechEngine.speakLabel].
 */
@RunWith(RobolectricTestRunner::class)
class SpeechComposeTest {

    @get:Rule
    val compose = createComposeRule()

    /** Records the labels it is asked to speak. */
    private class RecordingSpeech : SpeechEngine {
        val labels = ArrayList<String>()
        override val availability: StateFlow<SpeechAvailability> = MutableStateFlow(SpeechAvailability.Ready)

        override fun speakLabel(text: String): Boolean = labels.add(text)

        override fun echoLetter(letter: Char, flag: FeatureKey): Boolean = false

        override fun readAloud(text: String, flag: FeatureKey, onWord: (IntRange) -> Unit, onDone: (SpeechOutcome) -> Unit): Boolean = false

        override fun stop() = Unit

        override fun setRate(rate: Float): Float = rate

        override fun checkAvailability() = Unit
    }

    /** Kid UI as an app composes it: features, theme (whose speech gate allows speech), speech, two kit buttons. */
    private fun setKidUi(
        flags: FakeFeatureFlags,
        speech: SpeechEngine?,
        clicks: MutableList<String> = ArrayList(),
        seen: (SpeechEngine) -> Unit = {},
    ) {
        compose.setContent {
            ProvideFeatures(flags) {
                CatDadJrTheme(AppBrand.SKETCHPAD, LookSettings.Default, speechGate = FakeGate(allowed = true)) {
                    if (speech != null) ProvideSpeech(speech) { Buttons(clicks, seen) } else Buttons(clicks, seen)
                }
            }
        }
    }

    @Composable
    private fun Buttons(clicks: MutableList<String>, seen: (SpeechEngine) -> Unit) {
        seen(LocalSpeech.current)
        Column {
            KidToolButton(KidIcons.Star, "Stamps", selected = false, onClick = { clicks += "Stamps" }, onSpeakLabel = rememberLabelSpeaker("Stamps"))
            KidIconButton(KidIcons.Check, "Done", onClick = { clicks += "Done" }, onSpeakLabel = rememberLabelSpeaker("Done"))
        }
    }

    @Test
    fun aLongPressSpeaksTheLabelThroughTheProvidedEngine() {
        val speech = RecordingSpeech()
        val clicks = ArrayList<String>()
        setKidUi(SpeechTestFeatures.allOn(), speech, clicks)
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Done").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Done").performClick()
        assertEquals(listOf("Stamps", "Done"), speech.labels)
        assertEquals("a tap is still a tap", listOf("Done"), clicks)
    }

    @Test
    fun withSpokenLabelsOffTheKitOffersNoLongPress() {
        val speech = RecordingSpeech()
        setKidUi(SpeechTestFeatures.allOnExcept(CommonFeatures.SpokenLabels), speech)
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        assertEquals(emptyList<String>(), speech.labels)
    }

    @Test
    fun outsideProvideSpeechItIsNoSpeech() {
        var seen: SpeechEngine? = null
        setKidUi(SpeechTestFeatures.allOn(), speech = null, seen = { seen = it })
        // The kit's hooks still work, silently.
        compose.onNodeWithContentDescription("Stamps").performTouchInput { longClick() }
        assertSame(NoSpeech, seen)
    }

    @Test
    fun kidTextFieldTakesSpeakLabelAsAReference() {
        // KidTextField(onSpeakLabel: ((String) -> Unit)?) is documented as `speech::speakLabel`: it must compile and work.
        val speech = RecordingSpeech()
        val hook: (String) -> Unit = speech::speakLabel
        hook("Copy")
        assertEquals(listOf("Copy"), speech.labels)
    }
}
