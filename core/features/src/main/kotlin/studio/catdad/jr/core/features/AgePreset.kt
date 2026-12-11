package studio.catdad.jr.core.features

import androidx.annotation.StringRes

/**
 * Age presets (00-shared-platform §5.3): named bundles of flag values. The parent picks one at first run
 * ([FeatureFlags.applyPreset]); changing any single toggle afterwards switches to [CUSTOM].
 */
enum class AgePreset(
    /** The name stored in `features.pb`. Persisted: never change it. */
    internal val storageId: String,
    /** The parent-facing name: "Little (4–5)", "Growing (6–7)", "Big Kid (8–9)", "Custom". */
    @StringRes val label: Int,
) {
    /**
     * Ages 4–5. The most restrictive preset, and the fail-safe one: no stored file, an unreadable file or an
     * unknown stored preset all give these values.
     */
    LITTLE("little", R.string.features_preset_little),

    /** Ages 6–7. */
    GROWING("growing", R.string.features_preset_growing),

    /** Ages 8–9. */
    BIG_KID("big_kid", R.string.features_preset_big_kid),

    /** The parent changed a toggle after applying a preset. It has no default values of its own. */
    CUSTOM("custom", R.string.features_preset_custom),
    ;

    /** True for the presets that carry default values: [LITTLE], [GROWING] and [BIG_KID]. */
    val isNamed: Boolean get() = this != CUSTOM

    companion object {
        /** The presets that carry default values, youngest first. Every [FeatureKey] has a default for each. */
        val named: List<AgePreset> = listOf(LITTLE, GROWING, BIG_KID)

        internal fun fromStorageId(id: String?): AgePreset? = entries.firstOrNull { it.storageId == id }
    }
}
