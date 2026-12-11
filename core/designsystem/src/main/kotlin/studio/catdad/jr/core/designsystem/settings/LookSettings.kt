package studio.catdad.jr.core.designsystem.settings

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import studio.catdad.jr.core.designsystem.size.Handedness
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.features.AgePreset

/**
 * The "Look & sound" settings that are not feature flags (00-shared-platform §6.7 item 3, §7.1, §7.3, §7.6), plus the
 * two things the child chooses: the theme and the mute button.
 *
 * | Field | Who sets it | Meaning |
 * |---|---|---|
 * | [parentTheme] | parent | The theme while the child may not pick one (`common.kid_theme_picker` off), and until the child picks. |
 * | [kidTheme] | child | The child's pick; used only while `common.kid_theme_picker` is on. |
 * | [followSystem] | parent | "Follow system light/dark": Signature becomes its dark variant while the system is dark. |
 * | [uiSize] | parent | The UI size; null means the default of the age preset. |
 * | [leftHanded] | parent | Mirrors tool rails. |
 * | [muted] | child | The kid mute button. Silences sound effects and automatic speech. |
 */
@Immutable
data class LookSettings(
    val parentTheme: KidTheme = KidTheme.SIGNATURE,
    val kidTheme: KidTheme? = null,
    val followSystem: Boolean = false,
    val uiSize: UiSize? = null,
    val leftHanded: Boolean = false,
    val muted: Boolean = false,
    /**
     * False only for [NotLoaded], what a [LookStore] holds until it has read its file. Nothing plays and nothing is
     * spoken before the real values are there.
     */
    val isLoaded: Boolean = true,
) {
    /** The theme to show. [kidMayChoose]: whether `common.kid_theme_picker` is on. */
    fun theme(kidMayChoose: Boolean): KidTheme = if (kidMayChoose) kidTheme ?: parentTheme else parentTheme

    /** The UI size to use: the parent's choice, else the default of [preset]. */
    fun uiSize(preset: AgePreset): UiSize = uiSize ?: UiSize.defaultFor(preset)

    val handedness: Handedness get() = if (leftHanded) Handedness.LEFT else Handedness.RIGHT

    companion object {
        /** The values of a first run: Signature, no kid pick, size from the preset, right-handed, sound on. */
        val Default: LookSettings = LookSettings()

        /** Before the first read: the defaults, but muted and marked not loaded (fail-safe: silent). */
        val NotLoaded: LookSettings = LookSettings(muted = true, isLoaded = false)
    }
}

/**
 * The persisted [LookSettings] of an app. Changes apply at once (they are the child's own choices, or made by the
 * parent while the kid UI is not showing) and are written to disk in call order.
 */
interface LookStore {
    /** The current settings; [LookSettings.NotLoaded] until the file has been read. */
    val settings: StateFlow<LookSettings>

    /**
     * Applies [change] to the current settings and persists the result. It waits for the first read. A failed write
     * never throws: the change still applies for this run.
     */
    suspend fun update(change: (LookSettings) -> LookSettings)
}

/** The kid mute button. */
suspend fun LookStore.setMuted(muted: Boolean) = update { it.copy(muted = muted) }

/** The child's theme pick (the kid theme picker). */
suspend fun LookStore.setKidTheme(theme: KidTheme) = update { it.copy(kidTheme = theme) }

/** The parent's theme. It also clears the child's pick, so the parent's choice shows at once. */
suspend fun LookStore.setParentTheme(theme: KidTheme) = update { it.copy(parentTheme = theme, kidTheme = null) }

suspend fun LookStore.setFollowSystem(followSystem: Boolean) = update { it.copy(followSystem = followSystem) }

/** The UI size; null follows the age preset again. The parent area stores the preset's size when a preset is applied. */
suspend fun LookStore.setUiSize(size: UiSize?) = update { it.copy(uiSize = size) }

suspend fun LookStore.setLeftHanded(leftHanded: Boolean) = update { it.copy(leftHanded = leftHanded) }

/** A [LookStore] that keeps its settings in memory: previews, tests, screenshots. Loaded from the start. */
class InMemoryLookStore(initial: LookSettings = LookSettings.Default) : LookStore {
    private val state = MutableStateFlow(initial)

    override val settings: StateFlow<LookSettings> = state.asStateFlow()

    override suspend fun update(change: (LookSettings) -> LookSettings) = updateNow(change)

    /** [update] without suspending. */
    fun updateNow(change: (LookSettings) -> LookSettings) {
        state.update { change(it).copy(isLoaded = true) }
    }
}
