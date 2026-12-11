package studio.catdad.jr.core.speech

import java.util.Locale

/**
 * The text-to-speech platform as [KidSpeech] sees it. [AndroidTtsPlatform] is the real one (the only code that
 * touches `TextToSpeech` and the package manager); tests use a fake. Every method runs on the main thread.
 */
internal interface TtsPlatform {

    /** The longest text one utterance may have (`TextToSpeech.getMaxSpeechInputLength()`). */
    val maxInputLength: Int

    /** The installed text-to-speech engines right now: the ones that may speak, and whether any may be opened at all. */
    fun engines(): EngineListing

    /**
     * True if [engine] is still installed, still a system engine with one TTS service, and not updated since listed,
     * and the user's default engine can still be read and is still not a downloaded one
     * ([EngineListing.defaultIsDownloaded], [EngineListing.defaultIsUnreadable]).
     */
    fun isUnchanged(engine: TtsEngine): Boolean

    /**
     * Starts a session that asks for [engine], one of [EngineListing.system]. Never call it while
     * [EngineListing.defaultIsDownloaded] or [EngineListing.defaultIsUnreadable]: see [AndroidTtsPlatform].
     * [callbacks] are called on the main thread, never from inside this call.
     */
    fun open(engine: TtsEngine, callbacks: TtsCallbacks): TtsSession

    /** The language of the app's text and the device's locales, read when a session starts. */
    fun voiceLocales(): VoiceLocales
}

/** One text-to-speech connection. Every method runs on the main thread. */
internal interface TtsSession {
    /** The engine's voices, or null if the engine failed to answer. */
    fun voices(): List<VoiceInfo>?

    /** The engine's default voice (for its default language), or null. Only a preference. */
    fun defaultVoice(): VoiceInfo?

    /** Makes [voice] (one of [voices]) the voice of everything spoken from now on. */
    fun setVoice(voice: VoiceInfo): Boolean

    /**
     * Speaks [text] now, interrupting anything this app is speaking (`QUEUE_FLUSH`). [verbatim]: read it character
     * by character (a letter's name). [utteranceId] is how the callbacks name it; [kind] picks the audio attributes.
     */
    fun speak(text: String, verbatim: Boolean, utteranceId: String, kind: SpeechKind, rate: Float): Boolean

    /** Stops speaking and drops the queue. */
    fun stop(): Boolean

    /** Disconnects from the engine; the session is dead afterwards. */
    fun shutdown()
}

/** What a session reports, always on the main thread. Ids are the utterance ids given to [TtsSession.speak]. */
internal interface TtsCallbacks {
    fun onInit(success: Boolean)

    /** The engine is about to speak [start] (inclusive) to [end] (exclusive) of the utterance's text. */
    fun onRange(utteranceId: String, start: Int, end: Int)

    fun onDone(utteranceId: String)

    fun onError(utteranceId: String)

    /** The engine stopped or dropped the utterance. */
    fun onStop(utteranceId: String)
}

/** A system text-to-speech engine as it was when listed: its package, version and last update. */
internal data class TtsEngine(val packageName: String, val versionCode: Long, val lastUpdateTime: Long)

/**
 * The engines at one moment.
 *
 * [system]: the installed engines that are part of the system image ([EngineSelection]), best first: the user's
 * default engine if it is one of them, then by priority. Empty if there is none.
 *
 * [defaultIsDownloaded]: the user's default engine is an installed engine that is not part of the system image
 * ([EngineSelection.isDownloadedDefault]). Then no session may be opened, not even on a system engine.
 *
 * [defaultIsUnreadable]: the system refused to say which engine is the user's default, so it may be a downloaded
 * one. Then no session may be opened either, and [defaultIsDownloaded] says nothing.
 */
internal data class EngineListing(val system: List<TtsEngine>, val defaultIsDownloaded: Boolean, val defaultIsUnreadable: Boolean)

/** A voice, as `android.speech.tts.Voice` describes it. */
internal data class VoiceInfo(
    val name: String,
    val locale: Locale,
    val quality: Int,
    val latency: Int,
    val requiresNetwork: Boolean,
    val features: Set<String>,
)

/** [text]: the language the app's strings are in. [device]: the device's locales, most preferred first. */
internal data class VoiceLocales(val text: Locale, val device: List<Locale>)

/** Automatic speech (the sound rule's "automatic": labels, letter echo) or speech the child asked for. */
internal enum class SpeechKind { Automatic, Requested }
