package studio.catdad.jr.core.features

import androidx.compose.runtime.Immutable

/**
 * The features one app has (00-shared-platform §5.1, §5.4): the [CommonFeatures] it opts in to, possibly with its
 * own per-preset defaults, plus its own [FeatureKey]s. Built once, at startup:
 *
 * ```
 * val registry = FeatureRegistry.build {
 *     common(CommonFeatures.Sounds)
 *     common(CommonFeatures.SaveToGallery, little = false, growing = false, bigKid = false) // own defaults
 *     feature(MyFeatures.Layers)
 * }
 * ```
 *
 * [build] validates the whole registry and throws [IllegalArgumentException] listing every problem; these are
 * programming errors, never user data:
 * - ids are unique, match [FeatureIds.PATTERN] and are at most [FeatureIds.MAX_LENGTH] characters;
 *   `common.` ids only through [Builder.common], and only as defined in [CommonFeatures];
 * - every key has a default for LITTLE, GROWING and BIG_KID, and none for CUSTOM;
 * - every key it `requires` is registered (matched by id), and the requirements have no cycle;
 * - groups with the same id are identical; `common.` groups are the [CommonFeatureGroups];
 * - at most [MAX_KEYS] keys.
 *
 * Group order is deterministic: ascending [FeatureGroup.order], then id. Within a group, keys keep their
 * registration order.
 */
@Immutable
class FeatureRegistry private constructor(
    /** Every registered key, in registration order: the definitions this app uses (with its default overrides). */
    val keys: List<FeatureKey>,
) {
    private val index: Map<String, Int> = keys.withIndex().associate { (i, key) -> key.id to i }
    private val byId: Map<String, FeatureKey> = keys.associateBy { it.id }

    /** Direct requirements of each key, as registered keys, in registration order. */
    private val direct: Map<String, List<FeatureKey>> = keys.associate { key ->
        key.id to key.requires.map { byId.getValue(it.id) }.distinct().sortedBy { index.getValue(it.id) }
    }

    private val directDependents: Map<String, List<FeatureKey>> = keys.associate { key ->
        key.id to keys.filter { other -> direct.getValue(other.id).any { it.id == key.id } }
    }

    /** Requirements before the keys that need them, so effective values can be computed in one pass. */
    internal val evaluationOrder: List<FeatureKey> = buildList {
        val done = HashSet<String>()
        fun visit(key: FeatureKey) {
            if (!done.add(key.id)) return
            direct.getValue(key.id).forEach(::visit)
            add(key)
        }
        keys.forEach(::visit)
    }

    /** Every group that has at least one key, in display order (ascending order, then id). */
    val groups: List<FeatureGroup> = keys.map { it.group }.distinctBy { it.id }.sortedWith(compareBy({ it.order }, { it.id }))

    private val byGroup: Map<String, List<FeatureKey>> = keys.groupBy { it.group.id }

    /** True if a key with this id is registered (whatever its other fields). */
    operator fun contains(key: FeatureKey): Boolean = key.id in byId

    /** The registered definition of [id], or null. */
    fun find(id: String): FeatureKey? = byId[id]

    /** The keys of [group], in registration order. */
    fun keysIn(group: FeatureGroup): List<FeatureKey> = byGroup[group.id].orEmpty()

    /** What [key] needs directly ("Needs X"), as registered keys. */
    fun requirementsOf(key: FeatureKey): List<FeatureKey> = direct[registered(key).id].orEmpty()

    /** Everything [key] needs, directly or through other requirements: all of it is turned on with [key]. */
    fun allRequirementsOf(key: FeatureKey): List<FeatureKey> = collect(registered(key), direct)

    /** The keys that need [key] directly. */
    fun dependentsOf(key: FeatureKey): List<FeatureKey> = directDependents[registered(key).id].orEmpty()

    /** Every key that needs [key], directly or through others: all of it is off while [key] is off. */
    fun allDependentsOf(key: FeatureKey): List<FeatureKey> = collect(registered(key), directDependents)

    /** The registered definition of [key]; throws [IllegalArgumentException] if [key] is not registered. */
    internal fun registered(key: FeatureKey): FeatureKey =
        byId[key.id] ?: throw IllegalArgumentException(
            "Feature \"${key.id}\" is not registered in this app's FeatureRegistry (registered: ${keys.joinToString { it.id }}).",
        )

    /** The default of [key] for the named [preset]. */
    internal fun defaultOf(key: FeatureKey, preset: AgePreset): Boolean {
        require(preset.isNamed) { "CUSTOM has no defaults" }
        return registered(key).defaults.getValue(preset)
    }

    private fun collect(start: FeatureKey, edges: Map<String, List<FeatureKey>>): List<FeatureKey> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<FeatureKey>()
        fun walk(key: FeatureKey) {
            for (next in edges[key.id].orEmpty()) {
                if (next.id != start.id && seen.add(next.id)) {
                    result += next
                    walk(next)
                }
            }
        }
        walk(start)
        return result.sortedBy { index.getValue(it.id) }
    }

    override fun toString(): String = "FeatureRegistry(${keys.joinToString { it.id }})"

    /** Collects the keys of a [FeatureRegistry]; see [FeatureRegistry.build]. */
    class Builder internal constructor() {
        private val entries = ArrayList<FeatureKey>()
        private val appIds = HashSet<String>()
        private val problems = ArrayList<String>()

        /** Opts in to a common flag with the defaults of 00 §5.4. Pass the [CommonFeatures] key unchanged. */
        fun common(key: FeatureKey) {
            val canonical = canonicalCommon(key, compareDefaults = true) ?: return
            entries += canonical
        }

        /**
         * Opts in to a common flag with this app's own per-preset defaults (00 §5.4: e.g. NotePad turns
         * `common.save_to_gallery` off for every preset). Everything else about a common flag stays as defined.
         */
        fun common(key: FeatureKey, little: Boolean, growing: Boolean, bigKid: Boolean) {
            val canonical = canonicalCommon(key, compareDefaults = false) ?: return
            entries += canonical.copy(defaults = presetDefaults(little, growing, bigKid))
        }

        /** Registers one of the app's own features. Its id may not be in the `common.` namespace. */
        fun feature(key: FeatureKey) {
            entries += key
            appIds += key.id
        }

        private fun canonicalCommon(key: FeatureKey, compareDefaults: Boolean): FeatureKey? {
            val canonical = CommonFeatures.canonical(key.id)
            if (canonical == null) {
                problems += "\"${key.id}\" is not a common flag: register the app's own features with feature(key)"
                return null
            }
            val same = key.title == canonical.title && key.description == canonical.description &&
                key.group == canonical.group && key.requires.map { it.id }.toSet() == canonical.requires.map { it.id }.toSet() &&
                (!compareDefaults || key.defaults == canonical.defaults)
            if (!same) {
                problems += "\"${key.id}\" differs from its definition in CommonFeatures: a common flag is used as defined; " +
                    "only its defaults can change, with common(key, little, growing, bigKid)"
                return null
            }
            return canonical
        }

        internal fun build(): FeatureRegistry {
            val all = ArrayList(problems)
            val ids = entries.map { it.id }
            for ((id, count) in ids.groupingBy { it }.eachCount()) {
                if (count > 1) all += "duplicate id \"$id\" (registered $count times)"
            }
            for (key in entries.distinctBy { it.id }) all += problemsOf(key)
            all += groupProblems()
            val registered = ids.toSet()
            for (key in entries.distinctBy { it.id }) {
                for (requirement in key.requires) {
                    if (requirement.id !in registered) {
                        all += "\"${key.id}\" requires \"${requirement.id}\", which is not registered"
                    }
                }
            }
            all += cycles(entries.distinctBy { it.id }, registered)
            if (entries.size > MAX_KEYS) all += "${entries.size} keys registered; at most $MAX_KEYS are allowed"
            if (all.isNotEmpty()) {
                throw IllegalArgumentException(
                    "FeatureRegistry is invalid (00-shared-platform §5.1, §5.4):\n" + all.joinToString("\n") { "  - $it" },
                )
            }
            return FeatureRegistry(entries.toList())
        }

        private fun problemsOf(key: FeatureKey): List<String> = buildList {
            val id = key.id
            if (!FeatureIds.PATTERN.matches(id)) add("\"$id\": an id is lower-case dot-separated segments (${FeatureIds.PATTERN.pattern})")
            if (id.length > FeatureIds.MAX_LENGTH) add("\"$id\": an id has at most ${FeatureIds.MAX_LENGTH} characters")
            if (id in appIds && id.startsWith(FeatureIds.COMMON_NAMESPACE)) {
                add("\"$id\": the common. namespace is reserved for CommonFeatures; use common(key) for a common flag")
            }
            if (AgePreset.CUSTOM in key.defaults) add("\"$id\" has a default for CUSTOM; CUSTOM has no defaults")
            val missing = AgePreset.named.filterNot { it in key.defaults }
            if (missing.isNotEmpty()) add("\"$id\" has no default for ${missing.joinToString()}")
            if (key.title == 0) add("\"$id\" has no title string resource")
            if (key.description == 0) add("\"$id\" has no description string resource")
        }

        private fun groupProblems(): List<String> = buildList {
            for ((id, groups) in entries.map { it.group }.distinct().groupBy { it.id }) {
                if (!FeatureIds.isValid(id)) add("group \"$id\": a group id follows the same rules as a feature id")
                if (groups.size > 1) add("group \"$id\" is defined differently by different keys: $groups")
                if (id.startsWith(FeatureIds.COMMON_NAMESPACE) && groups.any { it !in CommonFeatureGroups.all }) {
                    add("group \"$id\": the common. namespace is reserved for CommonFeatureGroups")
                }
                if (groups.any { it.title == 0 }) add("group \"$id\" has no title string resource")
            }
        }

        /** Every requirement cycle among the registered keys, each reported once, e.g. `a.x -> b.y -> a.x`. */
        private fun cycles(keys: List<FeatureKey>, registered: Set<String>): List<String> {
            val edges = keys.associate { key -> key.id to key.requires.map { it.id }.filter { it in registered }.distinct() }
            val state = HashMap<String, Int>() // 1 = on the current path, 2 = done
            val path = ArrayList<String>()
            val reported = HashSet<Set<String>>()
            val found = ArrayList<String>()
            fun visit(id: String) {
                state[id] = 1
                path += id
                for (next in edges[id].orEmpty()) {
                    when (state[next]) {
                        1 -> {
                            val cycle = path.subList(path.indexOf(next), path.size) + next
                            if (reported.add(cycle.toSet())) found += "requirement cycle: ${cycle.joinToString(" -> ")}"
                        }
                        null -> visit(next)
                    }
                }
                path.removeAt(path.size - 1)
                state[id] = 2
            }
            for (key in keys) if (state[key.id] == null) visit(key.id)
            return found
        }
    }

    companion object {
        /** Most keys one registry may hold; keeps `features.pb` small and bounded. */
        const val MAX_KEYS: Int = 256

        /** Builds and validates a registry. Throws [IllegalArgumentException] listing every problem. */
        fun build(block: Builder.() -> Unit): FeatureRegistry = Builder().apply(block).build()
    }
}
