package studio.catdad.jr.core.features

/**
 * A small registry for the tests: a requirement chain `test.top -> test.middle -> test.base` across two groups,
 * plus an independent `test.other`. String resources are borrowed from the module (tests cannot add their own).
 */
internal object TestFeatures {
    val Alpha = FeatureGroup("test.alpha", R.string.features_group_words, order = 10)
    val Beta = FeatureGroup("test.beta", R.string.features_group_creations, order = 20)

    /** off / on / on */
    val Base = key("test.base", Alpha, presetDefaults(little = false, growing = true, bigKid = true))

    /** on / on / off; requires [Base]. */
    val Middle = key("test.middle", Alpha, presetDefaults(little = true, growing = true, bigKid = false), setOf(Base))

    /** on / on / on; requires [Middle] (so [Base] too). */
    val Top = key("test.top", Beta, presetDefaults(little = true, growing = true, bigKid = true), setOf(Middle))

    /** off / off / on; no requirements. */
    val Other = key("test.other", Beta, presetDefaults(little = false, growing = false, bigKid = true))

    val registry: FeatureRegistry = FeatureRegistry.build {
        feature(Base)
        feature(Middle)
        feature(Top)
        feature(Other)
    }

    /** The ten common flags with their §5.4 defaults. */
    val common: FeatureRegistry = FeatureRegistry.build { CommonFeatures.all.forEach(::common) }

    fun key(
        id: String,
        group: FeatureGroup = Alpha,
        defaults: Map<AgePreset, Boolean> = presetDefaults(little = true, growing = true, bigKid = true),
        requires: Set<FeatureKey> = emptySet(),
    ): FeatureKey = FeatureKey(
        id = id,
        title = R.string.features_common_sounds_title,
        description = R.string.features_common_sounds_description,
        group = group,
        defaults = defaults,
        requires = requires,
    )

    /** Effective values of every key of [registry], by id. */
    fun FeatureSnapshot.values(registry: FeatureRegistry): Map<String, Boolean> = registry.keys.associate { it.id to this[it] }
}
