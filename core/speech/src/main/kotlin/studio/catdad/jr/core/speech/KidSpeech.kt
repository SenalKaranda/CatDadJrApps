package studio.catdad.jr.core.speech

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureKey

/**
 * The app's [SpeechEngine]: the system's text-to-speech, offline voices only (00-shared-platform §5.4, §13 WP-C07;
 * docs/build/README.md §3.7). Create it with [create].
 *
 * **Lazy.** No `TextToSpeech` exists until a speech feature is on *and* something needs speech: a call that passes
 * the sound rule, or [checkAvailability]. A refused call never starts it. With every speech feature off
 * ([SpeechFeatures]), nothing ever starts it, and turning them all off shuts it down.
 *
 * **Short-lived.** It is shut down when the app leaves the foreground (`onStop`), after [IDLE_TIMEOUT_MILLIS] without
 * speech, and when every speech feature is turned off; the next need starts it again. Nothing is spoken while the app
 * is not in the foreground.
 *
 * **Safe engines and voices only.** Only an engine that is part of the system image is used, never a downloaded one
 * ([EngineSelection]); and while a downloaded engine is the user's default, or the default cannot be read, no engine
 * is started at all, because `TextToSpeech` may fall back to the default ([AndroidTtsPlatform]). Only an installed
 * voice that needs no network speaks, in the app's language ([VoiceSelection]). If there is none, nothing is spoken
 * and [availability] says why.
 * Both are checked again during a session: the engine at most once in [ENGINE_CHECK_MILLIS] (it costs binder calls,
 * and letter echo speaks on every keystroke), the voice before every requested utterance (read-aloud sends the
 * child's own text) and, for automatic speech, when its last check is older than [VOICE_CHECK_MILLIS]. A voice that
 * changed or is gone is replaced by another offline voice; otherwise the session is dropped.
 *
 * **The sound rule holds while speaking.** Automatic speech stops at once when its flag or `common.sounds` is turned
 * off, or the child mutes (`AutomaticSpeechGate.changes`); a label is at most [SpeechEngine.MAX_LABEL_LENGTH]
 * characters and a letter echo one character.
 *
 * Main thread only: a speech call from another thread returns false; [stop], [setRate] and [checkAvailability] are
 * moved to the main thread. Callbacks ([readAloud]'s `onWord` and `onDone`) run on the main thread.
 */
class KidSpeech internal constructor(
    private val flags: FeatureFlags,
    private val gate: AutomaticSpeechGate,
    private val features: SpeechFeatures,
    private val platform: TtsPlatform,
    /** Runs on the main thread: the flag updates and the timers. */
    private val scope: CoroutineScope,
    private val isMainThread: () -> Boolean,
    /** Milliseconds that only go forward (`SystemClock.elapsedRealtime`): how old an engine or voice check is. */
    private val clock: () -> Long,
    private val idleTimeoutMillis: Long = IDLE_TIMEOUT_MILLIS,
    private val startTimeoutMillis: Long = START_TIMEOUT_MILLIS,
) : SpeechEngine, DefaultLifecycleObserver {

    private val state = MutableStateFlow(if (speechPossible()) SpeechAvailability.Unknown else SpeechAvailability.Off)
    override val availability: StateFlow<SpeechAvailability> = state.asStateFlow()

    /** Between onStart and onStop: the app is in the foreground. */
    private var started = false
    private var rate = SpeechEngine.DEFAULT_RATE
    private var lastId = 0L

    /** The engine connection, starting or ready. */
    private var session: Session? = null

    /** A request made while the engine starts; a newer one replaces it. */
    private var pending: Request? = null

    /** What the engine is speaking. */
    private var current: Utterance? = null

    /** A negative result (no engine, no offline voice, failed) stands until the next onStart or [checkAvailability]. */
    private var settled = false
    private var idleJob: Job? = null

    init {
        scope.launch { flags.applied.collect { soundRuleChanged() } }
        // The kid mute, pushed: what is being spoken stops at once. (The gate is also asked before every utterance.)
        scope.launch { gate.changes.collect { soundRuleChanged() } }
    }

    override fun speakLabel(text: String): Boolean = request(
        Request(text, verbatim = false, SpeechKind.Automatic, CommonFeatures.SpokenLabels, NO_WORDS, onDone = null),
        maxLength = SpeechEngine.MAX_LABEL_LENGTH,
    )

    override fun echoLetter(letter: Char, flag: FeatureKey): Boolean {
        if (!letter.isLetterOrDigit() || flag == CommonFeatures.SpokenLabels) return false
        return request(Request(letter.toString(), verbatim = true, SpeechKind.Automatic, flag, NO_WORDS, onDone = null), maxLength = 1)
    }

    override fun readAloud(text: String, flag: FeatureKey, onWord: (IntRange) -> Unit, onDone: (SpeechOutcome) -> Unit): Boolean =
        request(Request(text, verbatim = false, SpeechKind.Requested, flag, onWord, onDone), maxLength = Int.MAX_VALUE)

    override fun stop() {
        if (!isMainThread()) {
            scope.launch { stop() }
            return
        }
        val waiting = pending
        pending = null
        val speaking = current
        current = null
        if (speaking != null) halt(speaking.session)
        waiting?.finish(SpeechOutcome.Stopped)
        speaking?.request?.finish(SpeechOutcome.Stopped)
    }

    override fun setRate(rate: Float): Float {
        val clamped = SpeechEngine.clampRate(rate)
        if (isMainThread()) this.rate = clamped else scope.launch { this@KidSpeech.rate = clamped }
        return clamped
    }

    override fun checkAvailability() {
        if (!isMainThread()) {
            scope.launch { checkAvailability() }
            return
        }
        if (!started || !speechCouldPlayNow()) return
        settled = false
        if (session == null) startSession()
    }

    override fun onStart(owner: LifecycleOwner) {
        started = true
        settled = false
        // A problem found before is checked again at the next need: the parent may have installed a voice meanwhile.
        if (state.value.needsParentHint) state.value = SpeechAvailability.Unknown
    }

    override fun onStop(owner: LifecycleOwner) {
        started = false
        shutDown()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        started = false
        shutDown()
    }

    // ---- requests ----

    /**
     * [maxLength]: the longest text this kind of call speaks (a label, one letter); the engine's own limit applies to
     * all. A longer text is refused whole, never cut.
     */
    private fun request(request: Request, maxLength: Int): Boolean {
        if (!isMainThread() || !started) return false
        if (request.text.isBlank() || request.text.length > minOf(maxLength, platform.maxInputLength)) return false
        if (!isAllowed(request)) return false
        val active = session ?: startSession() ?: return false
        if (!active.ready) {
            val replaced = pending
            pending = request
            replaced?.finish(SpeechOutcome.Stopped)
            return true
        }
        return speakNow(active, request)
    }

    /** The sound rule (00 §5.4), right now: automatic speech needs its flag, `common.sounds` and the gate (mute). */
    private fun isAllowed(request: Request): Boolean = when (request.kind) {
        SpeechKind.Automatic ->
            request.flag in features.automatic && flags.isEnabled(request.flag) &&
                flags.isEnabled(CommonFeatures.Sounds) && gate.isAutomaticSpeechAllowed()
        SpeechKind.Requested -> request.flag in features.requested && flags.isEnabled(request.flag)
    }

    /** True if some speech feature is on (automatic ones only count with `common.sounds` on). */
    private fun speechPossible(): Boolean =
        features.requested.any(flags::isEnabled) ||
            (flags.isEnabled(CommonFeatures.Sounds) && features.automatic.any(flags::isEnabled))

    /**
     * True if something could be spoken right now: a requested-speech feature is on, or an automatic one that the sound
     * rule allows (the kid mute too). While the child has muted an app whose only speech is automatic, nothing starts
     * the engine, not even [checkAvailability] (02-catdad-pixelpad §5.5 and WP-P13: muted, no TTS init).
     */
    private fun speechCouldPlayNow(): Boolean =
        features.requested.any(flags::isEnabled) ||
            (speechPossible() && gate.isAutomaticSpeechAllowed())

    /** [justChecked]: the engine and the voice were checked in this very call (the session has just started). */
    private fun speakNow(active: Session, request: Request, justChecked: Boolean = false): Boolean {
        cancelIdle()
        val interrupted = current
        current = null
        val spoken = if (justChecked || (engineInOrder(active) && voiceInOrder(active, request.kind))) {
            val utterance = Utterance(request, "u${++lastId}", active)
            current = utterance
            active.tts.speak(request.text, request.verbatim, utterance.id, request.kind, rate).also { ok -> if (!ok) current = null }
        } else {
            false
        }
        if (!spoken) discard(active)
        interrupted?.request?.finish(SpeechOutcome.Stopped)
        return spoken
    }

    /**
     * True if the engine is still the system engine it was when the session started, and the user's default engine
     * is still not a downloaded one ([TtsPlatform.isUnchanged]). The platform is asked at most once in
     * [ENGINE_CHECK_MILLIS]: a younger "yes" is taken as it is. A "no" is never kept: it ends the session.
     */
    private fun engineInOrder(active: Session): Boolean {
        val now = clock()
        if (now - active.engineCheckedAt in 0 until ENGINE_CHECK_MILLIS) return true
        if (!platform.isUnchanged(active.engine)) return false
        active.engineCheckedAt = now
        return true
    }

    /**
     * True if the session's voice may still speak: the engine still lists it, unchanged, so it is still installed,
     * still needs no network and still speaks the app's language. The engine is asked before every requested
     * utterance, and for automatic speech when the last answer is older than [VOICE_CHECK_MILLIS]. A voice that
     * changed or is gone is replaced by the offline voice that would be chosen now; if there is none (or the engine
     * does not answer) this is false, and the session is dropped.
     */
    private fun voiceInOrder(active: Session, kind: SpeechKind): Boolean {
        val now = clock()
        if (kind == SpeechKind.Automatic && now - active.voiceCheckedAt in 0 until VOICE_CHECK_MILLIS) return true
        val voices = active.tts.voices() ?: return false
        val locales = platform.voiceLocales()
        val kept = active.voice?.takeIf { it in voices && VoiceSelection.choose(listOf(it), engineDefault = null, locales) == it }
        if (kept == null) {
            val voice = VoiceSelection.choose(voices, active.tts.defaultVoice(), locales) ?: return false
            if (!active.tts.setVoice(voice)) return false
            active.voice = voice
        }
        active.voiceCheckedAt = now
        return true
    }

    /** Stops what [active] is speaking; a failed stop ends the session. */
    private fun halt(active: Session) {
        if (active.closed) return
        if (active.tts.stop()) scheduleIdle() else discard(active)
    }

    // ---- the engine ----

    /**
     * Starts the first system engine not [tried] yet. Null if nothing may be started: then the availability says why
     * (the default engine cannot be read, or is a downloaded one; there is no system engine; [sawNoVoice]: an engine
     * had no offline voice).
     */
    private fun startSession(tried: Set<String> = emptySet(), sawNoVoice: Boolean = false): Session? {
        if (settled) return null
        val listing = platform.engines()
        // While a downloaded engine is the user's default, TextToSpeech could fall back to it: none is created
        // (AndroidTtsPlatform). A default that cannot be read may be a downloaded one: none is created either.
        // Without any system engine the answer is NoEngine: there is nothing built in to choose or to start.
        if (listing.system.isNotEmpty() && (listing.defaultIsUnreadable || listing.defaultIsDownloaded)) {
            settle(if (listing.defaultIsUnreadable) SpeechAvailability.Failed else SpeechAvailability.NonSystemDefault)
            return null
        }
        val engine = listing.system.firstOrNull { it.packageName !in tried }
        if (engine == null) {
            settle(
                when {
                    sawNoVoice -> SpeechAvailability.NoOfflineVoice
                    tried.isEmpty() -> SpeechAvailability.NoEngine
                    else -> SpeechAvailability.Failed
                },
            )
            return null
        }
        val next = Session(engine, tried + engine.packageName, sawNoVoice)
        next.tts = platform.open(engine, next)
        session = next
        state.value = SpeechAvailability.Starting
        next.timeout = scope.launch {
            delay(startTimeoutMillis)
            if (next.isLive && !next.ready) engineStarted(next, success = false)
        }
        return next
    }

    private fun engineStarted(active: Session, success: Boolean) {
        active.timeout?.cancel()
        if (!success || !platform.isUnchanged(active.engine)) return retry(active, noVoice = false)
        // The default voice first: if the engine died there, voices() fails too and the session is dropped.
        val preferred = active.tts.defaultVoice()
        val voices = active.tts.voices() ?: return retry(active, noVoice = false)
        val voice = VoiceSelection.choose(voices, preferred, platform.voiceLocales()) ?: return retry(active, noVoice = true)
        if (!active.tts.setVoice(voice)) return retry(active, noVoice = false)
        active.voice = voice
        val now = clock()
        active.engineCheckedAt = now
        active.voiceCheckedAt = now
        active.ready = true
        settled = false
        state.value = SpeechAvailability.Ready
        val waiting = pending
        pending = null
        when {
            waiting == null -> scheduleIdle()
            !isAllowed(waiting) -> {
                scheduleIdle()
                waiting.finish(SpeechOutcome.Stopped)
            }
            !speakNow(active, waiting, justChecked = true) -> waiting.finish(SpeechOutcome.Failed)
        }
    }

    /** [failed] did not start: try the next system engine, or give up (and fail the waiting request). */
    private fun retry(failed: Session, noVoice: Boolean) {
        close(failed)
        if (startSession(failed.tried, failed.sawNoVoice || noVoice) == null) {
            val waiting = pending
            pending = null
            waiting?.finish(SpeechOutcome.Failed)
        }
    }

    private fun settle(result: SpeechAvailability) {
        settled = true
        state.value = result
    }

    /** Drops [active] after a failed call: it may have reconnected elsewhere. The next need starts a new session. */
    private fun discard(active: Session) {
        close(active)
        if (state.value == SpeechAvailability.Ready) state.value = SpeechAvailability.Unknown
    }

    private fun close(active: Session) {
        if (active.closed) return
        active.closed = true
        active.timeout?.cancel()
        if (session === active) session = null
        active.tts.shutdown()
    }

    /** Stops everything and closes the engine (onStop, every speech feature off). */
    private fun shutDown() {
        cancelIdle()
        val waiting = pending
        pending = null
        val speaking = current
        current = null
        session?.let(::close)
        if (state.value == SpeechAvailability.Starting) state.value = SpeechAvailability.Unknown
        waiting?.finish(SpeechOutcome.Stopped)
        speaking?.request?.finish(SpeechOutcome.Stopped)
    }

    private fun scheduleIdle() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleTimeoutMillis)
            idleJob = null
            if (current == null && pending == null) session?.let(::close)
        }
    }

    private fun cancelIdle() {
        idleJob?.cancel()
        idleJob = null
    }

    /**
     * A flag or the kid mute changed: the sound rule (00 §5.4) is applied again to what is waiting and to what is
     * being spoken. Speech that is no longer allowed stops now; it is not left to finish.
     */
    private fun soundRuleChanged() {
        if (!speechPossible()) {
            settled = false
            state.value = SpeechAvailability.Off
            shutDown()
            return
        }
        if (state.value == SpeechAvailability.Off) state.value = SpeechAvailability.Unknown
        val waiting = pending
        if (waiting != null && !isAllowed(waiting)) pending = null
        val speaking = current?.takeUnless { isAllowed(it.request) }
        if (speaking != null) {
            current = null
            halt(speaking.session)
        }
        if (waiting != null && pending == null) waiting.finish(SpeechOutcome.Stopped)
        speaking?.request?.finish(SpeechOutcome.Stopped)
    }

    // ---- engine callbacks (main thread) ----

    private fun word(active: Session, utteranceId: String, start: Int, end: Int) {
        val utterance = current?.takeIf { it.session === active && it.id == utteranceId } ?: return
        // In order and inside the text: a range that starts at or before the previous one is dropped.
        if (start < 0 || end <= start || end > utterance.request.text.length || start <= utterance.lastStart) return
        utterance.lastStart = start
        utterance.request.onWord(start until end)
    }

    private fun finished(active: Session, utteranceId: String, outcome: SpeechOutcome) {
        val utterance = current?.takeIf { it.session === active && it.id == utteranceId } ?: return
        current = null
        scheduleIdle()
        utterance.request.finish(outcome)
    }

    private fun failed(active: Session, utteranceId: String) {
        val utterance = current?.takeIf { it.session === active && it.id == utteranceId } ?: return
        current = null
        discard(active)
        utterance.request.finish(SpeechOutcome.Failed)
    }

    /** One `TextToSpeech` connection; its callbacks count only while it is the live session. */
    private inner class Session(val engine: TtsEngine, val tried: Set<String>, val sawNoVoice: Boolean) : TtsCallbacks {
        lateinit var tts: TtsSession
        var ready = false
        var closed = false
        var timeout: Job? = null

        /** The voice that was set on [tts]: the only one that speaks in this session. */
        var voice: VoiceInfo? = null

        /** When the engine and the voice were last found in order, by [clock]. Set when the session is ready. */
        var engineCheckedAt = 0L
        var voiceCheckedAt = 0L

        val isLive: Boolean get() = !closed && session === this

        override fun onInit(success: Boolean) {
            if (isLive && !ready) engineStarted(this, success)
        }

        override fun onRange(utteranceId: String, start: Int, end: Int) {
            if (isLive) word(this, utteranceId, start, end)
        }

        override fun onDone(utteranceId: String) {
            if (isLive) finished(this, utteranceId, SpeechOutcome.Completed)
        }

        override fun onError(utteranceId: String) {
            if (isLive) failed(this, utteranceId)
        }

        override fun onStop(utteranceId: String) {
            if (isLive) finished(this, utteranceId, SpeechOutcome.Stopped)
        }
    }

    /** What to say and how; the text is never logged, stored or put in an utterance id. */
    private class Request(
        val text: String,
        val verbatim: Boolean,
        val kind: SpeechKind,
        val flag: FeatureKey,
        val onWord: (IntRange) -> Unit,
        val onDone: ((SpeechOutcome) -> Unit)?,
    ) {
        fun finish(outcome: SpeechOutcome) {
            onDone?.invoke(outcome)
        }
    }

    /** A request being spoken, under a counter id ("u1", "u2", …) that carries no text. */
    private class Utterance(val request: Request, val id: String, val session: Session) {
        var lastStart = -1
    }

    companion object {
        /** The engine is shut down after this long without speech (it starts again when needed). */
        const val IDLE_TIMEOUT_MILLIS: Long = 60_000L

        /** An engine that has not started after this long counts as failed. */
        const val START_TIMEOUT_MILLIS: Long = 10_000L

        /**
         * For this long the answer "the engine is still the system engine it was" is taken as it is, without asking
         * the package manager again (two binder calls): letter echo speaks on every keystroke. An engine that is
         * replaced or a default engine that changes is noticed by the first utterance after this window.
         */
        const val ENGINE_CHECK_MILLIS: Long = 1_000L

        /**
         * Automatic speech (labels, letter echo) asks the engine for its voices again when the voice was last checked
         * this long ago: a session that is used again after a pause, and every ten seconds of one in constant use.
         * (The list of voices is a large binder call, too heavy for every keystroke.) Requested speech (read-aloud,
         * picture words) always asks.
         */
        const val VOICE_CHECK_MILLIS: Long = 10_000L

        private val NO_WORDS: (IntRange) -> Unit = {}

        /**
         * The app's speech. Create one per process, on the main thread (in `Application.onCreate`, next to
         * `KidSounds`), and provide it to the kid UI with [ProvideSpeech] (docs/build/README.md §3.7).
         *
         * - [flags]: the app's `FeatureFlags` (the applied, kid-facing values; all off until loaded).
         * - [automaticSpeechGate]: the app's `KidSounds`: the kid mute and `common.sounds` (00 §5.4).
         * - [features]: the app's speech features (`common.spoken_labels` is always one).
         * - [lifecycle]: when the app is in the foreground. By default the process lifecycle, so a configuration change
         *   (rotation) keeps the engine and the app leaving the foreground shuts it down, as `ParentalControls` does.
         */
        fun create(
            context: Context,
            flags: FeatureFlags,
            automaticSpeechGate: AutomaticSpeechGate,
            features: SpeechFeatures = SpeechFeatures(),
            lifecycle: Lifecycle = ProcessLifecycleOwner.get().lifecycle,
        ): KidSpeech {
            val speech = KidSpeech(
                flags = flags,
                gate = automaticSpeechGate,
                features = features,
                platform = AndroidTtsPlatform(context),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                isMainThread = { Looper.getMainLooper().isCurrentThread },
                clock = SystemClock::elapsedRealtime,
            )
            lifecycle.addObserver(speech)
            return speech
        }
    }
}
