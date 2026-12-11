package studio.catdad.jr.core.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import studio.catdad.jr.core.features.FeatureKey

/**
 * Offline text-to-speech for the kid UI (00-shared-platform §5.4, §13 WP-C07): spoken labels, letter echo and
 * read-aloud with word ranges. The app's implementation is [KidSpeech]; [NoSpeech] never speaks; tests fake this
 * interface.
 *
 * **The sound rule (00 §5.4).**
 * - *Automatic speech* (the child did not ask for it): [speakLabel] (`common.spoken_labels`) and [echoLetter] (the
 *   app's letter-echo flag). It needs its flag on **and** the `AutomaticSpeechGate` of `:core:designsystem`
 *   (`KidSounds`): the kid mute or `common.sounds` off silences it.
 * - *Requested speech* (the child asked: a read-aloud button, a picture word): [readAloud]. It needs only its own flag
 *   and plays while muted.
 *
 * Every flag passed in must be one the app declared in [SpeechFeatures], of the right kind; anything else is refused
 * (fail closed). A call that is refused returns false and does nothing at all: in particular it never starts the
 * text-to-speech engine. All calls are for the main thread; see [KidSpeech].
 *
 * **Queue policy.** One utterance at a time: new speech of any kind interrupts what is playing (`QUEUE_FLUSH`), so a
 * label is never stuck behind a long read-aloud. [stop] ends everything.
 *
 * **What is spoken is never logged or kept.** Text goes to the system engine and nowhere else; utterance ids are a
 * counter and carry no text.
 */
interface SpeechEngine {

    /**
     * What speech can do right now: for the parent area's hint (WP-C08, [SpeechAvailability.needsParentHint]) and for
     * a kid UI that shows a "sleeping speaker".
     */
    val availability: StateFlow<SpeechAvailability>

    /**
     * Speaks [text], the name of an icon, a colour, a menu item, on long-press. Automatic: only while
     * `common.spoken_labels` is on and automatic speech is allowed (not muted, `common.sounds` on). It stops at once
     * when that changes while it is being spoken: the child mutes, or the flag or `common.sounds` is turned off.
     *
     * A label is a name: at most [MAX_LABEL_LENGTH] characters. A longer text is **refused, not cut**: half a name is
     * another name, and anything longer is not a label (a text the child asked to hear goes through [readAloud]).
     *
     * @return true if it will be spoken; false if it was refused (flag off, muted, blank or too long, no voice, app not
     *   in the foreground, not on the main thread).
     */
    fun speakLabel(text: String): Boolean

    /**
     * Speaks one typed letter or digit (NotePad's letter echo). Automatic: only while [flag], one of the app's
     * [SpeechFeatures.automatic] flags, is on and automatic speech is allowed. Anything but a letter or a digit is
     * refused.
     *
     * One [Char] is all it ever speaks: at most one character of what the child types reaches the engine per call,
     * never a word. (A letter outside the Basic Multilingual Plane, or one written with a combining mark, does not fit
     * a `Char` and is not echoed.)
     */
    fun echoLetter(letter: Char, flag: FeatureKey): Boolean

    /**
     * Reads [text] aloud because the child asked for it. Requested: only [flag], one of the app's
     * [SpeechFeatures.requested] flags, governs it; it plays while muted.
     *
     * [onWord] gets the range of [text] being spoken, as the engine reports it, in order (a range that starts at or
     * before the previous one is dropped), on the main thread. Engines that report no timing never call it.
     * [onDone] is called exactly once, on the main thread, for every call that returned true: [SpeechOutcome.Completed],
     * [SpeechOutcome.Stopped] ([stop], newer speech, the app going to the background, the flag turned off) or
     * [SpeechOutcome.Failed]. A refused call (false) calls neither.
     *
     * [text] must not be longer than the engine accepts (4,000 characters on Android): split long text first, as
     * NotePad's read-aloud does (03 §6.7).
     */
    fun readAloud(
        text: String,
        flag: FeatureKey,
        onWord: (IntRange) -> Unit = {},
        onDone: (SpeechOutcome) -> Unit = {},
    ): Boolean

    /** Stops what is being spoken and drops anything waiting. A read-aloud in progress ends with [SpeechOutcome.Stopped]. */
    fun stop()

    /**
     * Sets the speaking rate for everything spoken from now on, clamped to [MIN_RATE]..[MAX_RATE] (1.0 is the
     * engine's normal rate; a non-number gives [DEFAULT_RATE]). Returns the rate that applies.
     */
    fun setRate(rate: Float): Float

    /**
     * Checks now whether speech works, so the parent area can show its hint (WP-C08) or a "check again" button can
     * work after the parent installed a voice. It starts the engine (that is a need, like speaking) only if something
     * could be spoken now: a requested-speech feature is on, or an automatic one that the sound rule allows (its flag,
     * `common.sounds`, the kid mute). Otherwise nothing starts and [availability] stays as it is. The result arrives in
     * [availability].
     */
    fun checkAvailability()

    companion object {
        /** The slowest rate: NotePad's slowest read-aloud speed (03 §4.3: 0.6×–1.2×). */
        const val MIN_RATE: Float = 0.6f

        /** The fastest rate a young child still follows. */
        const val MAX_RATE: Float = 1.2f

        /** The engine's normal rate. */
        const val DEFAULT_RATE: Float = 1.0f

        /**
         * The longest text [speakLabel] speaks, in characters as `String.length` counts them (UTF-16 units): room
         * for a name or a short sentence in any language, and no more. The kid mute and the flags are also enforced
         * while a label is being spoken, so this bounds what an automatic utterance can be, not how long a muted one
         * keeps playing.
         */
        const val MAX_LABEL_LENGTH: Int = 200

        /** [rate] clamped to the kid-friendly range; NaN gives [DEFAULT_RATE]. */
        fun clampRate(rate: Float): Float = if (rate.isNaN()) DEFAULT_RATE else rate.coerceIn(MIN_RATE, MAX_RATE)
    }
}

/** What [SpeechEngine] can do right now. */
enum class SpeechAvailability {
    /** Every speech feature of the app is off: no text-to-speech engine exists, and none will be started. */
    Off,

    /** Speech is on, but nothing has needed it yet, so the engine has not been started (it is started lazily). */
    Unknown,

    /** The engine is starting (usually well under a second). */
    Starting,

    /** A system text-to-speech engine with an offline voice for the app's language. */
    Ready,

    /** No text-to-speech engine that is part of the system is installed and enabled. Speech stays silent. */
    NoEngine,

    /**
     * The system engine has no installed voice for the app's language that works without the network. Network voices
     * are never used, so speech stays silent until the parent installs an offline voice in the system settings.
     */
    NoOfflineVoice,

    /**
     * The system engine did not start, or stopped working, or the system did not say which engine is its default (then
     * none is started). It is tried again the next time the app comes to the front.
     */
    Failed,

    /**
     * A system engine is installed, but the default engine in the system settings is one that someone installed (a
     * downloaded engine). Android may hand speech to the default engine whenever the engine an app asks for does not
     * answer, and it does not tell the app. So nothing is spoken, and no text-to-speech engine is started at all,
     * until the parent makes a built-in engine the default. The hint for the parent area is
     * `R.string.speech_hint_non_system_default`.
     */
    NonSystemDefault,
    ;

    /** True when the parent area should explain how to make speech work (00 §13 WP-C07: "the parent area shows a hint"). */
    val needsParentHint: Boolean get() = this == NoEngine || this == NoOfflineVoice || this == Failed || this == NonSystemDefault
}

/** How a [SpeechEngine.readAloud] ended. */
enum class SpeechOutcome {
    /** The whole text was spoken. */
    Completed,

    /** It was stopped: [SpeechEngine.stop], newer speech, the app left the foreground, or its flag was turned off. */
    Stopped,

    /** The engine failed, or speech turned out to be unavailable ([SpeechEngine.availability] says why). */
    Failed,
}

/** A [SpeechEngine] that never speaks: the default outside `ProvideSpeech`, previews, screenshots (fail-safe: silent). */
object NoSpeech : SpeechEngine {
    override val availability: StateFlow<SpeechAvailability> = MutableStateFlow(SpeechAvailability.Off).asStateFlow()

    override fun speakLabel(text: String): Boolean = false

    override fun echoLetter(letter: Char, flag: FeatureKey): Boolean = false

    override fun readAloud(text: String, flag: FeatureKey, onWord: (IntRange) -> Unit, onDone: (SpeechOutcome) -> Unit): Boolean = false

    override fun stop() = Unit

    override fun setRate(rate: Float): Float = SpeechEngine.clampRate(rate)

    override fun checkAvailability() = Unit
}
