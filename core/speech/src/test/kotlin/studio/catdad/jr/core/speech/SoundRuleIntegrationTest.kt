package studio.catdad.jr.core.speech

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.settings.LookStore
import studio.catdad.jr.core.designsystem.sound.KidSounds
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.speech.SpeechTestFeatures.LetterEcho
import studio.catdad.jr.core.speech.SpeechTestFeatures.PictureWords
import studio.catdad.jr.core.speech.SpeechTestFeatures.ReadAloud
import studio.catdad.jr.core.testing.FakeFeatureFlags
import java.util.Locale

/**
 * The sound rule (00-shared-platform §5.4) as an app wires it: the app's real `KidSounds` is the
 * `AutomaticSpeechGate` of [KidSpeech.create] (docs/build/README.md §3.7), on the real platform under Robolectric.
 * The kid mute and `common.sounds` silence spoken labels and letter echo; read-aloud and picture words still play.
 */
@RunWith(RobolectricTestRunner::class)
class SoundRuleIntegrationTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val lifecycle = LifecycleRegistry.createUnsafe(TestOwner).apply { currentState = Lifecycle.State.STARTED }
    private val look = MemoryLookStore()

    /** The kid mute and its file, in memory. */
    private class MemoryLookStore : LookStore {
        override val settings = MutableStateFlow(LookSettings.Default)

        override suspend fun update(change: (LookSettings) -> LookSettings) {
            settings.value = change(settings.value)
        }

        fun mute(muted: Boolean) {
            settings.value = settings.value.copy(muted = muted)
        }
    }

    @Before
    fun installSystemEngine() {
        val application = ApplicationInfo().apply {
            packageName = ENGINE
            flags = ApplicationInfo.FLAG_SYSTEM
        }
        val component = ComponentName(ENGINE, "$ENGINE.TtsService")
        val packages = shadowOf(context.packageManager)
        packages.installPackage(
            PackageInfo().apply {
                packageName = ENGINE
                applicationInfo = application
            },
        )
        packages.addServiceIfNotPresent(component).applicationInfo = application
        packages.addIntentFilterForService(component, IntentFilter(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).apply { addCategory(Intent.CATEGORY_DEFAULT) })
        ShadowTextToSpeech.addVoice(Voice("en-us-x-local", Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet()))
    }

    /** The app's wiring: one KidSounds, and the same object as the speech gate. */
    private fun appSpeech(flags: FakeFeatureFlags): KidSpeech {
        val sounds = KidSounds.create(context, flags, look)
        return KidSpeech.create(context, flags, automaticSpeechGate = sounds, features = SpeechTestFeatures.notePad, lifecycle = lifecycle)
    }

    private fun spoken(): List<String> = ShadowTextToSpeech.getLastTextToSpeechInstance()?.let { shadowOf(it).spokenTextList }.orEmpty()

    private fun engineUp() {
        val tts = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun mutedNothingAutomaticIsSpokenAndNoEngineStartsForIt() {
        look.mute(true)
        val speech = appSpeech(SpeechTestFeatures.allOn())
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.echoLetter('a', LetterEcho))
        // PixelPad's acceptance (02 WP-P13): muted, the TTS engine is not even initialised.
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
    }

    @Test
    fun mutedTheChildsOwnRequestsStillPlay() {
        look.mute(true)
        val speech = appSpeech(SpeechTestFeatures.allOn())
        assertTrue(speech.readAloud("Once upon a time", ReadAloud))
        engineUp()
        assertTrue(speech.readAloud("cat", PictureWords))
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(listOf("Once upon a time", "cat"), spoken())

        look.mute(false)
        assertTrue(speech.speakLabel("Stamps"))
        assertTrue(speech.echoLetter('b', LetterEcho))
        assertEquals(listOf("Once upon a time", "cat", "Stamps", "b"), spoken())
    }

    @Test
    fun soundsOffSilencesAutomaticSpeechButNotReadAloud() {
        val flags = SpeechTestFeatures.allOn()
        val speech = appSpeech(flags)
        assertTrue(speech.speakLabel("Stamps"))
        engineUp()
        flags.switch(CommonFeatures.Sounds, false)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(speech.speakLabel("Brush"))
        assertFalse(speech.echoLetter('c', LetterEcho))
        assertTrue(speech.readAloud("Hello", ReadAloud))
        assertEquals(listOf("Stamps", "Hello"), spoken())
    }

    @Test
    fun nothingAutomaticBeforeTheMuteIsLoaded() {
        look.settings.value = LookSettings.NotLoaded
        val speech = appSpeech(SpeechTestFeatures.allOn())
        assertFalse(speech.speakLabel("Stamps"))
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
    }

    // ---- the rule while something is being spoken (WP-C07 security review, LOW 1 and LOW 3) ----

    /**
     * The engine answers and gets the waiting text; the text is still being spoken (ShadowTextToSpeech reports an
     * utterance done only when the main looper runs again, which these tests leave for later).
     */
    private fun engineSpeaking(text: String): ShadowTextToSpeech {
        val shadow = shadowOf(checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance()))
        shadow.onInitListener.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).runOneTask()
        assertEquals(text, shadow.lastSpokenText)
        assertFalse(shadow.isStopped)
        return shadow
    }

    @Test
    fun mutingStopsALabelThatIsBeingSpokenAtOnce() {
        val speech = appSpeech(SpeechTestFeatures.allOn())
        assertTrue(speech.speakLabel("Stamps"))
        val engine = engineSpeaking("Stamps")

        look.mute(true) // the child presses the mute button: KidSounds signals it (AutomaticSpeechGate.changes)
        assertTrue("TextToSpeech.stop() was called, with nothing else happening in between", engine.isStopped)
        assertFalse(engine.isShutdown)
        assertFalse(speech.speakLabel("Brush"))

        shadowOf(Looper.getMainLooper()).idle() // the engine's late callbacks for the stopped label change nothing
        look.mute(false)
        assertTrue(speech.speakLabel("Brush"))
        assertEquals(listOf("Stamps", "Brush"), spoken())
    }

    @Test
    fun mutingStopsALetterEchoThatIsBeingSpokenAtOnce() {
        val speech = appSpeech(SpeechTestFeatures.allOn())
        assertTrue(speech.echoLetter('a', LetterEcho))
        val engine = engineSpeaking("a")
        look.mute(true)
        assertTrue(engine.isStopped)
    }

    @Test
    fun mutingDoesNotStopAReadAloud() {
        val speech = appSpeech(SpeechTestFeatures.allOn())
        val outcomes = ArrayList<SpeechOutcome>()
        assertTrue(speech.readAloud("Once upon a time", ReadAloud, onDone = { outcomes += it }))
        val engine = engineSpeaking("Once upon a time")
        look.mute(true)
        assertFalse("the child asked for it: the mute is not for this", engine.isStopped)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(SpeechOutcome.Completed), outcomes)
    }

    @Test
    fun turningSoundsOffStopsALabelThatIsBeingSpoken() {
        val flags = SpeechTestFeatures.allOn()
        val speech = appSpeech(flags)
        assertTrue(speech.speakLabel("Stamps"))
        val engine = engineSpeaking("Stamps")
        flags.switch(CommonFeatures.Sounds, false)
        assertTrue(engine.isStopped)
        assertFalse("read-aloud is still on, so the engine stays", engine.isShutdown)
    }

    @Test
    fun turningSpokenLabelsOffStopsALabelThatIsBeingSpoken() {
        val flags = SpeechTestFeatures.allOn()
        val speech = appSpeech(flags)
        assertTrue(speech.speakLabel("Stamps"))
        val engine = engineSpeaking("Stamps")
        flags.switch(CommonFeatures.SpokenLabels, false)
        assertTrue(engine.isStopped)
        assertFalse(engine.isShutdown)
    }

    private companion object {
        const val ENGINE = "com.google.android.tts"
    }
}
