package studio.catdad.jr.core.speech

import android.app.Application
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.text.Spanned
import android.text.style.TtsSpan
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.util.ReflectionHelpers
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.speech.SpeechTestFeatures.LetterEcho
import studio.catdad.jr.core.speech.SpeechTestFeatures.ReadAloud
import studio.catdad.jr.core.testing.FakeFeatureFlags
import java.time.Duration
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The real platform ([AndroidTtsPlatform], [AndroidTtsSession]) under Robolectric, through [KidSpeech.create]: which
 * engine `TextToSpeech` is bound to (ShadowPackageManager, Settings.Secure), which voice it gets and what reaches
 * the engine (ShadowTextToSpeech, and `TextToSpeech`'s own params bundle), and that the engine's callbacks reach the
 * main thread in order.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidTtsTest {

    private val context: Application = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(context.packageManager)
    private val lifecycle = LifecycleRegistry.createUnsafe(TestOwner).apply { currentState = Lifecycle.State.STARTED }

    private val offline = Voice("en-us-x-local", Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, false, emptySet())
    private val network = Voice("en-us-x-network", Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_LOW, true, emptySet())
    private val notInstalled =
        Voice("en-us-x-pending", Locale.US, Voice.QUALITY_VERY_HIGH, Voice.LATENCY_LOW, false, setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))

    private fun speech(flags: FakeFeatureFlags = SpeechTestFeatures.allOn(), features: SpeechFeatures = SpeechTestFeatures.notePad): KidSpeech =
        KidSpeech.create(context, flags, FakeGate(), features, lifecycle)

    /** Installs a TTS engine: a package with [services] TTS services, as an engine's manifest declares them. */
    private fun installEngine(packageName: String, flags: Int, services: Int = 1, priority: Int = 0, lastUpdateTime: Long = 100) {
        val application = ApplicationInfo().apply {
            this.packageName = packageName
            this.flags = flags
        }
        packages.installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = application
                this.lastUpdateTime = lastUpdateTime
                longVersionCode = 1
            },
        )
        repeat(services) { index ->
            val component = ComponentName(packageName, "$packageName.TtsService$index")
            packages.addServiceIfNotPresent(component).applicationInfo = application
            val filter = IntentFilter(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                this.priority = priority
            }
            packages.addIntentFilterForService(component, filter)
        }
    }

    private fun setDefaultEngine(packageName: String) {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH, packageName)
    }

    private fun lastTts(): TextToSpeech = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance()) { "no TextToSpeech was created" }

    /**
     * The engine that [tts] was asked for. Not the engine it is bound to: a real `TextToSpeech` falls back to the
     * user's default engine when it cannot bind this one, and no public API says which it got (Robolectric's shadow
     * binds nothing). That is why none is created while the default engine is a downloaded one.
     */
    private fun requestedEngine(tts: TextToSpeech): String = ReflectionHelpers.getField(tts, "mRequestedEngine")

    /** TextToSpeech's own parameters, sent with every utterance. */
    private fun engineParams(tts: TextToSpeech): Bundle = ReflectionHelpers.getField(tts, "mParams")

    /** The engine answers: TextToSpeech's init listener, then the main thread runs what it posted (only that). */
    private fun engineUp(tts: TextToSpeech = lastTts()) {
        shadowOf(tts).onInitListener.onInit(TextToSpeech.SUCCESS)
        shadowOf(Looper.getMainLooper()).runOneTask()
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    // ---- engines (acceptance 3) ----

    @Test
    fun onlySystemEnginesAreListedEvenWhenADownloadedEngineIsTheDefault() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(SAMSUNG, ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)
        installEngine(CLOUD, flags = 0, priority = 100)
        installEngine(TWO_SERVICES, ApplicationInfo.FLAG_SYSTEM, services = 2)
        setDefaultEngine(CLOUD)
        val platform = AndroidTtsPlatform(context)

        val listing = platform.engines()
        assertEquals(listOf(GOOGLE, SAMSUNG), listing.system.map { it.packageName })
        assertEquals(TtsEngine(GOOGLE, versionCode = 1, lastUpdateTime = 100), listing.system.first())
        assertTrue("and the listing says that the default is a downloaded engine", listing.defaultIsDownloaded)

        setDefaultEngine(SAMSUNG)
        assertEquals(EngineListing(platform.engines().system, defaultIsDownloaded = false, defaultIsUnreadable = false), platform.engines())
        assertEquals(listOf(SAMSUNG, GOOGLE), platform.engines().system.map { it.packageName })
    }

    // WP-C07 security review, MEDIUM 1: TextToSpeech(context, listener, engine) falls back to the user's default
    // engine when it cannot bind the engine it is asked for, and nothing says which engine it bound.
    @Test
    fun whileADownloadedEngineIsTheDefaultNoTextToSpeechIsCreated() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0, priority = 100)
        ShadowTextToSpeech.addVoice(offline)
        setDefaultEngine(CLOUD)
        val speech = speech()
        val outcomes = ArrayList<SpeechOutcome>()

        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.readAloud("Once upon a time", ReadAloud, onDone = { outcomes += it }))
        speech.checkAvailability()
        lifecycle.currentState = Lifecycle.State.CREATED
        lifecycle.currentState = Lifecycle.State.STARTED
        assertFalse(speech.speakLabel("Stamps"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10))

        assertNull("no TextToSpeech at all, not even one asked for the system engine", ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)
        assertTrue(outcomes.isEmpty())
        assertEquals(
            "Set a built-in speech engine as the default in Android settings.",
            context.getString(R.string.speech_hint_non_system_default),
        )
    }

    // WP-C07 re-review, NIT 4: a default engine that the system refuses to name is not taken for "none".
    @Test
    @Config(shadows = [UnreadableTtsDefault::class])
    fun whileTheDefaultEngineCannotBeReadNoTextToSpeechIsCreated() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0, priority = 100)
        ShadowTextToSpeech.addVoice(offline)
        try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
            throw AssertionError("the plant does not work: the setting was read")
        } catch (_: SecurityException) {
            // What this test is about.
        }
        val platform = AndroidTtsPlatform(context)
        val listing = platform.engines()
        assertEquals(listOf(GOOGLE), listing.system.map { it.packageName })
        assertTrue(listing.defaultIsUnreadable)
        assertFalse("not known, so not claimed", listing.defaultIsDownloaded)
        assertFalse("and no engine counts as unchanged", platform.isUnchanged(listing.system.single()))

        val speech = speech()
        val outcomes = ArrayList<SpeechOutcome>()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(SpeechAvailability.Failed, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.readAloud("Once upon a time", ReadAloud, onDone = { outcomes += it }))
        speech.checkAvailability()
        lifecycle.currentState = Lifecycle.State.CREATED
        lifecycle.currentState = Lifecycle.State.STARTED
        assertFalse(speech.speakLabel("Stamps"))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10))

        assertNull("no TextToSpeech at all, not even one asked for the system engine", ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertEquals(SpeechAvailability.Failed, speech.availability.value)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun aDownloadedDefaultEngineCountsWhateverItsServicesAre() {
        // TextToSpeech takes a default engine only if its package has exactly one TTS service. The rule here is
        // stricter: a downloaded package with any TTS service, as the default, stops everything.
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0, services = 2)
        ShadowTextToSpeech.addVoice(offline)
        setDefaultEngine(CLOUD)
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)
    }

    @Test
    fun withOnlyADownloadedEngineTheAnswerIsNoEngine() {
        installEngine(CLOUD, flags = 0, priority = 100)
        setDefaultEngine(CLOUD)
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertNull("no TextToSpeech at all", ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertEquals("there is no built-in engine to make the default", SpeechAvailability.NoEngine, speech.availability.value)

        // A system engine appears, the downloaded one is still the default: still nothing is created.
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        speech.checkAvailability()
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)
    }

    @Test
    fun withABuiltInDefaultEngineSpeechWorks() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(SAMSUNG, ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)
        installEngine(CLOUD, flags = 0, priority = 100) // installed, but not the default
        ShadowTextToSpeech.addVoice(offline)
        setDefaultEngine(SAMSUNG)
        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        val tts = lastTts()
        assertEquals("the parent's own built-in choice is asked for", SAMSUNG, requestedEngine(tts))
        engineUp(tts)
        assertEquals(SpeechAvailability.Ready, speech.availability.value)
        assertEquals(listOf("Stamps"), shadowOf(tts).spokenTextList)
    }

    @Test
    fun withADefaultThatIsNotSetOrNotAnInstalledEngineSpeechWorks() {
        // TextToSpeech's fallback then goes to the highest-ranked engine, which it takes from the system image only.
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0, priority = 100)
        ShadowTextToSpeech.addVoice(offline)
        val platform = AndroidTtsPlatform(context)
        assertNull(Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH))
        assertFalse(platform.engines().defaultIsDownloaded)
        setDefaultEngine("")
        assertFalse(platform.engines().defaultIsDownloaded)
        setDefaultEngine("com.example.uninstalled")
        assertFalse(platform.engines().defaultIsDownloaded)

        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(GOOGLE, requestedEngine(lastTts()))
        engineUp()
        assertEquals(listOf("Stamps"), shadowOf(lastTts()).spokenTextList)
    }

    @Test
    fun afterTheParentMakesABuiltInEngineTheDefaultSpeechStarts() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0)
        ShadowTextToSpeech.addVoice(offline)
        setDefaultEngine(CLOUD)
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)

        // The parent goes to the system settings and back: the app leaves the foreground and returns.
        lifecycle.currentState = Lifecycle.State.CREATED
        setDefaultEngine(GOOGLE)
        lifecycle.currentState = Lifecycle.State.STARTED
        assertEquals(SpeechAvailability.Unknown, speech.availability.value)
        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(GOOGLE, requestedEngine(lastTts()))
        engineUp()
        assertEquals(SpeechAvailability.Ready, speech.availability.value)
    }

    @Test
    fun aDefaultEngineSwitchedToADownloadedOneEndsTheSession() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        installEngine(CLOUD, flags = 0)
        ShadowTextToSpeech.addVoice(offline)
        val platform = AndroidTtsPlatform(context)
        val engine = platform.engines().system.single()
        assertTrue(platform.isUnchanged(engine))
        val speech = speech()
        assertTrue(speech.speakLabel("one"))
        val tts = lastTts()
        engineUp(tts)

        setDefaultEngine(CLOUD) // while the session is open
        assertFalse("the engine itself is as it was, but its TextToSpeech could now reconnect elsewhere", platform.isUnchanged(engine))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(KidSpeech.ENGINE_CHECK_MILLIS))
        assertFalse(speech.speakLabel("two"))
        assertTrue(shadowOf(tts).isShutdown)
        assertEquals(listOf("one"), shadowOf(tts).spokenTextList)
        assertFalse(speech.speakLabel("three"))
        assertEquals(SpeechAvailability.NonSystemDefault, speech.availability.value)
        assertTrue("and no new TextToSpeech", lastTts() === tts)

        setDefaultEngine(GOOGLE)
        assertTrue(platform.isUnchanged(engine))
    }

    @Test
    fun anUpdatedOrRemovedEngineIsNoticed() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        val platform = AndroidTtsPlatform(context)
        val engine = platform.engines().system.single()
        assertTrue(platform.isUnchanged(engine))

        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM, lastUpdateTime = 200) // an update replaces the package
        assertFalse("updated", platform.isUnchanged(engine))
        val updated = platform.engines().system.single()
        assertTrue(platform.isUnchanged(updated))

        packages.deletePackage(GOOGLE)
        assertFalse("removed", platform.isUnchanged(updated))
        assertEquals(EngineListing(system = emptyList(), defaultIsDownloaded = false, defaultIsUnreadable = false), platform.engines())
    }

    @Test
    fun theEngineIsAskedAboutAgainAfterOneSecondOfTheSystemClock() {
        // The cache window of KidSpeechTest, on the real clock (SystemClock.elapsedRealtime).
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        val tts = lastTts()
        engineUp(tts)
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM, lastUpdateTime = 200) // the engine is replaced

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(KidSpeech.ENGINE_CHECK_MILLIS - 1))
        assertTrue("the answer from when the session started is kept for a second", speech.echoLetter('b', LetterEcho))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        assertFalse("then the package manager is asked again", speech.echoLetter('c', LetterEcho))
        assertTrue(shadowOf(tts).isShutdown)
        assertEquals(listOf("a", "b"), shadowOf(tts).spokenTextList)
    }

    // ---- the voice is checked again (WP-C07 security review, LOW 4) ----

    @Test
    fun aVoiceThatNowNeedsTheNetworkIsNotUsedForTheNextReadAloud() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        assertTrue(speech.readAloud("one", ReadAloud))
        val tts = lastTts()
        engineUp(tts)
        assertEquals(offline, shadowOf(tts).currentVoice)

        // The engine now offers the voice of that name as a network voice, and another offline voice.
        val british = Voice("en-gb-x-local", Locale.UK, Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, false, emptySet())
        ShadowTextToSpeech.reset()
        ShadowTextToSpeech.addVoice(Voice(offline.name, Locale.US, Voice.QUALITY_HIGH, Voice.LATENCY_NORMAL, true, emptySet()))
        ShadowTextToSpeech.addVoice(british)
        assertTrue(speech.readAloud("two", ReadAloud))
        assertEquals("the offline voice was set before anything was sent", british, shadowOf(tts).currentVoice)
        assertEquals(listOf("one", "two"), shadowOf(tts).spokenTextList)

        // Then only network voices are left: nothing is sent, and the session ends.
        ShadowTextToSpeech.reset()
        ShadowTextToSpeech.addVoice(network)
        assertFalse(speech.readAloud("three", ReadAloud))
        assertTrue(shadowOf(tts).isShutdown)
        assertEquals(listOf("one", "two"), shadowOf(tts).spokenTextList)
    }

    // ---- laziness (acceptance 1) ----

    @Test
    fun withSpokenLabelsOffNoTextToSpeechIsCreated() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech(SpeechTestFeatures.allOnExcept(CommonFeatures.SpokenLabels), features = SpeechFeatures())
        assertFalse(speech.speakLabel("Stamps"))
        speech.checkAvailability()
        lifecycle.currentState = Lifecycle.State.CREATED
        lifecycle.currentState = Lifecycle.State.STARTED
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10))
        assertFalse(speech.speakLabel("Stamps"))
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())

        // The positive control: with the flag on, the same call creates it.
        val on = speech(SpeechTestFeatures.allOn(), features = SpeechFeatures())
        assertTrue(on.speakLabel("Stamps"))
        assertNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
    }

    // ---- voices and what reaches the engine (acceptance 2) ----

    @Test
    fun theOfflineVoiceSpeaksWithNothingAskingForTheNetwork() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(network)
        ShadowTextToSpeech.addVoice(notInstalled)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        val tts = lastTts()
        engineUp(tts)

        val shadow = shadowOf(tts)
        assertEquals(offline, shadow.currentVoice)
        assertEquals("Stamps", shadow.lastSpokenText)
        assertEquals(TextToSpeech.QUEUE_FLUSH, shadow.queueMode)
        assertNull("speak gets no parameters", ShadowTextToSpeech.getLastParams())
        val params = engineParams(tts)
        @Suppress("DEPRECATION")
        assertFalse(params.containsKey(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS))
        assertEquals("the rate, in percent", 100, params.getInt("rate"))
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, params.getParcelable("audioAttributes", AudioAttributes::class.java)?.usage)
        assertEquals(SpeechAvailability.Ready, speech.availability.value)

        speech.setRate(0.6f)
        assertTrue(speech.readAloud("Once upon a time", ReadAloud))
        assertEquals("Once upon a time", shadow.lastSpokenText)
        assertEquals(60, params.getInt("rate"))
        assertEquals(AudioAttributes.USAGE_MEDIA, params.getParcelable("audioAttributes", AudioAttributes::class.java)?.usage)
        @Suppress("DEPRECATION")
        assertFalse(params.containsKey(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS))
    }

    @Test
    fun onlyNetworkVoicesLeaveItSilentWithTheHint() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(network)
        ShadowTextToSpeech.addVoice(notInstalled)
        val speech = speech()
        val outcomes = ArrayList<SpeechOutcome>()
        assertTrue(speech.readAloud("Hello", ReadAloud, onDone = { outcomes += it }))
        val tts = lastTts()
        engineUp(tts)

        val shadow = shadowOf(tts)
        assertEquals(SpeechAvailability.NoOfflineVoice, speech.availability.value)
        assertNull("no voice was set", shadow.currentVoice)
        assertTrue("nothing spoken", shadow.spokenTextList.isEmpty())
        assertTrue(shadow.isShutdown)
        assertEquals(listOf(SpeechOutcome.Failed), outcomes)
    }

    @Test
    fun aLetterIsReadVerbatim() {
        val text = AndroidTtsSession.verbatim("a") as Spanned
        val span = text.getSpans(0, text.length, TtsSpan::class.java).single()
        assertEquals(TtsSpan.TYPE_VERBATIM, span.type)
        assertEquals("a", span.args.getString(TtsSpan.ARG_VERBATIM))
        assertEquals(0 to 1, text.getSpanStart(span) to text.getSpanEnd(span))

        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        engineUp()
        assertEquals("a", shadowOf(lastTts()).lastSpokenText)
    }

    @Test
    fun audioAttributesFollowTheKindOfSpeech() {
        val automatic = AndroidTtsSession.audioAttributes(SpeechKind.Automatic)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, automatic.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, automatic.contentType)
        val requested = AndroidTtsSession.audioAttributes(SpeechKind.Requested)
        assertEquals(AudioAttributes.USAGE_MEDIA, requested.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, requested.contentType)
    }

    // ---- callbacks and stop (acceptance 5) ----

    @Test
    fun engineCallbacksReachTheMainThreadInOrder() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        val words = ArrayList<IntRange>()
        val outcomes = ArrayList<SpeechOutcome>()
        val threads = HashSet<Thread>()
        speech.readAloud(
            "One two three",
            ReadAloud,
            onWord = {
                words += it
                threads += Thread.currentThread()
            },
            onDone = {
                outcomes += it
                threads += Thread.currentThread()
            },
        )
        val tts = lastTts()
        engineUp(tts)
        assertEquals("One two three", shadowOf(tts).lastSpokenText)

        // The engine reports from its binder threads; the first utterance's id is "u1".
        val listener = shadowOf(tts).utteranceProgressListener
        thread {
            listener.onRangeStart("u1", 0, 3, 0)
            listener.onRangeStart("u1", 4, 7, 0)
            listener.onRangeStart("u1", 8, 13, 0)
        }.join()
        assertTrue("posted, not run on the binder thread", words.isEmpty())
        idleMain() // then ShadowTextToSpeech reports the utterance done
        assertEquals(listOf(0..2, 4..6, 8..12), words)
        assertEquals(listOf(SpeechOutcome.Completed), outcomes)
        assertEquals(setOf(Looper.getMainLooper().thread), threads)
    }

    @Test
    fun stopReachesTheEngine() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        val outcomes = ArrayList<SpeechOutcome>()
        speech.readAloud("One two three", ReadAloud, onDone = { outcomes += it })
        val tts = lastTts()
        engineUp(tts)
        speech.stop()
        assertTrue(shadowOf(tts).isStopped)
        idleMain() // the engine's late "done" for the stopped utterance
        assertEquals(listOf(SpeechOutcome.Stopped), outcomes)
    }

    // ---- lifecycle ----

    @Test
    fun theEngineIsShutDownOnStopAndWhenIdle() {
        installEngine(GOOGLE, ApplicationInfo.FLAG_SYSTEM)
        ShadowTextToSpeech.addVoice(offline)
        val speech = speech()
        speech.speakLabel("one")
        val first = lastTts()
        engineUp(first)
        idleMain() // "done"
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(KidSpeech.IDLE_TIMEOUT_MILLIS + 1))
        assertTrue("idle", shadowOf(first).isShutdown)

        assertTrue(speech.speakLabel("two"))
        val second = lastTts()
        assertTrue(second !== first)
        engineUp(second)
        lifecycle.currentState = Lifecycle.State.CREATED // onStop
        assertTrue("onStop", shadowOf(second).isShutdown)
        assertFalse("nothing while the app is not in the foreground", speech.speakLabel("three"))
        assertTrue(lastTts() === second)
    }

    private companion object {
        const val GOOGLE = "com.google.android.tts"
        const val SAMSUNG = "com.samsung.SMT"
        const val CLOUD = "com.example.cloudvoice"
        const val TWO_SERVICES = "com.vendor.twotts"
    }
}

/**
 * `Settings.Secure` on a device whose system refuses to let an app read the default text-to-speech engine: reading
 * `TTS_DEFAULT_SYNTH` throws a `SecurityException`. Every other setting is Robolectric's. Use with
 * `@Config(shadows = [UnreadableTtsDefault::class])`.
 */
@Implements(Settings.Secure::class)
class UnreadableTtsDefault : ShadowSettings.ShadowSecure() {
    companion object {
        /** Replaces `getString` (named apart so that it does not clash with the inherited static of the same name). */
        @JvmStatic
        @Implementation(methodName = "getString")
        fun getGuardedString(resolver: ContentResolver, name: String): String? {
            if (name == Settings.Secure.TTS_DEFAULT_SYNTH) throw SecurityException("planted: $name is not readable")
            return ShadowSettings.ShadowSecure.getString(resolver, name)
        }
    }
}
