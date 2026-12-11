package studio.catdad.jr.core.designsystem.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import studio.catdad.jr.core.designsystem.settings.LookStore
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGuard

/**
 * The app's sound effects (00-shared-platform §7.6) and its [AutomaticSpeechGate] (§5.4).
 *
 * **The sound rule.** A clip plays only when `common.sounds` is on (the parent's master switch, read from the
 * applied, kid-facing flags), the child has not muted ([LookStore], persisted), and both are loaded. With
 * `common.sounds` off nothing is ever loaded: no `SoundPool` exists. [isAutomaticSpeechAllowed] answers by the same
 * rule, so muting silences sound effects and automatic speech together; [changes] tells a speaker that the mute
 * changed, so that speech in progress stops too.
 *
 * **Lifecycle.** Create one per process and add it to the single activity's lifecycle
 * (`lifecycle.addObserver(kidSounds)`). The `SoundPool` is created lazily, by the first clip that is allowed to
 * play, and released in `onStop` and `onDestroy`: the app holds no audio resources and plays nothing while it is not
 * visible (Android 17 only lets visible apps play anyway). The next clip after a stop creates a new pool.
 *
 * [play] and the lifecycle callbacks run on the main thread; [isAutomaticSpeechAllowed] may be called from any
 * thread.
 */
class KidSounds internal constructor(
    private val features: FeatureGuard,
    private val look: LookStore,
    private val poolFactory: () -> ClipPool,
) : KidSoundPlayer, AutomaticSpeechGate, DefaultLifecycleObserver {

    private var pool: ClipPool? = null

    /** True when a clip would play right now: sounds on, not muted, settings loaded. */
    val isAudible: Boolean
        get() {
            if (!features.isEnabled(CommonFeatures.Sounds)) return false
            val settings = look.settings.value
            return settings.isLoaded && !settings.muted
        }

    override fun isAutomaticSpeechAllowed(): Boolean = isAudible

    /**
     * Emits when the kid mute changes, or becomes known (and once when collection starts): then
     * [isAutomaticSpeechAllowed] may answer differently, and a label that is being spoken must stop at once.
     * Other look settings (the theme, the size) do not make it emit.
     */
    override val changes: Flow<Unit> = look.settings.map { it.isLoaded && !it.muted }.distinctUntilChanged().map { }

    override fun play(sound: KidSound) {
        if (!isAudible) return
        val clips = pool ?: poolFactory().also { pool = it }
        clips.play(sound)
    }

    override fun onStop(owner: LifecycleOwner) = release()

    override fun onDestroy(owner: LifecycleOwner) = release()

    /** Releases the `SoundPool`, if there is one. Sounds that are still playing stop. */
    fun release() {
        pool?.release()
        pool = null
    }

    /** For tests: whether a pool currently exists. */
    internal val hasPool: Boolean get() = pool != null

    companion object {
        /**
         * The app's sounds. [features]: the app's `FeatureFlags` (it answers from the applied, kid-facing snapshot,
         * and "off" until the flags are loaded). [look]: the app's `LookStore`, which persists the kid mute.
         */
        fun create(context: Context, features: FeatureGuard, look: LookStore): KidSounds {
            val appContext = context.applicationContext
            return KidSounds(features, look) { SoundPoolClips(appContext) }
        }
    }
}

/** The clips behind [KidSounds]: created on first use, released when the app stops. */
internal interface ClipPool {
    /** Plays [sound] once, as soon as it is loaded. */
    fun play(sound: KidSound)

    fun release()
}

/**
 * A `SoundPool` with the six clips. Loading is asynchronous (the pool decodes on its own thread): a clip asked for
 * before it is loaded plays when its load completes, if nothing newer was asked for in the meantime.
 */
internal class SoundPoolClips(context: Context) : ClipPool {
    internal val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(MAX_STREAMS)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val sampleIds = HashMap<KidSound, Int>()
    private val loaded = HashSet<Int>()
    private var pending: KidSound? = null
    private var released = false

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (released || status != 0) return@setOnLoadCompleteListener
            loaded += sampleId
            val waiting = pending
            if (waiting != null && sampleIds[waiting] == sampleId) {
                pending = null
                start(sampleId)
            }
        }
        // Six clips, about 60 KB in all: load them together, so the second sound never waits.
        for (sound in KidSound.entries) sampleIds[sound] = pool.load(context, sound.clip, 1)
    }

    override fun play(sound: KidSound) {
        if (released) return
        val sampleId = sampleIds[sound] ?: return
        if (sampleId in loaded) start(sampleId) else pending = sound
    }

    private fun start(sampleId: Int) {
        pool.play(sampleId, VOLUME, VOLUME, 1, 0, 1f)
    }

    override fun release() {
        if (released) return
        released = true
        pending = null
        pool.release()
    }

    private companion object {
        const val MAX_STREAMS = 3
        const val VOLUME = 0.8f
    }
}
