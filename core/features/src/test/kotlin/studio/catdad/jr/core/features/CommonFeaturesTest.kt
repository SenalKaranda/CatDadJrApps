package studio.catdad.jr.core.features

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The common flags are exactly the table of 00-shared-platform §5.4, with parent-facing strings. */
@RunWith(RobolectricTestRunner::class)
class CommonFeaturesTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    /** 00 §5.4, column by column: LITTLE, GROWING, BIG_KID. */
    private val table: Map<String, List<Boolean>> = mapOf(
        "common.labels" to listOf(false, true, true),
        "common.spoken_labels" to listOf(true, true, false),
        "common.save_to_gallery" to listOf(true, true, true),
        "common.share" to listOf(false, false, false),
        "common.import_photos" to listOf(false, false, true),
        "common.kid_theme_picker" to listOf(true, true, true),
        "common.sounds" to listOf(true, true, true),
        "common.haptics" to listOf(true, true, true),
        "common.calm_motion" to listOf(false, false, false),
        "common.delete" to listOf(false, true, true),
    )

    @Test
    fun `the ten common flags have exactly the defaults of the table, in its order`() {
        assertEquals(table.keys.toList(), CommonFeatures.all.map { it.id })
        for (key in CommonFeatures.all) {
            val expected = table.getValue(key.id)
            val actual = AgePreset.named.map { key.defaults.getValue(it) }
            assertEquals(key.id, expected, actual)
            assertEquals("${key.id} must not have a CUSTOM default", setOf(AgePreset.LITTLE, AgePreset.GROWING, AgePreset.BIG_KID), key.defaults.keys)
        }
    }

    @Test
    fun `spoken labels need sounds, the only common dependency`() {
        for (key in CommonFeatures.all) {
            val expected = if (key == CommonFeatures.SpokenLabels) setOf("common.sounds") else emptySet()
            assertEquals(key.id, expected, key.requires.map { it.id }.toSet())
        }
    }

    @Test
    fun `all common flags register together and resolve to the table for every preset`() {
        val registry = TestFeatures.common
        for ((column, preset) in AgePreset.named.withIndex()) {
            val snapshot = FeatureSettings.of(registry, preset).resolve(registry)
            assertEquals(preset, snapshot.preset)
            for (key in CommonFeatures.all) {
                assertEquals("${key.id} / $preset", table.getValue(key.id)[column], snapshot[key])
            }
        }
    }

    @Test
    fun `titles, descriptions and group titles are plain one-line English`() {
        val strings = CommonFeatures.all.flatMap { listOf(it.title, it.description) } +
            CommonFeatureGroups.all.map { it.title } + AgePreset.entries.map { it.label }
        for (id in strings) {
            val text = context.getString(id)
            assertTrue("blank string ${context.resources.getResourceEntryName(id)}", text.isNotBlank())
            assertTrue("one line: $text", '\n' !in text)
        }
        assertEquals("Little (4–5)", context.getString(AgePreset.LITTLE.label))
        assertEquals("Growing (6–7)", context.getString(AgePreset.GROWING.label))
        assertEquals("Big Kid (8–9)", context.getString(AgePreset.BIG_KID.label))
        assertEquals("Custom", context.getString(AgePreset.CUSTOM.label))
        assertEquals("Sounds", context.getString(CommonFeatures.Sounds.title))
    }

    @Test
    fun `common groups are ordered words, creations, look and sound`() {
        assertEquals(
            listOf("common.words", "common.creations", "common.look_and_sound"),
            TestFeatures.common.groups.map { it.id },
        )
        assertEquals(CommonFeatureGroups.all, TestFeatures.common.groups)
    }
}
