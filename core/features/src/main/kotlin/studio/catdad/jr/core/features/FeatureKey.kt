package studio.catdad.jr.core.features

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable

/**
 * One parent-controlled feature (00-shared-platform §5.1). Declared once: in the app, or in [CommonFeatures] for
 * the common flags of §5.4. An app makes it live by registering it in its [FeatureRegistry].
 *
 * - [id] is stable and persisted (`"sketch.layers"`): lower-case dot-separated segments, at least two
 *   (`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$`), at most [FeatureIds.MAX_LENGTH] characters. The `common.`
 *   namespace belongs to [CommonFeatures].
 * - [title] and [description] are string resources in plain, parent-facing English; the description is one line.
 * - [defaults] holds exactly one value for each named preset ([AgePreset.named]): never one for
 *   [AgePreset.CUSTOM].
 * - [requires]: this feature is only on while every requirement is on (the cascade, see [FeatureFlags]).
 *   Requirements are matched by id, so a requirement may be the canonical [CommonFeatures] key even when the app
 *   registered that common flag with its own defaults.
 *
 * The [FeatureRegistry] checks all of this when it is built and throws on any violation.
 *
 * **Identity is the id.** Two keys are equal when their ids are equal, whatever their other fields: the id is
 * what gets persisted, and an app may register a common flag with overridden defaults (a copy) that must still
 * match `CommonFeatures.X` in lookups and `when` branches. Pass immutable collections (`mapOf`, `setOf`).
 */
@Immutable
data class FeatureKey(
    val id: String,
    @StringRes val title: Int,
    @StringRes val description: Int,
    val group: FeatureGroup,
    val defaults: Map<AgePreset, Boolean>,
    val requires: Set<FeatureKey> = emptySet(),
) {
    /** The test tag that [featureTag] puts on this feature's UI: `"feature:<id>"`. */
    val testTag: String get() = TEST_TAG_PREFIX + id

    override fun equals(other: Any?): Boolean = this === other || (other is FeatureKey && other.id == id)

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "FeatureKey($id)"

    companion object {
        /** Prefix of [testTag]. The flag-matrix tests of `:core:testing` look for nodes tagged with it. */
        const val TEST_TAG_PREFIX: String = "feature:"
    }
}

/**
 * A group of features in the parent panel (00-shared-platform §6.7 item 2). Groups are shown in ascending
 * [order], then by [id], so the order never depends on registration order. Common groups: [CommonFeatureGroups].
 */
@Immutable
data class FeatureGroup(
    val id: String,
    @StringRes val title: Int,
    val order: Int,
)

/** The defaults of a [FeatureKey]: one value for each named preset (LITTLE, GROWING, BIG_KID). */
fun presetDefaults(little: Boolean, growing: Boolean, bigKid: Boolean): Map<AgePreset, Boolean> =
    mapOf(AgePreset.LITTLE to little, AgePreset.GROWING to growing, AgePreset.BIG_KID to bigKid)

/** The rules for feature and group ids. The persisted file is checked against them too. */
object FeatureIds {
    /** Longest id accepted, so a full `features.pb` always stays far below its size cap. */
    const val MAX_LENGTH: Int = 64

    /** Lower-case dot-separated segments, at least two: `common.sounds`, `sketch.layers`. */
    val PATTERN: Regex = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")

    /** The namespace of [CommonFeatures] and [CommonFeatureGroups]; apps cannot declare ids in it. */
    const val COMMON_NAMESPACE: String = "common."

    fun isValid(id: String): Boolean = id.length <= MAX_LENGTH && PATTERN.matches(id)
}
