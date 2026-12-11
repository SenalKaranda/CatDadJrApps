package studio.catdad.jr.core.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.features.TestFeatures.Base
import studio.catdad.jr.core.features.TestFeatures.Middle
import studio.catdad.jr.core.features.TestFeatures.Other
import studio.catdad.jr.core.features.TestFeatures.Top
import studio.catdad.jr.core.features.TestFeatures.key
import studio.catdad.jr.core.features.TestFeatures.values

/** The semantics of FeatureFlags, on the pure settings model: cascade, presets, CUSTOM, unknown and new keys. */
class FeatureSettingsTest {

    private val registry = TestFeatures.registry

    private fun FeatureSettings.effective(): Map<String, Boolean> = resolve(registry).values(registry)

    private fun on(vararg ids: String): Map<String, Boolean> =
        registry.keys.associate { it.id to (it.id in ids) }

    @Test
    fun `the fail-safe default is LITTLE with nothing stored`() {
        val settings = FeatureSettings.Default
        assertEquals(AgePreset.LITTLE, settings.preset)
        assertEquals(AgePreset.LITTLE, settings.basePreset)
        assertTrue(settings.stored.isEmpty())
        // LITTLE: base off, so middle and top are off by the cascade although their own defaults are on.
        assertEquals(on(), settings.effective())
    }

    @Test
    fun `each named preset gives its defaults, with the cascade applied`() {
        assertEquals(on("test.base", "test.middle", "test.top"), FeatureSettings.of(registry, AgePreset.GROWING).effective())
        // BIG_KID: middle is off, so top (which needs it) is off too.
        assertEquals(on("test.base", "test.other"), FeatureSettings.of(registry, AgePreset.BIG_KID).effective())
    }

    @Test
    fun `turning a feature off turns off everything that needs it, and keeps their own values`() {
        val growing = FeatureSettings.of(registry, AgePreset.GROWING)
        val baseOff = growing.withFeature(registry, Base, false)
        assertEquals(on(), baseOff.effective())
        // Own values of the dependents are untouched ...
        assertEquals(true, baseOff.stored["test.middle"])
        assertEquals(true, baseOff.stored["test.top"])
        // ... so they come back with their requirement.
        assertEquals(on("test.base", "test.middle", "test.top"), baseOff.withFeature(registry, Base, true).effective())
    }

    @Test
    fun `turning a feature off in the middle of a chain cascades down, not up`() {
        val growing = FeatureSettings.of(registry, AgePreset.GROWING)
        assertEquals(on("test.base"), growing.withFeature(registry, Middle, false).effective())
    }

    @Test
    fun `turning a feature on also turns on everything it requires, transitively`() {
        val little = FeatureSettings.of(registry, AgePreset.LITTLE) // base off, middle on, top on
        val topOn = little.withFeature(registry, Top, true)
        assertEquals(on("test.base", "test.middle", "test.top"), topOn.effective())
        assertEquals(true, topOn.stored["test.base"])

        val bigKid = FeatureSettings.of(registry, AgePreset.BIG_KID) // base on, middle off, top on
        val topOnAgain = bigKid.withFeature(registry, Top, true)
        assertEquals(true, topOnAgain.stored["test.middle"])
        assertTrue(topOnAgain.resolve(registry)[Top])
    }

    @Test
    fun `turning a feature on does not turn on its dependents`() {
        val bigKid = FeatureSettings.of(registry, AgePreset.BIG_KID).withFeature(registry, Top, false)
        val middleOn = bigKid.withFeature(registry, Middle, true)
        assertEquals(on("test.base", "test.middle", "test.other"), middleOn.effective())
    }

    @Test
    fun `set switches the preset to CUSTOM and remembers the base preset`() {
        val growing = FeatureSettings.of(registry, AgePreset.GROWING)
        val custom = growing.withFeature(registry, Other, true)
        assertEquals(AgePreset.CUSTOM, custom.preset)
        assertEquals(AgePreset.GROWING, custom.basePreset)
        assertEquals(AgePreset.CUSTOM, custom.resolve(registry).preset)
        // Every registered key is stored explicitly, so later default changes cannot move a custom choice.
        assertEquals(registry.keys.map { it.id }.toSet(), custom.stored.keys)
    }

    @Test
    fun `a set that changes nothing keeps the preset`() {
        val growing = FeatureSettings.of(registry, AgePreset.GROWING)
        assertSame(growing, growing.withFeature(registry, Base, true))
        assertSame(growing, growing.withFeature(registry, Other, false))
        assertEquals(AgePreset.GROWING, growing.withFeature(registry, Other, false).preset)
    }

    @Test
    fun `turning on a feature whose own value is on but whose requirement is off is a real change`() {
        val little = FeatureSettings.of(registry, AgePreset.LITTLE) // top's own value is on, but base is off
        val changed = little.withFeature(registry, Top, true)
        assertEquals(AgePreset.CUSTOM, changed.preset)
        assertTrue(changed.resolve(registry)[Top])
    }

    @Test
    fun `applyPreset overwrites every registered key`() {
        val custom = FeatureSettings.of(registry, AgePreset.LITTLE)
            .withFeature(registry, Other, true)
            .withFeature(registry, Top, true)
        val bigKid = custom.withPreset(registry, AgePreset.BIG_KID)
        assertEquals(AgePreset.BIG_KID, bigKid.preset)
        assertEquals(AgePreset.BIG_KID, bigKid.basePreset)
        assertEquals(FeatureSettings.of(registry, AgePreset.BIG_KID), bigKid)
    }

    @Test
    fun `re-applying the same preset after a custom change restores it`() {
        val growing = FeatureSettings.of(registry, AgePreset.GROWING)
        val custom = growing.withFeature(registry, Base, false)
        val again = custom.withPreset(registry, AgePreset.GROWING)
        assertEquals(growing, again)
        assertEquals(AgePreset.GROWING, again.preset)
        // And applying a preset that is already applied is allowed too.
        assertEquals(growing, growing.withPreset(registry, AgePreset.GROWING))
    }

    @Test
    fun `CUSTOM cannot be applied and is never a base preset`() {
        assertThrows(IllegalArgumentException::class.java) { FeatureSettings.Default.withPreset(registry, AgePreset.CUSTOM) }
        assertThrows(IllegalArgumentException::class.java) { FeatureSettings(AgePreset.CUSTOM, AgePreset.CUSTOM, emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) { FeatureSettings(AgePreset.GROWING, AgePreset.LITTLE, emptyMap()) }
    }

    @Test
    fun `setting a key that is not registered throws`() {
        assertThrows(IllegalArgumentException::class.java) {
            FeatureSettings.Default.withFeature(registry, key("test.missing"), true)
        }
    }

    @Test
    fun `stored ids that are no longer registered are kept but ignored`() {
        val stored = mapOf("old.feature" to true, "test.other" to true)
        val settings = FeatureSettings(AgePreset.CUSTOM, AgePreset.LITTLE, stored)
        val snapshot = settings.resolve(registry)
        assertFalse(snapshot[key("old.feature")])
        assertEquals(setOf("test.other"), snapshot.enabledIds)

        val afterSet = settings.withFeature(registry, Base, true)
        assertEquals(true, afterSet.stored["old.feature"])
        val afterPreset = afterSet.withPreset(registry, AgePreset.BIG_KID)
        assertEquals(true, afterPreset.stored["old.feature"])
    }

    @Test
    fun `a newly registered key takes the current preset's default`() {
        // Settings written by an app version that did not know test.new yet.
        val v1 = FeatureRegistry.build {
            feature(Base)
            feature(Other)
        }
        val newKey = key("test.new", defaults = presetDefaults(little = false, growing = true, bigKid = false))
        val v2 = FeatureRegistry.build {
            feature(Base)
            feature(Other)
            feature(newKey)
        }
        val growing = FeatureSettings.of(v1, AgePreset.GROWING)
        assertTrue(growing.resolve(v2)[newKey])
        val little = FeatureSettings.of(v1, AgePreset.LITTLE)
        assertFalse(little.resolve(v2)[newKey])
    }

    @Test
    fun `while CUSTOM, a newly registered key takes the default of the last named preset`() {
        val v1 = FeatureRegistry.build { feature(Other) }
        val newKey = key("test.new", defaults = presetDefaults(little = false, growing = true, bigKid = false))
        val v2 = FeatureRegistry.build {
            feature(Other)
            feature(newKey)
        }
        val growingCustom = FeatureSettings.of(v1, AgePreset.GROWING).withFeature(v1, Other, true)
        assertEquals(AgePreset.CUSTOM, growingCustom.preset)
        assertEquals(AgePreset.GROWING, growingCustom.basePreset)
        assertTrue(growingCustom.resolve(v2)[newKey])

        val bigKidCustom = FeatureSettings.of(v1, AgePreset.BIG_KID).withFeature(v1, Other, false)
        assertFalse(bigKidCustom.resolve(v2)[newKey])
    }

    @Test
    fun `a key that is not registered is always off`() {
        val snapshot = FeatureSettings(AgePreset.CUSTOM, AgePreset.BIG_KID, mapOf("test.ghost" to true)).resolve(registry)
        assertFalse(snapshot[key("test.ghost")])
        assertFalse(snapshot.isEnabled(key("test.ghost")))
    }

    @Test
    fun `runIfEnabled runs the action only when the feature is on`() {
        val snapshot = FeatureSettings.of(registry, AgePreset.BIG_KID).resolve(registry)
        var runs = 0
        assertTrue(snapshot.runIfEnabled(Other) { runs++ })
        assertFalse(snapshot.runIfEnabled(Top) { runs++ })
        assertEquals(1, runs)
    }

    @Test
    fun `a snapshot that is not loaded is all-off, whatever it was built from`() {
        val allOn = FeatureSettings(AgePreset.CUSTOM, AgePreset.BIG_KID, registry.keys.associate { it.id to true })
        assertEquals(registry.keys.map { it.id }.toSet(), allOn.resolve(registry).enabledIds)
        val placeholder = allOn.resolve(registry, isLoaded = false)
        for (key in registry.keys) {
            assertFalse(key.id, placeholder[key])
            assertFalse(key.id, placeholder.runIfEnabled(key) { error("must not run") })
        }
        assertEquals(emptySet<String>(), placeholder.enabledIds)
        assertEquals(FeatureSnapshot.NotLoaded.enabledIds, placeholder.enabledIds)
    }

    @Test
    fun `the reset notice survives edits and presets, and only withoutResetNotice clears it`() {
        val reset = FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true)
        assertTrue(reset.resolve(registry).resetNotice)
        val edited = reset.withFeature(registry, Other, true).withPreset(registry, AgePreset.GROWING)
        assertTrue(edited.resetNotice)
        val dismissed = edited.withoutResetNotice()
        assertFalse(dismissed.resetNotice)
        assertEquals(FeatureSettings.of(registry, AgePreset.GROWING), dismissed)
        assertSame(dismissed, dismissed.withoutResetNotice())
        assertFalse(reset == reset.withoutResetNotice())
    }
}
