package studio.catdad.jr.core.designsystem.sound

import androidx.annotation.RawRes
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import studio.catdad.jr.core.designsystem.R

/**
 * The six sound-effect categories (00-shared-platform §7.6). One short bundled clip each: original, synthesized in
 * this repository (`docs/licenses/sounds.md`).
 */
enum class KidSound(@RawRes internal val clip: Int) {
    /** Any ordinary button. */
    TAP(R.raw.ds_sfx_tap),

    /** Picking a tool, a colour or a theme. */
    TOOL_SELECT(R.raw.ds_sfx_tool_select),

    /** Something appears or is placed: a stamp, a new page. */
    POP(R.raw.ds_sfx_pop),

    /** "Saved!". */
    SAVE_CHIME(R.raw.ds_sfx_save_chime),

    /** Undo and redo. */
    UNDO_WHOOSH(R.raw.ds_sfx_undo_whoosh),

    /** A gentle "that did not work". */
    ERROR_BOOP(R.raw.ds_sfx_error_boop),
}

/**
 * Plays sound effects. [play] is cheap and safe to call from a click handler: it does nothing when sounds are not
 * allowed ([KidSounds]: `common.sounds` off, the kid mute on, settings not loaded yet).
 */
fun interface KidSoundPlayer {
    fun play(sound: KidSound)
}

/** A player that never makes a sound: the default outside `CatDadJrTheme`, previews, screenshots. */
object SilentSoundPlayer : KidSoundPlayer {
    override fun play(sound: KidSound) = Unit
}

/** The app's sound-effect player; `CatDadJrTheme` provides it. Kid components play their sounds through it. */
val LocalKidSoundPlayer: ProvidableCompositionLocal<KidSoundPlayer> = staticCompositionLocalOf { SilentSoundPlayer }

/**
 * The sound rule for speech (00-shared-platform §5.4): `common.sounds` and the kid mute button govern sound effects
 * **and automatic speech** (letter echo, spoken labels). `:core:speech`'s `SpeechEngine` (WP-C07) asks this gate
 * before it speaks anything the child did not explicitly ask for. Speech the child explicitly asks for (read-aloud,
 * tapping a picture word) is governed by its own feature flag and does not ask.
 *
 * [KidSounds] is the app's gate. Safe to call from any thread.
 */
fun interface AutomaticSpeechGate {
    /** True only when sounds are allowed by the parent, the child has not muted them, and both are known. */
    fun isAutomaticSpeechAllowed(): Boolean

    /**
     * A signal that the answer of [isAutomaticSpeechAllowed] may have changed: it emits when the child mutes or
     * unmutes. Whoever is speaking automatically collects it and asks again, so that muting silences a spoken label
     * at once and not only the next one (`:core:speech` does). The emitted value says nothing: always ask
     * [isAutomaticSpeechAllowed]. It may also emit when nothing changed, and it need not report `common.sounds`,
     * which is a feature flag that a speaker observes itself.
     *
     * By default it never emits: such a gate is only asked when speech starts.
     */
    val changes: Flow<Unit> get() = emptyFlow()
}

/** A gate that never allows automatic speech: the default outside `CatDadJrTheme` (fail-safe: silent). */
object NoAutomaticSpeech : AutomaticSpeechGate {
    override fun isAutomaticSpeechAllowed(): Boolean = false
}

/** The app's gate for automatic speech; `CatDadJrTheme` provides it. Kid components ask it before a spoken name. */
val LocalAutomaticSpeechGate: ProvidableCompositionLocal<AutomaticSpeechGate> = staticCompositionLocalOf { NoAutomaticSpeech }
