package studio.catdad.jr.core.speech

import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey

/**
 * The app's speech features: which of its feature flags allow speech, and which kind of speech each one is
 * (00-shared-platform §5.4, the sound rule). [KidSpeech] uses the list to start the text-to-speech engine only while
 * one of them is on, to shut it down when all of them are off, and to refuse a flag nobody declared.
 *
 * - `common.spoken_labels` ([CommonFeatures.SpokenLabels]) is always the flag of [SpeechEngine.speakLabel] and is
 *   automatic; it need not be listed.
 * - [automatic]: other speech the child does not ask for, such as NotePad's `note.letter_echo`. Its flag and the
 *   kid mute / `common.sounds` both govern it.
 * - [requested]: speech the child asks for, such as NotePad's `note.read_aloud` and `note.picture_words`. Only its
 *   own flag governs it; it plays while muted.
 *
 * A flag cannot be both, `common.spoken_labels` cannot be requested speech, and `common.sounds` is the master switch,
 * never a speech feature: each throws [IllegalArgumentException] (a programming error).
 */
class SpeechFeatures(
    automatic: Set<FeatureKey> = emptySet(),
    requested: Set<FeatureKey> = emptySet(),
) {
    /** The automatic-speech flags, `common.spoken_labels` included. */
    val automatic: Set<FeatureKey> = LinkedHashSet<FeatureKey>().apply {
        add(CommonFeatures.SpokenLabels)
        addAll(automatic)
    }.let(java.util.Collections::unmodifiableSet)

    /** The requested-speech flags. */
    val requested: Set<FeatureKey> = LinkedHashSet(requested).let(java.util.Collections::unmodifiableSet)

    /** Every speech flag of the app. */
    val all: Set<FeatureKey> = LinkedHashSet<FeatureKey>().apply {
        addAll(this@SpeechFeatures.automatic)
        addAll(this@SpeechFeatures.requested)
    }.let(java.util.Collections::unmodifiableSet)

    init {
        val both = this.automatic.intersect(this.requested)
        require(both.isEmpty()) { "A speech flag is either automatic or requested, not both: ${both.map { it.id }}" }
        require(CommonFeatures.Sounds !in all) {
            "common.sounds is the master switch of the sound rule (00 §5.4), not a speech feature"
        }
    }

    override fun toString(): String =
        "SpeechFeatures(automatic=${automatic.map { it.id }}, requested=${requested.map { it.id }})"
}
