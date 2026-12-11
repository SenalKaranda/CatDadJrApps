package studio.catdad.jr.core.testing

import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGroup
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.R
import studio.catdad.jr.core.features.presetDefaults

/** `test.stickers` needs `common.sounds` (the cascade); `test.paint` stands alone. */
internal object TestRegistry {
    private val Fun = FeatureGroup("test.fun", R.string.features_group_creations, order = 400)

    val Stickers = FeatureKey(
        id = "test.stickers",
        title = R.string.features_common_share_title,
        description = R.string.features_common_share_description,
        group = Fun,
        defaults = presetDefaults(little = false, growing = true, bigKid = true),
        requires = setOf(CommonFeatures.Sounds),
    )

    val Paint = FeatureKey(
        id = "test.paint",
        title = R.string.features_common_delete_title,
        description = R.string.features_common_delete_description,
        group = Fun,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
    )

    val registry: FeatureRegistry = FeatureRegistry.build {
        common(CommonFeatures.Sounds)
        feature(Stickers)
        feature(Paint)
    }
}
