package studio.catdad.jr.core.speech

import android.speech.tts.TextToSpeech
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.features.CommonFeatureGroups
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.presetDefaults
import studio.catdad.jr.core.testing.FakeFeatureFlags
import java.util.Locale

/** NotePad's kinds of speech flags (03 §4.1), as a test registry has them, plus a flag that is not about speech. */
internal object SpeechTestFeatures {
    /** Automatic: needs `common.sounds`, like `note.letter_echo`. */
    val LetterEcho: FeatureKey = key("note.letter_echo", requires = setOf(CommonFeatures.Sounds))

    /** Requested, like `note.read_aloud`. */
    val ReadAloud: FeatureKey = key("note.read_aloud")

    /** Requested, like `note.picture_words`. */
    val PictureWords: FeatureKey = key("note.picture_words")

    /** Not a speech feature. */
    val Stickers: FeatureKey = key("note.stickers")

    val registry: FeatureRegistry = FeatureRegistry.build {
        common(CommonFeatures.SpokenLabels)
        common(CommonFeatures.Sounds)
        feature(LetterEcho)
        feature(ReadAloud)
        feature(PictureWords)
        feature(Stickers)
    }

    /** NotePad's speech features. */
    val notePad: SpeechFeatures = SpeechFeatures(automatic = setOf(LetterEcho), requested = setOf(ReadAloud, PictureWords))

    /** Every flag on. */
    fun allOn(): FakeFeatureFlags = FakeFeatureFlags.allOn(registry)

    /** Every flag on except [off] (and what needs them). */
    fun allOnExcept(vararg off: FeatureKey): FakeFeatureFlags = allOn().apply {
        off.forEach { setNow(it, false) }
        applyNow()
    }

    private fun key(id: String, requires: Set<FeatureKey> = emptySet()): FeatureKey = FeatureKey(
        id = id,
        title = CommonFeatures.Sounds.title,
        description = CommonFeatures.Sounds.description,
        group = CommonFeatureGroups.Words,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
        requires = requires,
    )
}

/** Changes [key] and applies it at once, as when a parent session ends. */
internal fun FakeFeatureFlags.switch(key: FeatureKey, enabled: Boolean) {
    setNow(key, enabled)
    applyNow()
}

/**
 * The kid mute and `common.sounds`, as `KidSounds` answers them. Setting [allowed] changes the answer silently (the
 * gate is then only asked when speech starts); [mute] also signals the change, as `KidSounds` does when the child
 * presses the mute button.
 */
internal class FakeGate(var allowed: Boolean = true) : AutomaticSpeechGate {
    private val signal = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    override fun isAutomaticSpeechAllowed(): Boolean = allowed

    override val changes: Flow<Unit> get() = signal

    fun mute(muted: Boolean) {
        allowed = !muted
        check(signal.tryEmit(Unit))
    }
}

/** A lifecycle owner for calling the observer methods directly. */
internal object TestOwner : LifecycleOwner {
    override val lifecycle: Lifecycle get() = throw UnsupportedOperationException("not used")
}

internal object Engines {
    val Google = TtsEngine("com.google.android.tts", versionCode = 1, lastUpdateTime = 100)
    val Samsung = TtsEngine("com.samsung.SMT", versionCode = 1, lastUpdateTime = 100)
}

internal object Voices {
    val EnUsLocal = voice("en-us-x-local", Locale.US)
    val EnGbLocal = voice("en-gb-x-local", Locale.UK)
    val EnUsNetwork = voice("en-us-x-network", Locale.US, network = true)
    val EnUsNotInstalled = voice("en-us-x-pending", Locale.US, features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
    /** Offline by its flag, but it advertises the (deprecated) network-synthesis feature. */
    @Suppress("DEPRECATION")
    val EnUsNetworkSynthesis = voice("en-us-x-hybrid", Locale.US, features = setOf(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS))
    val FrFrLocal = voice("fr-fr-x-local", Locale.FRANCE)

    fun voice(
        name: String,
        locale: Locale,
        quality: Int = 400,
        latency: Int = 200,
        network: Boolean = false,
        features: Set<String> = emptySet(),
    ): VoiceInfo = VoiceInfo(name, locale, quality, latency, network, features)
}

/** One call to [TtsSession.speak]. */
internal data class Spoken(val text: String, val verbatim: Boolean, val id: String, val kind: SpeechKind, val rate: Float)

/**
 * A [TtsPlatform] for the engine's logic: it lists [engines], opens [FakeTtsSession]s that offer [voices] (as they
 * are when asked), and counts what it was asked. Nothing happens on its own: a test plays the engine's part (init,
 * ranges, done). It throws if a session is opened while [defaultIsDownloaded] or [defaultIsUnreadable].
 */
internal class FakeTtsPlatform(var engines: List<TtsEngine> = listOf(Engines.Google)) : TtsPlatform {
    override var maxInputLength: Int = 4000
    var locales = VoiceLocales(Locale.ENGLISH, listOf(Locale.US))
    var voices: List<VoiceInfo>? = listOf(Voices.EnUsLocal)
    var defaultVoice: VoiceInfo? = null

    /** The user's default engine (the system setting) is a downloaded one. */
    var defaultIsDownloaded = false

    /** The system refuses to say which engine is the user's default. */
    var defaultIsUnreadable = false

    /** How often the engines were listed ([engines]). */
    var listings = 0
        private set

    /** How often [isUnchanged] was asked: two binder calls each on the real platform. */
    var engineChecks = 0
        private set
    val sessions = ArrayList<FakeTtsSession>()

    /** The session opened last. */
    val last: FakeTtsSession get() = sessions.last()

    /** Everything spoken, in every session. */
    val spoken: List<Spoken> get() = sessions.flatMap { it.spoken }

    /** The engine of [packageName] is updated (a new version from the store): what was listed before is stale. */
    fun update(packageName: String) {
        engines = engines.map { if (it.packageName == packageName) it.copy(lastUpdateTime = it.lastUpdateTime + 1) else it }
    }

    override fun engines(): EngineListing {
        listings++
        return EngineListing(engines, defaultIsDownloaded, defaultIsUnreadable)
    }

    override fun isUnchanged(engine: TtsEngine): Boolean {
        engineChecks++
        return !defaultIsUnreadable && !defaultIsDownloaded && engine in engines
    }

    override fun open(engine: TtsEngine, callbacks: TtsCallbacks): TtsSession {
        check(!defaultIsDownloaded) { "a session was opened while a downloaded engine is the default" }
        check(!defaultIsUnreadable) { "a session was opened while the default engine could not be read" }
        check(engine in engines) { "not a listed system engine" }
        return FakeTtsSession(engine, callbacks, this).also { sessions += it }
    }

    override fun voiceLocales(): VoiceLocales = locales
}

/**
 * A session that records what it is asked, and refuses what the real engine would make dangerous. Its voices are the
 * platform's, as they are when it is asked: a test changes them to play an engine whose voices change.
 */
internal class FakeTtsSession(
    val engine: TtsEngine,
    private val callbacks: TtsCallbacks,
    private val platform: FakeTtsPlatform,
) : TtsSession {
    val spoken = ArrayList<Spoken>()

    /** The voice each utterance of [spoken] was spoken with. */
    val spokenWith = ArrayList<VoiceInfo>()
    var voice: VoiceInfo? = null
        private set

    /** How often the voices were listed ([voices]): a large binder call on the real platform. */
    var voiceListings = 0
        private set
    var stops = 0
        private set
    var isShutdown = false
        private set
    var speakResult = true
    var stopResult = true
    var setVoiceResult = true

    /** The id of the last utterance. */
    val lastId: String get() = spoken.last().id

    override fun voices(): List<VoiceInfo>? {
        check(!isShutdown) { "asked a shut-down session" }
        voiceListings++
        return platform.voices
    }

    override fun defaultVoice(): VoiceInfo? = platform.defaultVoice

    override fun setVoice(voice: VoiceInfo): Boolean {
        check(!isShutdown) { "set a voice on a shut-down session" }
        check(platform.voices.orEmpty().contains(voice)) { "not one of the engine's voices" }
        if (setVoiceResult) this.voice = voice
        return setVoiceResult
    }

    override fun speak(text: String, verbatim: Boolean, utteranceId: String, kind: SpeechKind, rate: Float): Boolean {
        check(!isShutdown) { "spoke on a shut-down session" }
        val voice = checkNotNull(voice) { "spoke before a voice was set" }
        if (!speakResult) return false
        spoken += Spoken(text, verbatim, utteranceId, kind, rate)
        spokenWith += voice
        return true
    }

    override fun stop(): Boolean {
        stops++
        return stopResult
    }

    override fun shutdown() {
        isShutdown = true
    }

    // The engine's side.
    fun init(success: Boolean = true) = callbacks.onInit(success)

    fun range(id: String, start: Int, end: Int) = callbacks.onRange(id, start, end)

    fun done(id: String = lastId) = callbacks.onDone(id)

    fun error(id: String = lastId) = callbacks.onError(id)

    fun stopped(id: String = lastId) = callbacks.onStop(id)
}
