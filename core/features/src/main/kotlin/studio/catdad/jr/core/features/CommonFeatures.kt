package studio.catdad.jr.core.features

/** The parent-panel groups of the common flags (00-shared-platform §5.4, §6.7). App groups pick their own order. */
object CommonFeatureGroups {
    /** Words under icons and spoken names. */
    val Words: FeatureGroup = FeatureGroup("common.words", R.string.features_group_words, order = 100)

    /** Saving, sharing, importing and deleting creations. */
    val Creations: FeatureGroup = FeatureGroup("common.creations", R.string.features_group_creations, order = 200)

    /**
     * Theme picker, sounds, vibration and motion. 00 §6.7 lists these four in the "Look & sound" section of the
     * parent area; `FeaturesSection(groupFilter = …)` lets the parent-area scaffold show them there instead.
     */
    val LookAndSound: FeatureGroup = FeatureGroup("common.look_and_sound", R.string.features_group_look_and_sound, order = 300)

    /** All common groups, in display order. */
    val all: List<FeatureGroup> = listOf(Words, Creations, LookAndSound)
}

/**
 * The common flags of 00-shared-platform §5.4, with exactly the defaults of that table. Each app registers the
 * ones it uses ([FeatureRegistry.Builder.common]) and may override their defaults there; unregistered flags do not
 * exist for that app (always off, not in its parent panel).
 *
 * One dependency is declared, from the §5.4 sound rule: [Sounds] governs automatic speech ("letter echo, spoken
 * labels"), so [SpokenLabels] requires [Sounds]. Turning sounds off therefore also turns spoken names off (no TTS
 * at all), and the parent panel says so.
 */
object CommonFeatures {
    // Declaration order matters: a key must be declared before a key that requires it.

    /** `common.sounds` (master), on/on/on: allows sounds; the kid mute button is visible. Off: no sounds at all, no mute button. */
    val Sounds: FeatureKey = FeatureKey(
        id = "common.sounds",
        title = R.string.features_common_sounds_title,
        description = R.string.features_common_sounds_description,
        group = CommonFeatureGroups.LookAndSound,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
    )

    /** `common.labels`, off/on/on: words under icons. Off: icon-only UI. */
    val Labels: FeatureKey = FeatureKey(
        id = "common.labels",
        title = R.string.features_common_labels_title,
        description = R.string.features_common_labels_description,
        group = CommonFeatureGroups.Words,
        defaults = presetDefaults(little = false, growing = true, bigKid = true),
    )

    /** `common.spoken_labels`, on/on/off: long-press an icon to hear its name (offline TTS). Off: no TTS initialised at all. */
    val SpokenLabels: FeatureKey = FeatureKey(
        id = "common.spoken_labels",
        title = R.string.features_common_spoken_labels_title,
        description = R.string.features_common_spoken_labels_description,
        group = CommonFeatureGroups.Words,
        defaults = presetDefaults(little = true, growing = true, bigKid = false),
        requires = setOf(Sounds),
    )

    /** `common.save_to_gallery`, on/on/on: "Save to Photos" (MediaStore). Off: button removed. */
    val SaveToGallery: FeatureKey = FeatureKey(
        id = "common.save_to_gallery",
        title = R.string.features_common_save_to_gallery_title,
        description = R.string.features_common_save_to_gallery_description,
        group = CommonFeatureGroups.Creations,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
    )

    /** `common.share`, off/off/off: Android share sheet (per-use PIN gate by default, §6.5). Off: button removed. */
    val Share: FeatureKey = FeatureKey(
        id = "common.share",
        title = R.string.features_common_share_title,
        description = R.string.features_common_share_description,
        group = CommonFeatureGroups.Creations,
        defaults = presetDefaults(little = false, growing = false, bigKid = false),
    )

    /** `common.import_photos`, off/off/on: Photo Picker imports. Off: button removed. */
    val ImportPhotos: FeatureKey = FeatureKey(
        id = "common.import_photos",
        title = R.string.features_common_import_photos_title,
        description = R.string.features_common_import_photos_description,
        group = CommonFeatureGroups.Creations,
        defaults = presetDefaults(little = false, growing = false, bigKid = true),
    )

    /** `common.kid_theme_picker`, on/on/on: the kid can change the colour theme. Off: theme fixed to the parent's choice. */
    val KidThemePicker: FeatureKey = FeatureKey(
        id = "common.kid_theme_picker",
        title = R.string.features_common_kid_theme_picker_title,
        description = R.string.features_common_kid_theme_picker_description,
        group = CommonFeatureGroups.LookAndSound,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
    )

    /** `common.haptics`, on/on/on: haptic feedback. Off: no vibration. */
    val Haptics: FeatureKey = FeatureKey(
        id = "common.haptics",
        title = R.string.features_common_haptics_title,
        description = R.string.features_common_haptics_description,
        group = CommonFeatureGroups.LookAndSound,
        defaults = presetDefaults(little = true, growing = true, bigKid = true),
    )

    /** `common.calm_motion`, off/off/off: reduces bouncy motion and particles. Off: full motion. */
    val CalmMotion: FeatureKey = FeatureKey(
        id = "common.calm_motion",
        title = R.string.features_common_calm_motion_title,
        description = R.string.features_common_calm_motion_description,
        group = CommonFeatureGroups.LookAndSound,
        defaults = presetDefaults(little = false, growing = false, bigKid = false),
    )

    /** `common.delete`, off/on/on: the kid can delete their own creations (confirm + 5 s undo). Off: only parents can delete. */
    val Delete: FeatureKey = FeatureKey(
        id = "common.delete",
        title = R.string.features_common_delete_title,
        description = R.string.features_common_delete_description,
        group = CommonFeatureGroups.Creations,
        defaults = presetDefaults(little = false, growing = true, bigKid = true),
    )

    /** All ten common flags, in the order of the 00 §5.4 table. */
    val all: List<FeatureKey> = listOf(
        Labels, SpokenLabels, SaveToGallery, Share, ImportPhotos, KidThemePicker, Sounds, Haptics, CalmMotion, Delete,
    )

    private val byId: Map<String, FeatureKey> = all.associateBy { it.id }

    /** The canonical definition of the common flag [id], or null if [id] is not a common flag. */
    internal fun canonical(id: String): FeatureKey? = byId[id]
}
