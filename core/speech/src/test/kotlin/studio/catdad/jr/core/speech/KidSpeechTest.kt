package studio.catdad.jr.core.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.speech.SpeechAvailability.Failed
import studio.catdad.jr.core.speech.SpeechAvailability.NoEngine
import studio.catdad.jr.core.speech.SpeechAvailability.NoOfflineVoice
import studio.catdad.jr.core.speech.SpeechAvailability.NonSystemDefault
import studio.catdad.jr.core.speech.SpeechAvailability.Off
import studio.catdad.jr.core.speech.SpeechAvailability.Ready
import studio.catdad.jr.core.speech.SpeechAvailability.Starting
import studio.catdad.jr.core.speech.SpeechAvailability.Unknown
import studio.catdad.jr.core.speech.SpeechOutcome.Completed
import studio.catdad.jr.core.speech.SpeechOutcome.Stopped
import studio.catdad.jr.core.speech.SpeechTestFeatures.LetterEcho
import studio.catdad.jr.core.speech.SpeechTestFeatures.PictureWords
import studio.catdad.jr.core.speech.SpeechTestFeatures.ReadAloud
import studio.catdad.jr.core.speech.SpeechTestFeatures.Stickers
import studio.catdad.jr.core.testing.FakeFeatureFlags
import java.util.Locale
import kotlin.concurrent.thread

/**
 * [KidSpeech]'s logic on a fake platform (00-shared-platform §5.4, §13 WP-C07): laziness, the sound rule, offline
 * voices, word ranges, stop, the lifecycle and the idle shutdown. Plain JVM tests on virtual time; the test plays the
 * engine's part. The fake session throws if anything is spoken before a voice is set or after a shutdown.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KidSpeechTest {

    private val platform = FakeTtsPlatform()
    private val gate = FakeGate()

    /** [clock]: the time for the engine and voice re-checks; by default the test's virtual time. */
    private fun TestScope.speech(
        flags: FakeFeatureFlags = SpeechTestFeatures.allOn(),
        features: SpeechFeatures = SpeechTestFeatures.notePad,
        started: Boolean = true,
        clock: () -> Long = { testScheduler.currentTime },
    ): KidSpeech {
        val main = Thread.currentThread()
        val speech = KidSpeech(flags, gate, features, platform, backgroundScope, isMainThread = { Thread.currentThread() === main }, clock = clock)
        runCurrent()
        if (started) speech.onStart(TestOwner)
        return speech
    }

    /** Lets the engine of the last session come up. */
    private fun TestScope.engineUp(success: Boolean = true): FakeTtsSession {
        val session = platform.last
        session.init(success)
        runCurrent()
        return session
    }

    /** A read-aloud that records its words and outcomes. */
    private class Reading {
        val words = ArrayList<IntRange>()
        val outcomes = ArrayList<SpeechOutcome>()
        val onWord: (IntRange) -> Unit = { words += it }
        val onDone: (SpeechOutcome) -> Unit = { outcomes += it }
    }

    private fun KidSpeech.read(text: String, reading: Reading, flag: FeatureKey = ReadAloud): Boolean =
        readAloud(text, flag, reading.onWord, reading.onDone)

    // ---- lazy: no engine until a speech feature is on and speech is needed (acceptance 1) ----

    @Test
    fun withSpokenLabelsOffNoEngineIsEverStarted() = runTest {
        // An app whose only speech feature is spoken labels (SketchPad, PixelPad, the launcher), with it off.
        val flags = SpeechTestFeatures.allOnExcept(CommonFeatures.SpokenLabels)
        val speech = speech(flags, features = SpeechFeatures())
        assertEquals(Off, speech.availability.value)

        val reading = Reading()
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.read("Hello", reading))
        speech.checkAvailability()
        speech.onStop(TestOwner)
        speech.onStart(TestOwner)
        flags.switch(Stickers, false)
        flags.switch(Stickers, true)
        runCurrent()
        advanceTimeBy(10 * 60_000L)
        assertFalse(speech.speakLabel("Stamps"))

        assertEquals("the engines were never even listed", 0, platform.listings)
        assertTrue("no TextToSpeech", platform.sessions.isEmpty())
        assertEquals(Off, speech.availability.value)
        assertTrue(reading.outcomes.isEmpty())
    }

    @Test
    fun withEverySpeechFeatureOffNoEngineIsEverStarted() = runTest {
        val flags = SpeechTestFeatures.allOnExcept(CommonFeatures.SpokenLabels, LetterEcho, ReadAloud, PictureWords)
        val speech = speech(flags)
        assertEquals(Off, speech.availability.value)
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.read("Hello", Reading()))
        assertFalse(speech.read("cat", Reading(), PictureWords))
        speech.checkAvailability()
        advanceTimeBy(10 * 60_000L)
        assertEquals(0, platform.listings)
        assertTrue(platform.sessions.isEmpty())
    }

    @Test
    fun theEngineStartsOnlyWhenSpeechIsFirstNeeded() = runTest {
        val speech = speech()
        advanceTimeBy(10 * 60_000L)
        assertEquals(Unknown, speech.availability.value)
        assertEquals(0, platform.listings)

        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(1, platform.sessions.size)
        assertEquals(Starting, speech.availability.value)
        engineUp()
        assertEquals(Ready, speech.availability.value)
        assertEquals(listOf("Stamps"), platform.spoken.map { it.text })
    }

    @Test
    fun aRefusedCallNeverStartsTheEngine() = runTest {
        val speech = speech()
        gate.allowed = false
        assertFalse("muted", speech.speakLabel("Stamps"))
        assertFalse("muted", speech.echoLetter('a', LetterEcho))
        gate.allowed = true
        assertFalse("blank", speech.speakLabel(" \n"))
        assertFalse("too long", speech.speakLabel("a".repeat(platform.maxInputLength + 1)))
        assertFalse("not a letter", speech.echoLetter('!', LetterEcho))
        assertFalse("not a speech flag", speech.read("Hello", Reading(), Stickers))
        var offMain = true
        thread { offMain = speech.speakLabel("Stamps") }.join()
        assertFalse("off the main thread", offMain)
        assertEquals(0, platform.listings)

        val before = speech(started = false)
        assertFalse("before onStart", before.speakLabel("Stamps"))
        assertEquals(0, platform.listings)
    }

    @Test
    fun checkAvailabilityStartsTheEngineOnlyWhileSpeechIsOn() = runTest {
        val flags = SpeechTestFeatures.allOnExcept(CommonFeatures.SpokenLabels, LetterEcho, ReadAloud, PictureWords)
        val speech = speech(flags)
        speech.checkAvailability()
        assertTrue(platform.sessions.isEmpty())

        flags.switch(ReadAloud, true)
        runCurrent()
        assertEquals(Unknown, speech.availability.value)
        speech.checkAvailability()
        assertEquals(Starting, speech.availability.value)
        engineUp()
        assertEquals(Ready, speech.availability.value)
        assertTrue("nothing spoken", platform.spoken.isEmpty())
        advanceTimeBy(KidSpeech.IDLE_TIMEOUT_MILLIS + 1)
        assertTrue("idle again", platform.last.isShutdown)
    }

    @Test
    fun whileMutedCheckAvailabilityStartsNothingForAutomaticSpeech() = runTest {
        // An app whose only speech is automatic (SketchPad, PixelPad, the launcher): muted, no engine at all.
        gate.allowed = false
        val labelsOnly = speech(features = SpeechFeatures())
        labelsOnly.checkAvailability()
        assertEquals(0, platform.listings)
        assertEquals(Unknown, labelsOnly.availability.value)
        gate.allowed = true
        labelsOnly.checkAvailability()
        assertEquals("unmuted", Starting, labelsOnly.availability.value)
        labelsOnly.onStop(TestOwner)

        // With a requested-speech feature on, muting does not matter: read-aloud plays while muted.
        gate.allowed = false
        val notePad = speech()
        notePad.checkAvailability()
        assertEquals(Starting, notePad.availability.value)
        engineUp()
        assertEquals(Ready, notePad.availability.value)
        assertTrue("nothing spoken", platform.spoken.isEmpty())
    }

    // ---- offline voices only, system engines only (acceptance 2, 3) ----

    @Test
    fun onlyNetworkVoicesMeanSilenceAndAParentHint() = runTest {
        platform.voices = listOf(Voices.EnUsNetwork, Voices.EnUsNotInstalled, Voices.EnUsNetworkSynthesis)
        platform.defaultVoice = Voices.EnUsNetwork
        val speech = speech()
        val reading = Reading()
        assertTrue(speech.read("Once upon a time", reading))
        val session = engineUp()

        assertEquals(NoOfflineVoice, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertNull("no voice was ever set", session.voice)
        assertTrue("silent", platform.spoken.isEmpty())
        assertTrue(session.isShutdown)
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)

        // The result stands until the app comes back to the front: no new engine for every tap.
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(1, platform.sessions.size)
        speech.onStop(TestOwner)
        speech.onStart(TestOwner)
        assertEquals(Unknown, speech.availability.value)
        speech.checkAvailability()
        engineUp()
        assertEquals(NoOfflineVoice, speech.availability.value)
        assertTrue(platform.spoken.isEmpty())
    }

    @Test
    fun anOfflineVoiceIsChosenOverNetworkVoices() = runTest {
        platform.voices = listOf(Voices.EnUsNetwork, Voices.FrFrLocal, Voices.EnGbLocal, Voices.EnUsNotInstalled)
        platform.defaultVoice = Voices.EnUsNetwork
        val speech = speech()
        speech.speakLabel("Stamps")
        val session = engineUp()
        assertEquals(Voices.EnGbLocal, session.voice)
        assertEquals(listOf("Stamps"), session.spoken.map { it.text })
    }

    @Test
    fun withoutASystemEngineThereIsNoSpeech() = runTest {
        platform.engines = emptyList()
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(NoEngine, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertTrue(platform.sessions.isEmpty())
    }

    @Test
    fun anEngineThatDoesNotStartIsReplacedByTheNextSystemEngine() = runTest {
        platform.engines = listOf(Engines.Samsung, Engines.Google)
        val speech = speech()
        val reading = Reading()
        assertTrue(speech.read("Hello", reading))
        engineUp(success = false)
        assertEquals(listOf(Engines.Samsung, Engines.Google), platform.sessions.map { it.engine })
        assertTrue(platform.sessions[0].isShutdown)
        engineUp()
        assertEquals(listOf("Hello"), platform.sessions[1].spoken.map { it.text })
        assertEquals(Ready, speech.availability.value)
    }

    @Test
    fun whenNoEngineStartsTheRequestFailsAndAvailabilitySaysSo() = runTest {
        platform.engines = listOf(Engines.Samsung, Engines.Google)
        val speech = speech()
        val reading = Reading()
        speech.read("Hello", reading)
        engineUp(success = false)
        // The second engine never answers: it times out.
        advanceTimeBy(KidSpeech.START_TIMEOUT_MILLIS + 1)
        assertEquals(Failed, speech.availability.value)
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)
        assertTrue(platform.sessions.all { it.isShutdown })
        assertTrue(platform.spoken.isEmpty())
    }

    @Test
    fun anEngineUpdatedWhileStartingIsNotUsed() = runTest {
        val speech = speech()
        speech.speakLabel("Stamps")
        val first = platform.last
        platform.update(Engines.Google.packageName)
        first.init(true)
        runCurrent()
        // TextToSpeech may have fallen back to another engine: the session is dropped, the fresh listing is tried.
        assertTrue(first.isShutdown)
        assertTrue(first.spoken.isEmpty())
        assertEquals(Failed, speech.availability.value)
    }

    @Test
    fun anEngineUpdatedWhileReadyIsDroppedBeforeItSpeaks() = runTest {
        val speech = speech()
        speech.speakLabel("one")
        val first = engineUp()
        platform.update(Engines.Google.packageName)
        advanceTimeBy(KidSpeech.ENGINE_CHECK_MILLIS) // the engine is asked about at most once in this time
        assertFalse(speech.speakLabel("two"))
        assertTrue(first.isShutdown)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
        // The next need starts a session on the engine as it is now.
        assertTrue(speech.speakLabel("three"))
        engineUp()
        assertEquals(listOf("one", "three"), platform.spoken.map { it.text })
    }

    @Test
    fun aFailedEngineCallDropsTheSession() = runTest {
        val speech = speech()
        speech.speakLabel("one")
        val first = engineUp()
        first.speakResult = false
        assertFalse(speech.speakLabel("two"))
        assertTrue(first.isShutdown)
        assertEquals(Unknown, speech.availability.value)

        assertTrue(speech.speakLabel("three"))
        val second = engineUp()
        val reading = Reading()
        speech.read("four", reading)
        second.stopResult = false
        speech.stop()
        assertTrue(second.isShutdown)
        assertEquals(listOf(Stopped), reading.outcomes)
    }

    // ---- the sound rule (acceptance 4) ----

    @Test
    fun muteSilencesAutomaticSpeechButNotReadAloud() = runTest {
        gate.allowed = false
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertEquals("a refused call starts nothing", 0, platform.listings)

        val reading = Reading()
        assertTrue(speech.read("Once upon a time", reading))
        assertTrue(speech.read("cat", Reading(), PictureWords))
        engineUp()
        assertEquals(listOf("cat"), platform.spoken.map { it.text })
        assertEquals("the newer request replaced the waiting one", listOf(Stopped), reading.outcomes)
        assertTrue(speech.read("Once upon a time", reading))
        assertEquals(listOf("cat", "Once upon a time"), platform.spoken.map { it.text })
        assertEquals(SpeechKind.Requested, platform.spoken.last().kind)
        assertFalse("still muted", speech.speakLabel("Stamps"))
        assertEquals(2, platform.spoken.size)
    }

    @Test
    fun soundsOffSilencesAutomaticSpeechButNotReadAloud() = runTest {
        val speech = speech(SpeechTestFeatures.allOnExcept(CommonFeatures.Sounds))
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertEquals(0, platform.listings)
        assertTrue(speech.read("Hello", Reading()))
        engineUp()
        assertEquals(listOf("Hello"), platform.spoken.map { it.text })
    }

    @Test
    fun aLabelWaitingForTheEngineIsDroppedIfMutedMeanwhile() = runTest {
        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        gate.allowed = false
        engineUp()
        assertTrue(platform.spoken.isEmpty())
        assertEquals(Ready, speech.availability.value)
    }

    @Test
    fun readAloudNeedsItsOwnFlagOn() = runTest {
        val flags = SpeechTestFeatures.allOnExcept(ReadAloud)
        val speech = speech(flags)
        assertFalse("its flag is off", speech.read("Hello", Reading()))
        assertFalse("automatic flags are not for read-aloud", speech.read("Hello", Reading(), LetterEcho))
        assertFalse(speech.read("Hello", Reading(), CommonFeatures.SpokenLabels))
        assertFalse("not declared", speech.read("Hello", Reading(), Stickers))
        assertEquals(0, platform.listings)
        assertTrue("another requested flag that is on", speech.read("cat", Reading(), PictureWords))

        // An app that declares no requested speech has no read-aloud at all, whatever its flags say.
        val labelsOnly = speech(SpeechTestFeatures.allOn(), features = SpeechFeatures())
        assertFalse(labelsOnly.read("Hello", Reading()))
    }

    @Test
    fun echoLetterNeedsADeclaredAutomaticFlag() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        assertTrue(speech.echoLetter('a', LetterEcho))
        engineUp()
        assertTrue(speech.echoLetter('7', LetterEcho))
        assertFalse(speech.echoLetter('a', CommonFeatures.SpokenLabels))
        assertFalse(speech.echoLetter('a', ReadAloud))
        assertFalse(speech.echoLetter(' ', LetterEcho))
        flags.switch(LetterEcho, false)
        runCurrent()
        assertFalse(speech.echoLetter('b', LetterEcho))
        assertEquals(
            listOf(Spoken("a", verbatim = true, "u1", SpeechKind.Automatic, 1f), Spoken("7", verbatim = true, "u2", SpeechKind.Automatic, 1f)),
            platform.spoken,
        )
    }

    // ---- word ranges and stop (acceptance 5) ----

    @Test
    fun wordRangesArriveInOrderAndStopWorks() = runTest {
        val speech = speech()
        val reading = Reading()
        val text = "One two three four"
        assertTrue(speech.read(text, reading))
        val session = engineUp()
        val id = session.lastId

        session.range(id, 0, 3)
        session.range(id, 4, 7)
        session.range("u999", 8, 13) // another utterance
        session.range(id, 2, 3) // backwards
        session.range(id, 4, 7) // the same word again
        session.range(id, 8, text.length + 5) // past the text
        session.range(id, 9, 9) // empty
        session.range(id, 8, 13)
        assertEquals(listOf(0..2, 4..6, 8..12), reading.words)
        assertEquals(listOf("One", "two", "three"), reading.words.map { text.substring(it) })

        speech.stop()
        assertEquals(listOf(Stopped), reading.outcomes)
        assertEquals(1, session.stops)
        // What the engine reports afterwards about the stopped utterance changes nothing.
        session.range(id, 14, 18)
        session.stopped(id)
        session.done(id)
        assertEquals(3, reading.words.size)
        assertEquals(listOf(Stopped), reading.outcomes)
        assertFalse(session.isShutdown)
    }

    @Test
    fun aReadAloudCompletesOnce() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("Hello there", reading)
        val session = engineUp()
        session.done()
        session.done()
        assertEquals(listOf(Completed), reading.outcomes)
        speech.stop()
        assertEquals(listOf(Completed), reading.outcomes)
    }

    @Test
    fun newSpeechInterruptsReadAloud() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("A long story", reading)
        val session = engineUp()
        val storyId = session.lastId
        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(listOf(Stopped), reading.outcomes)
        session.range(storyId, 0, 1)
        session.done(storyId)
        assertTrue(reading.words.isEmpty())
        assertEquals(listOf(Stopped), reading.outcomes)
        assertEquals(listOf("A long story", "Stamps"), session.spoken.map { it.text })
    }

    @Test
    fun lateCallbacksOfAnInterruptedReadingReachNobody() = runTest {
        val speech = speech()
        val first = Reading()
        val second = Reading()
        assertTrue(speech.read("The cat sat.", first))
        val session = engineUp()
        val firstId = session.lastId
        assertTrue(speech.read("A dog ran far.", second))
        val secondId = session.lastId
        assertEquals(listOf(Stopped), first.outcomes)

        // The engine still reports the first utterance for a moment: none of it reaches the second reading.
        session.range(firstId, 4, 7)
        session.stopped(firstId)
        session.done(firstId)
        session.error(firstId)
        assertTrue(second.words.isEmpty())
        assertTrue(second.outcomes.isEmpty())
        assertEquals("the first reading finished once", listOf(Stopped), first.outcomes)

        session.range(secondId, 0, 1)
        session.range(secondId, 2, 5)
        session.done(secondId)
        assertEquals(listOf(0 until 1, 2 until 5), second.words)
        assertEquals(listOf(Completed), second.outcomes)
        assertTrue(first.words.isEmpty())
        assertFalse("the session is still usable", session.isShutdown)
    }

    @Test
    fun theNextChunkCanBeReadFromOnDone() = runTest {
        // NotePad reads long text chunk by chunk (03 §6.7): the next readAloud from onDone(Completed).
        val speech = speech()
        val chunks = ArrayDeque(listOf("First part.", "Second part."))
        val outcomes = ArrayList<SpeechOutcome>()
        lateinit var next: () -> Unit
        next = { chunks.removeFirstOrNull()?.let { speech.readAloud(it, ReadAloud, onDone = { o -> outcomes += o; if (o == Completed) next() }) } }
        next()
        val session = engineUp()
        session.done()
        session.done()
        assertEquals(listOf("First part.", "Second part."), session.spoken.map { it.text })
        assertEquals(listOf(Completed, Completed), outcomes)
    }

    @Test
    fun anEngineErrorFailsTheReadingAndDropsTheSession() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("Hello", reading)
        val session = engineUp()
        session.error()
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)
        assertTrue(session.isShutdown)
        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(2, platform.sessions.size)
    }

    // ---- lifecycle, idle, flags ----

    @Test
    fun onStopShutsTheEngineDownAndNothingIsSpokenUntilOnStart() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("Hello", reading)
        val session = engineUp()
        speech.onStop(TestOwner)
        assertTrue(session.isShutdown)
        assertEquals(listOf(Stopped), reading.outcomes)
        assertFalse(speech.speakLabel("Stamps"))
        assertFalse(speech.read("Hello", Reading()))
        assertEquals(1, platform.sessions.size)

        speech.onStart(TestOwner)
        assertTrue(speech.speakLabel("Stamps"))
        engineUp()
        assertEquals(listOf("Hello", "Stamps"), platform.spoken.map { it.text })
    }

    @Test
    fun onStopWhileStartingDropsTheWaitingRequest() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("Hello", reading)
        val session = platform.last
        speech.onStop(TestOwner)
        assertEquals(listOf(Stopped), reading.outcomes)
        assertTrue(session.isShutdown)
        session.init(true) // late: ignored
        assertTrue(platform.spoken.isEmpty())
        assertEquals(Unknown, speech.availability.value)
    }

    @Test
    fun theEngineIsShutDownWhenIdleAndStartsAgainWhenNeeded() = runTest {
        val speech = speech()
        speech.speakLabel("one")
        val first = engineUp()
        first.done()
        advanceTimeBy(KidSpeech.IDLE_TIMEOUT_MILLIS - 1)
        assertFalse(first.isShutdown)
        speech.speakLabel("two") // speech keeps it alive
        first.done()
        advanceTimeBy(KidSpeech.IDLE_TIMEOUT_MILLIS - 1)
        assertFalse(first.isShutdown)
        advanceTimeBy(2)
        assertTrue(first.isShutdown)
        assertEquals("what it can do is still known", Ready, speech.availability.value)

        assertTrue(speech.speakLabel("three"))
        engineUp()
        assertEquals(2, platform.sessions.size)
        assertEquals(listOf("one", "two", "three"), platform.spoken.map { it.text })
    }

    @Test
    fun aLongReadingIsNotCutByTheIdleTimer() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("A very long story", reading)
        val session = engineUp()
        advanceTimeBy(5 * KidSpeech.IDLE_TIMEOUT_MILLIS)
        assertFalse(session.isShutdown)
        session.done()
        assertEquals(listOf(Completed), reading.outcomes)
    }

    @Test
    fun turningEverySpeechFeatureOffShutsTheEngineDown() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        val reading = Reading()
        speech.read("Hello", reading)
        val session = engineUp()

        flags.switch(CommonFeatures.SpokenLabels, false)
        flags.switch(LetterEcho, false)
        flags.switch(PictureWords, false)
        runCurrent()
        assertFalse(session.isShutdown)
        assertTrue("read-aloud is still on", reading.outcomes.isEmpty())

        flags.switch(ReadAloud, false)
        runCurrent()
        assertEquals(listOf(Stopped), reading.outcomes)
        assertTrue(session.isShutdown)
        assertEquals(Off, speech.availability.value)
        advanceTimeBy(10 * 60_000L)
        assertEquals(1, platform.sessions.size)

        flags.switch(CommonFeatures.SpokenLabels, true)
        runCurrent()
        assertEquals(Unknown, speech.availability.value)
        assertEquals(1, platform.sessions.size)
    }

    @Test
    fun aReadingStopsWhenItsFlagIsTurnedOff() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        val reading = Reading()
        speech.read("Hello", reading)
        val session = engineUp()
        flags.switch(ReadAloud, false)
        runCurrent()
        assertEquals(listOf(Stopped), reading.outcomes)
        assertEquals(1, session.stops)
        assertFalse("other speech is on", session.isShutdown)
    }

    // ---- what reaches the engine ----

    @Test
    fun utteranceIdsAreACounterAndNeverCarryText() = runTest {
        val speech = speech()
        val texts = listOf("Stamps", "Mia's secret", "u1", "a")
        speech.speakLabel(texts[0])
        engineUp()
        speech.read(texts[1], Reading())
        speech.speakLabel(texts[2])
        speech.echoLetter(texts[3].single(), LetterEcho)
        // A counter, whatever the text (even a text that looks like an id).
        assertEquals(listOf("u1", "u2", "u3", "u4"), platform.spoken.map { it.id })
        assertEquals(texts, platform.spoken.map { it.text })
    }

    @Test
    fun everythingIsSpokenAtTheClampedRateWithItsKind() = runTest {
        val speech = speech()
        assertEquals(1.2f, speech.setRate(3f))
        speech.speakLabel("Stamps")
        engineUp()
        assertEquals(0.6f, speech.setRate(0.1f))
        speech.read("Hello", Reading())
        assertEquals(0.85f, speech.setRate(0.85f))
        speech.echoLetter('b', LetterEcho)
        assertEquals(
            listOf(1.2f to SpeechKind.Automatic, 0.6f to SpeechKind.Requested, 0.85f to SpeechKind.Automatic),
            platform.spoken.map { it.rate to it.kind },
        )
        assertEquals(listOf(false, false, true), platform.spoken.map { it.verbatim })
    }

    @Test
    fun stopAndRateFromAnotherThreadAreMovedToTheMainThread() = runTest {
        val speech = speech()
        val reading = Reading()
        speech.read("Hello", reading)
        engineUp()
        thread {
            speech.stop()
            speech.setRate(0.6f)
        }.join()
        assertTrue("not yet", reading.outcomes.isEmpty())
        runCurrent()
        assertEquals(listOf(Stopped), reading.outcomes)
        speech.speakLabel("Stamps")
        assertEquals(0.6f, platform.spoken.last().rate)
    }

    // ---- a downloaded default engine: nothing is started (WP-C07 security review, MEDIUM 1) ----

    @Test
    fun whileADownloadedEngineIsTheDefaultNoEngineIsStarted() = runTest {
        // TextToSpeech falls back to the user's default engine when it cannot bind the engine it was asked for.
        platform.defaultIsDownloaded = true
        val speech = speech()
        val reading = Reading()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(NonSystemDefault, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.read("Hello", reading))
        assertEquals("the answer stands: the engines are not listed again for every tap", 1, platform.listings)
        speech.checkAvailability()
        assertEquals(2, platform.listings)
        assertEquals(NonSystemDefault, speech.availability.value)
        assertTrue("no TextToSpeech at all (the fake platform throws if one is opened)", platform.sessions.isEmpty())
        assertTrue("a refused call calls nothing back", reading.outcomes.isEmpty())

        // The parent makes a built-in engine the default and comes back to the app.
        platform.defaultIsDownloaded = false
        speech.onStop(TestOwner)
        speech.onStart(TestOwner)
        assertEquals(Unknown, speech.availability.value)
        assertTrue(speech.speakLabel("Stamps"))
        engineUp()
        assertEquals(Ready, speech.availability.value)
        assertEquals(listOf("Stamps"), platform.spoken.map { it.text })
    }

    @Test
    fun withADownloadedDefaultButNoSystemEngineTheAnswerIsNoEngine() = runTest {
        // There is nothing built in to make the default: the hint is the one for a missing engine.
        platform.engines = emptyList()
        platform.defaultIsDownloaded = true
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(NoEngine, speech.availability.value)
        assertTrue(platform.sessions.isEmpty())
    }

    @Test
    fun aDefaultEngineThatBecomesADownloadedOneEndsTheSession() = runTest {
        val speech = speech()
        assertTrue(speech.speakLabel("one"))
        val first = engineUp()
        platform.defaultIsDownloaded = true // the parent picks a downloaded engine in the system settings
        advanceTimeBy(KidSpeech.ENGINE_CHECK_MILLIS)
        assertFalse(speech.speakLabel("two"))
        assertTrue("nothing more goes to a TextToSpeech that could reconnect to the default engine", first.isShutdown)
        assertEquals(Unknown, speech.availability.value)
        assertFalse(speech.speakLabel("three"))
        assertEquals(NonSystemDefault, speech.availability.value)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
        assertEquals(1, platform.sessions.size)
    }

    @Test
    fun aDefaultEngineThatBecomesADownloadedOneWhileStartingIsNotUsed() = runTest {
        val speech = speech()
        val reading = Reading()
        assertTrue(speech.read("Hello", reading))
        val first = platform.last
        platform.defaultIsDownloaded = true
        first.init(true)
        runCurrent()
        assertTrue(first.isShutdown)
        assertTrue(first.spoken.isEmpty())
        assertEquals(NonSystemDefault, speech.availability.value)
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)
        assertEquals(1, platform.sessions.size)
    }

    // ---- a default engine that cannot be read: nothing is started (WP-C07 re-review, NIT 4) ----

    @Test
    fun whileTheDefaultEngineCannotBeReadNoEngineIsStartedAndTheAnswerIsFailed() = runTest {
        // A default that is not known may be a downloaded engine, which TextToSpeech could fall back to.
        platform.defaultIsUnreadable = true
        val speech = speech()
        val reading = Reading()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(Failed, speech.availability.value)
        assertTrue(speech.availability.value.needsParentHint)
        assertFalse(speech.echoLetter('a', LetterEcho))
        assertFalse(speech.read("Hello", reading))
        assertEquals("the answer stands: the engines are not listed again for every tap", 1, platform.listings)
        speech.checkAvailability()
        assertEquals(2, platform.listings)
        assertEquals(Failed, speech.availability.value)
        assertTrue("no TextToSpeech at all (the fake platform throws if one is opened)", platform.sessions.isEmpty())
        assertTrue("a refused call calls nothing back", reading.outcomes.isEmpty())

        // It is tried again when the app comes back to the front; this time the system answers.
        platform.defaultIsUnreadable = false
        speech.onStop(TestOwner)
        speech.onStart(TestOwner)
        assertEquals(Unknown, speech.availability.value)
        assertTrue(speech.speakLabel("Stamps"))
        engineUp()
        assertEquals(Ready, speech.availability.value)
        assertEquals(listOf("Stamps"), platform.spoken.map { it.text })
    }

    @Test
    fun withAnUnreadableDefaultButNoSystemEngineTheAnswerIsNoEngine() = runTest {
        // Nothing built in could be started whatever the default is: the hint is the one for a missing engine.
        platform.engines = emptyList()
        platform.defaultIsUnreadable = true
        val speech = speech()
        assertFalse(speech.speakLabel("Stamps"))
        assertEquals(NoEngine, speech.availability.value)
        assertTrue(platform.sessions.isEmpty())
    }

    @Test
    fun aDefaultEngineThatCanNoLongerBeReadEndsTheSession() = runTest {
        val speech = speech()
        assertTrue(speech.speakLabel("one"))
        val first = engineUp()
        platform.defaultIsUnreadable = true
        advanceTimeBy(KidSpeech.ENGINE_CHECK_MILLIS)
        assertFalse(speech.speakLabel("two"))
        assertTrue("nothing more goes to a TextToSpeech whose fallback is not known", first.isShutdown)
        assertEquals(Unknown, speech.availability.value)
        assertFalse(speech.speakLabel("three"))
        assertEquals(Failed, speech.availability.value)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
        assertEquals(1, platform.sessions.size)
    }

    @Test
    fun aDefaultEngineThatCannotBeReadWhileStartingIsNotUsedAndNoOtherEngineIsTried() = runTest {
        platform.engines = listOf(Engines.Google, Engines.Samsung)
        val speech = speech()
        val reading = Reading()
        assertTrue(speech.read("Hello", reading))
        val first = platform.last
        platform.defaultIsUnreadable = true
        first.init(true)
        runCurrent()
        assertTrue(first.isShutdown)
        assertTrue(first.spoken.isEmpty())
        assertEquals(Failed, speech.availability.value)
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)
        assertEquals("the second system engine is not opened either", 1, platform.sessions.size)
    }

    // ---- the sound rule while something is being spoken (WP-C07 security review, LOW 1 and LOW 3) ----

    @Test
    fun aLabelBeingSpokenStopsWhenSoundsAreTurnedOff() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        assertTrue(speech.speakLabel("Stamps"))
        val session = engineUp()
        assertEquals(0, session.stops)

        flags.switch(CommonFeatures.Sounds, false)
        runCurrent()
        assertEquals("the label was stopped", 1, session.stops)
        assertFalse("read-aloud is still on, so the engine stays", session.isShutdown)
        // The engine's late report about the stopped label changes nothing, and nothing is stopped twice.
        session.stopped()
        flags.switch(Stickers, false)
        runCurrent()
        assertEquals(1, session.stops)
        assertTrue(speech.read("Hello", Reading()))
        assertEquals(listOf("Stamps", "Hello"), session.spoken.map { it.text })
    }

    @Test
    fun aLabelBeingSpokenStopsWhenSpokenLabelsIsTurnedOff() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        assertTrue(speech.speakLabel("Stamps"))
        val session = engineUp()
        flags.switch(CommonFeatures.SpokenLabels, false)
        runCurrent()
        assertEquals("the label was stopped", 1, session.stops)
        assertFalse(session.isShutdown)
    }

    @Test
    fun aLetterEchoBeingSpokenStopsWhenItsFlagIsTurnedOff() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        flags.switch(LetterEcho, false)
        runCurrent()
        assertEquals("the letter was stopped", 1, session.stops)
    }

    @Test
    fun inAnAppWithLabelsOnlyTurningSoundsOffMidLabelShutsTheEngineDown() = runTest {
        // Nothing can be spoken any more, so the session is closed: TextToSpeech.shutdown() stops the engine too.
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags, features = SpeechFeatures())
        assertTrue(speech.speakLabel("Stamps"))
        val session = engineUp()
        flags.switch(CommonFeatures.Sounds, false)
        runCurrent()
        assertTrue(session.isShutdown)
        assertEquals(Off, speech.availability.value)
    }

    @Test
    fun aReadAloudKeepsPlayingWhenSoundsAreTurnedOffAndTheChildMutes() = runTest {
        val flags = SpeechTestFeatures.allOn()
        val speech = speech(flags)
        val reading = Reading()
        assertTrue(speech.read("Once upon a time", reading))
        val session = engineUp()
        flags.switch(CommonFeatures.Sounds, false)
        gate.mute(true)
        runCurrent()
        assertEquals("requested speech is not automatic speech", 0, session.stops)
        assertTrue(reading.outcomes.isEmpty())
        session.done()
        assertEquals(listOf(Completed), reading.outcomes)
    }

    @Test
    fun mutingStopsALabelThatIsBeingSpokenAtOnce() = runTest {
        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        val session = engineUp()
        gate.mute(true) // the child presses the mute button, and the gate says so
        runCurrent()
        assertEquals("stopped now, not left to finish", 1, session.stops)
        assertFalse(session.isShutdown)
        assertFalse("and nothing automatic starts while muted", speech.echoLetter('a', LetterEcho))

        gate.mute(false)
        runCurrent()
        assertEquals("unmuting stops nothing", 1, session.stops)
        assertTrue(speech.speakLabel("Brush"))
        assertEquals(listOf("Stamps", "Brush"), session.spoken.map { it.text })
    }

    @Test
    fun mutingStopsALetterEchoThatIsBeingSpokenAtOnce() = runTest {
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        gate.mute(true)
        runCurrent()
        assertEquals(1, session.stops)
    }

    @Test
    fun mutingDropsALabelThatWaitsForTheEngineAtOnce() = runTest {
        val speech = speech()
        assertTrue(speech.speakLabel("Stamps"))
        gate.mute(true)
        runCurrent()
        // Unmuted again before the engine is up (silently, as if the signal were late): the label stays dropped.
        gate.allowed = true
        engineUp()
        assertTrue(platform.spoken.isEmpty())
        assertEquals(Ready, speech.availability.value)
    }

    // WP-C07 re-review, LOW 2: the gate is collected for as long as the speech object lives, not from onStart to
    // onStop. A collector that ended with onStop would leave the mute unpushed after the app came back to the front.
    @Test
    fun mutingStillStopsALabelBeingSpokenAfterTheAppLeftTheForegroundAndCameBack() = runTest {
        val speech = speech(started = false)
        speech.onStart(TestOwner)
        speech.onStop(TestOwner)
        speech.onStart(TestOwner)
        assertTrue(speech.speakLabel("Stamps"))
        val session = platform.last
        session.init(true)
        gate.mute(true)
        runCurrent()
        assertEquals("the mute is pushed after onStop and onStart too: the label stops at once", 1, session.stops)
    }

    // ---- checkAvailability only in the foreground (WP-C07 security review, LOW 2) ----

    @Test
    fun checkAvailabilityDoesNothingWhileTheAppIsNotInTheForeground() = runTest {
        // Before onStart.
        val speech = speech(started = false)
        speech.checkAvailability()
        thread { speech.checkAvailability() }.join() // moved to the main thread, where the same guard applies
        runCurrent()
        assertEquals("before onStart the engines are not even listed", 0, platform.listings)
        assertTrue(platform.sessions.isEmpty())
        assertEquals(Unknown, speech.availability.value)

        // The positive control: in the foreground the same call starts the engine.
        speech.onStart(TestOwner)
        speech.checkAvailability()
        assertEquals(1, platform.listings)
        engineUp()
        assertEquals(Ready, speech.availability.value)

        // After onStop, and after onDestroy.
        speech.onStop(TestOwner)
        speech.checkAvailability()
        speech.onDestroy(TestOwner)
        speech.checkAvailability()
        thread { speech.checkAvailability() }.join()
        runCurrent()
        advanceTimeBy(10 * 60_000L)
        assertEquals("after onStop nothing is listed", 1, platform.listings)
        assertEquals("and nothing is opened", 1, platform.sessions.size)
        assertTrue(platform.last.isShutdown)
    }

    // ---- how much one call can say (WP-C07 security review, LOW 3) ----

    @Test
    fun aLabelLongerThanTheCapIsRefusedWholeNeverCut() = runTest {
        val speech = speech()
        assertEquals(200, SpeechEngine.MAX_LABEL_LENGTH)
        assertFalse(speech.speakLabel("a".repeat(SpeechEngine.MAX_LABEL_LENGTH + 1)))
        assertFalse("not cut at a word boundary either", speech.speakLabel("word ".repeat(41).trim()))
        assertEquals("refused before anything starts", 0, platform.listings)

        val longest = "word ".repeat(40).trim() + "!"
        assertEquals(SpeechEngine.MAX_LABEL_LENGTH, longest.length)
        assertTrue(speech.speakLabel(longest))
        val session = engineUp()
        assertEquals(listOf(longest), session.spoken.map { it.text })

        // A long text is fine for read-aloud, which the child asked for: only the engine's limit applies there.
        val story = "word ".repeat(200)
        assertTrue(speech.read(story, Reading()))
        assertEquals(story, session.spoken.last().text)
        assertFalse(speech.read("a".repeat(platform.maxInputLength + 1), Reading()))

        // An engine whose own limit is below the cap: its limit applies to labels too.
        platform.maxInputLength = 50
        assertFalse(speech.speakLabel("a".repeat(51)))
        assertTrue(speech.speakLabel("a".repeat(50)))
    }

    @Test
    fun aLetterEchoIsExactlyOneCharacter() = runTest {
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        // Z, 7, e acute, sharp s, Cyrillic zhe, Hiragana a.
        val letters = listOf('Z', '7', '\u00E9', '\u00DF', '\u0436', '\u3042')
        for (letter in letters) assertTrue(Integer.toHexString(letter.code), speech.echoLetter(letter, LetterEcho))
        assertEquals(listOf("a") + letters.map { it.toString() }, session.spoken.map { it.text })
        assertTrue(session.spoken.all { it.text.length == 1 && it.verbatim })
        // Half of a letter outside the Basic Multilingual Plane, a combining accent, a joiner, a variation selector,
        // white space, punctuation: not a letter, not echoed.
        for (other in listOf('\uD835', '\uDC9C', '\u0301', '\u200D', '\uFE0F', ' ', '\n', '.')) {
            assertFalse(Integer.toHexString(other.code), speech.echoLetter(other, LetterEcho))
        }
        assertEquals(7, session.spoken.size)
    }

    // ---- the voice is checked again during a session (WP-C07 security review, LOW 4) ----

    @Test
    fun aVoiceThatNowNeedsTheNetworkIsReplacedBeforeReadAloud() = runTest {
        platform.voices = listOf(Voices.EnUsLocal, Voices.EnGbLocal)
        platform.defaultVoice = Voices.EnUsLocal
        val speech = speech()
        assertTrue(speech.read("one", Reading()))
        val session = engineUp()
        assertEquals(Voices.EnUsLocal, session.voice)

        // The engine now offers the voice of that name as a network voice.
        platform.voices = listOf(Voices.EnUsLocal.copy(requiresNetwork = true), Voices.EnGbLocal)
        assertTrue(speech.read("two", Reading()))
        assertEquals(listOf(Voices.EnUsLocal, Voices.EnGbLocal), session.spokenWith)
        assertFalse("the session goes on, with an offline voice", session.isShutdown)
        assertEquals(Ready, speech.availability.value)
    }

    @Test
    fun aVoiceThatIsNoLongerInstalledOrListedIsReplacedBeforeReadAloud() = runTest {
        platform.voices = listOf(Voices.EnUsLocal, Voices.EnGbLocal)
        platform.defaultVoice = Voices.EnUsLocal
        val speech = speech()
        speech.read("one", Reading())
        val session = engineUp()
        // The voice data was removed: the engine marks the voice "not installed" (speaking with it would download it).
        platform.voices = listOf(Voices.EnUsLocal.copy(features = Voices.EnUsNotInstalled.features), Voices.EnGbLocal)
        assertTrue(speech.read("two", Reading()))
        assertEquals(Voices.EnGbLocal, session.voice)
        // Then the engine no longer lists that voice at all.
        platform.voices = listOf(Voices.EnUsLocal)
        assertTrue(speech.read("three", Reading()))
        assertEquals(listOf(Voices.EnUsLocal, Voices.EnGbLocal, Voices.EnUsLocal), session.spokenWith)
    }

    @Test
    fun aVoiceInTheWrongLanguageIsReplacedBeforeReadAloud() = runTest {
        platform.voices = listOf(Voices.EnUsLocal, Voices.FrFrLocal)
        val speech = speech()
        speech.read("one", Reading())
        val session = engineUp()
        assertEquals(Voices.EnUsLocal, session.voice)
        // The app's strings are French now (the device language changed while the session was open).
        platform.locales = VoiceLocales(Locale.FRENCH, listOf(Locale.FRANCE))
        assertTrue(speech.read("deux", Reading()))
        assertEquals(listOf(Voices.EnUsLocal, Voices.FrFrLocal), session.spokenWith)
    }

    @Test
    fun whenNoOfflineVoiceIsLeftTheSessionIsDroppedAndNothingIsRead() = runTest {
        val speech = speech()
        speech.read("one", Reading())
        val session = engineUp()
        platform.voices = listOf(Voices.EnUsNetwork, Voices.EnUsLocal.copy(requiresNetwork = true))
        val reading = Reading()
        assertFalse(speech.read("two", reading))
        assertTrue(session.isShutdown)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
        assertTrue("a refused call calls nothing back", reading.outcomes.isEmpty())
        assertEquals(Unknown, speech.availability.value)

        // The next need starts a new session, which finds no offline voice: silence, and the parent hint.
        assertTrue(speech.read("three", reading))
        engineUp()
        assertEquals(NoOfflineVoice, speech.availability.value)
        assertEquals(listOf(SpeechOutcome.Failed), reading.outcomes)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
    }

    @Test
    fun anEngineThatNoLongerListsItsVoicesIsDroppedBeforeReadAloud() = runTest {
        val speech = speech()
        speech.read("one", Reading())
        val session = engineUp()
        platform.voices = null // the engine does not answer
        assertFalse(speech.read("two", Reading()))
        assertTrue(session.isShutdown)
        assertEquals(listOf("one"), platform.spoken.map { it.text })
    }

    @Test
    fun aVoiceThatCannotBeSetAgainDropsTheSession() = runTest {
        platform.voices = listOf(Voices.EnUsLocal, Voices.EnGbLocal)
        platform.defaultVoice = Voices.EnUsLocal
        val speech = speech()
        speech.read("one", Reading())
        val session = engineUp()
        platform.voices = listOf(Voices.EnGbLocal)
        session.setVoiceResult = false
        assertFalse(speech.read("two", Reading()))
        assertTrue(session.isShutdown)
        assertEquals(listOf(Voices.EnUsLocal), session.spokenWith)
    }

    @Test
    fun readAloudAlwaysAsksForTheVoicesAndAutomaticSpeechOnlyAfterAPause() = runTest {
        platform.voices = listOf(Voices.EnUsLocal, Voices.EnGbLocal)
        platform.defaultVoice = Voices.EnUsLocal
        val speech = speech()
        assertTrue(speech.read("one", Reading()))
        val session = engineUp()
        assertEquals("once, when the session started (not again for the request that was waiting)", 1, session.voiceListings)
        assertTrue(speech.read("two", Reading()))
        assertTrue(speech.read("cat", Reading(), PictureWords))
        assertEquals("before every requested utterance", 3, session.voiceListings)

        // Automatic speech: not on every keystroke.
        repeat(5) { assertTrue(speech.echoLetter('a', LetterEcho)) }
        assertTrue(speech.speakLabel("Stamps"))
        assertEquals(3, session.voiceListings)

        // The voice changes while the session is in use: automatic speech notices after VOICE_CHECK_MILLIS.
        platform.voices = listOf(Voices.EnUsLocal.copy(requiresNetwork = true), Voices.EnGbLocal)
        advanceTimeBy(KidSpeech.VOICE_CHECK_MILLIS - 1)
        assertTrue(speech.echoLetter('b', LetterEcho))
        assertEquals("inside the window the last answer stands", Voices.EnUsLocal, session.spokenWith.last())
        assertEquals(3, session.voiceListings)
        advanceTimeBy(1)
        assertTrue(speech.echoLetter('c', LetterEcho))
        assertEquals(4, session.voiceListings)
        assertEquals("a session used again after a pause speaks with a voice that is still offline", Voices.EnGbLocal, session.spokenWith.last())
        assertTrue(speech.echoLetter('d', LetterEcho))
        assertEquals("and that answer stands again", 4, session.voiceListings)
    }

    // ---- the engine check is kept for a second (WP-C07 security review, NIT) ----

    @Test
    fun theEngineIsAskedAboutAtMostOnceASecond() = runTest {
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        assertEquals("when the session started", 1, platform.engineChecks)

        // Fast typing: a letter every 100 ms for 0.9 s, then a label and a read-aloud at 999 ms.
        repeat(9) {
            advanceTimeBy(100)
            assertTrue(speech.echoLetter('b', LetterEcho))
        }
        advanceTimeBy(99)
        assertTrue(speech.speakLabel("Stamps"))
        assertTrue(speech.read("Hello", Reading()))
        assertEquals("no binder calls for every keystroke", 1, platform.engineChecks)

        advanceTimeBy(1)
        assertTrue(speech.echoLetter('c', LetterEcho))
        assertEquals("after one second it is asked again", 2, platform.engineChecks)
        assertTrue(speech.echoLetter('d', LetterEcho))
        assertEquals("and that answer is kept for the next second", 2, platform.engineChecks)
        assertEquals(14, session.spoken.size)
    }

    @Test
    fun anEngineReplacedInsideTheSecondIsNoticedByTheFirstUtteranceAfterIt() = runTest {
        val speech = speech()
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        advanceTimeBy(400)
        platform.update(Engines.Google.packageName)
        advanceTimeBy(KidSpeech.ENGINE_CHECK_MILLIS - 401)
        assertTrue("999 ms after the last check the kept answer still stands", speech.echoLetter('b', LetterEcho))
        advanceTimeBy(1)
        assertFalse("one second after it the engine is asked about again, and refused", speech.echoLetter('c', LetterEcho))
        assertTrue(session.isShutdown)
        assertEquals(listOf("a", "b"), platform.spoken.map { it.text })
        assertEquals(2, platform.engineChecks)

        // A "no" is never kept: the next need lists the engines afresh and checks the new session.
        assertTrue(speech.echoLetter('d', LetterEcho))
        engineUp()
        assertEquals(3, platform.engineChecks)
        assertEquals(listOf("a", "b", "d"), platform.spoken.map { it.text })
    }

    @Test
    fun aClockThatGoesBackwardsMakesTheEngineBeAskedAboutAgain() = runTest {
        var now = 50_000L
        val speech = speech(clock = { now })
        assertTrue(speech.echoLetter('a', LetterEcho))
        val session = engineUp()
        now = 50_500L
        assertTrue(speech.echoLetter('b', LetterEcho))
        assertEquals(1, platform.engineChecks)
        assertEquals(1, session.voiceListings)
        now = 10_000L // an answer "from the future" is not kept
        assertTrue(speech.echoLetter('c', LetterEcho))
        assertEquals(2, platform.engineChecks)
        assertEquals(2, session.voiceListings)
    }
}
