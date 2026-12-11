package studio.catdad.jr.core.speech

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TtsSpan
import java.util.Locale

/**
 * The real [TtsPlatform]: the only code in the app that touches `TextToSpeech` and asks the package manager about
 * engines.
 *
 * **Engines.** `TextToSpeech.getEngines()` is an instance method, and creating the instance already binds an engine,
 * so the engines are listed the way it lists them (`TtsEngines.getEngines`: `queryIntentServices` for
 * `android.intent.action.TTS_SERVICE`, `MATCH_DEFAULT_ONLY`). That query needs package visibility, which the
 * library manifest's `<queries>` element gives for exactly the TTS services (no `QUERY_ALL_PACKAGES`).
 *
 * **Which engine answers.** `TextToSpeech(context, listener, enginePackage)` is asked for one engine but may bind
 * another: its public constructors always allow a fallback (the constructor without one is hidden). If the package is
 * not an installed engine at that moment, **or if binding it fails although it is installed** (it crashed, it is
 * frozen, it is being updated), `TextToSpeech` binds the user's default engine instead
 * (`Settings.Secure.TTS_DEFAULT_SYNTH`, if it names an installed engine: a downloaded one too); failing that, the
 * highest-ranked engine, which it takes from the system image only. A call that fails with a `RemoteException`
 * reconnects the same way. No public API says which engine is bound.
 *
 * So no `TextToSpeech` is created at all while the user's default engine is a downloaded one
 * ([EngineSelection.isDownloadedDefault]; [KidSpeech] then reports [SpeechAvailability.NonSystemDefault]): every
 * engine that the fallback can still reach is part of the system image. Nor is one created while the system refuses
 * to say which engine is the default ([EngineListing.defaultIsUnreadable]; [SpeechAvailability.Failed]): a default
 * that is not known is not taken for a safe one. The engines and the default are read
 * immediately before the constructor ([engines]); [KidSpeech] checks both again when the session has started and
 * before utterances ([isUnchanged]); and any failed call makes [KidSpeech] shut the session down (a reconnect is
 * never used). The reconnect's onInit is not delivered again (`dispatchOnInit` clears the listener), so a failed call
 * is the signal. What this does not cover is listed in docs/build/README.md §3.7 ("Not covered").
 *
 * **Parameters.** Nothing is ever put in the `speak` params (null): no `KEY_FEATURE_NETWORK_SYNTHESIS`, no other
 * feature. `setLanguage` is never called (it would pick the engine's voice for the locale, possibly a network voice);
 * the voice is set with `setVoice` before anything is spoken. Text is never logged.
 */
internal class AndroidTtsPlatform(context: Context) : TtsPlatform {
    private val app: Context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    override val maxInputLength: Int get() = TextToSpeech.getMaxSpeechInputLength()

    override fun engines(): EngineListing {
        val services = ttsServices()
        val default = defaultEngine()
        return EngineListing(
            system = EngineSelection.systemEngines(services, default.packageName).mapNotNull(::describe),
            defaultIsDownloaded = EngineSelection.isDownloadedDefault(services, default.packageName),
            defaultIsUnreadable = !default.readable,
        )
    }

    override fun isUnchanged(engine: TtsEngine): Boolean {
        val services = ttsServices()
        val default = defaultEngine()
        return default.readable &&
            !EngineSelection.isDownloadedDefault(services, default.packageName) &&
            engine.packageName in EngineSelection.systemEngines(services, default.packageName) &&
            describe(engine.packageName) == engine
    }

    override fun open(engine: TtsEngine, callbacks: TtsCallbacks): TtsSession = AndroidTtsSession(app, engine.packageName, callbacks, main)

    override fun voiceLocales(): VoiceLocales {
        val resources = app.resources
        val device = resources.configuration.locales
        return VoiceLocales(
            text = Locale.forLanguageTag(resources.getString(R.string.speech_text_language)),
            device = List(device.size()) { device[it] },
        )
    }

    /** Every resolved TTS service, as `TextToSpeech` resolves engines. */
    private fun ttsServices(): List<EngineService> {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val resolved = app.packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        return resolved.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            EngineService(service.packageName, info.priority, service.applicationInfo?.flags ?: 0)
        }
    }

    /**
     * The user's default engine (`Settings.Secure.TTS_DEFAULT_SYNTH`; AOSP lets every app read it). A read that the
     * system refuses (a `SecurityException`) is not taken for "no default": `TextToSpeech` reads the setting itself
     * when it falls back (`TtsEngines.getDefaultEngine`), and what that read gives is not known here. The default
     * then counts as unreadable, and no engine is opened (WP-C07 re-review).
     */
    private fun defaultEngine(): DefaultEngine =
        try {
            DefaultEngine(Settings.Secure.getString(app.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH), readable = true)
        } catch (_: SecurityException) {
            DefaultEngine(packageName = null, readable = false)
        }

    /** [packageName]: the setting's value, null when it is not set. [readable]: false when the system refused the read. */
    private class DefaultEngine(val packageName: String?, val readable: Boolean)

    private fun describe(packageName: String): TtsEngine? =
        try {
            val info = app.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            TtsEngine(packageName, info.longVersionCode, info.lastUpdateTime)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
}

/** One `TextToSpeech` that asks for one engine package. Its callbacks are posted to the main thread, in order. */
internal class AndroidTtsSession(
    context: Context,
    enginePackage: String,
    private val callbacks: TtsCallbacks,
    private val main: Handler,
) : TtsSession {
    /** The engine's own `Voice` objects, by name, for [setVoice]. */
    private val voicesByName = HashMap<String, Voice>()

    // The listener may run inside the constructor (when it fails at once): posting keeps every callback out of it.
    private val tts = TextToSpeech(context, { status -> main.post { callbacks.onInit(status == TextToSpeech.SUCCESS) } }, enginePackage)

    init {
        tts.setOnUtteranceProgressListener(Progress())
    }

    override fun voices(): List<VoiceInfo>? {
        val voices = tts.voices ?: return null
        voicesByName.clear()
        return voices.map { voice ->
            voicesByName[voice.name] = voice
            voice.toInfo()
        }
    }

    override fun defaultVoice(): VoiceInfo? = tts.defaultVoice?.toInfo()

    override fun setVoice(voice: VoiceInfo): Boolean {
        val engineVoice = voicesByName[voice.name] ?: return false
        return tts.setVoice(engineVoice) == TextToSpeech.SUCCESS
    }

    override fun speak(text: String, verbatim: Boolean, utteranceId: String, kind: SpeechKind, rate: Float): Boolean {
        if (tts.setSpeechRate(rate) != TextToSpeech.SUCCESS) return false
        if (tts.setAudioAttributes(audioAttributes(kind)) != TextToSpeech.SUCCESS) return false
        val spoken: CharSequence = if (verbatim) verbatim(text) else text
        return tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, utteranceId) == TextToSpeech.SUCCESS
    }

    override fun stop(): Boolean = tts.stop() == TextToSpeech.SUCCESS

    override fun shutdown() = tts.shutdown()

    /** Posts each engine callback (binder threads) to the main thread, in the order the engine sent them. */
    private inner class Progress : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            val id = utteranceId ?: return
            main.post { callbacks.onDone(id) }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            val id = utteranceId ?: return
            main.post { callbacks.onError(id) }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            val id = utteranceId ?: return
            main.post { callbacks.onStop(id) }
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            val id = utteranceId ?: return
            main.post { callbacks.onRange(id, start, end) }
        }
    }

    internal companion object {
        /**
         * The audio attributes of each kind of speech (docs/build/README.md §3.7). Automatic speech is a sound of the
         * kid UI, like the kit's clips: `USAGE_ASSISTANCE_SONIFICATION`, so it follows the same volume and is
         * silent when the device is. Speech the child asked for is content: `USAGE_MEDIA`, the media volume (the
         * volume keys' default in an app), like a video. Both are speech (`CONTENT_TYPE_SPEECH`).
         */
        fun audioAttributes(kind: SpeechKind): AudioAttributes = AudioAttributes.Builder()
            .setUsage(
                when (kind) {
                    SpeechKind.Automatic -> AudioAttributes.USAGE_ASSISTANCE_SONIFICATION
                    SpeechKind.Requested -> AudioAttributes.USAGE_MEDIA
                },
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        /** [text] to be read character by character (`TtsSpan.TYPE_VERBATIM`): a letter's name, not a word. */
        fun verbatim(text: String): CharSequence = SpannableString(text).apply {
            setSpan(TtsSpan.VerbatimBuilder(text).build(), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun Voice.toInfo() = VoiceInfo(
            name = name,
            locale = locale,
            quality = quality,
            latency = latency,
            requiresNetwork = isNetworkConnectionRequired,
            features = features.orEmpty(),
        )
    }
}
